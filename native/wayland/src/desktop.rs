use crate::Compositor;
use std::collections::HashMap;
use wayland_protocols::xdg::shell::server::{
    xdg_popup, xdg_positioner, xdg_surface, xdg_toplevel, xdg_wm_base,
};
use wayland_server::backend::ObjectId;
use wayland_server::protocol::{wl_keyboard, wl_pointer, wl_seat, wl_surface};
use wayland_server::{Client, DataInit, Dispatch, DisplayHandle, GlobalDispatch, New, Resource};

mod popups;
mod viewport;
#[derive(Default)]
pub(crate) struct Desktop {
    views: HashMap<ObjectId, viewport::View>,
    children: HashMap<ObjectId, wl_surface::WlSurface>,
    outputs: Vec<wl_output::WlOutput>,
    roles: HashMap<ObjectId, Role>,
    keyboards: Vec<wl_keyboard::WlKeyboard>,
    entered: bool,
    hover: Option<wl_surface::WlSurface>,
    pub(super) popups: Vec<popups::Popup>,
    pub repaint: bool,
    pointers: Vec<wl_pointer::WlPointer>,
    focus: Option<(wl_surface::WlSurface, usize, usize)>,
    serial: u32,
    viewport: Option<(i32, i32)>,
    inactive: bool,
    pub window_action: i32,
}

struct Role {
    surface: wl_surface::WlSurface,
    geometry: (i32, i32),
    shell: xdg_surface::XdgSurface,
    toplevel: Option<xdg_toplevel::XdgToplevel>,
    pending_serial: Option<u32>,
    configured: bool,
    sent: Option<(i32, i32, bool)>,
}

impl Role {
    fn configure(
        &mut self,
        window: xdg_toplevel::XdgToplevel,
        serial: u32,
        target: (i32, i32, bool),
    ) {
        let (width, height, active) = target;
        let states = if active {
            (xdg_toplevel::State::Activated as u32).to_ne_bytes().to_vec()
        } else {
            Vec::new()
        };
        window.configure(width, height, states);
        self.shell.configure(serial);
        self.pending_serial = Some(serial);
        self.sent = Some(target);
    }
}

impl Desktop {
    pub fn owns_focus(&self, resource: &impl Resource) -> bool {
        !self.inactive
            && self
                .focus
                .as_ref()
                .is_some_and(|(s, ..)| s.is_alive() && s.id().same_client_as(&resource.id()))
    }

    fn next_serial(&mut self) -> u32 {
        self.serial = self.serial.wrapping_add(1);
        self.serial
    }

    pub fn update_window(&mut self, width: i32, height: i32, active: bool) {
        if !active {
            self.dismiss();
        }
        let size = (width.clamp(320, 4096), height.clamp(180, 4096));
        if self.viewport != Some(size) {
            self.repaint = true;
            self.viewport = Some(size);
            self.outputs.retain(Resource::is_alive);
            for out in &self.outputs {
                send_output_mode(out, size);
            }
        }
        if self.inactive == active {
            self.inactive = !active;
            let serial = self.next_serial();
            if let Some((surface, ..)) = &self.focus {
                if surface.is_alive() {
                    for k in self
                        .keyboards
                        .iter()
                        .filter(|k| k.is_alive() && k.id().same_client_as(&surface.id()))
                    {
                        if active {
                            k.enter(serial, surface, vec![]);
                        } else {
                            k.leave(serial, surface);
                        }
                    }
                    if !active && self.entered {
                        for p in self
                            .pointers
                            .iter()
                            .filter(|p| p.is_alive() && p.id().same_client_as(&surface.id()))
                        {
                            p.leave(serial, surface);
                            if p.version() >= 5 {
                                p.frame();
                            }
                        }
                        self.entered = false;
                    }
                }
            }
        }
    }

    pub fn output_size(&self) -> (usize, usize) {
        self.viewport.map(|(w, h)| (w as usize, h as usize)).unwrap_or((0, 0))
    }

