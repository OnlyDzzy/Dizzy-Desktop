// A software X11 client may clear its window before painting the resized UI.
// Sample the interior so a border or a cursor cannot mask an otherwise empty frame.
pub(crate) fn cleared(pixels: &[u8], width: usize, height: usize) -> bool {
    let mut dark = 0;
    let mut light = 0;
    for y in 1..=12 {
        for x in 1..=20 {
            let at = (y * height / 13 * width + x * width / 21) * 4;
            let rgb = &pixels[at..at + 3];
            if rgb.iter().all(|&v| v < 5) {
                dark += 1;
            } else if rgb.iter().all(|&v| v > 249) {
                light += 1;
            }
        }
    }
    // On expansion XWayland can surround the old white rectangle with black.
    dark + light >= 236
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blank_frames_with_or_without_letterboxing_are_deferred() {
        let mut frame = vec![255; 210 * 130 * 4];
        assert!(cleared(&frame, 210, 130));
        frame[..4 * 210 * 65].fill(0);
        assert!(cleared(&frame, 210, 130));
        frame[..4 * 210 * 65].fill(30);
        assert!(!cleared(&frame, 210, 130));
        frame.fill(0);
        assert!(cleared(&frame, 210, 130));
        frame.fill(25);
        assert!(!cleared(&frame, 210, 130));
    }
}
