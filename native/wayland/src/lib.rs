use jni::objects::{JClass, JObject, JString};
use jni::sys::jlong;
use jni::JNIEnv;
use std::io;
use std::os::fd::{AsFd, AsRawFd, FromRawFd, OwnedFd};
use std::os::unix::fs::FileExt;
use std::path::Path;
use std::sync::Arc;
use wayland_server::backend::{ClientData, ClientId, DisconnectReason};
use wayland_server::protocol::{
    wl_buffer, wl_callback, wl_compositor, wl_region, wl_shm, wl_shm_pool, wl_surface,
};
use wayland_server::{
    Client, DataInit, Dispatch, Display, DisplayHandle, ListeningSocket, Resource, WEnum,
};

mod clipboard;
mod damage;
mod desktop;
mod resize;

struct Connected;
impl ClientData for Connected {
    fn initialized(&self, _: ClientId) {}
    fn disconnected(&self, _: ClientId, _: DisconnectReason) {}
}

struct Session {
    display: Display<Compositor>,
    socket: ListeningSocket,
    input: Option<OwnedFd>,
    compositor: Compositor,
}

struct WineLayer {
    surface: wl_surface::WlSurface,
    size: (usize, usize),
    frame: Option<Frame>,
}

struct Compositor {
    wine: Option<Vec<WineLayer>>,
    window: Option<Window>,
    base: Option<Frame>,
    texture: damage::TextureDamage<wayland_server::backend::ObjectId>,
    mapped_frames: u32,
    presented: bool,
    steam: bool,
    resize_guard: Option<ResizeGuard>,
    started: std::time::Instant,
    desktop: desktop::Desktop,
    clipboard: clipboard::Clipboard,
    active: bool,
}

struct ResizeGuard {
    started: std::time::Instant,
    previous_white: usize,
}

impl Compositor {
    // Use the same centered rectangle for drawing and hit testing.
    fn dialog(&self) -> Option<(&Frame, usize, usize)> {
        let stack = self.wine.as_ref()?;
        let owner = stack.get(stack.len().checked_sub(2)?)?.frame.as_ref()?;
        let child = self.base.as_ref()?;
        if child.width > owner.width || child.height > owner.height { return None; }
        Some((owner, (owner.width-child.width)/2, (owner.height-child.height)/2))
    }

    fn pointer(&self, x: f32, y: f32) -> Option<(f32, f32)> {
        let Some((owner, left, top)) = self.dialog() else { return Some((x,y)) };
        let child = self.base.as_ref()?;
        let u = (x * owner.width as f32 - left as f32) / child.width as f32;
        let v = (y * owner.height as f32 - top as f32) / child.height as f32;
        ((0.0..1.0).contains(&u) && (0.0..1.0).contains(&v)).then_some((u,v))
    }

    fn overlay(&self, pixels: &[u8]) -> Option<Frame> {
        let (owner, left, top) = self.dialog()?;
        let child = self.base.as_ref()?;
        let mut frame = Frame { width: owner.width, height: owner.height,
            pixels: owner.pixels.clone(), alpha: false };
        for (i,row) in pixels.chunks_exact(child.width*4).enumerate() {
            let start = ((top+i)*frame.width + left)*4;
            frame.pixels[start..start+row.len()].copy_from_slice(row);
        }
        Some(frame)
    }

    // Wine maps owned dialogs as separate top levels in a single Android task.
    // Repainting a covered owner must not activate it or replace the dialog.
    fn map_frame(&mut self, surface: wl_surface::WlSurface, frame: Frame, size: (usize, usize)) {
        if let Some(stack) = &mut self.wine {
            if let Some(i) = stack.iter().position(|l| l.surface == surface) {
                stack[i].size = size;
                if i + 1 < stack.len() {
                    stack[i].frame = Some(frame);
                    return;
                }
            } else {
                if let Some(owner) = stack.last_mut() {
                    owner.frame = self.base.take();
                }
                stack.push(WineLayer { surface: surface.clone(), size, frame: None });
            }
        }
        self.base = Some(frame);
        self.mapped_frames = self.mapped_frames.saturating_add(1);
        self.desktop.focus(&surface, size.0, size.1);
    }

    fn unmap_wine(&mut self, id: &wayland_server::backend::ObjectId) {
        let Some(stack) = &mut self.wine else { return };
        let Some(i) = stack.iter().position(|l| l.surface.id() == *id) else { return };
        stack.remove(i);
        if i != stack.len() { return; }
        self.base = None;
        if let Some(owner) = stack.last_mut() {
            self.base = owner.frame.take();
            self.desktop.focus(&owner.surface, owner.size.0, owner.size.1);
            self.desktop.repaint = true;
        }
    }
}

