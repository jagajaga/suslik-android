"""Run on an isolated emulator signed into the demo. Uses adb and ffmpeg."""
import os
from pathlib import Path
import subprocess
import sys
import time

OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
serial = os.environ["ANDROID_SERIAL"]
if not serial.startswith("emulator-"):
    raise SystemExit("Use a dedicated emulator")


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=50)


def shell(*args):
    adb("shell", *args)


def frame(path, size):
    return subprocess.check_output(["ffmpeg", "-loglevel", "error", "-i", path, "-vf", "scale=" + size,
                                    "-f", "rawvideo", "-pix_fmt", "gray", "-"])


def shot(label):
    path = OUT / f"{width}-{kind}-{label}.png"
    path.write_bytes(adb("exec-out", "screencap", "-p"))
    return path


def locate(path):
    # At density 320 the demo photo is a 160px crop. Match its interior to find the real tap target.
    w, h = width // 8, height // 8
    pixels = frame(path, f"{w}:{h}")
    photo = frame("app/src/main/assets/agents-demo/first.jpg", "20:20")
    probes = [(j * w + i, photo[20 * j + i]) for i in range(2, 19, 3) for j in range(2, 19, 3)]
    def score(x, y):
        return sum(abs(pixels[y * w + x + offset] - ref) for offset, ref in probes) / len(probes)
    error, x, y = min((score(x, y), x, y) for x in range(w - 19) for y in range(15, h - 19))
    print(width, kind, "thumbnail", x*8, y*8, "difference", round(error, 2), flush=True)
    if error > 23:
        raise AssertionError("Missing or covered thumbnail")
    return x * 8 + 80, y * 8 + 80


def check():
    shell("am", "start", "-a", "android.intent.action.VIEW", "-d",
          "suslik://settings/demo-" + kind, "me.jagajaga.suslik")
    time.sleep(8)
    x, y = locate(shot("strip"))
    shell("input", "tap", x, y)
    time.sleep(4)
    before = frame(shot("photo"), "90:200")
    assert sum(before[:90*25]) < 90*25*50, "Viewer did not open"
    for attempt in range(5):
        shell("input", "swipe", width * 85 // 100, height // 2, width * 6 // 100, height // 2, 240)
        time.sleep(2)
        video = frame(shot("video"), "90:200")
        if sum(abs(a - b) > 40 for a, b in zip(before, video)) > 2500:
            break
    else:
        raise AssertionError("Could not swipe to the video")
    shell("input", "tap", width//2, height//2)
    time.sleep(.8)
    first = frame(shot("playing"), "90:200")
    time.sleep(.35)
    second = frame(shot("later"), "90:200")
    changed = sum(abs(first[p] - second[p]) > 12 for p in range(90*78, 90*122))
    print(width, kind, "changed video pixels", changed, flush=True)
    assert changed > 50, "No playback"
    shell("input", "keyevent", "BACK")
    time.sleep(4)
    locate(shot("return"))
    shell("input", "keyevent", "BACK")
    time.sleep(4)


try:
    for width, height in ((720, 1600), (1080, 2400)):
        shell("wm", "size", f"{width}x{height}")
        shell("wm", "density", 320)
        time.sleep(4)
        for kind in ("cards-choice", "widget-bot"):
            check()
finally:
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")
