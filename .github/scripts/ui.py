"""Tiny helper over `uiautomator dump` XML: prints "x y" tap coordinates.

ui.py <dump.xml> edit <n>   n-th EditText on screen (top to bottom)
ui.py <dump.xml> done       floating done button (bottom-right clickable, not an EditText)
ui.py <dump.xml> send       right-most clickable view in the bottom input bar
ui.py <dump.xml> fab        floating action button (same rule as done)
ui.py <dump.xml> text <s>   node whose text/description contains s
ui.py <dump.xml> textis <s> node whose whole text is s
ui.py <dump.xml> exact <s>  node whose text is exactly s (case-insensitive): "Archive Chat", not "Unarchive Chat"
ui.py <dump.xml> topright   the header's right-most button (the chat's ⋮)
ui.py <dump.xml> rows       chat rows that describe themselves (demo menu checks): "menus row|title|x1|y1|x2|y2|state…"
ui.py <dump.xml> firstrow   first row below the toolbar
ui.py <dump.xml> menubtn    the header's menu / back button (top-left)
ui.py <dump.xml> filerow [n] the n-th file row under the Files chips (0 first)
ui.py <dump.xml> title      prints the header title
ui.py <dump.xml> drawer     exits 0 when the side menu is open
ui.py <dump.xml> chip <label>  a filter chip (Files) / filerow: the first row under the chips
ui.py <dump.xml> drawerrow <n>  n-th row of the side menu (0 Chats, 1 Meetings, 2 People, 3 Graphs, 4 Memory, 5 Notes, 6 Inbox, 7 Favourites, 8 Files, 9 Settings)
ui.py <dump.xml> resid <name>   top-most node with resource id …:id/<name>
ui.py <dump.xml> topbtn <n>     the header's n-th button from the right (0: the ⋮, as topright)
ui.py <dump.xml> bigrow <n>     n-th full-width clickable row below the header (0 first, -1 last): rows drawn on a canvas
ui.py <dump.xml> below <s>...   exits 0 when a node whose text is one of s starts at or below the first EditText's bottom
ui.py <dump.xml> tabstrip <i> <n>  the i-th of n equal tabs of a page's tab strip (a wide, low list under the header)
"""
import re
import sys
import xml.etree.ElementTree as ET


def nodes(path):
    root = ET.parse(path).getroot()
    out = []
    for n in root.iter('node'):
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', n.get('bounds', ''))
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        out.append((n, x1, y1, x2, y2))
    return out


def screen(ns):
    return max(x2 for _, _, _, x2, _ in ns), max(y2 for _, _, _, _, y2 in ns)