struct Pool(std::fs::File);
struct Buffer {
    pool: Arc<Pool>,
    offset: u64,
    width: usize,
    height: usize,
    stride: usize,
    alpha: bool,
}

#[derive(Default)]
struct Pending {
    detach: bool,
    damage: damage::Damage,
    buffer: Option<wl_buffer::WlBuffer>,
    callbacks: Vec<wl_callback::WlCallback>,
}

type SurfaceState = std::sync::Mutex<Pending>;

wayland_server::delegate_global_dispatch!(Compositor: [wl_compositor::WlCompositor: ()] => CompositorGlobals);
wayland_server::delegate_global_dispatch!(Compositor: [wl_shm::WlShm: ()] => CompositorGlobals);

struct CompositorGlobals;
impl wayland_server::GlobalDispatch<wl_compositor::WlCompositor, (), Compositor>
    for CompositorGlobals
{
    fn bind(
        _: &mut Compositor,
        _: &DisplayHandle,
        _: &Client,
        resource: wayland_server::New<wl_compositor::WlCompositor>,
        _: &(),
        init: &mut DataInit<'_, Compositor>,
    ) {
        init.init(resource, ());
    }
}
impl wayland_server::GlobalDispatch<wl_shm::WlShm, (), Compositor> for CompositorGlobals {
    fn bind(
        _: &mut Compositor,
        _: &DisplayHandle,
        _: &Client,
        resource: wayland_server::New<wl_shm::WlShm>,
        _: &(),
        init: &mut DataInit<'_, Compositor>,
    ) {
        let shm = init.init(resource, ());
        shm.format(wl_shm::Format::Xrgb8888);
        shm.format(wl_shm::Format::Argb8888);
    }
}

impl Dispatch<wl_compositor::WlCompositor, ()> for Compositor {
    fn request(
        _: &mut Self,
        _: &Client,
        _: &wl_compositor::WlCompositor,
        request: wl_compositor::Request,
        _: &(),
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        match request {
            wl_compositor::Request::CreateSurface { id } => {
                init.init(id, SurfaceState::default());
            }
            wl_compositor::Request::CreateRegion { id } => {
                init.init(id, ());
            }
            _ => {}
        }
    }
}

impl Dispatch<wl_shm::WlShm, ()> for Compositor {
    fn request(
        _: &mut Self,
        _: &Client,
        shm: &wl_shm::WlShm,
        request: wl_shm::Request,
        _: &(),
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        if let wl_shm::Request::CreatePool { id, fd, size } = request {
            let file = std::fs::File::from(fd);
            let valid = size > 0
                && file
                    .metadata()
                    .is_ok_and(|metadata| metadata.is_file() && metadata.len() >= size as u64);
            if !valid {
                shm.post_error(wl_shm::Error::InvalidFd, "Invalid pool size");
                return;
            }
            init.init(
                id,
                (
                    Arc::new(Pool(file)),
                    std::sync::atomic::AtomicI32::new(size),
                ),
            );
        }
    }
}

type PoolState = (Arc<Pool>, std::sync::atomic::AtomicI32);
impl Dispatch<wl_shm_pool::WlShmPool, PoolState> for Compositor {
    fn request(
        _: &mut Self,
        _: &Client,
        pool: &wl_shm_pool::WlShmPool,
        request: wl_shm_pool::Request,
        data: &PoolState,
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        use std::sync::atomic::Ordering::Relaxed;
        match request {
            wl_shm_pool::Request::CreateBuffer {
                id,
                offset,
                width,
                height,
                stride,
                format,
            } => {
                if !matches!(
                    format,
                    WEnum::Value(wl_shm::Format::Xrgb8888 | wl_shm::Format::Argb8888)
                ) {
                    pool.post_error(
                        wl_shm::Error::InvalidFormat,
                        "Expected XRGB8888 or ARGB8888",
                    );
                    return;
                }
                let end = i64::from(offset) + i64::from(stride) * i64::from(height);
                if offset < 0
                    || !(1..=4096).contains(&width)
                    || !(1..=4096).contains(&height)
                    || stride < width * 4
                    || end > i64::from(data.1.load(Relaxed))
                {
                    pool.post_error(wl_shm::Error::InvalidStride, "Invalid buffer geometry");
                    return;
                }
                init.init(
                    id,
                    Buffer {
                        pool: data.0.clone(),
                        offset: offset as u64,
                        width: width as usize,
                        height: height as usize,
                        stride: stride as usize,
                        alpha: matches!(format, WEnum::Value(wl_shm::Format::Argb8888)),
                    },
                );
            }
            wl_shm_pool::Request::Resize { size } => {
                if size < data.1.load(Relaxed) {
                    pool.post_error(wl_shm::Error::InvalidFd, "Pool cannot shrink");
                } else {
                    data.1.store(size, Relaxed);
                }
            }
            _ => {}
        }
    }
}

