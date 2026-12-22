use std::io::Write;
use std::os::fd::AsFd;
use std::os::unix::fs::OpenOptionsExt;
use wayland_client::globals::{registry_queue_init, GlobalListContents};
use wayland_client::protocol::{
    wl_buffer, wl_compositor, wl_pointer, wl_registry, wl_seat, wl_shm, wl_shm_pool, wl_surface,
};
use wayland_client::{Connection, Dispatch, QueueHandle, WEnum};
use wayland_protocols::xdg::shell::client::{xdg_surface, xdg_toplevel, xdg_wm_base};

use font8x8::UnicodeFonts;
use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom};
use std::os::fd::{AsRawFd, FromRawFd};
use std::os::unix::process::CommandExt;
use wayland_client::protocol::wl_keyboard;

const COLS: usize = 80;
const ROWS: usize = 14;
const W: usize = COLS * 8;
const H: usize = ROWS * 14;
const SIZE: i32 = (W * H * 4) as i32;

fn browser() -> io::Result<(File, std::process::Child)> {
    let size = libc::winsize {
        ws_row: ROWS as _,
        ws_col: COLS as _,
        ws_xpixel: 0,
        ws_ypixel: 0,
    };
    let (mut master, mut slave) = (-1, -1);
    // openpty transfers ownership of both descriptors on success.
    let (master, slave) = unsafe {
        if libc::openpty(
            &mut master,
            &mut slave,
            std::ptr::null_mut(),
            std::ptr::null(),
            &size,
        ) < 0
        {
            return Err(io::Error::other(format!(
                "pty {}",
                io::Error::last_os_error()
            )));
        }
        (File::from_raw_fd(master), File::from_raw_fd(slave))
    };
    // Do not leak the master into Links or its background workers.
    if unsafe { libc::fcntl(master.as_raw_fd(), libc::F_SETFD, libc::FD_CLOEXEC) } < 0 {
        return Err(io::Error::last_os_error());
    }
    let mut cmd = std::process::Command::new("/tmp/dizzy-runtime/links");
    cmd.args([
        "-ssl.certificates",
        "2",
        "-ssl.builtin-certificates",
        "1",
        "file:///tmp/dizzy-runtime/home.html",
    ])
    .env("TERM", "xterm")
    .env("LANG", "C.UTF-8")
    .env("HOME", "/tmp/dizzy-runtime")
    .env("LD_LIBRARY_PATH", "/tmp/dizzy-runtime")
    .stdin(
        slave
            .try_clone()
            .map_err(|e| io::Error::other(format!("dup {e}")))?,
    )
    .stdout(
        slave
            .try_clone()
            .map_err(|e| io::Error::other(format!("dup {e}")))?,
    )
    .stderr(slave);
    unsafe {
        cmd.pre_exec(|| {
            if libc::setsid() < 0 || libc::ioctl(0, libc::TIOCSCTTY as _, 0) < 0 {
                return Err(io::Error::last_os_error());
            }
            Ok(())
        });
    }
    Ok((
        master,
        cmd.spawn()
            .map_err(|e| io::Error::other(format!("spawn {e}")))?,
    ))
}

struct Browser {
    surface: wl_surface::WlSurface,
    buffers: [wl_buffer::WlBuffer; 2],
    busy: [bool; 2],
    frame: File,
    term: vt100::Parser,
    pty: File,
    pointer: Option<(usize, usize)>,
    dirty: bool,
    configured: bool,
    closed: bool,
    shift: bool,
}