def main():
    path, what = sys.argv[1], sys.argv[2]
    ns = nodes(path)
    w, h = screen(ns)
    if what == 'edit':
        idx = int(sys.argv[3])
        edits = sorted([t for t in ns if t[0].get('class') == 'android.widget.EditText'], key=lambda t: t[2])
        if idx >= len(edits):
            sys.exit(1)
        _, x1, y1, x2, y2 = edits[idx]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'send' and any(n.get('content-desc') == 'Send' for n, *_ in ns):
        # The field's own label; the geometry below also takes the view over the field's corner.
        _, x1, y1, x2, y2 = [t for t in ns if t[0].get('content-desc') == 'Send'][-1]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what in ('done', 'send', 'fab'):
        # The app's own views only (the dump's first node's package): a tablet's taskbar is clickable at the bottom right too.
        pkg = ns[0][0].get('package', '') if ns else ''
        cands = [t for t in ns if t[0].get('clickable') == 'true' and t[0].get('class') != 'android.widget.EditText'
                 and t[3] - t[1] < w // 3 and t[1] > w // 2 and t[2] > h // 2 and (not pkg or t[0].get('package', '') == pkg)]
        if not cands:
            sys.exit(1)
        _, x1, y1, x2, y2 = max(cands, key=lambda t: (t[4], t[3]))
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'editlen':
        # length of the n-th EditText's text (password fields show one bullet per character)
        idx = int(sys.argv[3])
        edits = sorted([t for t in ns if t[0].get('class') == 'android.widget.EditText'], key=lambda t: t[2])
        if idx >= len(edits):
            sys.exit(1)
        print(len(edits[idx][0].get('text', '')))
    elif what == 'text':
        # first node whose text or content-description contains the string
        needle = sys.argv[3].lower()
        for n, x1, y1, x2, y2 in ns:
            if needle in (n.get('text', '') + ' ' + n.get('content-desc', '')).lower():
                print((x1 + x2) // 2, (y1 + y2) // 2)
                return
        sys.exit(1)
    elif what == 'textis':
        for n, x1, y1, x2, y2 in ns:
            if n.get('text', '') == sys.argv[3]:
                print((x1 + x2) // 2, (y1 + y2) // 2)
                return
        sys.exit(1)
    elif what == 'exact':
        needle = sys.argv[3].strip().lower()
        for n, x1, y1, x2, y2 in ns:
            if n.get('text', '').strip().lower() == needle or n.get('content-desc', '').strip().lower() == needle:
                print((x1 + x2) // 2, (y1 + y2) // 2)
                return
        sys.exit(1)
    elif what == 'rows':
        for n, x1, y1, x2, y2 in ns:
            d = n.get('content-desc', '')
            if d.startswith('row|'):
                parts = d.split('|')
                print('|'.join(['menus row', parts[1], str(x1), str(y1), str(x2), str(y2)] + parts[2:]))
    elif what == 'topright':
        cands = [t for t in ns if t[0].get('clickable') == 'true' and t[3] >= w * 0.9 and t[4] < h * 0.15 and t[3] - t[1] < w // 4]
        if not cands:
            sys.exit(1)
        _, x1, y1, x2, y2 = max(cands, key=lambda t: (t[3], -t[2]))
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'topbtn':
        cands = sorted([t for t in ns if t[0].get('clickable') == 'true' and t[1] >= w * 0.3 and t[4] < h * 0.15 and t[3] - t[1] < w // 4 and t[3] > t[1]],
                       key=lambda t: -t[3])
        idx = int(sys.argv[3])
        if idx >= len(cands):
            sys.exit(1)
        _, x1, y1, x2, y2 = cands[idx]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'bigrow':
        rows = sorted([t for t in ns if t[0].get('clickable') == 'true' and t[2] >= h * 0.08 and t[3] - t[1] > w * 0.8 and h * 0.025 < t[4] - t[2] < h * 0.12],
                      key=lambda t: t[2])
        idx = int(sys.argv[3])
        if idx >= len(rows) or -idx > len(rows):
            sys.exit(1)
        _, x1, y1, x2, y2 = rows[idx]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'below':
        edits = sorted([t for t in ns if t[0].get('class') == 'android.widget.EditText'], key=lambda t: t[2])
        hits = [t for t in ns if t[0].get('text', '') in sys.argv[3:]]
        if not edits or not hits or min(t[2] for t in hits) < edits[0][4] - 4:
            sys.exit(1)
    elif what == 'tabstrip':
        strips = sorted([t for t in ns if t[0].get('class', '').endswith('RecyclerView') and t[3] - t[1] > w * 0.8 and 0 < t[4] - t[2] < h * 0.08 and t[2] > h * 0.1],
                        key=lambda t: t[2])
        if not strips:
            sys.exit(1)
        _, x1, y1, x2, y2 = strips[0]
        i, n = int(sys.argv[3]), int(sys.argv[4])
        print(x1 + (x2 - x1) * (2 * i + 1) // (2 * n), (y1 + y2) // 2)
    elif what in ('chip', 'filerow'):
        # A filter chip by label (chips describe their places in the demo: "chips|All:l,r|Photos:l,r|...|selected=N"),
        # or the first row under the chips (Files).
        chips = [t for t in ns if t[0].get('content-desc', '').startswith('chips|')]
        if not chips:
            sys.exit(1)
        node, cx1, cy1, cx2, cy2 = chips[0]
        if what == 'chip':
            # Any chip row on screen (Graphs has several: its views, then a legend or a list's filter), top first.
            for node, cx1, cy1, cx2, cy2 in sorted(chips, key=lambda t: t[2]):
                for part in node.get('content-desc').split('|')[1:]:
                    if ':' in part and part.rsplit(':', 1)[0] == sys.argv[3]:
                        v = [int(x) for x in part.rsplit(':', 1)[1].split(',')]
                        # "l,r" (one row) or "l,r,t,b": chips that wrap onto a second row are tapped on their own row.
                        y = cy1 + (v[2] + v[3]) // 2 if len(v) >= 4 else (cy1 + cy2) // 2
                        print(cx1 + (v[0] + v[1]) // 2, y)
                        return
            sys.exit(1)
        rows = [t for t in ns if t[0].get('clickable') == 'true' and t[2] >= cy2 and t[3] - t[1] > w * 0.8 and h * 0.025 < t[4] - t[2] < h * 0.12]
        if not rows:
            sys.exit(1)
        # "filerow N": the N-th file row (0 first) on screen, for selecting several.
        rows = sorted(rows, key=lambda t: t[2])
        k = int(sys.argv[3]) if len(sys.argv) > 3 else 0
        if k >= len(rows):
            sys.exit(1)
        _, x1, y1, x2, y2 = rows[k]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'firstrow':
        # Below the action bar (~56dp) and the status bar; rows are ~72dp.
        print(w // 2, int(h * 0.16))
    elif what == 'menubtn':
        cands = [t for t in ns if t[0].get('clickable') == 'true' and t[1] <= w // 20 and t[4] < h * 0.15 and t[3] - t[1] < w // 5]
        if not cands:
            sys.exit(1)
        _, x1, y1, x2, y2 = min(cands, key=lambda t: t[2])
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what == 'title':
        tv = sorted([t for t in ns if t[0].get('class') == 'android.widget.TextView' and t[4] < h * 0.15 and t[0].get('text')], key=lambda t: (t[2], t[1]))
        if not tv:
            sys.exit(1)
        print(tv[0][0].get('text'))
    elif what == 'resid':
        want = ':id/' + sys.argv[3]
        hits = sorted([t for t in ns if t[0].get('resource-id', '').endswith(want)], key=lambda t: t[2])
        if not hits:
            sys.exit(1)
        _, x1, y1, x2, y2 = hits[0]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    elif what in ('drawer', 'drawerrow'):
        # The side menu's list: left-aligned, narrower than the screen, most of its height.
        lists = [t for t in ns if t[0].get('class', '').endswith('RecyclerView') and t[1] == 0 and w * 0.5 < t[3] < w * 0.92 and t[4] - t[2] > h // 2]
        if not lists:
            sys.exit(1)
        if what == 'drawer':
            return
        _, lx1, ly1, lx2, ly2 = lists[0]
        rows = sorted([t for t in ns if t[0].get('clickable') == 'true' and t[1] >= lx1 and t[3] <= lx2 and t[2] >= ly1 and t[4] <= ly2 and t[4] - t[2] < h // 8], key=lambda t: t[2])
        idx = int(sys.argv[3])
        if idx >= len(rows):
            sys.exit(1)
        _, x1, y1, x2, y2 = rows[idx]
        print((x1 + x2) // 2, (y1 + y2) // 2)
    else:
        sys.exit(2)


if __name__ == '__main__':
    main()
