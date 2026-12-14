"""Tests for the emulator harness's screenshots (smoke.sh `cap`): they wait until a sheet's blurred backdrop is in.

A sheet, alert or the drawer copies the window when it opens, blurs the copy off the main thread and fades it in
(GlassBackdrop.Snapshot); a screenshot taken before that shows the plain dim or a half-faded blur, so two captures of
the same sheet differed (the circles captures, 2026-12-14). The app logs "backdrop <id>: copying | in | none |
dropped"; `backdrop_in` waits while the newest copy is "copying". Invented logs, no device.

python3 .github/scripts/test_capture.py
"""
import os
import re
import subprocess
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SMOKE = os.path.join(HERE, 'smoke.sh')
BACKDROP = os.path.join(ROOT, 'app/src/main/java/me/jagajaga/suslik/ui/glass/GlassBackdrop.kt')
SCRIM = os.path.join(ROOT, 'app/src/main/java/me/jagajaga/suslik/ui/glass/GlassScrim.kt')
POPUP = os.path.join(ROOT, 'app/src/main/java/org/thunderdog/challegram/widget/PopupLayout.java')


def smoke():
    with open(SMOKE) as f:
        return f.read()


def function(name):
    m = re.search(r'^' + name + r'\(\) \{\n.*?^\}\n', smoke(), re.S | re.M)
    assert m, f'no {name}() in smoke.sh'
    return m.group(0)


def backdrop_in(log, tries=2):
    """Runs smoke.sh's backdrop_in with an adb whose logcat is [log]; returns (seconds, output)."""
    with tempfile.NamedTemporaryFile('w', suffix='.txt', delete=False) as f:
        f.write(log)
    script = function('backdrop_in') + 'adb() { cat "$LOG"; }\nbackdrop_in\n'
    try:
        t0 = time.monotonic()
        r = subprocess.run(['bash', '-c', script], capture_output=True, text=True,
                           env={'PATH': os.environ['PATH'], 'LOG': f.name, 'BACKDROP_TRIES': str(tries)})
        assert r.returncode == 0, r.stderr
        return time.monotonic() - t0, r.stdout.strip()
    finally:
        os.unlink(f.name)


def line(ident, state):
    return f'I/SusGlass( 4242): backdrop {ident}: {state}\r\n'


class BackdropIn(unittest.TestCase):
    def test_no_backdrop_does_not_wait(self):
        took, out = backdrop_in('I/SusGlass( 4242): bar: live blur on\n')
        self.assertLess(took, 0.2)
        self.assertEqual(out, '')

    def test_a_backdrop_that_is_in_does_not_wait(self):
        took, out = backdrop_in(line('1a2b', 'copying') + 'I/SusGlass( 4242): snapshot 270x600 blurred in 31 ms\n'
                                + line('1a2b', 'in'))
        self.assertLess(took, 0.2)
        self.assertEqual(out, '')

    def test_the_newest_copy_still_copying_waits_and_warns(self):
        took, out = backdrop_in(line('aa', 'copying') + line('aa', 'in') + line('bb', 'copying'), tries=3)
        self.assertGreaterEqual(took, 0.7)
        self.assertIn('never came in', out)

    def test_a_snapshot_copied_again_waits_for_its_new_copy(self):
        took, out = backdrop_in(line('aa', 'copying') + line('aa', 'in') + line('aa', 'copying'))
        self.assertIn('never came in', out)

    def test_an_older_copy_left_copying_does_not_hold_a_newer_one(self):
        took, out = backdrop_in(line('aa', 'copying') + line('bb', 'copying') + line('bb', 'in'))
        self.assertLess(took, 0.2)
        self.assertEqual(out, '')

    def test_an_older_copy_coming_in_does_not_release_a_newer_one(self):
        took, out = backdrop_in(line('aa', 'copying') + line('bb', 'copying') + line('aa', 'in'))
        self.assertIn('never came in', out)

    def test_a_failed_copy_is_shot_at_once_with_a_warning(self):
        took, out = backdrop_in(line('aa', 'copying') + line('aa', 'none'))
        self.assertLess(took, 0.2)
        self.assertIn('not blurred', out)

    def test_a_dropped_copy_does_not_wait(self):
        took, out = backdrop_in(line('aa', 'copying') + line('aa', 'dropped'))
        self.assertLess(took, 0.2)
        self.assertEqual(out, '')


class EveryShotWaits(unittest.TestCase):
    # The only bare screencaps: the frames of an animation grabbed as fast as screencap goes (thinking) and the
    # launcher at the end (no app, no sheet).
    ALLOWED = (
        'snap() { adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }',
        'adb exec-out screencap -p > "$OUT/30-launcher.png" 2>/dev/null',
    )

    def test_screenshots_go_through_cap(self):
        lines = smoke().splitlines()
        bare = [f'{i + 1}: {l.strip()}' for i, l in enumerate(lines)
                if re.search(r'adb exec-out screencap -p\b', l) and not l.lstrip().startswith('#')
                and not l.lstrip().startswith('cap() {') and l.strip() not in self.ALLOWED]
        self.assertEqual(bare, [], 'a screenshot without cap (it can land before the sheet\'s blur is in)')
        thinking = [i for i, l in enumerate(lines) if l.strip() == self.ALLOWED[0]]
        self.assertEqual(len(thinking), 1, 'the bare snap() is the thinking frames\' only')
        self.assertIn('-thinking"', lines[thinking[0] - 1])

    def test_cap_and_shot_wait_for_the_backdrop(self):
        self.assertIn('cap() { backdrop_in; adb exec-out screencap -p > "$1"; }', smoke())
        self.assertRegex(smoke(), r'(?m)^shot\(\) \{ [^\n]*\bcap "\$OUT/\$1\.png"')


class TheAppSaysWhenItIsIn(unittest.TestCase):
    def test_the_snapshot_logs_every_state_backdrop_in_reads(self):
        with open(BACKDROP) as f:
            kt = f.read()
        self.assertIn('"backdrop ${Integer.toHexString(System.identityHashCode(this))}: $state"', kt)
        for state in ('copying', 'in', 'none', 'dropped'):
            self.assertIn(f'logState("{state}")', kt, state)
        # "in" only once the fade is done, on the frame after it is drawn
        self.assertRegex(kt, r'if \(t < 1f\) host\.postInvalidateOnAnimation\(\)\n\s*else if \(pending\) \{ pending = false; '
                             r'host\.postOnAnimation \{ logState\("in"\) \} \}')

    def test_the_scrim_draws_the_copy_from_its_first_frame(self):
        # Gated on coverage > 0, a first draw in the copy's own millisecond (coverage 0) skipped it, nothing asked for
        # the fade's next frame, and the sheet kept the plain dim for good; on the device about one sheet in four.
        with open(SCRIM) as f:
            kt = f.read()
        self.assertIn('if (snapshot.isReady) snapshot.draw(c, rect, 0f, 1f)', kt)
        self.assertNotRegex(kt, r'if \(cov > 0f\) snapshot\.draw')

    def test_only_popups_that_show_their_backdrop_copy_one(self):
        # A "more" menu's BackgroundView stays at alpha 0: a copy it made was never drawn, never "in", and every shot
        # of a menu waited the full 10 s.
        with open(POPUP) as f:
            java = f.read()
        self.assertRegex(java, r'MediaViewController\) && showsBackground\(\)\) \{\n\s*backgroundView\.glassScrim\.capture\(')
        self.assertRegex(java, r'return animationType == ANIMATION_TYPE_SIMPLE \|\| animationType == ANIMATION_TYPE_CUSTOM;')


if __name__ == '__main__':
    unittest.main()