wayland_server::delegate_dispatch!(Compositor: [wl_region::WlRegion: ()] => Ignore);
wayland_server::delegate_dispatch!(Compositor: [wl_callback::WlCallback: ()] => Ignore);
wayland_server::delegate_dispatch!(Compositor: [wl_buffer::WlBuffer: Buffer] => Ignore);
struct Ignore;
impl<I: Resource, D: 'static> Dispatch<I, D, Compositor> for Ignore {
    fn request(
        _: &mut Compositor,
        _: &Client,
        _: &I,
        _: I::Request,
        _: &D,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Compositor>,
    ) {
    }
}

impl Dispatch<wl_surface::WlSurface, SurfaceState> for Compositor {
    fn destroyed(
        state: &mut Self,
        _: wayland_server::backend::ClientId,
        surface: &wl_surface::WlSurface,
        _: &SurfaceState,
    ) {
        state.unmap_wine(&surface.id());
        state.desktop.remove(surface.id());
    }

    fn request(
        state: &mut Self,
        _: &Client,
        surface: &wl_surface::WlSurface,
        request: wl_surface::Request,
        data: &SurfaceState,
        display: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        let mut pending = data.lock().unwrap();
        match request {
            wl_surface::Request::Attach { buffer, .. } => {
                pending.detach = buffer.is_none();
                pending.buffer = buffer;
            }
            wl_surface::Request::DamageBuffer { x, y, width, height } if state.steam => {
                pending.damage.add(x, y, width, height);
            }
            wl_surface::Request::Damage { .. } if state.steam => {
                pending.damage = damage::Damage::Full;
            }
            wl_surface::Request::Frame { callback } => {
                pending.callbacks.push(init.init(callback, ()))
            }
            wl_surface::Request::Commit => {
                let damage = std::mem::take(&mut pending.damage);
                let attached = pending.buffer.is_some();
                let buffer = pending.buffer.take().filter(Resource::is_alive);
                let detached = std::mem::take(&mut pending.detach);
                if detached || (buffer.is_none() && (attached || damage != damage::Damage::Unspecified)) {
                    // A detached or destroyed buffer cannot update the CPU copy.
                    state.texture.invalidate();
                }
                if detached {
                    state.unmap_wine(&surface.id());
                }
                let configured = state.desktop.commit(surface, attached);
                // DXVK can create a swapchain child without ever presenting it.
                // Keep accepting GDI updates on the configured Wine owner.
                let target = if configured && state.wine.is_some() {
                    Some(surface.clone())
                } else {
                    state.desktop.display_surface(surface)
                        .filter(|s| configured || s.id() != surface.id())
                };
                if let Some(buffer) = buffer {
                    if let (Some(data), Some(target)) = (buffer.data::<Buffer>(), target) {
                        let popup = state.desktop.popups.iter_mut().find(|p| p.id == target.id());
                        let previous = if popup.is_none() && state.wine.is_none() {
                            state.base.take()
                        } else {
                            None
                        };
                        let read_damage = if state.steam && popup.is_none() {
                            if !previous.as_ref().is_some_and(|f| f.alpha == data.alpha) {
                                state.texture.invalidate();
                            }
                            state.texture.commit(surface.id(), data.width, data.height, damage)
                        } else {
                            damage::Damage::Full
                        };
                        let pixels = previous.map(|frame| frame.pixels).unwrap_or_default();
                        match Frame::read(data, pixels, read_damage) {
                            Ok(mut frame) => {
                                if let Some(p) = popup {
                                    if !p.closed {
                                        p.frame = Some(frame)
                                    }
                                } else {
                                    let (width, height) = state.desktop.apply_view(&surface.id(), &mut frame);
                                    if state.steam && (frame.width, frame.height) != (data.width, data.height) {
                                        // A cropped CPU copy cannot serve as the next SHM baseline.
                                        state.texture.invalidate();
                                    }
                                    state.map_frame(target, frame, (width, height));
                                }
                                state.desktop.repaint = true;
                            }
                            Err(error) => {
                                state.texture.invalidate();
                                surface.post_error(wl_surface::Error::InvalidSize, error.to_string());
                            }
                        }
                    } else if state.steam {
                        // A skipped commit may have changed pixels in the source.
                        state.texture.invalidate();
                    }
                    buffer.release();
                }
                let elapsed = state.started.elapsed().as_millis() as u32;
                for callback in pending.callbacks.drain(..) {
                    callback.done(elapsed);
                    let _ = display
                        .backend_handle()
                        .destroy_object::<Self>(&callback.id());
                }
            }
            _ => {}
        }
    }
}