    // Only one outstanding configure per role. Collapse drag events until the client acks.
    pub fn configure_windows(&mut self) {
        let size = self.viewport.unwrap_or((1024, 576));
        let target = (size.0, size.1, !self.inactive);
        for role in self.roles.values_mut() {
            if !role.configured
                || role.pending_serial.is_some()
                || role.sent == Some(target)
                || !role.shell.is_alive()
            {
                continue;
            }
            if let Some(window) = role.toplevel.as_ref().filter(|w| w.is_alive()) {
                self.serial = self.serial.wrapping_add(1);
                role.configure(window.clone(), self.serial, target);
            }
        }
    }

    pub fn commit(&mut self, surface: &wl_surface::WlSurface, has_buffer: bool) -> bool {
        let serial = self.next_serial();
        if self.popups.iter().any(|p| p.id == surface.id()) {
            return self.configure_popup(&surface.id(), serial);
        }
        let Some(role) = self.roles.get_mut(&surface.id()) else {
            return false;
        };
        let Some(window) = role.toplevel.as_ref().filter(|window| window.is_alive()) else {
            role.shell.post_error(
                xdg_surface::Error::NotConstructed,
                "Expected an xdg_toplevel",
            );
            return false;
        };
        if role.configured {
            return true;
        }
        if has_buffer {
            role.shell.post_error(
                xdg_surface::Error::UnconfiguredBuffer,
                "Acknowledge configure before drawing",
            );
        } else if role.pending_serial.is_none() {
            let (w, h) = self.viewport.unwrap_or((1024, 576));
            role.configure(window.clone(), serial, (w, h, !self.inactive));
        }
        false
    }

    pub fn display_surface(&self, s: &wl_surface::WlSurface) -> Option<wl_surface::WlSurface> {
        if let Some(parent) = self.children.get(&s.id()) {
            return self
                .roles
                .get(&parent.id())
                .filter(|r| r.configured)
                .map(|_| parent.clone());
        }
        if self.children.values().any(|parent| parent.id() == s.id()) {
            return None;
        }
        Some(s.clone())
    }
    pub fn focus(&mut self, surface: &wl_surface::WlSurface, width: usize, height: usize) {
        if self.focus.as_ref().map(|f| f.0.id()) != Some(surface.id()) {
            for out in &self.outputs {
                if out.is_alive() && out.id().same_client_as(&surface.id()) {
                    surface.enter(out);
                }
            }
            self.entered = false;
            let serial = self.next_serial();
            self.keyboards.retain(Resource::is_alive);
            for k in &self.keyboards {
                if !self.inactive && k.id().same_client_as(&surface.id()) {
                    if let Some((old, ..)) = &self.focus {
                        if old.is_alive() && k.id().same_client_as(&old.id()) {
                            k.leave(serial, old);
                        }
                    }
                    k.enter(serial, surface, vec![]);
                }
            }
        }
        self.focus = Some((surface.clone(), width, height));
    }

