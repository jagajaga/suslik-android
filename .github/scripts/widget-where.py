#!/usr/bin/env python3
"""Reads the widget flow's log (SusWidget lines: "page at ..." and the demo page's SUSDEMO report) and prints screen numbers.

widget-where.py <log> at             x y w h full=0|1 id of the live page, exit 1 when none
widget-where.py <log> cells          what the board holds
widget-where.py <log> sy             how far the page itself is scrolled
widget-where.py <log> fullbtn        x y of the card's full-screen button (drawn above the page, CI can't see it in a UI dump)
widget-where.py <log> sendbtn        x y of Send in the send sheet, a bottom sheet whose rows are 166 dp above the screen's bottom
widget-where.py <log> cell           index, x, y of the first empty cell of the player's that is on screen, exit 1 when none
widget-where.py <log> key <regex>    x y of the first button with that text, in the page; exit 2 when it is scrolled off, printing how far
A target must also be above $WU_BOTTOM on screen (the composer covers the rest): exit 4 when the chat has to scroll.
"""
import json
import os
import re
import sys


def main():
    page, rep = None, None
    for line in open(sys.argv[1], errors='replace'):
        if 'page created' in line:
            rep = None
        m = re.search(r'page at (-?\d+) (-?\d+) (\d+) (\d+) full=(\d) id=(\S+)( painted=0)?', line)
        if m:
            page = None if m.group(7) else m.groups()[:6]  # live but not shown yet: not on screen for a person either
        elif 'page none' in line or 'page released' in line:
            page = None
        i = line.find('SUSDEMO ')
        if i >= 0:
            try:
                rep = json.loads(line[i + 8:])
            except ValueError:
                pass
    what = sys.argv[2]
    if what == 'at':
        if not page:
            sys.exit(1)
        print(page[0], page[1], page[2], page[3], 'full=' + page[4], page[5])
        return
    if not rep:
        sys.exit(1)
    if what == 'cells':
        print(rep['v'])
        return
    if what == 'sy':
        print(rep['sy'])
        return
    if not page:
        sys.exit(1)
    px, py, d = int(page[0]), int(page[1]), rep['dpr']
    bottom = int(os.environ.get('WU_BOTTOM', '100000'))
    if what == 'fullbtn':
        print(round(px + int(page[2]) - 22 * d), round(py - 22 * d))
        return
    if what == 'sendbtn':
        print(round(120 * d), round(int(os.environ['WU_HEIGHT']) - 166 * d))
        return
    if what == 'cell':
        for i, (v, g, b) in enumerate(zip(rep['v'], rep['g'], rep['c'])):
            cy = b[1] + b[3] / 2
            if v == '.' and g == '0' and 8 < cy < rep['ih'] - 8:
                if py + cy * d > bottom:
                    sys.exit(4)
                print(i, round(px + (b[0] + b[2] / 2) * d), round(py + cy * d))
                return
        sys.exit(1)
    if what == 'key':
        for b in rep['b']:
            if re.search(sys.argv[3], b[0], re.I):
                cy = b[2] + b[4] / 2
                if cy < 8 or cy > rep['ih'] - 8:
                    print(round((cy - rep['ih'] * 0.6) * d))
                    sys.exit(2)
                if py + cy * d > bottom:
                    sys.exit(4)
                print(round(px + (b[1] + b[3] / 2) * d), round(py + cy * d))
                return
        sys.exit(1)
    sys.exit(3)


if __name__ == '__main__':
    main()
