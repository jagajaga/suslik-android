"""Run against the installed demo APK on an isolated emulator. Never switch accounts or save."""
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
PKG = "me.jagajaga.suslik"


def adb(*args):
    return subprocess.check_output(["adb", "-s", os.environ["ANDROID_SERIAL"], *map(str, args)],
                                   timeout=40, stdin=subprocess.DEVNULL)


def shell(*args):
    return adb("shell", *args).decode().strip()


def override(setting):
    value = shell("wm", setting)
    return value.split("Override " + setting + ": ")[-1] if "Override" in value else "reset"


def bounds(title):
    for _ in range(5):
        time.sleep(0.7)
        if "dumped" not in shell("uiautomator", "dump", "/sdcard/ai-account.xml"):
            continue
        tree = ET.fromstring(shell("cat", "/sdcard/ai-account.xml"))
        labels = {}
        for node in tree.iter("node"):
            text = node.get("text") or node.get("content-desc", "")
            if text and node.get("package") == PKG:
                labels.setdefault(text, []).append(tuple(map(int, re.findall(r"\d+", node.get("bounds")))))
        if title in labels:
            return labels
    raise AssertionError("Missing " + title)


def tap(box):
    left, top, right, bottom = box
    shell("input", "tap", (left + right) // 2, (top + bottom) // 2)


def check(dp, height, night):
    width = dp * 2
    shell("wm", "size", f"{width}x{height}")
    shell("cmd", "uimode", "night", night)
    time.sleep(1)
    adb("logcat", "-c", "-b", "main")
    shell("am", "start", "-a", "android.intent.action.VIEW", "-d", "suslik://settings/ext-suslik-ai", PKG)
    rows = bounds("AI account")
    if b"connect screen: SusAiAccountController" not in adb("logcat", "-d", "-s", "Suslik:I"):
        raise RuntimeError("Only run on the offline demo")
    modes = [rows[name][0] for name in ("Claude, In use", "Codex, Connected", "Claude API key, Connected", "Codex API key, Connected")]
    assert all(a[3] <= b[1] for a, b in zip(modes, modes[1:]))
    (OUT / f"{dp}-accounts.png").write_bytes(adb("exec-out", "screencap", "-p"))
    shell("input", "tap", width // 2, modes[-1][3] + 68)
    rows = bounds("Account order")
    first, second = rows["−"]
    up, = rows["↑"]
    assert first[0::2] == second[0::2] and up[2] <= second[0]
    assert rows["Codex"][0][2] <= up[0] and rows["Claude · Active"][0][0] == rows["Codex"][0][0]
    for x, y, right, bottom in [first, second, up]:
        assert 0 <= x < right <= width and 0 <= y < bottom <= height
        assert right - x >= 96 and bottom - y >= 96
    (OUT / f"{dp}-circle.png").write_bytes(adb("exec-out", "screencap", "-p"))
    tap(up)
    moved = bounds("Account order")
    assert moved["Codex"][0][1] < moved["Claude · Active"][0][1]
    tap(moved["−"][0])
    removed = bounds("Account order")
    assert "Codex" not in removed and "Claude · Active" in removed
    shell("input", "keyevent", "4")
    bounds("AI account")
    shell("input", "keyevent", "4")
    for page, title in (("chat", "Claude, Used for chats"), ("switch", "Codex, Switching…"), ("pair", "Copy code")):
        time.sleep(0.7)
        shell("am", "start", "-a", "android.intent.action.VIEW", "-d", "suslik://settings/demo-ai-" + page, PKG)
        screen = bounds(title)
        (OUT / f"{dp}-{page}.png").write_bytes(adb("exec-out", "screencap", "-p"))
        if page == "switch":
            assert "Claude, In use" in screen
            assert "Codex API key, Connected" in screen
            tap(screen["Claude API key, Connected"][0])
            assert "Claude, In use" in bounds(title)
        elif page == "pair":
            assert "DEMO-CODE" in screen
            x, y, right, bottom = screen[title][0]
            assert bottom - y >= 96 and 0 <= x < right <= width
            tap(screen[title][0])
            time.sleep(0.5)
            if shell("getprop", "ro.build.version.sdk") == "34":
                assert "ClipboardOverlay" in shell("dumpsys", "window", "windows"), "Expected Android 14 clipboard preview"
        shell("input", "keyevent", "4")
    print(f"{dp} dp controls {first}, {second}, {up}. Reorder and removal passed.", flush=True)


if shell("getprop", "ro.kernel.qemu") != "1":
    raise RuntimeError("Use a dedicated emulator")
size, density = override("size"), override("density")
mode = shell("cmd", "uimode", "night").split(": ")[-1]
try:
    shell("wm", "density", 320)
    check(360, 1600, "no")
    check(412, 1800, "yes")
finally:
    shell("wm", "density", density)
    shell("wm", "size", size)
    shell("cmd", "uimode", "night", mode)