    pub fn input(&mut self, kind: i32, x: f32, y: f32, time: u32) {
        // Surface commits schedule draws. Input alone does not change the pixels.
        let serial = self.next_serial();
        if self.inactive {
            return;
        }
        let press = self.next_serial();
        let release = self.next_serial();
        let Some((surface, w, h)) = &self.focus else {
            return;
        };
        if !surface.is_alive() {
            return;
        }
        if kind >= 2 {
            for k in self
                .keyboards
                .iter()
                .filter(|k| k.is_alive() && k.id().same_client_as(&surface.id()))
            {
                let code = (kind - 2) as u32;
                let key = code % 256;
                if code & 256 != 0 {
                    k.key(serial, time, 42, wl_keyboard::KeyState::Pressed);
                }
                k.modifiers(
                    serial,
                    ((code >> 8) & 1) | ((code >> 8) & 4),
                    0,
                    0,
                    (code >> 9) & 1,
                );
                k.key(press, time, key, wl_keyboard::KeyState::Pressed);
                k.key(release, time, key, wl_keyboard::KeyState::Released);
                k.modifiers(release, 0, 0, 0, 0);
                if code & 256 != 0 {
                    k.key(release, time, 42, wl_keyboard::KeyState::Released);
                }
            }
            return;
        }
        let scroll = matches!(kind, -5 | -6);
        let target = if scroll {
            let Some(hover) = self.hover.clone().filter(|s| self.entered && s.is_alive()) else {
                return;
            };
            (hover, 0., 0.)
        } else {
            let Some(t) = self.pointer_target(
                surface.clone(),
                x as f64 * *w as f64,
                y as f64 * *h as f64,
                kind == 1 || kind == -4,
            ) else {
                return;
            };
            t
        };
        let surface = &target.0;
        let changed = self.hover.as_ref() != Some(surface);
        self.pointers.retain(Resource::is_alive);
        for p in self
            .pointers
            .iter()
            .filter(|p| p.id().same_client_as(&surface.id()))
        {
            if scroll {
                // Motion was dispatched at the event location before this axis frame.
                let axis = wl_pointer::Axis::VerticalScroll;
                if p.version() >= 5 {
                    if kind == -6 {
                        p.axis_source(wl_pointer::AxisSource::Wheel);
                        let steps = y.trunc() as i32;
                        if p.version() >= 8 {
                            let units = (y * 120.).round() as i32;
                            if units != 0 {
                                p.axis_value120(axis, units);
                            }
                        } else if steps != 0 {
                            p.axis_discrete(axis, steps);
                        }
                    } else {
                        p.axis_source(wl_pointer::AxisSource::Finger);
                    }
                }
                let distance = if kind == -6 { y * 10. } else { y };
                p.axis(time, axis, distance as f64);
            } else {
                if changed && self.entered {
                    if let Some(old) = self.hover.as_ref().filter(|s| s.is_alive()) {
                        p.leave(serial, old)
                    }
                }
                if !self.entered || changed {
                    p.enter(serial, surface, target.1, target.2)
                }
                p.motion(time, target.1, target.2);
                if kind == 1 || kind == -4 {
                    let button = if kind == 1 { 0x110 } else { 0x111 };
                    p.button(press, time, button, wl_pointer::ButtonState::Pressed);
                    p.button(release, time, button, wl_pointer::ButtonState::Released);
                }
            }
            if p.version() >= 5 {
                p.frame()
            }
        }
        self.hover = Some(target.0);
        self.entered = true;
    }

    fn drop_popup(&mut self, id: &ObjectId) {
        let n = self.popups.len();
        self.popups.retain(|p| p.id != *id);
        self.repaint |= n != self.popups.len();
        if self.hover.as_ref().is_some_and(|s| s.id() == *id) {
            self.hover = None;
            self.entered = false;
        }
    }
    pub fn remove(&mut self, id: ObjectId) {
        self.views.remove(&id);
        self.children
            .retain(|child, parent| *child != id && parent.id() != id);
        self.roles.remove(&id);
        self.drop_popup(&id);
        if self
            .focus
            .as_ref()
            .is_some_and(|(surface, ..)| surface.id() == id)
        {
            self.focus = None;
        }
    }
}

pub(crate) fn register(display: &DisplayHandle) {
    display.create_global::<Compositor, wayland_protocols::wp::viewporter::server::wp_viewporter::WpViewporter, _>(1, ());
    display.create_global::<Compositor, xdg_wm_base::XdgWmBase, _>(2, ());
    display.create_global::<Compositor, wl_seat::WlSeat, _>(8, ());
    display.create_global::<Compositor, wl_output::WlOutput, _>(3, ());
    display.create_global::<Compositor, manager::WlDataDeviceManager, _>(3, ());
    display.create_global::<Compositor, wl_subcompositor::WlSubcompositor, _>(1, ());
}

impl GlobalDispatch<xdg_wm_base::XdgWmBase, ()> for Compositor {
    fn bind(
        _: &mut Self,
        _: &DisplayHandle,
        _: &Client,
        object: New<xdg_wm_base::XdgWmBase>,
        _: &(),
        init: &mut DataInit<'_, Self>,
    ) {
        init.init(object, ());
    }
}

