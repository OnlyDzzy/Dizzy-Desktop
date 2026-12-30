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

// Only sampled during Steam startup. An X11 background may be uniformly grey,
// or have decorations around a black center. Look for contrast inside the
// central 2/3 of the image, ignoring a few outliers (cursor, pixel noise).
pub(crate) fn steam_content(pixels: &[u8], width: usize, height: usize) -> bool {
    const COLS: usize = 48;
    const ROWS: usize = 30;
    const TRIM: usize = COLS * ROWS / 100;
    let mut samples = [0u8; COLS * ROWS];
    let mut midtones = 0;
    let mut center_black = 0;
    for row in 0..ROWS {
        let y = (ROWS / 2 + 2 * row + 1) * height / (3 * ROWS);
        for col in 0..COLS {
            let x = (COLS / 2 + 2 * col + 1) * width / (3 * COLS);
            let at = (y * width + x) * 4;
            let intensity = pixels[at].max(pixels[at + 1]).max(pixels[at + 2]);
            samples[row * COLS + col] = intensity;
            if (13..245).contains(&intensity) {
                midtones += 1;
            }
            if intensity < 13 && (12..18).contains(&row) && (20..28).contains(&col) {
                center_black += 1;
            }
        }
    }
    // White rectangles on the black root also appear during XWayland resizes.
    // The launcher splash can occupy only the top left of an otherwise black
    // screen. Wait until at least half the central 8 x 6 samples are painted.
    if midtones <= TRIM || center_black > 24 {
        return false;
    }
    samples.sort_unstable();
    samples[samples.len() - 1 - TRIM] - samples[TRIM] >= 16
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

    #[test]
    fn steam_waits_for_content_inside_the_window() {
        let mut frame = vec![0; 144 * 90 * 4];
        for value in [0, 5, 25, 128, 255] {
            frame.fill(value);
            assert!(!steam_content(&frame, 144, 90));
        }
        frame[..4 * 144 * 45].fill(0);
        assert!(!steam_content(&frame, 144, 90));
        frame.fill(5);
        frame[..4 * 144 * 14].fill(70);
        frame[4 * 144 * 44..4 * 144 * 44 + 32].fill(230);
        assert!(!steam_content(&frame, 144, 90));
    }

    #[test]
    fn steam_waits_past_the_partial_launcher_splash() {
        let mut frame = vec![0; 144 * 90 * 4];
        for y in 0..76 {
            frame[y * 144 * 4..(y * 144 + 66) * 4].fill(20 + y as u8);
        }
        assert!(!steam_content(&frame, 144, 90));
    }

    #[test]
    fn steam_accepts_a_dark_page_with_visible_controls() {
        let mut frame = [37, 29, 23, 255].repeat(144 * 90);
        for y in 40..50 {
            frame[(y * 144 + 45) * 4..(y * 144 + 99) * 4].fill(58);
        }
        assert!(steam_content(&frame, 144, 90));
    }
}
