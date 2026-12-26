use std::io::{self, Seek, Write};
use std::os::fd::AsFd;
use std::os::unix::fs::OpenOptionsExt;
use std::time::{Duration, Instant};
use wayland_client::globals::registry_queue_init;
use wayland_client::protocol::{
    wl_buffer, wl_compositor, wl_pointer, wl_registry, wl_seat, wl_shm, wl_shm_pool, wl_surface,
};
use wayland_client::{Connection, Dispatch, QueueHandle, WEnum};
use wayland_protocols::xdg::shell::client::{xdg_surface, xdg_toplevel, xdg_wm_base};
const W: usize = 640;
const H: usize = 360;
const SIZE: usize = W * H * 4;
struct Game {
    surface: wl_surface::WlSurface,
    buffer: wl_buffer::WlBuffer,
    file: std::fs::File,
    configured: bool,
    closed: bool,
    x: f32,
    y: f32,
    vx: f32,
    vy: f32,
    pointer: (f32, f32),
    busy: bool,
    pixels: Vec<u8>,
    dirty: bool,
    frames: u64,
    taps: u32,
    started: Instant,
}
fn draw(g: &mut Game) -> io::Result<()> {
    if !g.configured || !g.dirty || g.busy {
        return Ok(());
    }
    let p = &mut g.pixels;
    let t = g.started.elapsed().as_secs_f32();
    for y in 0..H {
        for x in 0..W {
            let i = (y * W + x) * 4;
            let pulse =
                ((x as f32 * 0.02 + t).sin() * 8.0 + ((y as f32 * 0.03 - t).cos() * 6.0)) as u8;
            p[i] = 14 + pulse / 2;
            p[i + 1] = 18 + pulse;
            p[i + 2] = 42 + pulse * 2;
            p[i + 3] = 255;
        }
    }
    #[cfg(target_arch = "x86_64")]
    {
        use font8x8::UnicodeFonts;
        let label = format!(
            "DIZZY / x86-64     TAP TO REVERSE     TAPS {:03}",
            g.taps % 1000
        );
        for (i, ch) in label.chars().enumerate() {
            if let Some(rows) = font8x8::BASIC_FONTS.get(ch) {
                for (y, row) in rows.iter().enumerate() {
                    for x in 0..8 {
                        if row & (1 << x) != 0 {
                            let offset = ((y + 13) * W + 16 + i * 10 + x) * 4;
                            p[offset..offset + 4].copy_from_slice(&[244, 224, 248, 255]);
                        }
                    }
                }
            }
        }
    }
    let color = match (cfg!(target_arch = "x86_64"), g.taps % 2) {
        (true, 0) => [204, 235, 52, 255],
        (true, _) => [64, 174, 255, 255],
        _ => [244, 74, 195, 255],
    };
    let x = g.x as i32;
    let y = g.y as i32;
    for yy in -24..=24 {
        for xx in -24..=24 {
            if xx * xx + yy * yy < 24 * 24 {
                let dx = x + xx;
                let dy = y + yy;
                if dx >= 0 && dy >= 0 && dx < W as i32 && dy < H as i32 {
                    let i = (dy as usize * W + dx as usize) * 4;
                    p[i..i + 4].copy_from_slice(&color);
                }
            }
        }
    }
    let px = g.pointer.0 as i32;
    let py = g.pointer.1 as i32;
    for d in 0..15 {
        let dx = px + d / 2;
        let dy = py + d;
        if dx >= 0 && dy >= 0 && dx < W as i32 && dy < H as i32 {
            let i = (dy as usize * W + dx as usize) * 4;
            p[i..i + 4].copy_from_slice(&[83, 249, 222, 255]);
        }
    }
    g.file.seek(std::io::SeekFrom::Start(0))?;
    g.file.write_all(p)?;
    g.surface.attach(Some(&g.buffer), 0, 0);
    g.surface.damage(0, 0, W as i32, H as i32);
    g.surface.commit();
    g.busy = true;
    g.frames += 1;
    g.dirty = false;
    Ok(())
}
impl Dispatch<wl_registry::WlRegistry, wayland_client::globals::GlobalListContents> for Game {
    fn event(
        _: &mut Self,
        _: &wl_registry::WlRegistry,
        _: wl_registry::Event,
        _: &wayland_client::globals::GlobalListContents,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }
}
wayland_client::delegate_noop!(Game: ignore wl_compositor::WlCompositor);
wayland_client::delegate_noop!(Game: ignore wl_shm::WlShm);