#[repr(C)]
struct WindowBuffer {
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    bits: *mut libc::c_void,
    reserved: [u32; 6],
}

#[link(name = "android")]
unsafe extern "C" {
    fn ANativeWindow_fromSurface(
        env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
    ) -> *mut libc::c_void;
    fn ANativeWindow_release(window: *mut libc::c_void);
    fn ANativeWindow_setBuffersGeometry(
        window: *mut libc::c_void,
        width: i32,
        height: i32,
        format: i32,
    ) -> i32;
    fn ANativeWindow_lock(
        window: *mut libc::c_void,
        buffer: *mut WindowBuffer,
        dirty: *mut libc::c_void,
    ) -> i32;
    fn ANativeWindow_unlockAndPost(window: *mut libc::c_void) -> i32;
}

type Handle = *mut libc::c_void;
unsafe extern "C" {
    fn dizzy_gl_new(window: Handle) -> Handle;
    fn dizzy_gl_free(renderer: Handle);
    fn dizzy_gl_draw(
        renderer: Handle, pixels: *const u8, width: i32, height: i32,
        x: i32, y: i32, upload_width: i32, upload_height: i32,
    ) -> i32;
}

struct Window(Handle, (usize, usize), Handle);
impl Drop for Window {
    fn drop(&mut self) {
        unsafe {
            dizzy_gl_free(self.2);
            ANativeWindow_release(self.0);
        }
    }
}
struct Frame {
    width: usize,
    height: usize,
    pixels: Vec<u8>,
    alpha: bool,
}
impl Frame {
    fn read(buffer: &Buffer, mut frame: Vec<u8>, damage: damage::Damage) -> io::Result<Self> {
        // Keep Wayland BGRA in memory. The shader handles channel order.
        damage.read_pixels(&mut frame, buffer.width, buffer.height, buffer.stride, |offset, bytes| {
            buffer.pool.0.read_exact_at(bytes, buffer.offset + offset as u64)
        })?;
        Ok(Self {
            width: buffer.width,
            height: buffer.height,
            pixels: frame,
            alpha: buffer.alpha,
        })
    }
}
impl Window {
    fn present(
        &mut self, buffer: &Frame, frame: &[u8],
        target_width: usize, target_height: usize, damage: damage::Damage,
    ) -> io::Result<()> {
        if !self.2.is_null() {
            let (w, h) = (buffer.width as i32, buffer.height as i32);
            let [x, y, width, height] = damage.upload(w, h);
            if unsafe { dizzy_gl_draw(self.2, frame.as_ptr(), w, h, x, y, width, height) } != 0 {
                return Ok(());
            }
            unsafe { dizzy_gl_free(self.2) };
            self.2 = std::ptr::null_mut();
        }
        if self.1 != (target_width, target_height) {
            let geometry = unsafe {
                ANativeWindow_setBuffersGeometry(self.0, target_width as i32, target_height as i32, 1)
            };
            if geometry != 0 {
                return Err(io::Error::other("Surface geometry rejected"));
            }
            self.1 = (target_width, target_height);
        }
        let mut output = std::mem::MaybeUninit::uninit();
        if unsafe { ANativeWindow_lock(self.0, output.as_mut_ptr(), std::ptr::null_mut()) } != 0 {
            return Err(io::Error::other("Surface unavailable"));
        }
        let output = unsafe { output.assume_init() };
        let valid = !output.bits.is_null()
            && output.format == 1
            && output.width as usize == target_width
            && output.height as usize == target_height
            && output.stride >= output.width;
        if valid {
            let width = output.width as usize;
            let height = output.height as usize;
            let stride = output.stride as usize;
            for y in 0..height {
                let source_y = y * buffer.height / height;
                let source = &frame[source_y * buffer.width * 4..(source_y + 1) * buffer.width * 4];
                let destination = unsafe { std::slice::from_raw_parts_mut(output.bits.cast::<u8>().add(y * stride * 4), width * 4) };
                if width == buffer.width {
                    for (dst, src) in destination.chunks_exact_mut(4).zip(source.chunks_exact(4)) {
                        dst.copy_from_slice(&[src[2], src[1], src[0], 255]);
                    }
                    continue;
                }
                for (x, pixel) in destination.chunks_exact_mut(4).enumerate() {
                    let i = 4 * (x * buffer.width / width);
                    pixel.copy_from_slice(&[source[i+2], source[i+1], source[i], 255]);
                }
            }
        }
        let posted = unsafe { ANativeWindow_unlockAndPost(self.0) };
        if !valid || posted != 0 {
            self.1 = (0, 0);
            return Err(io::Error::other("Surface frame rejected"));
        }
        Ok(())
    }
}

