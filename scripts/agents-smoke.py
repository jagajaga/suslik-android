"""Exercise the installed demo APK on an isolated emulator, already signed in to the demo."""
from pathlib import Path
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
PKG = "me.jagajaga.suslik"


def adb(*args):
    return subprocess.check_output(["adb", "-s", os.environ["ANDROID_SERIAL"], *map(str, args)], timeout=50)


def shell(*args):
    return adb("shell", *args).decode().strip()


def shot(name):
    (OUT / f"{width}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def find(label, tap=False, exact=False):
    for _ in range(5):
        time.sleep(1)
        if "dumped" not in shell("uiautomator", "dump", "/sdcard/agents.xml"):
            continue
        xml = shell("cat", "/sdcard/agents.xml")
        (OUT / f"{width}-latest.xml").write_text(xml)
        nodes = ET.fromstring(xml).iter("node")
        for node in nodes:
            text = node.get("text") or node.get("content-desc", "")
            matches = label.casefold() == text.strip().casefold() if exact else label in text
            if not matches:
                continue
            x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            assert 0 <= x < right <= width and 0 <= y < bottom <= height
            print(width, label, node.get("bounds"), flush=True)
            if tap:
                shell("input", "tap", (x + right) // 2, (y + bottom) // 2)
            return x, y, right, bottom
    shot("failed")
    raise AssertionError(f"Missing {label}")


def pinch(first, last):
    # The same two-finger touchscreen as .github/scripts/smoke.sh.
    config = shell("getevent", "-pl")
    device = next(part for part in config.split("add device") if '"virtio_input_multi_touch_1"' in part)
    path = re.search(r"/dev/input/event\d+", device).group()
    x, y = [int(re.search("ABS_MT_POSITION_" + axis + r".*?max (\d+)", device).group(1)) for axis in "XY"]
    events = [f'S() {{ sendevent {path} "$@"; }}']
    for k in range(9):
        gap = first + (last - first) * k / 8
        for slot in (0, 1):
            events.append(f"S 3 47 {slot}")
            if not k:
                events.append(f"S 3 57 {701+slot}")
            events.extend([f"S 3 53 {x//2}", f"S 3 54 {int(y * (.5 + (2*slot-1)*gap))}", "S 3 58 50", "S 3 48 6"])
        if not k:
            events.append("S 1 330 1")
        events.append("S 0 0 0")
    events.extend(["S 3 47 0", "S 3 57 -1", "S 3 47 1", "S 3 57 -1", "S 1 330 0", "S 0 0 0"])
    script = OUT / "pinch.sh"
    script.write_text("set -e\n" + "\n".join(events))
    adb("push", script, "/data/local/tmp/agents-pinch.sh")
    shell("su", "0", "sh", "/data/local/tmp/agents-pinch.sh")
    time.sleep(2)


def open_list():
    shell("am", "start", "-a", "android.intent.action.VIEW", "-d", "suslik://settings/demo-menu", PKG)
    time.sleep(2)
    find("Agents", tap=True)
    find("Flat to rent")


def check_editor():
    find("Edit task", tap=True)
    find("Find a two-room flat")
    shot("task")
    shell("input", "keyevent", "ENTER")
    for i in range(1, 13):
        shell("input", "text", f"Check%slisting%s{i}%sfor%sa%sbalcony%sand%sa%sgarden.")
        shell("input", "keyevent", "ENTER")
    shell("input", "text", "Check%severy%sphoto.")
    find("Check every photo.")
    shot("long-task")
    shell("input", "keyevent", "BACK")  # Keyboard.
    time.sleep(.8)
    shell("input", "keyevent", "BACK")  # Dismiss without discarding the draft.
    find("Edit task", tap=True)
    find("Check every photo.")
    find("Save", tap=True, exact=True)
    find("Edit task", tap=True)
    find("Check every photo.")
    shot("saved-task")
    find("Cancel", tap=True, exact=True)
    for confirm in (False, True):
        find("Delete agent", tap=True)
        time.sleep(2)
        shot("confirmation")
        # Telegram X draws the sheet in another window. Check its red bin at 320 dpi
        # before tapping either option, then check the list after the confirmation.
        pixels = adb("exec-out", "screencap")
        header = len(pixels) - width * height * 4
        assert header in (12, 16)
        offset = header + ((height - 224) * width + 74) * 4
        red, green, blue = pixels[offset:offset + 3]
        assert red > max(green, blue) + 35, "Missing Delete confirmation"
        shell("input", "tap", 170, height - (224 if confirm else 116))
        time.sleep(1)
    find("Fare watch")
    assert "Flat to rent" not in (OUT / f"{width}-latest.xml").read_text()
    shot("after-delete")


def check_map():
    for _ in range(2):
        shell("input", "swipe", width // 2, height - 220, width // 2, 300, 360)
        time.sleep(2)
    find("North district · Approximate")
    find("Zoom out")
    left, top, right, bottom = find("MapLibre")
    assert bottom - top >= 360
    # Compare only the map interior. A clock tick should never pass the zoom check.
    def samples(name):
        time.sleep(3)
        shot(name)
        pixels = adb("exec-out", "screencap")
        header = len(pixels) - width * height * 4
        assert header in (12, 16)
        offsets = (header + (y * width + x) * 4
                   for y in range(top + 10, bottom - 10, 4)
                   for x in range(left + 10, right - 10, 4))
        colors = [pixels[i:i + 3] for i in offsets]
        assert len(set(colors)) > 40, "Blank map"
        return colors

    before = samples("map")
    find("Zoom in", tap=True)
    after = samples("map-close")
    find("Zoom out", tap=True)
    xml = (OUT / f"{width}-latest.xml").read_text()
    assert "Map unavailable" not in xml and "Loading map…" not in xml
    assert sum(a != b for a, b in zip(before, after)) > len(before) * .05


if not os.environ["ANDROID_SERIAL"].startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator")
shell("settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
try:
    for width, height in ((1080, 2400), (720, 1600)):
        shell("wm", "size", f"{width}x{height}")
        shell("wm", "density", 320)
        time.sleep(3)
        if "--edit-only" in sys.argv:
            shell("am", "force-stop", PKG)  # Reset the in-memory demo between widths.
        open_list()
        find("Renewal paperwork")
        shot("list")
        assert "Find a flat" not in (OUT / f"{width}-latest.xml").read_text()
        find("Flat to rent", tap=True)
        if "--edit-only" in sys.argv:
            find("Delete agent")
            shot("management")
            check_editor()
            shell("am", "force-stop", PKG)
            continue
        find("Bright two-room flat")
        shot("cards")
        find("Bright two-room flat", tap=True)
        find("1,450")
        shot("detail")
        check_map()
        shell("input", "keyevent", "BACK")
        if "--map-only" in sys.argv:
            continue
        find("Activity", tap=True)
        find("Review sources", tap=True)
        find("3 steps")
        shot("activity")
        find("Info", tap=True)
        find("Previous versions", tap=True)
        find("No previous versions")
        shot("versions")
        shell("input", "keyevent", "BACK")
        find("Results", tap=True)
        find("Bright two-room flat", tap=True)
        find("Open media 1", tap=True)
        time.sleep(4)
        shot("viewer")
        pinch(.06, .16)
        shot("zoom")
        assert (OUT / f"{width}-viewer.png").read_bytes() != (OUT / f"{width}-zoom.png").read_bytes()
        pinch(.16, .04)
        # Android can consume the first swipe while returning to the initial zoom.
        for _ in range(5):
            shell("input", "swipe", width * 85 // 100, height // 2, width * 6 // 100, height // 2, 240)
            time.sleep(2)
            shot("video")
            if (OUT / f"{width}-video.png").stat().st_size < (OUT / f"{width}-viewer.png").stat().st_size // 2:
                break
        else:
            raise AssertionError("Could not swipe to the demo video")
        shell("input", "tap", width // 2, height // 2)
        time.sleep(1)
        shot("playing")
        time.sleep(.65)
        shot("playing2")
        assert (OUT / f"{width}-playing.png").read_bytes() != (OUT / f"{width}-playing2.png").read_bytes()
        shell("input", "keyevent", "BACK")
        time.sleep(2)
        shell("input", "keyevent", "BACK")
        open_list()
        find("Fare watch", tap=True)
        find("171")
        shot("tracker")
        find("City A", tap=True)
        find("Compare", tap=True)
        time.sleep(2)
        shot("compare-picker")
        shell("input", "tap", width // 2, height - 220)
        time.sleep(.8)
        shell("input", "tap", width - 72, height - 100)
        find("Compare results")
        find("205")
        shot("compare")
        open_list()
        find("Renewal paperwork", tap=True)
        find("New photo")
        shot("checklist")
finally:
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")
