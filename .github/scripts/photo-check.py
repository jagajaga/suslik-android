#!/usr/bin/env python3
"""Does a sent photo's bubble show the picture that was sent? (smoke page sent-photo, part of the publish gate)

Owner, 2026-11-22 (and 11-02, 11-03, 11-15, 11-16): his just-sent screenshot was an empty bubble of the right size.
Bubbles are drawn on a canvas, so the check reads pixels: a raw screenshot (adb exec-out screencap, no -p), the
bubble's rectangle and the band of the list no bar covers (both logged by the app, demo-photo-where), and the picture
that was sent: sent-photo.jpg, a 1440x3120 grid of known colours with noise (sent-photo-make.py). Each sample point of
the bubble is mapped back into the picture the way Telegram X draws a photo (centre crop) and must show the colour of
that cell. A flat fill, a placeholder, another picture or a picture drawn somewhere else fail.

  photo-check.py <raw screencap> <l> <t> <r> <b> <clear top> <clear bottom>
Prints one line and exits 0 when it matches, 1 when not, 2 on bad input.
"""
import struct
import sys

# Must match sent-photo-make.py.
W, H = 1440, 3120
COLS, ROWS = 3, 6
PALETTE = [(230, 60, 50), (40, 120, 230), (250, 200, 40), (30, 170, 90), (150, 60, 200), (240, 130, 30),
           (20, 190, 200), (220, 70, 160), (110, 110, 110), (250, 250, 250), (20, 20, 30), (120, 200, 60),
           (200, 160, 120), (60, 60, 160), (255, 120, 120), (0, 100, 80), (180, 220, 255), (90, 40, 20)]
NEED = 0.75        # share of the sample points that must show their cell's colour
MIN_POINTS = 40    # fewer visible points than this: the bubble is not on screen, which is a failure too


def read_raw(path):
    data = open(path, "rb").read()
    w, h = struct.unpack("<II", data[:8])
    header = len(data) - w * h * 4
    if w <= 0 or h <= 0 or header not in (12, 16):
        raise ValueError("not a raw RGBA screencap (%dx%d, %d extra bytes)" % (w, h, header))
    return w, h, data, header


def nearest(c):
    best, bi = None, -1
    for i, p in enumerate(PALETTE):
        d = (c[0] - p[0]) ** 2 + (c[1] - p[1]) ** 2 + (c[2] - p[2]) ** 2
        if best is None or d < best:
            best, bi = d, i
    return bi, best ** 0.5


def check(raw, l, t, r, b, clear_top, clear_bottom):
    sw, sh, data, header = read_raw(raw)
    rw, rh = r - l, b - t
    if rw < 40 or rh < 40:
        return False, "bubble too small (%dx%d)" % (rw, rh)
    # Telegram X draws a photo centre-cropped into its cell (ImageFile.CENTER_CROP).
    scale = max(rw / W, rh / H)
    off_x = (W - rw / scale) / 2
    off_y = (H - rh / scale) / 2
    cw, ch = W / COLS, H / ROWS
    points = good = 0
    seen = set()
    lum = []
    nx, ny = 16, 32
    for j in range(ny):
        for i in range(nx):
            # Inset from the edges: rounded corners and the bubble's outline.
            x = int(l + rw * (0.07 + 0.86 * (i + 0.5) / nx))
            y = int(t + rh * (0.05 + 0.90 * (j + 0.5) / ny))
            if y < clear_top + 6 or y > clear_bottom - 6 or x < 0 or y < 0 or x >= sw or y >= sh:
                continue
            ix = off_x + (x - l) / scale
            iy = off_y + (y - t) / scale
            col, row = int(ix // cw), int(iy // ch)
            if not (0 <= col < COLS and 0 <= row < ROWS):
                continue
            # Clear of the black grid lines between cells.
            fx, fy = ix / cw - col, iy / ch - row
            if min(fx, 1 - fx) < 0.06 or min(fy, 1 - fy) < 0.06:
                continue
            o = header + (y * sw + x) * 4
            c = (data[o], data[o + 1], data[o + 2])
            lum.append(0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2])
            points += 1
            k, dist = nearest(c)
            if k == row * COLS + col and dist < 70:
                good += 1
                seen.add(k)
    if points < MIN_POINTS:
        return False, "only %d sample points visible (bubble %d %d %d %d, clear %d..%d)" % (points, l, t, r, b, clear_top, clear_bottom)
    mean = sum(lum) / len(lum)
    sd = (sum((v - mean) ** 2 for v in lum) / len(lum)) ** 0.5
    share = good / points
    ok = share >= NEED and sd > 20
    return ok, "%d%% of %d points show the sent picture (%d of its colours), luminance sd %.0f" % (round(share * 100), points, len(seen), sd)


def main(argv):
    if len(argv) != 8:
        print(__doc__.strip().splitlines()[-2])
        return 2
    try:
        nums = [int(float(v)) for v in argv[2:]]
        ok, line = check(argv[1], *nums)
    except (OSError, ValueError, struct.error) as e:
        print("photo check: %s" % e)
        return 2
    print(("photo check ok: " if ok else "photo check FAILED: ") + line)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
