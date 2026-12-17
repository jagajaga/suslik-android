"""Where things are in a circles page's UI dump: prints "x y" to tap.

circles_ui.py <dump.xml> chip <label> [n]   the n-th (0) chip with this label (SusChipsView says where each is)
circles_ui.py <dump.xml> row <text>         the first row whose text or description contains the text
circles_ui.py <dump.xml> id <button1>       the view with this id
circles_ui.py <dump.xml> field -            what the open field holds
circles_ui.py <dump.xml> code -             the 26 characters of the code on screen
circles_ui.py <dump.xml> has <text>         exit 0 when it is on screen
"""
import re, sys
import xml.etree.ElementTree as ET
ns = []
for n in ET.parse(sys.argv[1]).getroot().iter('node'):
    m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', n.get('bounds', ''))
    if m:
        ns.append((n,) + tuple(map(int, m.groups())))
what, want = sys.argv[2], sys.argv[3]
if what == 'chip':
    k = int(sys.argv[4]) if len(sys.argv) > 4 else 0
    for n, x1, y1, x2, y2 in ns:
        d = n.get('content-desc', '')
        if not d.startswith('chips|'):
            continue
        for c in d.split('|')[1:]:
            label, _, at = c.rpartition(':')
            if label == want:
                if k:
                    k -= 1
                    break
                l, r, t, b = map(int, at.split(','))
                if y1 + (t + b) // 2 > y2:
                    sys.exit(1)
                print(x1 + (l + r) // 2, y1 + (t + b) // 2)
                sys.exit(0)
    sys.exit(1)
if what == 'id':
    for n, x1, y1, x2, y2 in ns:
        if n.get('resource-id', '').endswith('/' + want):
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
    sys.exit(1)
if what == 'field':
    for n, *_ in ns:
        if n.get('class', '').endswith('EditText'):
            print(n.get('text', ''))
            sys.exit(0)
    sys.exit(1)
if what == 'code':
    for n, x1, y1, x2, y2 in ns:
        m = re.search(r'[A-Z2-7]{5}( [A-Z2-7]{5}){4} [A-Z2-7]\b', n.get('text', '') + ' ' + n.get('content-desc', ''))
        if m:
            print(m.group(0).replace(' ', ''))
            sys.exit(0)
    sys.exit(1)
for n, x1, y1, x2, y2 in ns:
    if want.lower() in (n.get('text', '') + ' ' + n.get('content-desc', '')).lower():
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