impl Browser {
    fn draw(&mut self) -> io::Result<()> {
        if !self.configured || !self.dirty {
            return Ok(());
        }
        let Some(i) = self.busy.iter().position(|v| !*v) else {
            return Ok(());
        };
        let screen = self.term.screen();
        let mut pixels = vec![0u8; SIZE as usize];
        for row in 0..ROWS {
            for col in 0..COLS {
                let pos = (row as u16, col as u16);
                let cell = screen.cell(pos.0, pos.1).unwrap();
                let c = cell.contents().chars().next().unwrap_or(' ');
                let glyph = font8x8::BASIC_FONTS
                    .get(c)
                    .unwrap_or([0, 0, 0, 0, 255, 0, 0, 0]);
                let active = cell.inverse()
                    || cell.bgcolor() != vt100::Color::Default
                        && cell.bgcolor() != vt100::Color::Idx(0);
                let fg = if active {
                    [9, 23, 39, 255]
                } else if cell.underline() || cell.bold() {
                    [93, 231, 211, 255]
                } else {
                    [223, 234, 248, 255]
                };
                let bg = if active {
                    [109, 211, 233, 255]
                } else {
                    [14, 24, 39, 255]
                };
                for y in 0..14 {
                    for x in 0..8 {
                        let offset = ((row * 14 + y) * W + col * 8 + x) * 4;
                        let on = (3..11).contains(&y) && glyph[y - 3] & (1 << x) != 0
                            || y == 12 && (cell.underline() || pos == screen.cursor_position());
                        pixels[offset..offset + 4].copy_from_slice(if on { &fg } else { &bg });
                        pixels.swap(offset, offset + 2);
                    }
                }
            }
        }
        if let Some((x, y)) = self.pointer {
            for dy in 0..11 {
                for dx in 0..=dy / 2 {
                    if x + dx < W && y + dy < H {
                        let n = ((y + dy) * W + x + dx) * 4;
                        pixels[n..n + 4].copy_from_slice(&[52, 160, 255, 255]);
                    }
                }
            }
        }
        self.frame.seek(SeekFrom::Start(i as u64 * SIZE as u64))?;
        self.frame.write_all(&pixels)?;
        self.surface.attach(Some(&self.buffers[i]), 0, 0);
        self.surface.damage(0, 0, W as _, H as _);
        self.surface.commit();
        self.busy[i] = true;
        self.dirty = false;
        Ok(())
    }
}
impl Dispatch<wl_buffer::WlBuffer, ()> for Browser {
    fn event(
        s: &mut Self,
        b: &wl_buffer::WlBuffer,
        _: wl_buffer::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let Some(i) = s.buffers.iter().position(|v| v == b) {
            s.busy[i] = false;
        }
    }
}

impl Dispatch<wl_keyboard::WlKeyboard, ()> for Browser {
    fn event(
        s: &mut Self,
        _: &wl_keyboard::WlKeyboard,
        event: wl_keyboard::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_keyboard::Event::Key {
            key,
            state: WEnum::Value(state),
            ..
        } = event
        {
            let down = state == wl_keyboard::KeyState::Pressed;
            if key == 42 {
                s.shift = down;
                return;
            }
            if !down {
                return;
            }
            let keys = if s.shift {
                br#"!@#$%^&*()_+  QWERTYUIOP{}  ASDFGHJKL:"~ |ZXCVBNM<>?"#
            } else {
                br#"1234567890-=  qwertyuiop[]  asdfghjkl;'` \zxcvbnm,./"#
            };
            let ch;
            let data: &[u8] = match key {
                1 => b"\x1b",
                14 => b"\x7f",
                15 => b"\t",
                28 => b"\r",
                57 => b" ",
                103 => b"\x1b[A",
                108 => b"\x1b[B",
                105 => b"\x1b[D",
                106 => b"\x1b[C",
                2..=53 => {
                    ch = [keys[key as usize - 2]];
                    &ch
                }
                _ => return,
            };
            if s.pty.write_all(data).is_err() {
                s.closed = true
            }
        }
    }
}
impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for Browser {
    fn event(
        _: &mut Self,
        _: &wl_registry::WlRegistry,
        _: wl_registry::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }
}
wayland_client::delegate_noop!(Browser: ignore wl_compositor::WlCompositor);
wayland_client::delegate_noop!(Browser: ignore wl_shm::WlShm);
wayland_client::delegate_noop!(Browser: ignore wl_shm_pool::WlShmPool);

wayland_client::delegate_noop!(Browser: ignore wl_surface::WlSurface);

impl Dispatch<xdg_wm_base::XdgWmBase, ()> for Browser {
    fn event(
        _: &mut Self,
        base: &xdg_wm_base::XdgWmBase,
        event: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = event {
            base.pong(serial);
        }
    }
}

impl Dispatch<xdg_surface::XdgSurface, ()> for Browser {
    fn event(
        window: &mut Self,
        shell: &xdg_surface::XdgSurface,
        event: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = event {
            shell.ack_configure(serial);
            window.configured = true;
            window.dirty = true;
        }
    }
}

impl Dispatch<xdg_toplevel::XdgToplevel, ()> for Browser {
    fn event(
        window: &mut Self,
        _: &xdg_toplevel::XdgToplevel,
        event: xdg_toplevel::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_toplevel::Event::Close = event {
            window.closed = true;
        }
    }
}

impl Dispatch<wl_seat::WlSeat, ()> for Browser {
    fn event(
        _: &mut Self,
        seat: &wl_seat::WlSeat,
        event: wl_seat::Event,
        _: &(),
        _: &Connection,
        queue: &QueueHandle<Self>,
    ) {
        if let wl_seat::Event::Capabilities {
            capabilities: WEnum::Value(capabilities),
        } = event
        {
            if capabilities.contains(wl_seat::Capability::Pointer) {
                seat.get_pointer(queue, ());
                seat.get_keyboard(queue, ());
            }
        }
    }
}

