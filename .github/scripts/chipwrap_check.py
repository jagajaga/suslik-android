#!/usr/bin/env python3
"""Inline chips at the end of a line, measured from the screen (smoke page "chipwrap", chipwrap.sh).

The app says only where the reply's lines are (rows), where its text's left edge is, and which lines each chip's text
is on ("chipwrap where …", SusChipWrapDemo.where). The rest comes from the screenshot:

  - every line's first ink (glyph or a source chip's disc) is at the text's left edge: a line a chip wrapped onto
    does not start an icon's width in (owner, 2026-11-25: an empty disc-wide gap before the wrapped words);
  - the pills drawn on the lines (a chip's tinted background, found just under each line's top where no glyph
    reaches) are one per chip that fits a line, and one per line of the chip that does not: a chip that fits is not
    split into two pills;
  - every chip that fits started its line (the demo's text put it where it had to wrap; else this width checks
    nothing) and is on one line.

  check <shot.png> <density> "<where line>"     prints measurements; exit 1 = fail.
"""
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from selection_check import load  # noqa: E402

LONG_KIND = 'long'


def parse(where):
    m = re.search(r'left (-?\d+) right (\d+) visible (\d+) (\d+) lines (\d+) of (\d+) \| ([^|]*) \| (.*)$', where)
    if not m:
        return None
    left, right, vt, vb, shown, total = map(int, m.groups()[:6])
    lines = []
    for s in m.group(7).split(';'):
        s = s.strip()
        if s:
            i, rest = s.split(':')
            t, b = rest.split()
            lines.append((int(i), int(t), int(b)))
    chips = []
    for s in m.group(8).split(';'):
        p = s.split()
        if len(p) == 4:
            lo, hi = map(int, p[1].split('-'))
            chips.append({'kind': p[0], 'lo': lo, 'hi': hi, 'starts': p[2] == '1', 'x': int(p[3])})
    return left, right, lines, chips, total


def diff(p, q):
    return max(abs(p[0] - q[0]), abs(p[1] - q[1]), abs(p[2] - q[2]))


def first_ink(px, left, right, top, bottom, dp):
    """Leftmost column of the line [top, bottom) with ink: far from that row's background left of the text."""
    x0 = max(0, int(left - 5 * dp))
    best = None
    for y in range(top, bottom):
        bg = px(max(0, int(left - 7 * dp)), y)
        for x in range(x0, min(right, int(left + 80 * dp))):
            if diff(px(x, y), bg) > 72:
                if best is None or x < best:
                    best = x
                break
    return best


def pills(px, left, right, top, dp):
    """[start, end) of the pills on a line: a tint (about 35 levels in light and night) over the gap above the line,
    just under its top, where no glyph reaches. The wallpaper's own gradient changes by under 6 levels over that
    height; a disc or a glyph by more than 72."""
    y = int(top + 1 * dp)
    ref = int(top - 2 * dp)
    cols = [x for x in range(max(0, int(left - 4 * dp)), right) if 15 <= diff(px(x, y), px(x, ref)) <= 72]
    runs = []
    for x in cols:
        if runs and x - runs[-1][1] <= 2 * dp:
            runs[-1][1] = x + 1
        else:
            runs.append([x, x + 1])
    return [r for r in runs if r[1] - r[0] >= 10 * dp]


def main():
    a = sys.argv[1:]
    if len(a) != 4 or a[0] != 'check':
        print(__doc__)
        return 2
    shot, dp, where = a[1], float(a[2]), a[3]
    parsed = parse(where)
    if not parsed:
        print('FAIL the app did not say where the reply is: %s' % where)
        return 1
    left, right, lines, chips, total = parsed
    if not lines:
        print('FAIL no line of the reply on screen')
        return 1
    _, _, px = load(shot, max(b for _, _, b in lines) + 2)
    fails = []
    shown = {i for i, _, _ in lines}
    # The last chip is the one longer than a line; every other one fits a line.
    for n, c in enumerate(chips):
        c['long'] = n == len(chips) - 1
        if c['long']:
            if c['hi'] == c['lo']:
                fails.append('the long chip (%s) is on one line: the demo checks no wrapped part' % c['kind'])
            continue
        if c['lo'] != c['hi']:
            fails.append('the %s chip is split over lines %d-%d' % (c['kind'], c['lo'], c['hi']))
        if not c['starts']:
            fails.append('the %s chip starts mid-line (split, or the demo text did not make it wrap at this width)' % c['kind'])
    for i, top, bottom in lines:
        ink = first_ink(px, left, right, top, bottom, dp)
        found = pills(px, left, right, top, dp)
        want = sum(1 for c in chips if c['lo'] <= i <= c['hi'])
        gap = None if ink is None else (ink - left) / dp
        print('line %d %d..%d: first ink %s (%s dp from the edge), pills %s, chips %d' % (
            i, top, bottom, ink, 'none' if gap is None else '%.1f' % gap, ' '.join('%d-%d' % tuple(r) for r in found), want))
        if gap is None:
            fails.append('line %d: no ink' % i)
        elif gap > 12 or gap < -1.5:  # a wrapped chip part: 6 dp pill padding and the glyph; the bug: 23 dp and more
            fails.append('line %d starts %.1f dp from the text\'s left edge' % (i, gap))
        if len(found) != want:
            fails.append('line %d: %d pills drawn, %d chips on it' % (i, len(found), want))
    print('chips: ' + ', '.join('%s %d-%d%s' % (c['kind'], c['lo'], c['hi'], ' (starts its line)' if c['starts'] else '') for c in chips))
    print('lines checked: %s of %d' % (','.join(str(i) for i in sorted(shown)), total))
    for f in fails:
        print('FAIL ' + f)
    return 1 if fails else 0


if __name__ == '__main__':
    sys.exit(main())