fn new_session(path: &Path) -> Result<Session, Box<dyn std::error::Error>> {
    let display = Display::<Compositor>::new()?;
    display
        .handle()
        .create_global::<Compositor, wl_compositor::WlCompositor, _>(4, ());
    display
        .handle()
        .create_global::<Compositor, wl_shm::WlShm, _>(1, ());
    desktop::register(&display.handle());
    let socket = ListeningSocket::bind_absolute(path.to_owned())?;
    // Keep the normal timeout if the kernel refuses an extra descriptor.
    let fd = unsafe { libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK) };
    Ok(Session {
        display,
        socket,
        input: (fd >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fd) }),
        compositor: Compositor {
            window: None,
            base: None,
            texture: damage::TextureDamage::new(),
            mapped_frames: 0,
            wine: path.with_file_name("wine-session").exists().then(Vec::new),
            presented: false,
            steam: path.with_file_name("steam-session").exists(),
            resize_guard: None,
            started: std::time::Instant::now(),
            desktop: desktop::Desktop::default(),
            clipboard: Default::default(),
            active: true,
        },
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_open(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jlong {
    let Ok(path) = env.get_string(&path) else {
        return 0;
    };
    let path: String = path.into();
    match new_session(Path::new(&path)) {
        Ok(session) => Box::into_raw(Box::new(session)) as jlong,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", error.to_string());
            0
        }
    }
}

// Read the descriptor once on the dispatch thread. Android only writes to
// eventfd, never dereferences Session while dispatch holds a mutable reference.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_inputFd(
    _: JNIEnv, _: JClass, handle: jlong,
) -> i32 {
    let session = unsafe { &*(handle as *const Session) };
    session.input.as_ref().map_or(-1, AsRawFd::as_raw_fd)
}

#[no_mangle]
pub extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_wakeInput(
    _: JNIEnv, _: JClass, fd: i32,
) {
    // The channel is authoritative. A failed wake just leaves the 16 ms timeout.
    let one = 1u64;
    unsafe { libc::write(fd, (&one as *const u64).cast(), size_of::<u64>()) };
}

// Called only by the dispatch thread. Android may replace the output while
// Wayland clients, the socket and the last committed frame stay alive.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_output(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    surface: JObject,
) {
    let c = &mut unsafe { &mut *(handle as *mut Session) }.compositor;
    c.texture.invalidate();
    c.window = None;
    c.window = if surface.is_null() {
        None
    } else {
        let ptr = unsafe { ANativeWindow_fromSurface(env.get_raw(), surface.as_raw()) };
        (!ptr.is_null()).then(|| Window(ptr, (0, 0), unsafe { dizzy_gl_new(ptr) }))
    };
    c.desktop.repaint = true;
}