impl Dispatch<xdg_wm_base::XdgWmBase, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        base: &xdg_wm_base::XdgWmBase,
        request: xdg_wm_base::Request,
        _: &(),
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        match request {
            xdg_wm_base::Request::GetXdgSurface { id, surface } => {
                if state.desktop.roles.contains_key(&surface.id()) {
                    base.post_error(xdg_wm_base::Error::Role, "Surface already has a role");
                    return;
                }
                let shell = init.init(id, surface.id());
                state.desktop.roles.insert(
                    surface.id(),
                    Role {
                        surface,
                        geometry: (0, 0),
                        shell,
                        toplevel: None,
                        pending_serial: None,
                        configured: false,
                        sent: None,
                    },
                );
            }
            xdg_wm_base::Request::CreatePositioner { id } => {
                init.init(id, std::sync::Mutex::new(popups::Position::default()));
            }
            _ => {}
        }
    }
}

impl Dispatch<xdg_surface::XdgSurface, ObjectId> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        shell: &xdg_surface::XdgSurface,
        request: xdg_surface::Request,
        surface: &ObjectId,
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        let Some(role) = state.desktop.roles.get_mut(surface) else {
            return;
        };
        match request {
            xdg_surface::Request::GetToplevel { id } => {
                if role.toplevel.is_some() {
                    shell.post_error(
                        xdg_surface::Error::AlreadyConstructed,
                        "Toplevel already exists",
                    );
                } else {
                    role.toplevel = Some(init.init(id, surface.clone()));
                }
            }
            xdg_surface::Request::AckConfigure { serial } => {
                if role.pending_serial.take() == Some(serial) {
                    role.configured = true;
                } else {
                    shell.post_error(
                        xdg_surface::Error::InvalidSerial,
                        "Unexpected configure serial",
                    );
                }
            }
            xdg_surface::Request::GetPopup {
                id,
                parent,
                positioner,
            } => {
                let popup = init.init(id, surface.clone());
                state.desktop.add_popup(surface, popup, parent, positioner);
            }
            xdg_surface::Request::SetWindowGeometry { x, y, .. } => role.geometry = (x, y),
            xdg_surface::Request::Destroy => {
                state.unmap_wine(surface);
                state.desktop.drop_popup(surface);
                state.desktop.roles.remove(surface);
            }
            _ => {}
        }
    }
}

impl Dispatch<xdg_toplevel::XdgToplevel, ObjectId> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        _: &xdg_toplevel::XdgToplevel,
        request: xdg_toplevel::Request,
        surface: &ObjectId,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        // Only accept requests from a mapped client, not startup state hints.
        if state
            .desktop
            .focus
            .as_ref()
            .is_some_and(|(s, ..)| s.id() == *surface)
        {
            match request {
                xdg_toplevel::Request::SetMinimized => state.desktop.window_action = 2,
                xdg_toplevel::Request::SetMaximized | xdg_toplevel::Request::UnsetMaximized => {
                    state.desktop.window_action = 3
                }
                xdg_toplevel::Request::Destroy => state.desktop.window_action = 4,
                _ => {}
            }
        }
    }
}

impl GlobalDispatch<wl_seat::WlSeat, ()> for Compositor {
    fn bind(
        _: &mut Self,
        _: &DisplayHandle,
        _: &Client,
        seat: New<wl_seat::WlSeat>,
        _: &(),
        init: &mut DataInit<'_, Self>,
    ) {
        let seat = init.init(seat, ());
        if seat.version() >= 2 {
            seat.name("seat0".into());
        }
        seat.capabilities(wl_seat::Capability::Pointer | wl_seat::Capability::Keyboard);
    }
}

impl Dispatch<wl_seat::WlSeat, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        seat: &wl_seat::WlSeat,
        request: wl_seat::Request,
        _: &(),
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        match request {
            wl_seat::Request::GetPointer { id } => state.desktop.pointers.push(init.init(id, ())),
            wl_seat::Request::GetKeyboard { id } => {
                use std::os::fd::AsFd;
                let k = init.init(id, ());
                use std::io::Write;
                use std::os::fd::FromRawFd;
                let map=b"xkb_keymap { xkb_keycodes { include \"evdev+aliases(qwerty)\" }; xkb_types { include \"complete\" }; xkb_compatibility { include \"complete\" }; xkb_symbols { include \"pc+us+ru:2+inet(evdev)\" }; };\0";
                let fd = unsafe { libc::memfd_create(c"dizzy-keymap".as_ptr(), libc::MFD_CLOEXEC) };
                if fd < 0 {
                    return;
                }
                let mut file = unsafe { std::fs::File::from_raw_fd(fd) };
                if file.write_all(map).is_err() {
                    return;
                }
                k.keymap(
                    wl_keyboard::KeymapFormat::XkbV1,
                    file.as_fd(),
                    map.len() as u32,
                );
                if k.version() >= 4 {
                    k.repeat_info(25, 500);
                }
                let serial = state.desktop.next_serial();
                if let Some((surface, ..)) = &state.desktop.focus {
                    if !state.desktop.inactive && k.id().same_client_as(&surface.id()) {
                        k.enter(serial, surface, vec![]);
                    }
                }
                state.desktop.keyboards.push(k);
            }
            wl_seat::Request::GetTouch { .. } => {
                seat.post_error(wl_seat::Error::MissingCapability, "Touch unavailable");
            }
            _ => {}
        }
    }
}

