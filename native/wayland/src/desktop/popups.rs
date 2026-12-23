use super::*;
use crate::Frame;
use std::sync::Mutex;

#[derive(Default, Copy, Clone)]
pub(super) struct Position {
    size: (i32, i32),
    rect: (i32, i32, i32, i32),
    anchor: u32,
    gravity: u32,
    offset: (i32, i32),
    adjust: u32,
}

impl Position {
    fn axis(value: u32, vertical: bool) -> i32 {
        match (vertical, value) {
            (false, 3 | 5 | 6) | (true, 1 | 5 | 7) => -1,
            (false, 4 | 7 | 8) | (true, 2 | 6 | 8) => 1,
            _ => 0,
        }
    }
    fn place(self, parent: (i32, i32), bounds: (i32, i32)) -> (i32, i32, i32, i32) {
        let axis = |vertical: bool,
                    origin: i32,
                    start: i32,
                    span: i32,
                    length: i32,
                    offset: i32,
                    bound: i32| {
            let flags = self.adjust >> (vertical as u32);
            let len = length.clamp(1, bound);
            let a = Self::axis(self.anchor, vertical) as i64;
            let g = Self::axis(self.gravity, vertical) as i64;
            let locate = |dir: i64| {
                origin as i64 + start as i64 + span as i64 * (1 + a * dir) / 2
                    - len as i64 * (1 - g * dir) / 2
                    + offset as i64
            };
            let range = 0..=(bound - len) as i64;
            let mut pos = locate(1);
            if flags & 4 != 0 && !range.contains(&pos) && range.contains(&locate(-1)) {
                pos = locate(-1)
            }
            (pos.clamp(0, (bound - len) as i64) as i32, len)
        };
        let (x, w) = axis(
            false,
            parent.0,
            self.rect.0,
            self.rect.2,
            self.size.0,
            self.offset.0,
            bounds.0,
        );
        let (y, h) = axis(
            true,
            parent.1,
            self.rect.1,
            self.rect.3,
            self.size.1,
            self.offset.1,
            bounds.1,
        );
        (x, y, w, h)
    }
}

impl Dispatch<xdg_positioner::XdgPositioner, Mutex<Position>> for Compositor {
    fn request(
        _: &mut Self,
        _: &Client,
        _: &xdg_positioner::XdgPositioner,
        r: xdg_positioner::Request,
        data: &Mutex<Position>,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        use xdg_positioner::Request::*;
        let mut p = data.lock().unwrap();
        match r {
            SetSize { width, height } => p.size = (width, height),
            SetAnchorRect {
                x,
                y,
                width,
                height,
            } => p.rect = (x, y, width, height),
            SetAnchor { anchor } => p.anchor = anchor.into(),
            SetGravity { gravity } => p.gravity = gravity.into(),
            SetOffset { x, y } => p.offset = (x, y),
            SetConstraintAdjustment {
                constraint_adjustment,
            } => p.adjust = constraint_adjustment.into(),
            _ => {}
        }
    }
}

pub(crate) struct Popup {
    pub id: ObjectId,
    shell: xdg_popup::XdgPopup,
    surface: wl_surface::WlSurface,
    rect: (i32, i32, i32, i32),
    parent: (i32, i32),
    pub frame: Option<Frame>,
    pub closed: bool,
    grab: bool,
}

