use crate::{Compositor, Session};
use jni::{
    objects::{JClass, JString},
    sys::{jlong, jstring},
    JNIEnv,
};
use std::io::{ErrorKind, Read, Write};
use std::os::fd::{AsFd, FromRawFd, OwnedFd};
use std::sync::Mutex;
use std::time::{Duration, Instant};
use wayland_server::protocol::{
    wl_data_device as device, wl_data_offer as offer, wl_data_source as source,
};
use wayland_server::{Client, DataInit, Dispatch, DisplayHandle, Resource};

const LIMIT: usize = 256 * 1024;
const TYPES: [&str; 3] = ["text/plain;charset=utf-8", "UTF8_STRING", "text/plain"];

#[derive(Default)]
pub struct Clipboard {
    pub devices: Vec<device::WlDataDevice>,
    source: Option<source::WlDataSource>,
    requested: Option<Instant>,
    reader: Option<(std::fs::File, Vec<u8>)>,
    pub result: Option<String>,
    generation: u64,
    paste: Option<(Instant, Vec<u8>)>,
}

impl Clipboard {
    pub fn copy(&mut self) {
        self.requested = Some(Instant::now());
        self.reader = None;
        self.result = None;
    }

    fn receive(&mut self) {
        let Some(src) = self.source.as_ref().filter(|s| s.is_alive()) else {
            return;
        };
        let Some(types) = src.data::<Mutex<Vec<String>>>() else {
            return;
        };
        let types = types.lock().unwrap();
        let Some(mime) = TYPES
            .iter()
            .find_map(|t| types.iter().find(|m| m.eq_ignore_ascii_case(t)))
        else {
            return;
        };
        let mut fds = [-1; 2];
        if unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) } != 0 {
            return;
        }
        let read = unsafe { std::fs::File::from_raw_fd(fds[0]) };
        let write = unsafe { OwnedFd::from_raw_fd(fds[1]) };
        if unsafe { libc::fcntl(fds[0], libc::F_SETFL, libc::O_NONBLOCK) } < 0 {
            return;
        }
        self.reader = Some((read, Vec::new()));
        src.send(mime.clone(), write.as_fd());
    }

    pub fn tick(&mut self, active: bool) {
        if !active {
            self.paste = None;
            self.requested = None;
            self.reader = None;
            self.result = None;
            return;
        }
        if self
            .paste
            .as_ref()
            .is_some_and(|(t, _)| t.elapsed() > Duration::from_secs(5))
        {
            self.paste = None
        }
        let Some(start) = self.requested else { return };
        if start.elapsed() > Duration::from_secs(3) {
            self.requested = None;
            self.reader = None;
            self.result = Some(String::new());
            return;
        }
        if let Some((file, data)) = &mut self.reader {
            let mut chunk = [0; 8192];
            loop {
                match file.read(&mut chunk) {
                    Ok(0) => {
                        self.result =
                            Some(String::from_utf8(std::mem::take(data)).unwrap_or_default());
                        break;
                    }
                    Ok(n) if data.len() + n <= LIMIT => data.extend_from_slice(&chunk[..n]),
                    Err(e) if e.kind() == ErrorKind::WouldBlock => return,
                    _ => {
                        self.result = Some(String::new());
                        break;
                    }
                }
            }
            self.reader = None;
            self.requested = None;
        }
    }
}

impl Dispatch<source::WlDataSource, Mutex<Vec<String>>> for Compositor {
    fn request(
        _: &mut Self,
        _: &Client,
        _: &source::WlDataSource,
        r: source::Request,
        types: &Mutex<Vec<String>>,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        if let source::Request::Offer { mime_type } = r {
            let mut list = types.lock().unwrap();
            if TYPES.iter().any(|t| mime_type.eq_ignore_ascii_case(t)) && !list.contains(&mime_type)
            {
                list.push(mime_type);
            }
        }
    }
}

impl Dispatch<device::WlDataDevice, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        device: &device::WlDataDevice,
        r: device::Request,
        _: &(),
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        if let device::Request::SetSelection { source, .. } = r {
            if !state.desktop.owns_focus(device) {
                return;
            }
            let clip = &mut state.clipboard;
            clip.paste = None;
            clip.source = source;
            if clip.requested.is_some() && clip.source.is_some() {
                clip.receive()
            }
        }
    }
}

impl Dispatch<offer::WlDataOffer, u64> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        offer: &offer::WlDataOffer,
        r: offer::Request,
        generation: &u64,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        if let offer::Request::Receive { mime_type, fd } = r {
            let clip = &mut state.clipboard;
            if !state.desktop.owns_focus(offer)
                || *generation != clip.generation
                || !TYPES.contains(&mime_type.as_str())
            {
                return;
            }
            if let Some((_, data)) = clip.paste.take() {
                // Bound the writer lifetime even if a client stops reading.
                std::thread::spawn(move || {
                    use std::os::fd::AsRawFd;
                    let mut file = std::fs::File::from(fd);
                    let raw = file.as_raw_fd();
                    if unsafe { libc::fcntl(raw, libc::F_SETFL, libc::O_NONBLOCK) } < 0 {
                        return;
                    }
                    let started = Instant::now();
                    let mut bytes = &data[..];
                    while !bytes.is_empty() && started.elapsed() < Duration::from_secs(3) {
                        match file.write(bytes) {
                            Ok(0) => break,
                            Ok(n) => bytes = &bytes[n..],
                            Err(e) if e.kind() == ErrorKind::WouldBlock => {
                                std::thread::sleep(Duration::from_millis(5))
                            }
                            _ => break,
                        }
                    }
                });
            }
        }
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_offerText(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    text: JString,
) -> jni::sys::jboolean {
    let session = unsafe { &mut *(handle as *mut Session) };
    let Ok(value) = env.get_string(&text) else {
        return 0;
    };
    let text: String = value.into();
    if text.is_empty() || text.len() > LIMIT {
        return 0;
    }
    let state = &mut session.compositor;
    let clip = &mut state.clipboard;
    clip.devices.retain(Resource::is_alive);
    let Some(device) = clip.devices.iter().find(|d| state.desktop.owns_focus(*d)) else {
        return 0;
    };
    let Some(client) = device.client() else {
        return 0;
    };
    clip.generation = clip.generation.wrapping_add(1);
    let Ok(offer) = client.create_resource::<offer::WlDataOffer, _, Compositor>(
        &session.display.handle(),
        device.version(),
        clip.generation,
    ) else {
        return 0;
    };
    if let Some(old) = clip.source.take().filter(Resource::is_alive) {
        old.cancelled()
    }
    clip.paste = Some((Instant::now(), text.into_bytes()));
    device.data_offer(&offer);
    for mime in TYPES {
        offer.offer(mime.into())
    }
    device.selection(Some(&offer));
    1
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_onlydzzy_dizzydesktop_runtime_WaylandPreview_takeText(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
) -> jstring {
    let session = unsafe { &mut *(handle as *mut Session) };
    session
        .compositor
        .clipboard
        .result
        .take()
        .and_then(|s| env.new_string(s).ok())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
