"""Check account isolation on the signed-in offline demo in a dedicated Android emulator."""
from pathlib import Path
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

serial = os.environ["ANDROID_SERIAL"]
if not serial.startswith("emulator-"):
    raise SystemExit("A dedicated emulator is required")
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=50)


def shell(*args):
    return adb("shell", *args).decode().strip()


def shot(name):
    (out / f"{width}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def accounts():
    time.sleep(2)
    if "dumped" not in shell("uiautomator", "dump", "/sdcard/gmail.xml"):
        return {}
    root = ET.fromstring(shell("cat", "/sdcard/gmail.xml"))
    rows = {}
    for node in root.iter("node"):
        if node.get("resource-id", "").endswith("/btn_suslikSourceAccount"):
            name, status = node.get("content-desc").split(", ", 1)
            x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            if y > 190 and bottom < height - 90:
                rows[name] = (status, (x + right) // 2, (y + bottom) // 2)
    return rows


try:
    for width, height in ((1080, 2400), (720, 1600)):
        shell("wm", "size", f"{width}x{height}")
        shell("wm", "density", 320)
        time.sleep(4)
        shell("am", "start", "-a", "android.intent.action.VIEW", "-d",
              "suslik://settings/demo-memory-source-gmail", "me.jagajaga.suslik")
        time.sleep(6)
        for _ in range(7):
            rows = accounts()
            if "me@example.org" in rows and "work@example.com" in rows:
                break
            shell("input", "swipe", 400, height - 240, 400, height - 700, 500)
        print(width, rows, flush=True)
        shot("before")
        for expected in ("Excluded from backups", "Included in backups"):
            _, x, y = rows["me@example.org"]
            shell("input", "tap", x, y)
            for _ in range(4):
                rows = accounts()
                if rows.get("me@example.org", [""])[0] == expected:
                    break
            print(width, rows, flush=True)
            shot(expected.split()[0])
            assert rows["me@example.org"][0] == expected
            assert rows["work@example.com"][0] == "Included in backups"
        shell("input", "keyevent", "BACK")
finally:
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")
