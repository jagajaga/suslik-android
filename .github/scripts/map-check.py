#!/usr/bin/env python3
"""Does the Map page draw map tiles? (smoke page map)

MapLibre 13 draws with Vulkan (the android-sdk artifact; 11 drew with OpenGL ES). A renderer that fails leaves the map
view one flat colour: the style's background, black or white, with only the app's own pins and panel over it. The
check reads pixels of a raw screencap (adb exec-out screencap, no -p) in the band of the screen the map fills above
its panel, and counts what tiles bring: many colours (land, water, roads, labels), and much of the band away from the
most common one. A blank or single-colour map fails.

  map-check.py <raw screencap> [top fraction] [bottom fraction]
Prints one line and exits 0 when the map has tiles, 1 when not, 2 on bad input.
"""
import struct
import sys
from collections import Counter

MIN_COLOURS = 12      # distinct colours (4 bits a channel) among the samples
MIN_AWAY = 0.04       # share of samples not the most common colour


def read_raw(path):
    data = open(path, "rb").read()
    w, h = struct.unpack("<II", data[:8])
    header = len(data) - w * h * 4
    if w <= 0 or h <= 0 or header not in (12, 16):
        raise ValueError("not a raw RGBA screencap (%dx%d, %d extra bytes)" % (w, h, header))
    return w, h, data, header


def check(raw, top=0.12, bottom=0.45):
    w, h, data, header = read_raw(raw)
    seen = Counter()
    y0, y1 = int(h * top), int(h * bottom)
    for y in range(y0, y1, 4):
        row = header + y * w * 4
        for x in range(0, w, 4):
            o = row + x * 4
            seen[(data[o] >> 4, data[o + 1] >> 4, data[o + 2] >> 4)] += 1
    total = sum(seen.values())
    if not total:
        return False, "no pixels in the band"
    top_colour, top_count = seen.most_common(1)[0]
    away = 1 - top_count / total
    ok = len(seen) >= MIN_COLOURS and away >= MIN_AWAY
    return ok, "map %s: %d colours, %.1f%% away from the most common %s (%dx%d, rows %d-%d)" % (
        "has tiles" if ok else "is blank", len(seen), away * 100, top_colour, w, h, y0, y1)


def main(argv):
    if len(argv) not in (2, 4):
        print(__doc__.strip().splitlines()[-2])
        return 2
    try:
        ok, line = check(argv[1], *(float(a) for a in argv[2:4]))
    except (OSError, ValueError, struct.error) as e:
        print("map-check: %s" % e)
        return 2
    print(line)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
