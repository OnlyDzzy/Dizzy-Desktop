// Only damage_buffer is in the pixel coordinates of the texture. Damage
// expressed in surface coordinates may be scaled, translated or transformed.
#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub(crate) enum Damage {
    #[default]
    Unspecified,
    Full,
    // Left, top, right and bottom (exclusive).
    Bounds([i32; 4]),
}

impl Damage {
    pub(crate) fn add(&mut self, x: i32, y: i32, width: i32, height: i32) {
        if x < 0 || y < 0 || width <= 0 || height <= 0 {
            *self = Self::Full;
            return;
        }
        self.merge(Self::Bounds([
            x,
            y,
            x.saturating_add(width),
            y.saturating_add(height),
        ]));
    }

    fn merge(&mut self, other: Self) {
        use Damage::*;
        *self = match (*self, other) {
            (Full, _) | (_, Full) => Full,
            (Unspecified, region) | (region, Unspecified) => region,
            (Bounds([x, y, right, bottom]), Bounds([x2, y2, r2, b2])) => {
                Bounds([x.min(x2), y.min(y2), right.max(r2), bottom.max(b2)])
            }
        };
    }

    fn region(self, width: i32, height: i32) -> [i32; 4] {
        if let Self::Bounds([x, y, right, bottom]) = self {
            if x >= 0 && y >= 0 && x < right && y < bottom && right <= width && bottom <= height {
                return [x, y, right - x, bottom - y];
            }
        }
        [0, 0, width, height]
    }

    pub(crate) fn upload(self, width: i32, height: i32) -> [i32; 4] {
        let region @ [_, _, w, h] = self.region(width, height);
        // Full-width bands are contiguous. For wider repaints avoid
        // copying most of the frame into a second buffer.
        if w == width || i64::from(w) * i64::from(h) <= i64::from(width) * i64::from(height) / 2 {
            region
        } else {
            [0, 0, width, height]
        }
    }

    // The compositor keeps a tightly packed copy after wl_buffer.release.
    // SHM offsets and strides belong to the newly attached buffer, even
    // when the destination still contains the previous surface contents.
    pub(crate) fn read_pixels(
        self,
        pixels: &mut Vec<u8>,
        width: usize,
        height: usize,
        stride: usize,
        mut read: impl FnMut(usize, &mut [u8]) -> std::io::Result<()>,
    ) -> std::io::Result<()> {
        // CreateBuffer validates the geometry and limits each side to 4096.
        let row = width * 4;
        let len = row * height;
        let [x, y, w, h] = if pixels.len() == len {
            self.region(width as i32, height as i32).map(|v| v as usize)
        } else {
            pixels.resize(len, 0);
            [0, 0, width, height]
        };
        // For wide updates, a single pread is cheaper than one per row.
        // Padded sources already need a read per row, so always trim those.
        if stride == row && w * 2 >= width {
            return read(y * row, &mut pixels[y * row..(y + h) * row]);
        }
        for line in y..y + h {
            let dst = line * row + x * 4;
            read(line * stride + x * 4, &mut pixels[dst..dst + w * 4])?;
        }
        Ok(())
    }
}

// One dispatch can commit several replacement SHM buffers before a single
// swap. Accumulate every changed region since the last texture upload.
pub(crate) struct TextureDamage<S> {
    source: Option<(S, usize, usize)>,
    pending: Damage,
}

impl<S: PartialEq> TextureDamage<S> {
    pub(crate) fn new() -> Self {
        Self {
            source: None,
            pending: Damage::Full,
        }
    }

    // Update the CPU copy for this commit only. The texture may lag behind
    // by several commits, so its accumulated damage is consumed separately.
    pub(crate) fn commit(
        &mut self,
        surface: S,
        width: usize,
        height: usize,
        damage: Damage,
    ) -> Damage {
        let next = (surface, width, height);
        let current = if self.source.as_ref() != Some(&next) || damage == Damage::Unspecified {
            Damage::Full
        } else {
            damage
        };
        self.pending.merge(current);
        self.source = Some(next);
        current
    }

