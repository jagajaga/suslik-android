#!/usr/bin/env python3
"""Text selection measured from the screen (smoke page "selection", selection.sh).

The app tells only which rows a line of text takes and the line's text. Everything else comes from screenshots: the
words' glyphs (ink columns of the line, split at its n-1 widest gaps, n = the line's word count), the highlight and the
handles (what changes between a shot with the selection and one without it, same layout).

  target <shot.png> <top> <bottom> <k> <n> <left> <right>
      prints "x y": the middle of word k's glyphs (0-based) of the line [top, bottom) between columns [left, right).
  check <with.png> <without.png> <top> <bottom> <k1> <k2> <n> <left> <right> <density> [toolbar.xml]
      the highlight must cover words k1..k2 and no other, on that line only; the handles must hang from the line's
      bottom at the first word's start and the last word's end. Prints measurements, and "end-handle x y caret-x" (the
      end handle's middle and the x it points at). Exit 1 = fail.
"""
import re
import struct
import sys
import zlib


def load(path, max_row=None):
    """[rows][cols] of (r, g, b): PIL when the runner has it, else a plain PNG decoder (8-bit RGB/RGBA)."""
    try:
        from PIL import Image
        im = Image.open(path).convert('RGB')
        w, h = im.size
        if max_row is not None:
            h = min(h, max_row)
            im = im.crop((0, 0, w, h))
        px = im.load()
        return w, h, lambda x, y: px[x, y]
    except ImportError:
        pass
    data = open(path, 'rb').read()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', 'not a PNG'
    pos, idat, w = 8, [], 0
    while pos < len(data):
        n, kind = struct.unpack('>I4s', data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if kind == b'IHDR':
            w, h, depth, ctype, _, _, interlace = struct.unpack('>IIBBBBB', body)
            assert depth == 8 and ctype in (2, 6) and interlace == 0, 'unsupported PNG'
            bpp = 4 if ctype == 6 else 3
        elif kind == b'IDAT':
            idat.append(body)
        pos += 12 + n
    raw = zlib.decompress(b''.join(idat))
    stride = w * bpp
    rows = h if max_row is None else min(h, max_row)
    out, prev = [], bytearray(stride)
    for y in range(rows):
        f = raw[y * (stride + 1)]
        line = bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        if f == 1:
            for i in range(bpp, stride):
                line[i] = (line[i] + line[i - bpp]) & 255
        elif f == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 255
        elif f == 3:
            for i in range(stride):
                line[i] = (line[i] + ((line[i - bpp] if i >= bpp else 0) + prev[i]) // 2) & 255
        elif f == 4:
            for i in range(stride):
                a = line[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        out.append(line)
        prev = line
    return w, rows, lambda x, y: (out[y][x * bpp], out[y][x * bpp + 1], out[y][x * bpp + 2])


def lum(p):
    return (p[0] * 299 + p[1] * 587 + p[2] * 114) // 1000


def words(px, top, bottom, left, right, n):
    """Glyph boxes [l, r, t, b] of the line's n words, and how clearly the gaps between them are spaces."""
    ink_cols = []
    ink = {}
    rows = [[lum(px(x, y)) for x in range(left, right)] for y in range(top, bottom)]
    hist = {}
    for row in rows:
        for v in row:
            hist[v // 8] = hist.get(v // 8, 0) + 1
    # The commonest shade of the whole line is its background (one row of bold text can be more ink than not); ink is
    # what differs from it by almost half as much as the strongest stroke does (a quote's grey text is fainter).
    bg = max(hist, key=hist.get) * 8 + 4
    far = max(abs(v - bg) for row in rows for v in row)
    limit = max(30, far * 0.45)
    for y, row in enumerate(rows, top):
        for x, v in enumerate(row, left):
            if abs(v - bg) > limit:
                ink.setdefault(x, []).append(y)
    ink_cols = sorted(ink)
    if not ink_cols:
        return None, 'no ink on the line'
    runs = [[ink_cols[0], ink_cols[0]]]
    for x in ink_cols[1:]:
        if x == runs[-1][1] + 1:
            runs[-1][1] = x
        else:
            runs.append([x, x])
    gaps = sorted(((runs[i + 1][0] - runs[i][1] - 1, i) for i in range(len(runs) - 1)), reverse=True)
    if len(runs) < n:
        return None, 'only %d ink runs for %d words' % (len(runs), n)
    cut = sorted(i for _, i in gaps[:n - 1])
    chosen = [g for g, _ in gaps[:n - 1]]
    rest = [g for g, _ in gaps[n - 1:]]
    out, start = [], 0
    for i in cut + [len(runs) - 1]:
        l, r = runs[start][0], runs[i][1] + 1
        ys = [y for x in range(l, r) for y in ink.get(x, [])]
        out.append([l, r, min(ys), max(ys) + 1])
        start = i + 1
    clarity = (min(chosen) if chosen else 99, max(rest) if rest else 0)
    return out, clarity


def toolbar(path, pad):
    """The floating toolbar's box (its buttons' union, with room for its shadow), or None."""
    try:
        xml = open(path, encoding='utf-8', errors='replace').read()
    except OSError:
        return None
    box = None
    for m in re.finditer(r'text="(Copy|Comment|Quote|Share|Select all|Копировать|Комментарий|Цитировать|Поделиться|Выбрать все)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
        l, t, r, b = map(int, m.groups()[1:])
        box = [l, t, r, b] if box is None else [min(box[0], l), min(box[1], t), max(box[2], r), max(box[3], b)]
    return None if box is None else [box[0] - pad, box[1] - pad, box[2] + pad, box[3] + pad]


def main():
    a = sys.argv[1:]
    if a and a[0] == 'target':
        shot, top, bottom, k, n, left, right = a[1], *map(int, a[2:8])
        _, _, px = load(shot, bottom + 1)
        ws, why = words(px, top, bottom, left, right, n)
        if ws is None:
            print('cannot find the words: %s' % why)
            return 1
        w = ws[k]
        print((w[0] + w[1]) // 2, (top + bottom) // 2)
        return 0
    if a and a[0] == 'check':
        with_, without, top, bottom, k1, k2, n, left, right = a[1], a[2], *map(int, a[3:10])
        dp = float(a[10])
        tb = toolbar(a[11], int(6 * dp)) if len(a) > 11 else None  # its shadow; more would hide the line under it
        r = 9 * dp
        last = int(bottom + 2 * r + 12 * dp)
        w1, h1, pa = load(with_, last + 1)
        _, _, pb = load(without, last + 1)
        ws, clarity = words(pb, top, bottom, left, right, n)
        if ws is None:
            print('FAIL cannot find the words: %s' % clarity)
            return 1
        print('words %s (spaces >= %d px, gaps inside words <= %d px)' % (' '.join('%d-%d' % (w[0], w[1]) for w in ws), clarity[0], clarity[1]))
        fails = []
        if clarity[0] <= clarity[1]:
            fails.append('the spaces of the line are no wider than gaps inside its words: cannot tell the words apart')
        gl, gr = ws[k1][0], ws[k2][1]
        gt, gb = min(w[2] for w in ws[k1:k2 + 1]), max(w[3] for w in ws[k1:k2 + 1])

        def changed(x, y):
            if tb and tb[0] <= x < tb[2] and tb[1] <= y < tb[3]:
                return False
            p, q = pa(x, y), pb(x, y)
            return abs(p[0] - q[0]) + abs(p[1] - q[1]) + abs(p[2] - q[2]) > 24

        # The highlight: rows of the line (without the handles' stems in its last 2 dp) where something changed.
        lefts, rights = [], []
        for y in range(top + 1, int(bottom - 3 * dp)):
            xs = [x for x in range(left, right) if changed(x, y)]
            if xs:
                lefts.append(xs[0])
                rights.append(xs[-1] + 1)
        if len(lefts) < (bottom - top) // 3:
            print('FAIL no highlight on the line %d..%d (changed in %d rows)' % (top, bottom, len(lefts)))
            return 1
        lefts.sort()
        rights.sort()
        hl, hr = lefts[len(lefts) // 2], rights[len(rights) // 2]
        mid = (hl + hr) // 2

        def row_full(y):
            xs = range(hl + 2, hr - 2)
            return sum(1 for x in xs if changed(x, y)) >= 0.8 * max(1, len(xs))
        ht = (top + bottom) // 2
        while ht > top - 3 * dp and row_full(ht - 1):  # not into the magnifier over the line while the finger is down
            ht -= 1
        hb = (top + bottom) // 2
        while hb < last and row_full(hb):
            hb += 1
        print('glyphs %d..%d x %d..%d; highlight %d..%d x %d..%d; line %d..%d' % (gl, gr, gt, gb, hl, hr, ht, hb, top, bottom))
        tol = max(2, int(dp))
        if hl > gl + tol or hr < gr - tol:
            fails.append('the highlight %d..%d does not cover the glyphs %d..%d' % (hl, hr, gl, gr))
        if k1 > 0 and hl < ws[k1 - 1][1] - 1:
            fails.append('the highlight starts at %d, inside the word before (ends %d)' % (hl, ws[k1 - 1][1]))
        if k2 + 1 < n and hr > ws[k2 + 1][0] + 1:
            fails.append('the highlight ends at %d, inside the word after (starts %d)' % (hr, ws[k2 + 1][0]))
        if ht > gt or hb < gb:
            fails.append('the highlight rows %d..%d do not cover the glyph rows %d..%d' % (ht, hb, gt, gb))
        if hb - ht > 1.6 * (bottom - top):
            fails.append('the highlight is %d px tall for a %d px line' % (hb - ht, bottom - top))
        # The handles: below the highlight, a teardrop ending at its left edge and one starting at its right edge.
        def blob(x0, x1):
            pts = [(x, y) for y in range(hb, last) for x in range(max(0, x0), min(w1, x1)) if changed(x, y)]
            if not pts:
                return None
            return min(p[0] for p in pts), max(p[0] for p in pts) + 1, min(p[1] for p in pts), max(p[1] for p in pts) + 1
        span = int(2 * r + 6 * dp)
        sb = blob(hl - span, min(hl + int(3 * dp), mid))
        eb = blob(max(hr - int(3 * dp), mid), hr + span)
        print('start handle %s, end handle %s (x0 x1 y0 y1)' % (sb, eb))
        if sb is None or eb is None:
            fails.append('a handle is missing under the highlight')
        else:
            if abs(sb[1] - gl) > 3 * dp or abs(eb[0] - gr) > 3 * dp:
                fails.append('the handles point at %d and %d, the glyphs run %d..%d' % (sb[1], eb[0], gl, gr))
            for name, b in (('start', sb), ('end', eb)):
                if not (gb - 2 * dp <= b[2] <= gb + 10 * dp):
                    fails.append('the %s handle hangs from row %d, the glyphs end at row %d' % (name, b[2], gb))
            print('end-handle %d %d %d' % ((eb[0] + eb[1]) // 2, (eb[2] + eb[3]) // 2, eb[0]))
        for f in fails:
            print('FAIL ' + f)
        return 1 if fails else 0
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