impl Dispatch<wl_pointer::WlPointer, ()> for Browser {
    fn event(
        window: &mut Self,
        _: &wl_pointer::WlPointer,
        event: wl_pointer::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match event {
            wl_pointer::Event::Motion {
                surface_x,
                surface_y,
                ..
            } => {
                window.pointer = Some((
                    (surface_x as usize).min(W - 1),
                    (surface_y as usize).min(H - 1),
                ));
                window.dirty = true;
            }
            wl_pointer::Event::Button {
                state: WEnum::Value(state),
                ..
            } => {
                if let Some((x, y)) = window.pointer {
                    let button = if state == wl_pointer::ButtonState::Pressed {
                        32
                    } else {
                        35
                    };
                    let _ = window.pty.write_all(&[
                        27,
                        91,
                        77,
                        button,
                        33 + (x / 8) as u8,
                        33 + (y / 14) as u8,
                    ]);
                }
            }
            _ => {}
        }
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    // This client is packaged as a Linux ELF and runs from inside Debian.
    let distro = std::fs::read_to_string("/etc/os-release")?;
    if !distro.lines().any(|line| line == "ID=debian") {
        return Err("Expected Debian userspace".into());
    }
    let connection = Connection::connect_to_env()?;
    let (globals, mut queue) = registry_queue_init::<Browser>(&connection)?;
    let handle = queue.handle();
    let compositor: wl_compositor::WlCompositor = globals.bind(&handle, 1..=1, ())?;
    let shm: wl_shm::WlShm = globals.bind(&handle, 1..=1, ())?;
    let base: xdg_wm_base::XdgWmBase = globals.bind(&handle, 1..=1, ())?;
    let _seat: wl_seat::WlSeat = globals.bind(&handle, 1..=1, ())?;
    let surface = compositor.create_surface(&handle, ());
    let shell = base.get_xdg_surface(&surface, &handle, ());
    let toplevel = shell.get_toplevel(&handle, ());
    toplevel.set_title("Dizzy — Debian ARM64".into());
    toplevel.set_app_id("dev.onlydzzy.DebianBrowser".into());

    let frame_path = std::path::PathBuf::from(std::env::var("XDG_RUNTIME_DIR")?).join("frame");
    let frame = std::fs::OpenOptions::new()
        .create_new(true)
        .read(true)
        .write(true)
        .mode(0o600)
        .open(&frame_path)?;
    std::fs::remove_file(frame_path)?;
    let mut frame = frame;
    frame.write_all(&vec![0; SIZE as usize * 2])?;
    let pool = shm.create_pool(frame.as_fd(), SIZE * 2, &handle, ());
    let buffers = [0, SIZE].map(|offset| {
        pool.create_buffer(
            offset,
            W as _,
            H as _,
            (W * 4) as _,
            wl_shm::Format::Xrgb8888,
            &handle,
            (),
        )
    });
    // A disconnected Wayland socket also exits through the error paths below.
    struct Session(std::process::Child);
    impl Drop for Session {
        fn drop(&mut self) {
            // setsid makes Links the leader. Include its DNS and HTTP workers.
            unsafe {
                libc::kill(-(self.0.id() as i32), libc::SIGKILL);
            }
            let _ = self.0.kill();
            let _ = self.0.wait();
        }
    }
    let (pty, child) = browser()?;
    let _session = Session(child);
    let mut window = Browser {
        surface,
        buffers,
        frame,
        pty,
        busy: [false; 2],
        term: vt100::Parser::new(ROWS as _, COLS as _, 0),
        pointer: None,
        configured: false,
        dirty: false,
        closed: false,
        shift: false,
    };
    window.surface.commit();
    let mut buf = [0; 8192];
    while !window.closed {
        queue.dispatch_pending(&mut window)?;
        window.draw()?;
        connection.flush()?;
        let Some(read) = connection.prepare_read() else {
            continue;
        };
        let mut fds =
            [connection.as_fd().as_raw_fd(), window.pty.as_raw_fd()].map(|fd| libc::pollfd {
                fd,
                events: libc::POLLIN,
                revents: 0,
            });
        if unsafe { libc::poll(fds.as_mut_ptr(), 2, -1) } < 0 {
            let err = io::Error::last_os_error();
            if err.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return Err(err.into());
        }
        if fds[0].revents != 0 {
            read.read()?;
        }
        if fds[1].revents != 0 {
            let n = window.pty.read(&mut buf)?;
            if n == 0 {
                break;
            }
            window.term.process(&buf[..n]);
            window.dirty = true;
        }
    }

    Ok(())
}
