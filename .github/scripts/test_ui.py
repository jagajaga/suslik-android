"""Tests for ui.py, the emulator harness's reader of `uiautomator dump` (invented screens, no device).

python3 .github/scripts/test_ui.py
"""
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
APP = 'me.jagajaga.suslik'


def node(bounds, cls='android.view.View', clickable=False, pkg=APP, text='', desc=''):
    return (f'<node class="{cls}" package="{pkg}" text="{text}" content-desc="{desc}" '
            f'clickable="{"true" if clickable else "false"}" bounds="{bounds}" />')


def dump(*inner):
    return '<?xml version="1.0"?><hierarchy rotation="0">' + ''.join(inner) + '</hierarchy>'


def ui(xml, *args):
    with tempfile.NamedTemporaryFile('w', suffix='.xml', delete=False) as f:
        f.write(xml)
    try:
        r = subprocess.run([sys.executable, '-I', os.path.join(HERE, 'ui.py'), f.name, *args], capture_output=True, text=True)
        return r.returncode, r.stdout.strip()
    finally:
        os.unlink(f.name)


class DoneButton(unittest.TestCase):
    """The folder editor's round done button (smoke.sh, folders: renaming a folder)."""

    def test_phone(self):
        # 1080x2400: the button 16 dp over the navigation bar.
        xml = dump(node('[0,0][1080,2337]'), node('[63,300][1017,420]', cls='android.widget.EditText', clickable=True),
                   node('[904,2150][1052,2298]', clickable=True))
        self.assertEqual(ui(xml, 'done'), (0, '978 2224'))

    def test_tablet_with_a_taskbar(self):
        # 1600x2560 with the launcher's taskbar under the app: the app ends at 2440, the button sits above it.
        # The place worked out from the screen's size (1600 - 88, 2560 - 134) = (1512, 2426) is below the button
        # (2296..2406): the tap saved nothing and the rename failed. The taskbar's icons, from another package, are
        # clickable at the bottom right too and are never the answer.
        xml = dump(node('[0,0][1600,2440]'), node('[40,300][1560,420]', cls='android.widget.EditText', clickable=True),
                   node('[1440,2296][1580,2406]', clickable=True),
                   node('[1200,2450][1300,2550]', clickable=True, pkg='com.android.launcher3', desc='Gmail'))
        code, out = ui(xml, 'done')
        self.assertEqual(code, 0)
        x, y = map(int, out.split())
        self.assertTrue(1440 <= x <= 1580 and 2296 <= y <= 2406, f'{out} is not on the button')

    def test_none(self):
        xml = dump(node('[0,0][1080,2337]'), node('[63,300][1017,420]', cls='android.widget.EditText', clickable=True))
        self.assertEqual(ui(xml, 'done')[0], 1)


if __name__ == '__main__':
    unittest.main()