wayland_client::delegate_noop!(Game: ignore wl_surface::WlSurface);
wayland_client::delegate_noop!(Game: ignore wl_shm_pool::WlShmPool);
impl Dispatch<wl_buffer::WlBuffer, ()> for Game {
    fn event(
        g: &mut Self,
        _: &wl_buffer::WlBuffer,
        _: wl_buffer::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        g.busy = false;
    }
}
impl Dispatch<xdg_wm_base::XdgWmBase, ()> for Game {
    fn event(
        _: &mut Self,
        b: &xdg_wm_base::XdgWmBase,
        e: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = e {
            b.pong(serial)
        }
    }
}
impl Dispatch<xdg_surface::XdgSurface, ()> for Game {
    fn event(
        g: &mut Self,
        s: &xdg_surface::XdgSurface,
        e: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = e {
            s.ack_configure(serial);
            g.configured = true;
            g.dirty = true;
        }
    }
}
impl Dispatch<xdg_toplevel::XdgToplevel, ()> for Game {
    fn event(
        g: &mut Self,
        _: &xdg_toplevel::XdgToplevel,
        e: xdg_toplevel::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_toplevel::Event::Close = e {
            g.closed = true;
        }
    }
}
impl Dispatch<wl_seat::WlSeat, ()> for Game {
    fn event(
        _: &mut Self,
        s: &wl_seat::WlSeat,
        e: wl_seat::Event,
        _: &(),
        _: &Connection,
        q: &QueueHandle<Self>,
    ) {
        if let wl_seat::Event::Capabilities {
            capabilities: WEnum::Value(c),
        } = e
        {
            if c.contains(wl_seat::Capability::Pointer) {
                s.get_pointer(q, ());
            }
        }
    }
}
impl Dispatch<wl_pointer::WlPointer, ()> for Game {
    fn event(
        g: &mut Self,
        _: &wl_pointer::WlPointer,
        e: wl_pointer::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match e {
            wl_pointer::Event::Motion {
                surface_x,
                surface_y,
                ..
            } => {
                g.pointer = (surface_x as f32, surface_y as f32);
                g.dirty = true;
            }
            wl_pointer::Event::Button {
                state: WEnum::Value(wl_pointer::ButtonState::Pressed),
                ..
            } => {
                g.taps += 1;
                g.vx = -g.vx;
                g.vy = -g.vy;
            }
            _ => {}
        }
    }
}
fn main() -> Result<(), Box<dyn std::error::Error>> {
    let c = Connection::connect_to_env()?;
    let (globals, mut q) = registry_queue_init::<Game>(&c)?;
    let h = q.handle();
    let comp: wl_compositor::WlCompositor = globals.bind(&h, 1..=4, ())?;
    let shm: wl_shm::WlShm = globals.bind(&h, 1..=1, ())?;
    let base: xdg_wm_base::XdgWmBase = globals.bind(&h, 1..=6, ())?;
    let _seat: wl_seat::WlSeat = globals.bind(&h, 1..=9, ())?;
    let surface = comp.create_surface(&h, ());
    let shell = base.get_xdg_surface(&surface, &h, ());
    let top = shell.get_toplevel(&h, ());
    top.set_title(format!("Dizzy Game / {}", std::env::consts::ARCH));
    top.set_app_id("dev.onlydzzy.DizzyGame".into());
    let path = std::env::temp_dir().join("dizzy-game-frame");
    let file = std::fs::OpenOptions::new()
        .create_new(true)
        .read(true)
        .write(true)
        .mode(0o600)
        .open(&path)?;
    file.set_len(SIZE as u64)?;
    let pool = shm.create_pool(file.as_fd(), SIZE as i32, &h, ());
    let buffer = pool.create_buffer(
        0,
        W as i32,
        H as i32,
        (W * 4) as i32,
        wl_shm::Format::Xrgb8888,
        &h,
        (),
    );
    std::fs::remove_file(path)?;
    let mut g = Game {
        surface,
        buffer,
        pixels: vec![0; SIZE],
        busy: false,
        file,
        configured: false,
        closed: false,
        x: W as f32 / 2.,
        y: H as f32 / 2.,
        vx: 2.4,
        vy: 1.8,
        pointer: (0., 0.),
        dirty: false,
        frames: 0,
        taps: 0,
        started: Instant::now(),
    };
    g.surface.commit();
    let mut last = Instant::now();
    while !g.closed {
        while !g.closed && (!g.configured || g.busy) {
            q.blocking_dispatch(&mut g)?;
        }
        if g.closed {
            break;
        }
        std::thread::sleep(Duration::from_millis(16).saturating_sub(last.elapsed()));
        q.dispatch_pending(&mut g)?;
        if last.elapsed() >= Duration::from_millis(16) {
            g.x += g.vx;
            g.y += g.vy;
            if g.x < 30. || g.x > W as f32 - 30. {
                g.vx = -g.vx
            };
            if g.y < 30. || g.y > H as f32 - 30. {
                g.vy = -g.vy
            };
            g.dirty = true;
            last = Instant::now();
        }
        draw(&mut g)?;
        c.flush()?;
    }
    eprintln!("Dizzy ARM64 game frames={}", g.frames);
    Ok(())
}

// Box64 0.4.3 lacks the guest ppoll syscall. Wayland waits indefinitely
// without a signal mask, for which poll has identical semantics.
#[cfg(target_arch = "x86_64")]
#[no_mangle]
unsafe extern "C" fn __wrap_ppoll(
    fds: *mut libc::pollfd,
    count: libc::nfds_t,
    timeout: *const libc::timespec,
    mask: *const libc::sigset_t,
) -> libc::c_int {
    if timeout.is_null() && mask.is_null() {
        libc::poll(fds, count, -1)
    } else {
        libc::syscall(libc::SYS_ppoll, fds, count, timeout, mask, 8usize) as libc::c_int
    }
}