// Called on the dispatch thread only while WebHelper starts. Xwayland can have
// presented its empty root window long before Chromium paints a usable frame.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_hasContent(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
) -> jni::sys::jboolean {
    let session = unsafe { &*(handle as *const Session) };
    session.compositor.base.as_ref().is_some_and(|frame| {
        resize::steam_content(&frame.pixels, frame.width, frame.height)
    }) as jni::sys::jboolean
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_dispatch(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    kind: i32,
    tap_x: jni::sys::jfloat,
    tap_y: jni::sys::jfloat,
) -> i32 {
    let session = unsafe { &mut *(handle as *mut Session) };
    let result = (|| -> io::Result<()> {
        let mut descriptors = [
            libc::pollfd {
                fd: session.socket.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: session.display.as_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: session.input.as_ref().map_or(-1, AsRawFd::as_raw_fd),
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        if unsafe {
            libc::poll(
                descriptors.as_mut_ptr(),
                descriptors.len() as _,
                if kind == -1 { 16 } else { 0 },
            )
        } < 0
        {
            let error = io::Error::last_os_error();
            if error.kind() != io::ErrorKind::Interrupted {
                return Err(error);
            }
        }
        if descriptors[2].revents & libc::POLLIN != 0 {
            // A single read consumes the accumulated wakeups, not the inputs.
            let mut count = 0u64;
            unsafe { libc::read(descriptors[2].fd, (&mut count as *mut u64).cast(), size_of::<u64>()) };
        }
        while let Some(stream) = session.socket.accept()? {
            session
                .display
                .handle()
                .insert_client(stream, Arc::new(Connected))?;
        }
        if kind == -2 || kind == -3 {
            let c = &mut session.compositor;
            if c.steam && c.presented && c.desktop.output_size() != (tap_x as usize, tap_y as usize) {
                c.resize_guard = Some(ResizeGuard {
                    started: std::time::Instant::now(),
                    previous_white: c.base.as_ref().map_or(0, |frame|
                        resize::sample(&frame.pixels, frame.width, frame.height).white),
                });
            }
            session.compositor.active = kind == -2;
            session
                .compositor
                .desktop
                .update_window(tap_x as i32, tap_y as i32, kind == -2);
        }
        session.display.dispatch_clients(&mut session.compositor)?;
        session.compositor.desktop.configure_windows();
        if kind == 2 + 1024 + 46 && session.compositor.active {
            session.compositor.clipboard.copy();
        }
        session.compositor.clipboard.tick(session.compositor.active);
        if kind >= 0 || matches!(kind, -4 | -5 | -6) {
            let point = if matches!(kind, 0 | 1 | -4) {
                session.compositor.pointer(tap_x, tap_y)
            } else { Some((tap_x, tap_y)) };
            if let Some((x,y)) = point {
                session.compositor.desktop.input(kind, x, y,
                    session.compositor.started.elapsed().as_millis() as u32);
            }
        }
        // Release SHM buffers and deliver input before a potentially blocking
        // EGL swap. The compositor owns a copy of every committed buffer.
        session.display.flush_clients()?;
        let c = &mut session.compositor;
        if std::mem::take(&mut c.desktop.repaint) {
            if let Some(base) = &c.base {
                if let Some(guard) = &c.resize_guard {
                    if guard.started.elapsed().as_secs() >= 4 {
                        c.resize_guard = None;
                    } else if resize::sample(&base.pixels, base.width, base.height).hold(guard.previous_white) {
                        // Leave the previous TextureView buffer in place. Retry on the
                        // next dispatch even if no more commits arrive before timeout.
                        c.desktop.repaint = true;
                        return Ok(());
                    }
                }
                c.presented = true;
                let mixed = c.desktop.composite(base);
                let pixels = mixed.as_deref().unwrap_or(&base.pixels);
                let dialog = c.overlay(pixels);
                if mixed.is_some() || dialog.is_some() {
                    // The next base frame must erase any composited popup.
                    c.texture.invalidate();
                }
                let (base, pixels) = dialog.as_ref().map(|d| (d,d.pixels.as_slice())).unwrap_or((base,pixels));
                if let Some(window) = &mut c.window {
                    // A disappearing Android surface is not a Wayland disconnect.
                    let (width, height) = c.desktop.output_size();
                    if window.present(base, pixels, width, height, c.texture.take()).is_err() {
                        c.texture.invalidate();
                        c.desktop.repaint = true;
                    }
                }
            }
        }
        Ok(())
    })();
    if let Err(error) = result {
        let _ = env.throw_new("java/io/IOException", error.to_string());
    }
    if session.compositor.clipboard.result.is_some() {
        return 5;
    }
    let action = std::mem::take(&mut session.compositor.desktop.window_action);
    if action != 0 {
        action
    } else {
        let visible = session
            .compositor
            .desktop
            .popups
            .iter()
            .any(|p| !p.closed && p.frame.is_some());
        let gl = session.compositor.window.as_ref().is_some_and(|w| !w.2.is_null());
        // Bits 0..9 carry the existing result and flags. Multiple client
        // commits may be combined into one Android buffer in this dispatch.
        let frames = std::mem::take(&mut session.compositor.mapped_frames).min(0x1f_ffff);
        session.compositor.presented as i32 | ((visible as i32) << 8) | ((gl as i32) << 9)
            | ((frames as i32) << 10)
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_close(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
) {
    drop(unsafe { Box::from_raw(handle as *mut Session) });
}