wayland_server::delegate_dispatch!(Compositor: [wl_pointer::WlPointer: ()] => crate::Ignore);

wayland_server::delegate_dispatch!(Compositor: [wl_keyboard::WlKeyboard: ()] => crate::Ignore);

use wayland_server::protocol::{
    wl_data_device_manager as manager, wl_output, wl_subcompositor, wl_subsurface,
};
// Each session exposes one virtual monitor at scale 1 and 96 dpi.
fn send_output_mode(out: &wl_output::WlOutput, (width, height): (i32, i32)) {
    out.geometry(
        0,
        0,
        (width * 254 + 480) / 960,
        (height * 254 + 480) / 960,
        wl_output::Subpixel::Unknown,
        "Dizzy".into(),
        "Desktop".into(),
        wl_output::Transform::Normal,
    );
    out.mode(
        wl_output::Mode::Current | wl_output::Mode::Preferred,
        width,
        height,
        60000,
    );
    if out.version() >= 2 {
        out.scale(1);
        out.done();
    }
}

impl GlobalDispatch<wl_output::WlOutput, ()> for Compositor {
    fn bind(
        state: &mut Self,
        _: &DisplayHandle,
        _: &Client,
        id: New<wl_output::WlOutput>,
        _: &(),
        init: &mut DataInit<'_, Self>,
    ) {
        let out = init.init(id, ());
        send_output_mode(&out, state.desktop.viewport.unwrap_or((1024, 576)));
        state.desktop.outputs.retain(Resource::is_alive);
        state.desktop.outputs.push(out);
    }
}
macro_rules! bind_simple {
    ($t:ty) => {
        impl GlobalDispatch<$t, ()> for Compositor {
            fn bind(
                _: &mut Self,
                _: &DisplayHandle,
                _: &Client,
                id: New<$t>,
                _: &(),
                init: &mut DataInit<'_, Self>,
            ) {
                init.init(id, ());
            }
        }
    };
}
bind_simple!(manager::WlDataDeviceManager);
bind_simple!(wl_subcompositor::WlSubcompositor);
impl Dispatch<manager::WlDataDeviceManager, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        _: &manager::WlDataDeviceManager,
        r: manager::Request,
        _: &(),
        _: &DisplayHandle,
        i: &mut DataInit<'_, Self>,
    ) {
        match r {
            manager::Request::CreateDataSource { id } => {
                i.init(id, std::sync::Mutex::new(Vec::<String>::new()));
            }
            manager::Request::GetDataDevice { id, .. } => {
                state.clipboard.devices.push(i.init(id, ()));
            }
            _ => {}
        }
    }
}
impl Dispatch<wl_subcompositor::WlSubcompositor, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        _: &wl_subcompositor::WlSubcompositor,
        r: wl_subcompositor::Request,
        _: &(),
        _: &DisplayHandle,
        i: &mut DataInit<'_, Self>,
    ) {
        if let wl_subcompositor::Request::GetSubsurface {
            id,
            surface,
            parent,
        } = r
        {
            state.desktop.children.insert(surface.id(), parent);
            i.init(id, ());
        }
    }
}
wayland_server::delegate_dispatch!(Compositor: [wl_subsurface::WlSubsurface: ()] => crate::Ignore);
wayland_server::delegate_dispatch!(Compositor: [wl_output::WlOutput: ()] => crate::Ignore);
