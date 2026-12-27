use super::*;
use wayland_protocols::wp::viewporter::server::{wp_viewport, wp_viewporter};

#[derive(Default)]
pub(super) struct View {
    source: Option<(f64, f64, f64, f64)>,
    size: Option<(usize, usize)>,
}

impl GlobalDispatch<wp_viewporter::WpViewporter, ()> for Compositor {
    fn bind(
        _: &mut Self,
        _: &DisplayHandle,
        _: &Client,
        object: New<wp_viewporter::WpViewporter>,
        _: &(),
        init: &mut DataInit<'_, Self>,
    ) {
        init.init(object, ());
    }
}

impl Dispatch<wp_viewporter::WpViewporter, ()> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        manager: &wp_viewporter::WpViewporter,
        request: wp_viewporter::Request,
        _: &(),
        _: &DisplayHandle,
        init: &mut DataInit<'_, Self>,
    ) {
        if let wp_viewporter::Request::GetViewport { id, surface } = request {
            if state
                .desktop
                .views
                .insert(surface.id(), View::default())
                .is_some()
            {
                manager.post_error(wp_viewporter::Error::ViewportExists, "Duplicate viewport");
                return;
            }
            init.init(id, surface.id());
        }
    }
}

impl Dispatch<wp_viewport::WpViewport, ObjectId> for Compositor {
    fn request(
        state: &mut Self,
        _: &Client,
        view: &wp_viewport::WpViewport,
        request: wp_viewport::Request,
        id: &ObjectId,
        _: &DisplayHandle,
        _: &mut DataInit<'_, Self>,
    ) {
        use wp_viewport::Request::*;
        let views = &mut state.desktop.views;
        if matches!(request, Destroy) {
            views.remove(id);
            return;
        }
        let Some(v) = views.get_mut(id) else {
            view.post_error(wp_viewport::Error::NoSurface, "Surface gone");
            return;
        };
        match request {
            SetDestination { width, height } if (width, height) == (-1, -1) => v.size = None,
            SetDestination { width, height } if width > 0 && height > 0 => {
                v.size = Some((width as usize, height as usize))
            }
            SetSource {
                x,
                y,
                width,
                height,
            } if (x, y, width, height) == (-1., -1., -1., -1.) => v.source = None,
            SetSource {
                x,
                y,
                width,
                height,
            } if x >= 0. && y >= 0. && width > 0. && height > 0. => {
                v.source = Some((x, y, width, height))
            }
            _ => view.post_error(wp_viewport::Error::BadValue, "Invalid viewport"),
        }
    }
}

impl Desktop {
    // The final Android surface already scales the full buffer. Apply a source
    // crop only when requested and use logical destination units for input.
    pub fn apply_view(&self, id: &ObjectId, frame: &mut crate::Frame) -> (usize, usize) {
        let Some(view) = self.views.get(id) else {
            return (frame.width, frame.height);
        };
        if let Some((x, y, w, h)) = view.source {
            let left = x as usize;
            let top = y as usize;
            let right = ((x + w).ceil() as usize).min(frame.width);
            let bottom = ((y + h).ceil() as usize).min(frame.height);
            if right > left
                && bottom > top
                && (right - left, bottom - top) != (frame.width, frame.height)
            {
                for row in top..bottom {
                    let start = (row * frame.width + left) * 4;
                    frame.pixels.copy_within(
                        start..start + (right - left) * 4,
                        (row - top) * (right - left) * 4,
                    );
                }
                frame.width = right - left;
                frame.height = bottom - top;
                frame.pixels.truncate(frame.width * frame.height * 4);
            }
        }
        view.size.unwrap_or((frame.width, frame.height))
    }
}