impl Desktop {
    pub(super) fn add_popup(
        &mut self,
        id: &ObjectId,
        popup: xdg_popup::XdgPopup,
        parent: Option<xdg_surface::XdgSurface>,
        positioner: xdg_positioner::XdgPositioner,
    ) {
        let Some(role) = self.roles.get(id) else {
            return;
        };
        if self.popups.len() >= 16 {
            popup.popup_done();
            return;
        }
        let origin = parent
            .and_then(|s| s.data::<ObjectId>().cloned())
            .and_then(|id| self.popups.iter().find(|p| p.id == id))
            .map(|p| (p.rect.0, p.rect.1))
            .unwrap_or_default();
        let pos = *positioner
            .data::<Mutex<Position>>()
            .unwrap()
            .lock()
            .unwrap();
        let bounds = self
            .focus
            .as_ref()
            .map(|(_, w, h)| (*w as i32, *h as i32))
            .unwrap_or((1024, 576));
        self.popups.push(Popup {
            id: id.clone(),
            shell: popup,
            surface: role.surface.clone(),
            rect: pos.place(origin, bounds),
            parent: origin,
            frame: None,
            closed: false,
            grab: false,
        });
    }
    pub(super) fn configure_popup(&mut self, id: &ObjectId, serial: u32) -> bool {
        let role = self.roles.get_mut(id).unwrap();
        let popup = self.popups.iter().find(|p| p.id == *id).unwrap();
        if popup.closed {
            return false;
        }
        if role.configured {
            return true;
        }
        if role.pending_serial.is_none() {
            let (x, y, w, h) = popup.rect;
            popup
                .shell
                .configure(x - popup.parent.0, y - popup.parent.1, w, h);
            role.shell.configure(serial);
            role.pending_serial = Some(serial);
        }
        false
    }
    pub(super) fn dismiss(&mut self) {
        for p in self.popups.iter_mut().rev().filter(|p| !p.closed) {
            if p.shell.is_alive() {
                p.shell.popup_done()
            }
            p.closed = true;
            p.frame = None;
            self.repaint = true;
        }
    }
    pub(super) fn pointer_target(
        &mut self,
        root: wl_surface::WlSurface,
        x: f64,
        y: f64,
        click: bool,
    ) -> Option<(wl_surface::WlSurface, f64, f64)> {
        for p in self.popups.iter().rev().filter(|p| !p.closed) {
            let Some(frame) = &p.frame else { continue };
            let (gx, gy) = self.roles.get(&p.id)?.geometry;
            let px = x - p.rect.0 as f64 + gx as f64;
            let py = y - p.rect.1 as f64 + gy as f64;
            if px >= 0. && py >= 0. && px < frame.width as f64 && py < frame.height as f64 {
                return Some((p.surface.clone(), px, py));
            }
        }
        if click && self.popups.iter().any(|p| p.grab && !p.closed) {
            self.dismiss();
            return None;
        }
        Some((root, x, y))
    }
    pub(crate) fn composite(&self, base: &Frame) -> Option<Vec<u8>> {
        let mut pixels = None;
        for p in &self.popups {
            let Some(frame) = &p.frame else { continue };
            let Some(role) = self.roles.get(&p.id) else {
                continue;
            };
            let out = pixels.get_or_insert_with(|| base.pixels.clone());
            let left = p.rect.0 as i64 - role.geometry.0 as i64;
            let top = p.rect.1 as i64 - role.geometry.1 as i64;
            for y in 0..frame.height {
                let dy = top + y as i64;
                if !(0..base.height as i64).contains(&dy) {
                    continue;
                }
                for x in 0..frame.width {
                    let dx = left + x as i64;
                    if !(0..base.width as i64).contains(&dx) {
                        continue;
                    }
                    let i = 4 * (y * frame.width + x);
                    let j = 4 * (dy as usize * base.width + dx as usize);
                    let inv = if frame.alpha { 255 - frame.pixels[i + 3] as u16 } else { 0 };
                    for c in 0..3 {
                        out[j + c] = frame.pixels[i + c]
                            .saturating_add((out[j + c] as u16 * inv / 255) as u8);
                    }
                }
            }
        }
        pixels
    }
}

impl Dispatch<xdg_popup::XdgPopup, ObjectId> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        _: &xdg_popup::XdgPopup,
        r: xdg_popup::Request,
        id: &ObjectId,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        if let Some(p) = state.desktop.popups.iter_mut().find(|p| p.id == *id) {
            match r {
                xdg_popup::Request::Grab { .. } => p.grab = true,
                xdg_popup::Request::Destroy => {
                    p.frame = None;
                    p.closed = true;
                    state.desktop.repaint = true;
                }
                _ => {}
            }
        }
    }
}
