pub(crate) struct Sample {
    pub(crate) white: usize,
    cleared: bool,
}

impl Sample {
    pub(crate) fn hold(&self, previous_white: usize) -> bool {
        // Steam's child windows may clear independently. A solid rectangle
        // test misses the separators between them. Compare against the page
        // before resizing so an already bright page can keep updating.
        self.cleared || self.white >= previous_white + 96 // 40% of the grid
    }
}

// A software X11 client may clear its window before painting the resized UI.
// Sample the interior so a border or a cursor cannot mask an otherwise empty frame.
pub(crate) fn sample(pixels: &[u8], width: usize, height: usize) -> Sample {
    let mut dark = 0;
    let mut light = 0;
    let mut grays = [0; 16];
    for y in 1..=12 {
        for x in 1..=20 {
            let at = (y * height / 13 * width + x * width / 21) * 4;
            let rgb = &pixels[at..at + 3];
            if rgb.iter().all(|&v| v < 5) {
                dark += 1;
            } else if rgb.iter().all(|&v| v > 249) {
                light += 1;
            } else if rgb[0].abs_diff(rgb[1]) <= 4 && rgb[0].abs_diff(rgb[2]) <= 4 {
                grays[(rgb[0] / 16) as usize] += 1;
            }
        }
    }
    // When the root and the client resize separately a flat grey strip may
    // separate a cleared white window from the black XWayland background.
    // Require one dominant grey and a mostly white/black image, not just
    // low saturation (real pages can be monochrome).
    let blank = dark + light;
    Sample {
        white: light,
        cleared: blank >= 236
            || (blank >= 180 && blank + grays.into_iter().max().unwrap_or(0) >= 236),
    }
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
        assert!(sample(&frame, 210, 130).cleared);
        frame[..4 * 210 * 65].fill(0);
        assert!(sample(&frame, 210, 130).cleared);
        frame[..4 * 210 * 65].fill(30);
        assert!(!sample(&frame, 210, 130).cleared);
        frame.fill(0);
        assert!(sample(&frame, 210, 130).cleared);
        frame.fill(25);
        assert!(!sample(&frame, 210, 130).cleared);
    }

    #[test]
    fn holds_a_sudden_white_interior_even_with_dividers_but_keeps_bright_pages() {
        let mut frame = [57, 42, 33, 255].repeat(210 * 130);
        for row in frame.chunks_exact_mut(210 * 4).take(100).skip(10) {
            row[25 * 4..185 * 4].fill(255);
        }
        let previous = sample(&frame, 210, 130);
        assert!(previous.hold(0));
        frame[210 * 4 * 50..210 * 4 * 51].fill(42);
        let divided = sample(&frame, 210, 130);
        assert!(divided.hold(0));
        assert!(!divided.hold(previous.white));
        frame.fill(60);
        frame[..210 * 4 * 39].fill(255);
        assert!(!sample(&frame, 210, 130).hold(0));
    }

    #[test]
    fn defers_white_window_with_gray_strip_and_black_root() {
        let (w, h) = (665, 280);
        let mut frame = vec![0; w * h * 4];
        for line in frame.chunks_exact_mut(w * 4) {
            line[..499 * 4].fill(255);
            line[499 * 4..540 * 4].fill(190);
        }
        assert!(sample(&frame, w, h).cleared);
        // A coloured sidebar or a range of grey levels is content.
        for (y, line) in frame.chunks_exact_mut(w * 4).enumerate() {
            line[499 * 4..540 * 4].fill((30 + y / 2) as u8);
        }
        assert!(!sample(&frame, w, h).cleared);
        for line in frame.chunks_exact_mut(w * 4) {
            for pixel in line[499 * 4..540 * 4].chunks_exact_mut(4) {
                pixel.copy_from_slice(&[150, 100, 50, 255]);
            }
        }
        assert!(!sample(&frame, w, h).cleared);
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