    pub(crate) fn take(&mut self) -> Damage {
        std::mem::take(&mut self.pending)
    }

    pub(crate) fn invalidate(&mut self) {
        *self = Self::new();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rect(x: i32, y: i32, width: i32, height: i32) -> Damage {
        let mut d = Damage::default();
        d.add(x, y, width, height);
        d
    }

    #[test]
    fn reads_only_the_current_commit_and_merges_for_the_gpu() {
        let mut texture = TextureDamage::new();
        let mut pixels = Vec::new();
        let mut source = [0u8; 12 * 8 * 4];
        let mut update = |damage: Damage, fill: u8, expected: usize| {
            let [x, y, w, h] = damage.region(12, 8).map(|p| p as usize);
            for line in y..y + h {
                let at = (line * 12 + x) * 4;
                source[at..at + w * 4].fill(fill);
            }
            let d = texture.commit(1, 12, 8, damage);
            let mut bytes = 0;
            d.read_pixels(&mut pixels, 12, 8, 48, |at, dst| {
                bytes += dst.len();
                dst.copy_from_slice(&source[at..at + dst.len()]);
                Ok(())
            })
            .unwrap();
            assert_eq!(pixels, source);
            assert_eq!(bytes, expected);
        };
        update(rect(1, 1, 2, 2), 1, 384);
        update(rect(2, 3, 3, 4), 2, 48);
        update(rect(11, 7, 1, 1), 3, 4);
        update(rect(2, 4, 9, 2), 4, 96);
        assert_eq!(texture.take(), Damage::Full);
    }

    #[test]
    fn padding_and_changed_buffer_offsets_never_enter_pixels() {
        let mut pixels = Vec::new();
        let mut source = vec![0u8; 10 * 6 * 4];
        for (index, (stride, offset)) in [(40, 4), (47, 21), (64, 8), (40, 0)]
            .into_iter()
            .enumerate()
        {
            let damage = if index == 0 {
                Damage::Full
            } else {
                rect(2, 2, 7, 3)
            };
            for row in 2..5 {
                source[row * 40 + 8..row * 40 + 36].fill(index as u8 + 1);
            }
            let mut pool = vec![255; offset + stride * 6];
            for row in 0..6 {
                let pos = offset + stride * row;
                pool[pos..pos + 40].copy_from_slice(&source[row * 40..(row + 1) * 40]);
            }
            let mut reads = Vec::new();
            damage
                .read_pixels(&mut pixels, 10, 6, stride, |at, dst| {
                    reads.push((at, dst.len()));
                    dst.copy_from_slice(&pool[offset + at..offset + at + dst.len()]);
                    Ok(())
                })
                .unwrap();
            assert_eq!(pixels, source);
            if stride != 40 {
                assert_eq!(
                    reads,
                    vec![
                        (2 * stride + 8, 28),
                        (3 * stride + 8, 28),
                        (4 * stride + 8, 28)
                    ]
                );
            } else {
                assert_eq!(
                    reads,
                    if index == 0 {
                        vec![(0, 240)]
                    } else {
                        vec![(80, 120)]
                    }
                );
            }
        }
    }

    #[test]
    fn invalid_damage_or_missing_cpu_copy_reads_all_pixels() {
        for (size, d) in [
            (0, rect(2, 1, 2, 2)),
            (128, Damage::Unspecified),
            (128, rect(7, 1, 3, 2)),
            (128, rect(-2, 1, 2, 1)),
        ] {
            let mut pixels = vec![5; size];
            d.read_pixels(&mut pixels, 8, 4, 32, |at, dst| {
                assert_eq!((at, dst.len()), (0, 128));
                dst.fill(9);
                Ok(())
            })
            .unwrap();
            assert_eq!(pixels, vec![9; 128]);
        }
    }

    #[test]
    fn short_read_invalidates_baseline_before_retry() {
        let mut texture = TextureDamage::new();
        let d = rect(2, 1, 2, 2);
        assert_eq!(texture.commit(1, 8, 4, d), Damage::Full);
        let mut pixels = vec![0; 128];
        let error = texture
            .commit(1, 8, 4, d)
            .read_pixels(&mut pixels, 8, 4, 32, |at, dst| {
                if at >= 64 {
                    return Err(std::io::ErrorKind::UnexpectedEof.into());
                }
                dst.fill(7);
                Ok(())
            });
        assert_eq!(error.unwrap_err().kind(), std::io::ErrorKind::UnexpectedEof);
        texture.invalidate();
        assert_eq!(texture.commit(1, 8, 4, d), Damage::Full);
    }

    #[test]
    fn joins_rectangles_within_a_commit_and_across_commits() {
        let mut texture = TextureDamage::new();
        let mut d = rect(11, 6, 8, 20);
        d.add(3, 10, 4, 10);
        texture.commit(1, 200, 150, d);
        assert_eq!(texture.take(), Damage::Full);
        texture.commit(1, 200, 150, d);
        texture.commit(1, 200, 150, rect(30, 12, 8, 17));
        assert_eq!(texture.take().upload(200, 150), [3, 6, 35, 23]);
        texture.commit(1, 200, 150, rect(199, 149, 1, 1));
        assert_eq!(texture.take().upload(200, 150), [199, 149, 1, 1]);
    }

    #[test]
    fn resets_on_new_surface_resize_popup_or_recreated_output() {
        let mut texture = TextureDamage::new();
        let d = rect(5, 6, 4, 3);
        for (id, w, h) in [(1, 80, 60), (2, 80, 60), (2, 96, 60), (2, 96, 48)] {
            texture.commit(id, w, h, d);
            texture.commit(id, w, h, d);
            assert_eq!(texture.take(), Damage::Full);
            texture.commit(id, w, h, d);
            assert_eq!(texture.take(), d);
        }
        texture.invalidate();
        assert_eq!(texture.take(), Damage::Full);
        texture.commit(2, 96, 48, d);
        assert_eq!(texture.take(), Damage::Full);
    }

    #[test]
    fn ambiguous_commits_cannot_be_narrowed_by_later_damage() {
        let mut texture = TextureDamage::new();
        let d = rect(1, 2, 3, 4);
        texture.commit(1, 100, 100, d);
        texture.take();
        for unknown in [Damage::Unspecified, Damage::Full] {
            texture.commit(1, 100, 100, d);
            texture.commit(1, 100, 100, unknown);
            texture.commit(1, 100, 100, d);
            assert_eq!(texture.take(), Damage::Full);
        }
        assert_eq!(texture.take().upload(100, 100), [0, 0, 100, 100]);
    }

    #[test]
    fn only_packs_small_regions_but_keeps_contiguous_bands() {
        assert_eq!(rect(16, 48, 301, 492).upload(1509, 540), [16, 48, 301, 492]);
        assert_eq!(
            rect(377, 48, 1131, 492).upload(1509, 540),
            [0, 0, 1509, 540]
        );
        assert_eq!(rect(0, 20, 100, 60).upload(100, 80), [0, 20, 100, 60]);
    }

    #[test]
    fn rejects_invalid_or_overflowing_offsets() {
        for d in [
            rect(-1, 1, 2, 3),
            rect(0, -1, 2, 3),
            rect(0, 0, 0, 2),
            rect(0, 0, 2, -1),
            rect(63, 2, 3, 4),
            rect(2, 30, 1, 4),
            rect(1, 2, i32::MAX, 1),
            rect(1, i32::MAX, 1, 1),
        ] {
            assert_eq!(d.upload(64, 32), [0, 0, 64, 32]);
        }
    }
}
