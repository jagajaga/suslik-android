"""The trial run's taps: pairs the app with a server, sets circles up, invites a person, answers her questions.

rig.py pair|demo|all|cards <package> <out> <private folder>    the private folder holds the server's token (none for demo)
rig.py scrub <package> <out> <private folder>            takes every secret of the run out of <out>

Each step is one line, "ok" or "FAIL", with what was expected and what was there, and a screenshot; a step that fails does
not stop the ones that can go on without it. Codes, links and the token stand in no line, and screen dumps stay in the
private folder. The server's other side (the terminal, the asker's phone) is a control server on this machine."""
import json, os, re, signal, struct, subprocess, sys, threading, time, urllib.error, urllib.parse, urllib.request, zlib
import xml.etree.ElementTree as ET

MODE, PKG, OUT, PRIV = sys.argv[1:5]
CONTROL, PIN = "http://127.0.0.1:28895", "2580"
SECRETS = os.path.join(PRIV, "secrets")
T0 = time.time()


def secret(s):
    """Kept in the private folder only, for the last look through what is handed out."""
    if s:
        with open(SECRETS, "a", encoding="utf-8") as f:
            f.write(s.replace("\n", " ") + "\n")
    return s


def scrub():
    """Every file that is handed out: a secret in one is a fault of the app or of this script, and is taken out."""
    found, todo = 0, set()
    if os.path.exists(SECRETS):
        for s in open(SECRETS, encoding="utf-8").read().splitlines():
            todo |= {s, s.replace(" ", ""), urllib.parse.quote(s, safe=""), s.replace(" ", "%s")}
    todo = sorted((s for s in todo if len(s) >= 6), key=len, reverse=True)
    for d, _, fs in os.walk(OUT):
        for f in fs:
            p = os.path.join(d, f)
            raw = open(p, "rb").read()
            new = raw
            for s in todo:
                new = new.replace(s.encode(), b"[taken out]")
            if new != raw:
                found += 1
                open(p, "wb").write(new)
                print(f"::error::a secret of the run was in {f}: taken out")
    print(f"looked for {len(todo)} secrets in what is handed out: {'in ' + str(found) + ' files' if found else 'none there'}")
    return 1 if found else 0


if MODE == "scrub":
    sys.exit(scrub())


# ---------------------------------------------------------------- the emulator

def adb(*a, raw=False, timeout=60):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return b"" if raw else ""
    return r.stdout if raw else r.stdout.decode("utf-8", "replace").replace("\r", "")


def sh(cmd, **k):
    return adb("shell", cmd, **k)


class Node:
    def __init__(self, n, i, box):
        self.i, (self.x1, self.y1, self.x2, self.y2) = i, box
        self.id, self.cls = n.get("resource-id", "").rpartition("/")[2], n.get("class", "")
        self.text, self.desc, self.pkg = n.get("text", ""), n.get("content-desc", ""), n.get("package", "")

    @property
    def said(self):
        return self.desc or self.text

    @property
    def at(self):
        return (self.x1 + self.x2) // 2, (self.y1 + self.y2) // 2


def dump():
    """What is on screen, top to bottom; kept in no file."""
    for _ in range(3):
        sh("rm -f /sdcard/ui.xml")
        sh("uiautomator dump /sdcard/ui.xml", timeout=25)
        raw = adb("exec-out", "cat", "/sdcard/ui.xml", raw=True, timeout=15)
        sh("rm -f /sdcard/ui.xml")
        try:
            root = ET.fromstring(raw)
        except ET.ParseError:
            time.sleep(0.7)
            continue
        out = []
        for i, n in enumerate(root.iter("node")):
            m = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", n.get("bounds", ""))
            if m:
                out.append(Node(n, i, tuple(map(int, m.groups()))))
        return out
    return []


W, H = (int(v) for v in re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])


def tap(x, y):
    sh(f"input tap {int(x)} {int(y)}")


def back():
    sh("input keyevent 4")
    time.sleep(1)


def swipe(a, b, ms=450):
    sh(f"input swipe {W // 2} {int(H * a)} {W // 2} {int(H * b)} {ms}")
    time.sleep(0.9)


def keyboard_away():
    if "mInputShown=true" in sh("dumpsys input_method"):
        back()


def windows():
    """(the focused window's name, how many of the app's sheets and menus are up)"""
    s = sh("dumpsys window windows")
    f = re.findall(r"mCurrentFocus=Window\{\S+ \S+ ([^}]+)\}", s + sh("dumpsys window displays"))
    return (f[-1] if f else ""), len(re.findall(r"Window #\d+ Window\{\S+ \S+ PopupWindow:", s))


def link(uri):
    sh(f"am start -a android.intent.action.VIEW -d '{uri}' {PKG}")
    time.sleep(2)


def wait(what, secs, fn, every=1.0):
    """The first true answer of [fn] within [secs]; never a fixed time."""
    end = time.time() + secs
    while True:
        v = fn()
        if v:
            return v
        if time.time() > end:
            raise Missing(what, f"not there after {secs} s")
        time.sleep(every)


class Missing(Exception):
    def __init__(self, want, there):
        super().__init__(want)
        self.want, self.there = want, there


def on_screen(ns, rid=None, says=None):
    return [n for n in ns if (rid is None or n.id == rid) and (says is None or says.lower() in n.said.lower())]


def labels(ns):
    """What the page shows, for a failed step's line: no code and no link in it."""
    out = [mask(n.said)[:70] for n in ns if n.said and n.pkg == PKG and not n.said.startswith("chips|")]
    chips = [c.rpartition(":")[0] for n in ns if n.desc.startswith("chips|") for c in n.desc.split("|")[1:-1]]
    return " / ".join(out[:14] + (["buttons: " + ", ".join(chips)] if chips else []))


def mask(s):
    s = re.sub(r"https?://\S+", "[link]", s)
    s = re.sub(r"\b[A-Z2-7]{4,6}( [A-Z2-7]{4,6}){3,}( [A-Z2-7]{1,5})?\b", "[code]", s)
    return re.sub(r"\b\d{3} ?\d{3}\b", "[six digits]", s).replace("\n", " ")


def find(rid=None, says=None, secs=20, nth=0):
    """A row of the page in reach of a finger: looked for down the page, then from its top."""
    keyboard_away()
    end, turn = time.time() + secs, 0
    while True:
        last = None
        for _ in range(16):
            ns = dump()
            got = on_screen(ns, rid, says)
            if len(got) > nth:
                n = got[nth]
                y = n.at[1]
                if H * 0.11 < y < H * 0.88:
                    return n
                swipe(0.6, 0.35) if y >= H * 0.88 else swipe(0.35, 0.6)
                ns = dump()
                got = on_screen(ns, rid, says)
                if len(got) > nth:
                    return got[nth]
            now = [(n.id, n.said, n.y1) for n in ns]
            if now == last:
                break
            last = now
            swipe(0.75, 0.35)
        turn += 1
        if time.time() > end:
            raise Missing(says or rid, labels(ns))
        for _ in range(10):
            swipe(0.3, 0.85, 200)
        if turn > 1:
            time.sleep(2)


def press(rid=None, says=None, **k):
    n = find(rid, says, **k)
    tap(*n.at)
    time.sleep(0.8)
    return n


USED = [0.0]


def choices():
    """The newest sheet of choices the app said (SuslikTaps) that no tap has used yet: (when, [(label, x, y)])."""
    out, rows = None, []
    for x in adb("logcat", "-d", "-v", "epoch", "-s", "Suslik:I").splitlines():
        if "menus option|" in x:
            p = x.split("menus option|", 1)[1].split("|")
            if len(p) < 5 or not all(v.lstrip("-").isdigit() for v in p[1:5]):
                continue                                         # a line of the sheet's own text
            rows.append((p[0], (int(p[1]) + int(p[3])) / 2, (int(p[2]) + int(p[4])) / 2))
        elif "menus options end" in x:
            out, rows = (float(x.split()[0]), rows), []
    return out if out and out[0] > USED[0] and out[1] else None


def menu(label, secs=10):
    """Taps [label] in the sheet of choices that has just come."""
    when, rows = wait(f"the choices with \"{label}\"", secs, choices)
    USED[0] = when
    time.sleep(0.7)                                              # the sheet slides in: until then a tap meets another line
    for name, x, y in rows:
        if name == label:
            tap(x, y)
            time.sleep(0.8)
            return
    back()
    raise Missing(f"\"{label}\" among the choices", ", ".join(mask(n) for n, _, _ in rows))


def chips(ns, node):
    """{label: where} of one row of buttons"""
    out = {}
    for c in node.desc.split("|")[1:]:
        name, _, at = c.rpartition(":")
        p = at.split(",")
        if name and len(p) == 4:
            left, right, top, bottom = map(int, p)
            out[name] = node.x1 + (left + right) // 2, node.y1 + (top + bottom) // 2
    return out


def type_in(field, text, again=3):
    """Into the field, a few signs at a time, and read back: the emulator's keys get lost now and then."""
    for k in range(again):
        tap(*field.at)
        time.sleep(0.5)
        now = value(field)
        if now:
            sh("input keyevent 123; " + "input keyevent " + " ".join(["67"] * (len(now) + 2)))
        step = 6 if k == 0 else 2
        for i in range(0, len(text), step):
            sh("input text '" + text[i:i + step].replace(" ", "%s") + "'")
        if value(field) == text:
            return
    raise Missing("the field holds what was typed", "it does not, after three tries")


def value(field):
    es = [n for n in dump() if n.cls.endswith("EditText")]
    near = min(es, key=lambda n: abs(n.y1 - field.y1), default=None)
    return near.text if near else ""


def dialog(text, secs=8, ok=True):
    """The one-line dialog: typed and saved."""
    def up():
        ns = dump()
        return [n for n in ns if n.cls.endswith("EditText")] if any(n.id == "button1" for n in ns) else None
    field = wait("a field to type in", secs, up)[0]
    type_in(field, text)
    if not ok:
        return
    b = wait("Save", 5, lambda: [n for n in dump() if n.id == "button1"])[0]
    tap(*b.at)
    time.sleep(1)
    if any(n.id == "button1" for n in dump()):
        back(), back()
        raise Missing("the dialog takes it", "it stays open")


def sign(name, sheet=None):
    """The change's own sheet if it has one, then the system's prompt with the device PIN. Says which came."""
    before, seen, end = None, [], time.time() + 25
    while time.time() < end:
        focus, popups = windows()
        if "BiometricPrompt" in focus:
            if "prompt" not in seen:
                seen.append("prompt")
                time.sleep(1.2)
                sh(f"input text {PIN}")
                sh("input keyevent 66")
                time.sleep(1.5)
                continue
            time.sleep(0.7)
            continue
        if "prompt" in seen:
            if sheet is True and "sheet" not in seen:
                raise Missing(f"{name}: what is signed stands on a sheet first", "the prompt came at once")
            return seen
        stand_in = choices() if MODE == "demo" else None
        if stand_in:                                            # the demo's prompt: a sheet of choices, the one over Cancel signs
            USED[0] = stand_in[0]
            tap(*[x for x, after in zip(stand_in[1], stand_in[1][1:]) if after[0] == "Cancel"][0][1:])
            time.sleep(1)
            seen.append("prompt")
            continue
        if popups and "sheet" not in seen and popups != before:
            before = popups
            time.sleep(1.4 if MODE != "demo" else 3)
            if windows()[1] and not (MODE == "demo" and choices()):
                seen.append("sheet")
                shot(STEP + "-sheet")
                tap(W * 0.91, H * 0.944)
                time.sleep(0.8)
            continue
        time.sleep(0.5)
    shot(STEP + "-no-prompt")
    back()
    raise Missing(f"{name}: the prompt for the fingerprint or PIN", f"{' and '.join(seen) or 'nothing'} came; focus on {windows()[0]}")


# ---------------------------------------------------------------- pictures

def png(w, h, rgba):
    rows = b"".join(b"\0" + rgba[y * w * 4:(y + 1) * w * 4] for y in range(h))
    chunk = lambda k, d: struct.pack(">I", len(d)) + k + d + struct.pack(">I", zlib.crc32(k + d))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows, 6)) + chunk(b"IEND", b"")


def shot(name, hide=()):
    """The screen as it is; [hide]: what stands in no picture that is handed out (an invitation's QR code)."""
    raw = adb("exec-out", "screencap", raw=True)
    if len(raw) < 16:
        print(f"  no picture {name}")
        return None
    w, h = struct.unpack("<II", raw[:8])
    px = bytearray(raw[len(raw) - w * h * 4:])
    for n in hide:
        for y in range(max(0, n.y1), min(h, n.y2)):
            a, b = (y * w + max(0, n.x1)) * 4, (y * w + min(w, n.x2)) * 4
            px[a:b] = b"\x80\x80\x80\xff" * ((b - a) // 4)
    with open(os.path.join(OUT, name + ".png"), "wb") as f:
        f.write(png(w, h, bytes(px)))
    return bytes(px)


# ---------------------------------------------------------------- the server's other side

def call(method, path, body=None, timeout=60):
    """(status, answer); its token is in no line."""
    req = urllib.request.Request(CONTROL + path, None if body is None else json.dumps(body).encode(), method=method,
                                 headers={"X-Rig-Token": TOKEN, "content-type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except ValueError:
            return e.code, {}
    except OSError as e:
        return 0, {"error": type(e).__name__}


def must(method, path, body=None, timeout=60):
    code, o = call(method, path, body, timeout)
    if code != 200:
        raise Missing(f"{method} {path.split('?')[0]}", f"{code}: {mask(str(o.get('error')))[:300]}")
    return o


def keep_up():
    """The server ends itself ten minutes after the last call."""
    while True:
        time.sleep(180)
        code, o = call("GET", "/status")
        if code == 200:
            print(f"  [{at()}] server: {o.get('minutes_left')} min left, next turns {o.get('next_turn_min')}", flush=True)


def at():
    return f"{(time.time() - T0) / 60:5.1f} min"


# ---------------------------------------------------------------- steps

STEP, RESULTS, LEFT = "", [], {}


def step(name, expected, fn, needs=()):
    """Runs one step; [needs] are the steps it cannot go without. What [fn] returns is kept under the name."""
    global STEP
    STEP = f"{len(RESULTS) + 2:02d}-{name}"
    lacking = [n for n in needs if n not in LEFT]
    if lacking:
        RESULTS.append((name, "not tried", expected, "needs " + ", ".join(lacking)))
        print(f"[{at()}] not tried  {name}: needs {', '.join(lacking)}", flush=True)
        return None
    try:
        got = fn()
        LEFT[name] = got if got is not None else True
        RESULTS.append((name, "ok", expected, ""))
        print(f"[{at()}] ok         {name}: {expected}", flush=True)
        return LEFT[name]
    except Exception as e:                                       # noqa: BLE001 - the next steps may still go
        want, there = (e.want, e.there) if isinstance(e, Missing) else (type(e).__name__, str(e)[:200])
        there = mask(str(there))
        RESULTS.append((name, "FAIL", expected, f"{want}: {there}"))
        print(f"[{at()}] FAIL       {name}: expected {expected}; {mask(want)}: {there}", flush=True)
        print(f"::error::{name}: {mask(want)}")
        return None
    finally:
        ns = dump()
        if any(n.id == "button2" for n in ns):                      # a dialog over it: its picture, then the page's own
            shot(STEP + "-dialog")
            closed()
            ns = dump()
        shot(STEP, hide=on_screen(ns, "btn_suslikAskerQr") + on_screen(ns, "btn_suslikAskerLink"))
        closed_itself()


def closed():
    """No sheet, menu or dialog is left over the page from a step before."""
    for _ in range(4):
        no = on_screen(dump(), "button2")
        if no:
            tap(*no[0].at)
            time.sleep(1)
        elif windows()[1]:
            back()
        else:
            return


def closed_itself():
    """Whether the app has closed by itself: then the stack's own lines are printed, and the app starts again."""
    if not any("closed unexpectedly" in n.said or "had a problem" in n.said for n in dump()):
        return False
    print("::error::THE APP CLOSED ITSELF")
    lines = [x.split("AndroidRuntime", 1)[1] for x in adb("logcat", "-d", "-s", "AndroidRuntime:E").splitlines() if "AndroidRuntime" in x]
    start = max((i for i, x in enumerate(lines) if "FATAL EXCEPTION" in x), default=0)
    for x in lines[start:start + 14]:
        print("  " + mask(x))
    start_app()
    return True


def start_app():
    sh(f"am force-stop {PKG}")
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(8)
    if MODE == "demo":
        link("suslik://demo-circles-ready")


def circles():
    """Settings > Circles, opened anew."""
    closed()
    link("suslik://settings/circles")
    time.sleep(1.5)


def asks():
    """Asks, as he opens it: by the side menu."""
    closed()
    for _ in range(3):
        link("suslik://chats")
        tap(W * 0.067, H * 0.084)
        time.sleep(1.2)
        row = on_screen(dump(), "btn_suslikAsks")
        if row:
            tap(*row[0].at)
            time.sleep(2.5)
            return
    raise Missing("Asks in the side menu", labels(dump()))


def person(name):
    circles()
    press("btn_suslikCirclesPeople")
    press("btn_suslikAskersPerson", name, secs=30)
    time.sleep(2)


def pair():
    if MODE == "demo":
        server, code = "demo", "DEMA2345"
    else:
        o = must("GET", "/pair")
        server, code = o["gateway_https"], secret(o["pair_code"])
    link("suslik://pair?server=" + urllib.parse.quote(server, safe="") + "&code=" + code)
    menu("Connect", 15)
    wait("the app past its sign-in page", 60, lambda: not any(n.cls.endswith("EditText") or "Sign in with a passkey" in n.said for n in (dump() or [Node({"class": "EditText"}, 0, (0,) * 4)])))


def set_up():
    circles()
    typed = secret(must("POST", "/setup", {}, 300)["code"])
    press("btn_suslikCirclesEnrol", secs=40)
    press("btn_suslikEnrolType", secs=30)
    dialog(typed.replace(" ", ""))
    code = wait("the recovery code", 90, lambda: on_screen(dump(), "btn_suslikEnrolCode"))[0]
    words = secret(re.match(r"[A-Z2-7 ]+", code.said)[0].strip())
    if len(words.replace(" ", "")) != 26:
        raise Missing("a recovery code of 26 signs", f"{len(words.replace(' ', ''))}")
    px = shot(STEP + "-secure")
    LEFT["no picture of the code"] = px is None or not any(px[i] or px[i + 1] or px[i + 2] for i in range(len(px) // 4, len(px) * 3 // 4, 4096))
    tap(*code.at)
    dialog(words.replace(" ", ""))
    LEFT["recovery"] = words.replace(" ", "")
    mine = wait("the number to compare", 60, lambda: on_screen(dump(), "btn_suslikEnrolFingerprint"))[0].said
    there = wait("the terminal asks to compare", 60, lambda: must("GET", "/setup").get("number"))
    shot(STEP + "-number")
    if there not in mine:
        raise Missing(f"the same number in both, {there}", mine)
    must("POST", "/setup/yes", {}, 120)
    wait("the page for his name and zone", 90, lambda: on_screen(dump(), "btn_suslikOwnerSave"))


def secure():
    if not LEFT.get("no picture of the code"):
        raise Missing("a black picture while the recovery code is on screen", "the picture shows the page")


def owner():
    if not on_screen(dump(), "btn_suslikOwnerSave"):
        circles()
        press("btn_suslikCirclesName")
        raise Missing("the page for both, right after the set-up", "it had to be opened by hand")
    field = [n for n in dump() if n.cls.endswith("EditText")][0]
    type_in(field, "Alex")
    press("btn_suslikOwnerPhoneZone")
    press("btn_suslikOwnerSave")
    sign("his name and zone")
    circles()
    for rid, want in (("btn_suslikCirclesName", "Alex"), ("btn_suslikCirclesHome", "Lisbon")):
        n = find(rid, secs=40)
        if want not in n.said:
            raise Missing(f"\"{want}\" on Settings, Circles", n.said)


def trusted():
    """Every part signs with the key the app pinned, and no page says the server shows an older state."""
    faults = must("GET", "/keys", timeout=120)["faults"]
    if faults:
        raise Missing("every part's key the pinned one", "; ".join(faults))
    for page in (circles, asks):
        page()
        shot(STEP + "-" + page.__name__)
        said = [n.said for n in dump() if "older state" in n.said]
        if said:
            raise Missing(f"no line about an older state ({page.__name__})", said[0])


def restarted(service):
    must("POST", "/service", {"do": "restart", "service": service}, 300)
    time.sleep(75)                                               # what it signs at its start, and the app's next look
    trusted()


def circle():
    circles()
    press("btn_suslikCirclesNew", secs=30)
    dialog("Close friends")
    sign("a new circle")
    press("btn_suslikCirclesCircle", "Close friends", secs=30)
    time.sleep(2)


def may_ask():
    p = press("btn_suslikCirclePreset", secs=30)
    if not p.said.strip(". "):
        print("::warning::a ready choice of what a circle may ask has no words on its row")
    sign("what they can ask", sheet=True)
    n = find("btn_suslikCircleIntent", "When I'm free", secs=30)
    wait("free or busy allowed", 30, lambda: "Nothing" not in find("btn_suslikCircleIntent", "When I'm free").said)
    return n.said


def someone(name="Dana"):
    circles()
    press("btn_suslikCirclesInvite", secs=30)
    press("btn_suslikAskerNew")
    dialog(name)
    menu("Close friends")
    sign("a new person")
    wait("her page, with Invite", 30, lambda: on_screen(dump(), "btn_suslikAskerCircle"))


def invite():
    press("btn_suslikAskerCanAsk")
    sign("an invitation")
    press("btn_suslikAskerLink", secs=30)                           # copies it
    press("btn_suslikAskerPreview")                                 # a field to paste it into; nothing is asked
    time.sleep(1)
    field = wait("a field to paste into", 8, lambda: [n for n in dump() if n.cls.endswith("EditText") and n.y1 > H * 0.2])[-1]
    tap(*field.at)
    time.sleep(0.8)
    sh("input keyevent 279")
    time.sleep(1)
    got = [n.text for n in dump() if n.cls.endswith("EditText")]
    closed()
    url = secret(next((t for t in got if t.startswith("https://")), None))
    if not url:
        raise Missing("the copied link", "nothing to paste")
    for v in urllib.parse.parse_qs(urllib.parse.urlsplit(url).fragment).values():
        secret(v[0])
    return url


def accept(name="Dana", url=None):
    o = must("POST", "/asker/accept", {"link": url or LEFT["invite"], "name": name}, 120)
    if o.get("device") != "registered" or o.get("code"):
        raise Missing("a new device with no code yet", f"{o.get('device')}, code {'there' if o.get('code') else 'not there'}")


def device(state, secs=90, name="Dana"):
    """The person's device row once it says [state]."""
    end = time.time() + secs
    while True:
        person(name)
        n = find("btn_suslikAskerDevice", secs=15)
        if state in n.said:
            return n
        if time.time() > end:
            raise Missing(f"her device says \"{state}\"", n.said)
        time.sleep(4)


def confirm(name="Dana"):
    n = device("New device", name=name)
    tap(*n.at)
    menu("Confirm device")
    sign("a code for the device")
    code = wait("the code on the asker's page", 90, lambda: must("GET", f"/asker?name={name}").get("code"), 3)
    secret(code)
    n = device("ode", name=name)                                    # "Waiting for the code", "Code sent to them"
    tap(*n.at)
    menu("Type the code they read out")
    dialog(code.replace(" ", ""))
    sign("the device")
    wait("the asker's page says confirmed", 120, lambda: must("GET", f"/asker?name={name}").get("device") == "confirmed", 4)
    device("Confirmed", name=name)


def second_person():
    someone("Robin")
    accept("Robin", invite())
    confirm("Robin")


def ask(name, key):
    """One question; (its id, its words). At most four an hour from one person: the fifth puts the person on hold."""
    o = must("POST", "/asker/ask", {"name": name, "key": key}, 90)
    ASKED.setdefault(name, {})[key] = o["ask"], o["text"]
    return o["text"]


ASKED = {}


def questions():
    """Early: an answer takes 10 to 70 minutes."""
    for k in ("tomorrow", "after_tomorrow", "other"):
        ask("Dana", k)


def days():
    """Three days or ranges: a fourth within 24 hours puts her on hold."""
    for k in ("tomorrow", "after_tomorrow", "full"):
        ask("Dana", k)


def five_questions():
    """The fifth puts Robin on hold; no more than three different days."""
    for k in ("tomorrow", "after_tomorrow", "full", "tomorrow", "after_tomorrow"):
        ask("Robin", k)


def calendars():
    """Every question about his calendars on Asks, answered as its first button says."""
    done, end = 0, time.time() + (45 * 60 if MODE != "demo" else 200)
    while time.time() < end:
        asks()
        ns = dump()
        row = None
        for _ in range(6):
            row = next((n for n in ns if n.id == "btn_suslikAsksQuestionChips" and n.y2 < H * 0.93 and chips(ns, n)), None)
            if row or not on_screen(ns, "btn_suslikAsksQuestion") and done:
                break
            swipe(0.7, 0.4)
            ns = dump()
        if row:
            c = chips(ns, row)
            label = "Mine" if "Mine" in c else next(iter(c))
            shot(f"{STEP}-{done + 1}")
            tap(*c[label])
            time.sleep(0.6)
            sign(f"\"{label}\"")
            done += 1
            print(f"  [{at()}] answered \"{label}\"", flush=True)
            continue
        if done and "Mine" not in labels(ns):
            return done
        time.sleep(45 if MODE != "demo" else 3)
    raise Missing("questions about his calendars on Asks", f"{done} answered in time")


def spot(ns, text, who, headless=False):
    """Where on the page this person's card with this question is: its question's place in [ns], or None."""
    for i, n in enumerate(ns):
        if n.id == "btn_suslikAsksQuestionText" and text[:24].lower() in n.said.lower():
            head = next((m for m in reversed(ns[:i]) if m.id == "btn_suslikAsksCard"), None)
            if who is None or (who in head.said if head else headless):
                return i
    return None


def card(text, who=None):
    """The card with this question, near the top of the page: (its nodes, the first saying who and what became of it; its buttons)."""
    for turn in range(2):
        last = None
        for _ in range(22):
            ns = dump()
            i = spot(ns, text, who)
            if i is not None:
                y = min(0.85, ns[i].y1 / H)
                if y > 0.4:
                    swipe(y, y - min(y - 0.15, y - 0.28), 900)
                head, part, c = [], [], {}
                for _ in range(5):
                    ns = dump()
                    i = spot(ns, text, who, headless=True)
                    if i is None:
                        swipe(0.35, 0.45)
                        continue
                    head = [m for m in ns[:i] if m.id == "btn_suslikAsksCard"][-1:] or head
                    rest = ns[i:]
                    stop = next((k for k, m in enumerate(rest[1:], 1) if m.id == "btn_suslikAsksCard"), len(rest))
                    part += [m for m in rest[:stop] if m.said not in [x.said for x in part]]
                    row = next((m for m in rest[:stop] if m.id == "btn_suslikAsksChips"), None)
                    if row and row.y2 < H * 0.95:
                        c = chips(ns, row)
                        break
                    if stop < len(rest):                             # the next card begins: this one has no buttons
                        break
                    swipe(0.6, 0.45)
                return head + part, c
            now = [(n.id, n.said, n.y1) for n in ns]
            if now == last:
                break
            last = now
            swipe(0.7, 0.42)
        if turn == 0:
            for _ in range(10):
                swipe(0.3, 0.85, 200)
    raise Missing(f"a card \"{text}\"" + (f" from {who}" if who else ""), labels(dump()))


def words(ns):
    """A card's lines, for this script's own lines."""
    return " / ".join(mask(n.said) for n in ns if n.said and not n.said.startswith("chips|"))[:400]


def ready(text, button, secs, who=None):
    """Waits until the card of this question offers the button."""
    end = time.time() + secs
    there = ""
    while time.time() < end:
        asks()
        try:
            ns, c = card(text, who)
            if button in c:
                return ns, c
            there = words(ns) + " / buttons: " + ", ".join(c)
        except Missing as e:
            there = e.there
        time.sleep(30 if MODE != "demo" else 3)
    raise Missing(f"a card \"{text}\" with {button}", there)


ON_ITS_WAY = ("Will send", "Will go out", "Waiting for", "Sent")


def send(text, secs=25 * 60, who=None):
    """The card's Send, signed; what the card says then."""
    ns, c = ready(text, "Send", secs, who)
    shot(f"{STEP}-card-{who or ''}")
    print(f"  the card: {words(ns)}")
    tap(*c["Send"])
    time.sleep(0.5)
    sign("an answer")
    return said(text, ON_ITS_WAY, who=who)


def answer(key):
    return send(ASKED["Dana"][key][1], 60 if MODE == "demo" else 25 * 60, None if MODE == "demo" else "Dana")


def said(text, any_of, secs=90, who=None):
    end = time.time() + secs
    while True:
        asks()
        ns, _ = card(text, who)
        line = " ".join(n.said for n in ns[:1])
        if any(a in line for a in any_of):
            print(f"  it says: {mask(line)}")
            return line
        if time.time() > end:
            raise Missing(" or ".join(any_of), line)
        time.sleep(5)


def due(line):
    """Minutes from now until the time a card's line names (the phone's zone is this clock's: no summer time now)."""
    m = re.search(r"(\d{1,2})[:.](\d\d)(?:\s*([AaPp])\.?[Mm])?", line)
    if not m:
        return None
    h = int(m[1]) % 12 + (12 if m[3].lower() == "p" else 0) if m[3] else int(m[1])
    now = time.gmtime()
    return (h * 60 + int(m[2]) - now.tm_hour * 60 - now.tm_min + 720) % 1440 - 720


def new_events():
    """Two answers about a day that is free, and then a day-long event on it: the one not gone yet comes back."""
    for who in ("Dana", "Robin"):
        ask(who, "sixth")
    text = ASKED["Dana"]["sixth"][1]
    left = {}
    for who in ("Dana", "Robin"):
        left[who] = due(send(text, 10 * 60, who))
        print(f"  [{at()}] {who}'s answer goes in {left[who]} min", flush=True)
    turn = must("POST", "/calendar", {"full_day": True}).get("seen_by_the_server_in_min")
    print(f"  [{at()}] a day-long event is there; the server looks in {turn} min", flush=True)
    late = [w for w, m in left.items() if m is None or m > turn + 1]
    if not late:
        raise Missing("an answer that is due after the server looks again", f"in {left} min, and the server looks in {turn}")
    time.sleep(max(0, turn * 60 - 30))
    t = time.time() + 30
    for who in late:
        end = time.time() + 12 * 60
        while True:
            asks()
            ns, c = card(text, who)
            if not any(a in ns[0].said for a in ON_ITS_WAY):
                break
            if time.time() > end:
                raise Missing(f"{who}'s card back, with a warning", words(ns))
            time.sleep(10)
        print(f"  [{at()}] {who}'s card is back {(time.time() - t) / 60:.1f} min after the server's turn: {words(ns)} / buttons: {', '.join(c)}", flush=True)
        shot(f"{STEP}-back-{who}")
    for who in late:
        ns, c = ready(text, "Send" if "Send" in c else "Edit", 120, who)
        if "Send" not in c:
            raise Missing(f"Send on {who}'s card, with its warning read", words(ns) + " / buttons: " + ", ".join(c))
        send(text, 120, who)


def undo():
    _, text = ASKED["Dana"]["after_tomorrow"]
    who = None if MODE == "demo" else "Dana"
    answer("after_tomorrow")
    ns, c = card(text, who)
    if "Undo" not in c:
        raise Missing("Undo before its time", ", ".join(c))
    tap(*c["Undo"])
    time.sleep(0.5)
    sign("taking it back")
    ready(text, "Send", 180, who)                                   # the card comes back, to be answered again


def demo_questions():
    """The demo's own cards that can be sent in one tap: two of them, by their text."""
    out = ASKED.setdefault("Dana", {})
    asks()
    for _ in range(14):
        ns = dump()
        for i, n in enumerate(ns):
            row = next((m for m in ns[i:] if m.id in ("btn_suslikAsksChips", "btn_suslikAsksCard")), None)
            if n.id == "btn_suslikAsksQuestionText" and row is not None and "Send" in chips(ns, row) and not any(n.said[:24] == t[:24] for _, t in out.values()):
                out["after_tomorrow" if out else "tomorrow"] = "", n.said
        if len(out) == 2:
            return
        swipe(0.7, 0.4)
    raise Missing("two cards with Send", f"{len(out)}")


def polite_no():
    _, text = ASKED["Dana"]["other"]
    ns, c = ready(text, "More", 600, "Dana")
    tap(*c["More"])
    menu("Send a polite no")
    sign("a polite no", sheet=True)
    return said(text, ON_ITS_WAY, who="Dana")


def preview():
    person("Dana")
    press("btn_suslikAskerPreview")
    dialog("Is Alex free tomorrow?")
    sign("a question tried out")
    b = wait("a drafted answer, and that nothing was sent", 120, lambda: [n for n in dump() if n.id == "btn_suslikAsksBody"], 3)
    return b[0].said


def stop_all():
    circles()
    press("btn_suslikCirclesStopAll", secs=30)
    sign("Stop all")
    circles()
    n = find("btn_suslikCirclesStopped", secs=60)
    if len(on_screen(dump(), "btn_suslikCirclesStopped")) != 1:
        raise Missing("one row that says answers are stopped", "more than one")
    return n.said


def release_again():
    circles()
    row = find("btn_suslikCirclesStoppedChips", secs=60)
    c = chips([], row)
    if "Release again" not in c:
        raise Missing("Release again", ", ".join(c))
    tap(*c["Release again"])
    time.sleep(0.5)
    sign("releasing again")

    def gone():
        circles()
        return not on_screen(dump(), "btn_suslikCirclesStopped") and on_screen(dump(), "btn_suslikCirclesNew")
    wait("no stop on the page", 90, gone, 4)


def approvers():
    circles()
    press("btn_suslikCirclesApprovers", secs=30)
    time.sleep(2)


def second_device():
    code, o = call("POST", "/device", {}, 90)
    if code == 404:
        raise Missing("a second device on the server's side", "it has none")
    if code != 200:
        raise Missing("POST /device", str(code))
    approvers()
    had = len(on_screen(dump(), "btn_suslikApproversKey"))
    press("btn_suslikApproversAdd")
    menu("Type the code they read out")
    dialog(secret(o["code"]).replace(" ", ""))
    menu("Add a device", 30)
    sign("a second device")
    approvers()
    wait("one device more", 60, lambda: len(on_screen(dump(), "btn_suslikApproversKey")) == had + 1, 4)
    o = wait("the new device is told which set-up it joined", 60, lambda: (lambda d: d if d.get("pins") else None)(must("GET", "/device")), 3)
    if o["state"] != "added" or o["pins"] != "good":
        raise Missing("the second device added, with the right set-up's number", f"{o['state']}, {o['pins']}")


def rows_of_devices():
    """(this phone's row or None, the other devices' rows) of Approving devices; the recovery code's row is neither."""
    ks = on_screen(dump(), "btn_suslikApproversKey")
    return next((n for n in ks if "\u2713" in n.said), None), [n for n in ks if "\u2713" not in n.said and "ecovery" not in n.said]


def remove_itself():
    approvers()
    mine, _ = rows_of_devices()
    if not mine:
        raise Missing("this phone's own row", labels(dump()))
    before = must("GET", "/device").get("audit_keys")
    tap(*mine.at)
    menu("Remove device")
    sign("removing this phone")
    o = wait("the chain has it, signed by this phone", 60, lambda: (lambda d: d if d.get("removed_by_itself") else None)(must("GET", "/device")), 3)
    if o.get("old_key_wrapped") or o.get("audit_keys") != before + 1:
        raise Missing("a new audit key for the other device alone", f"{before} keys before, {o.get('audit_keys')} after; this phone's old key got one: {o.get('old_key_wrapped')}")
    circles()
    wait("the way back in on Settings, Circles", 40, lambda: on_screen(dump(), "btn_suslikCirclesEnrol"), 3)
    if not any("was removed" in n.said for n in dump()):
        print("::warning::the screen dump has no line that this phone was removed: look at the picture")


def join_again():
    circles()
    press("btn_suslikCirclesEnrol", secs=40)
    press("btn_suslikEnrolNewDevice", secs=30)
    n = wait("this phone's code", 40, lambda: on_screen(dump(), "btn_suslikEnrolCode"))[0]
    code = secret(re.match(r"[A-Z2-7 ]+", n.said)[0].strip())
    o = must("POST", "/device/add", {"code": code}, 120)
    if not o.get("new_pub") or not o.get("new_agree") or (o.get("seeds") or 0) < 2:
        raise Missing("two new keys, and every audit key given", f"new {o.get('new_pub')}, {o.get('new_agree')}; {o.get('seeds')} audit keys")
    wait("the page leaves by itself", 60, lambda: not on_screen(dump(), "btn_suslikEnrolCode"), 3)
    approvers()
    wait("this phone among the devices", 40, lambda: rows_of_devices()[0], 3)


def works_again():
    circles()
    press("btn_suslikCirclesCircle", "Close friends", secs=30)
    for _ in range(2):                                               # on, and off again
        press("btn_suslikCircleUrgent", secs=30)
        sign("a change after joining again")
        time.sleep(3)
    person("Dana")
    press("btn_suslikAskerHistory")
    return wait("what was asked before the removal, opened", 60, lambda: on_screen(dump(), "btn_suslikAskerHistoryItem", "Alex free"), 3)[0].said


def remove_device():
    approvers()
    had, keys = len(on_screen(dump(), "btn_suslikApproversKey")), must("GET", "/device").get("audit_keys")
    _, rows = rows_of_devices()
    if not rows:
        raise Missing("the second device's row", labels(dump()))
    tap(*rows[-1].at)
    menu("Remove device")
    sign("removing it")
    approvers()
    wait("it is gone from the list", 60, lambda: len(on_screen(dump(), "btn_suslikApproversKey")) == had - 1, 4)
    o = must("GET", "/device")
    if o["state"] != "removed" or o.get("audit_keys") != keys:
        raise Missing("removed, with no new key", f"{o['state']}, {keys} keys before and {o.get('audit_keys')} after")


def new_code():
    approvers()
    press("btn_suslikApproversRotate")
    dialog(LEFT["recovery"])
    n = wait("the new recovery code", 90, lambda: on_screen(dump(), "btn_suslikApproversCode"))[0]
    words = secret(re.match(r"[A-Z2-7 ]+", n.said)[0].strip()).replace(" ", "")
    if words == LEFT["recovery"]:
        raise Missing("another code", "the same one")
    tap(*n.at)
    dialog(words)
    wait("the new code is taken", 60, lambda: not on_screen(dump(), "btn_suslikApproversCode") and on_screen(dump(), "btn_suslikApproversRotate"), 3)
    LEFT["recovery"] = words


def new_build():
    """The build with the link to Asks mended, over the running app: what it keeps stays. Then that link."""
    apk = os.environ.get("RIG_NEW_APK", "")
    if apk and os.path.exists(apk):
        out = adb("install", "-r", apk)
        if "Success" not in out:
            raise Missing("the new build installed over the old one", mask(out)[-200:])
        start_app()
        circles()
        find("btn_suslikCirclesName", secs=60)
    closed()
    link("suslik://asks")
    time.sleep(3)
    if not on_screen(dump(), "btn_suslikAsksCard"):
        raise Missing("Asks, opened by its link", labels(dump()))


def notice():
    """Robin's next question, in a circle he wants told at once: its notice, tapped."""
    circles()
    press("btn_suslikCirclesCircle", "Close friends", secs=30)
    press("btn_suslikCircleUrgent", secs=30)
    sign("tell me at once")
    time.sleep(3)
    sh("input keyevent 3")
    ask("Robin", "where")

    def there():
        sh(f"cmd jobscheduler run -f {PKG} 7101")
        time.sleep(10)
        sh("cmd statusbar expand-notifications")
        time.sleep(2)
        ns = dump()
        shot(STEP + "-shade")
        i = next((k for k, n in enumerate(ns) if n.pkg == "com.android.systemui" and n.said.strip() == "Suslik"), None)
        if i is None:
            sh("cmd statusbar collapse")
            return None
        return next((n for n in ns[i:] if n.id in ("title", "text", "big_text", "notification_title") and n.said.strip()), None)
    n = wait("a notice of it in the shade", 240, there, 10)
    print(f"  the notice: {mask(n.said)[:120]}")
    tap(*n.at)
    time.sleep(4)
    if not on_screen(dump(), "btn_suslikAsksCard"):
        raise Missing("Asks, opened by its notice", labels(dump()))


def hold():
    """More than four questions in an hour from Robin: the card says why it waits, and he can let it through and answer."""
    there = ""
    for k in ("outside", "full", "tomorrow", "after_tomorrow", "sixth"):
        text = ask("Robin", k)
        time.sleep(20)
        asks()
        ns, c = card(text, "Robin")
        there = words(ns) + " / buttons: " + ", ".join(c)
        if "hold" in there.lower():
            break
    else:
        raise Missing("a card that says Robin is on hold", there)
    shot(STEP + "-card")
    print(f"  after {len(ASKED['Robin'])} questions, the card: {there}")
    if "Send" in c:
        raise Missing("no Send while on hold", there)
    tap(*c["More"])
    when, rows = wait("the choices under More", 10, choices)
    shot(STEP + "-more")
    print("  under More: " + " / ".join(mask(n) for n, _, _ in rows))
    menu("Release hold")
    sign("letting Robin through")
    tomorrow = ASKED["Robin"].get("full", ("", text))[1]
    return send(tomorrow, 300, "Robin")


def arrived(want, secs):
    """The pages have an answer to each of [want], (name, key), and their own check takes it."""
    ids = {ASKED[n][k][0]: f"{n}: {k}" for n, k in want}
    end = time.time() + secs
    while True:
        seen = {x["ask"]: x for n in sorted({n for n, _ in want}) for x in must("GET", f"/asker/asks?name={n}", timeout=90)["asks"] if x["ask"] in ids}
        bad = [f"{ids[i]}: {x['verdict']}" for i, x in seen.items() if x.get("verdict")]
        if bad:
            raise Missing("answers their pages take", "; ".join(bad))
        have = [ids[i] for i, x in seen.items() if x["page"].get("state") == "answered" and x.get("verdict") == ""]
        if len(have) == len(want):
            return {ids[i]: x["page"]["answer"]["body"]["text"] for i, x in seen.items()}
        if time.time() > end:
            raise Missing("every answer on their pages", f"{', '.join(have) or 'none'} of {', '.join(ids.values())}")
        time.sleep(60)


def main():
    if MODE != "demo":
        code, o = call("GET", "/status")
        if code != 200:
            print(f"::error::the server's other side does not answer: {code}")
            return 1
        threading.Thread(target=keep_up, daemon=True).start()
    step("pair", "the link connects the app", pair)
    if MODE == "pair":                                          # a server others are using: only looked at
        step("questions there", "the ready questions", lambda: must("GET", "/questions"))
        step("page", "Settings, Circles opens with the server's words", lambda: (circles(), wait("a row on the page", 40, lambda: on_screen(dump(), "btn_suslikCirclesEnrol")))[1], ("pair",))
        return
    if MODE == "demo":
        link("suslik://demo-circles-ready")
        for name, want, fn, needs in (
            ("circle", "a new circle on the page", circle, ()), ("may ask", "its ready choice, read on a sheet and signed", may_ask, ("circle",)),
            ("someone", "Dana in that circle", someone, ("circle",)), ("invite", "a link that is copied by a tap", invite, ("someone",)),
            ("stop all", "one card that says so", stop_all, ()), ("release again", "the card gone", release_again, ("stop all",)),
            ("calendars", "its questions answered", calendars, ()), ("questions", "two cards that can be sent", demo_questions, ()),
            ("send", "an answer on its way", lambda: answer("tomorrow"), ("questions",)), ("undo", "an answer taken back, its card there again", undo, ("questions",)),
            ("preview", "a drafted answer, nothing sent", preview, ())):
            step(name, want, fn, needs)
        return
    step("set-up", "the typed code, the recovery code typed back, the same number on both sides", set_up, ("pair",))
    step("no picture", "the recovery code is in no screenshot", secure, ("set-up",))
    step("owner", "his name and zone, signed, on Settings, Circles", owner, ("set-up",))
    time.sleep(45)                                               # every part has looked at his first change
    step("keys", "every part's key the pinned one, and no warning on his pages", trusted, ("set-up",))
    step("keys after a restart", "the same once the asker page's part was restarted", lambda: restarted("desk-gate"), ("set-up",))
    step("circle", "a new circle on the page", circle, ("set-up",))
    step("may ask", "free or busy and plans, read on a sheet and signed", may_ask, ("circle",))
    step("someone", "Dana in that circle", someone, ("circle",))
    step("invite", "a link that is copied by a tap", invite, ("someone",))
    step("accept", "her device there, with no code yet", accept, ("invite",))
    step("confirm", "her code typed, her device confirmed", confirm, ("accept",))
    step("questions", "three questions asked", days if MODE == "cards" else questions, ("confirm",))
    step("second person", "Robin invited and confirmed like Dana", second_person, ("circle",))
    if MODE == "cards":                                          # then whoever started it looks at the cards by hand
        step("five questions", "Robin's fifth within the hour asked", five_questions, ("second person",))
        step("calendars", "his calendars sorted on Asks", calendars, ("set-up",))
        print("held for the cards", flush=True)
        os.kill(os.getpid(), signal.SIGSTOP)
        return
    step("polite no", "a polite no, read on a sheet", polite_no, ("questions",))
    step("calendars", "his calendars sorted on Asks", calendars, ("set-up",))
    step("send", "the answer about tomorrow on its way", lambda: answer("tomorrow"), ("questions", "calendars"))
    step("new events", "an answer whose day filled up meanwhile comes back with a warning, and can be sent", new_events, ("second person", "calendars"))
    step("undo", "an answer taken back, its card there again", undo, ("questions", "calendars"))
    step("preview", "a drafted answer, nothing sent", preview, ("calendars", "confirm"))
    step("stop all", "one card that says so", stop_all, ("set-up",))
    step("release again", "the card gone", release_again, ("stop all",))
    step("new build", "the link to Asks opens it", new_build, ("set-up",))
    step("notice", "a notice that opens Asks", notice, ("new build", "second person"))
    step("hold", "it says why Robin waits; let through, then answered", hold, ("second person", "calendars"))
    sent = [(n, k) for n, k, st in (("Dana", "tomorrow", "send"), ("Dana", "other", "polite no"), ("Dana", "sixth", "new events"), ("Robin", "sixth", "new events")) if st in LEFT]
    if sent:
        got = step("arrived", "every answer on their pages, taken by the pages' own check", lambda: arrived(sent, max(300, min(75 * 60, T0 + 125 * 60 - time.time()))))
        for k, t in (got or {}).items():
            print(f"  {k}: {mask(t)}")
    step("all restarted", "the same once all parts were restarted", lambda: restarted("all"), ("set-up",))
    # the devices last: answers signed with a removed device's key that have not gone come back to their cards
    step("second device", "a second device that approves", second_device, ("set-up",))
    if os.environ.get("RIG_ITSELF", "1") == "1":
        step("remove itself", "this phone removed by itself, and offered the way back", remove_itself, ("second device",))
        step("join again", "added by the other device, with new keys", join_again, ("remove itself",))
        step("works again", "a change signed, the old questions still readable", works_again, ("join again", "questions"))
    step("remove device", "the second device gone", remove_device, ("second device",))
    step("new recovery code", "a new code, typed back", new_code, ("set-up",))


try:
    TOKEN = "" if MODE == "demo" else secret(open(os.path.join(PRIV, "token"), encoding="ascii").read().strip())
    main()
finally:
    # the server stays up: another round may be needed, and whoever started this run ends it
    print("\nTHE LIST")
    for name, how, want, there in RESULTS:
        print(f"{how:10} {name}: expected {want}" + (f"; there: {there}" if there else ""))
    with open(os.path.join(OUT, "list.txt"), "w", encoding="utf-8") as f:
        f.writelines(f"{how:10} {name}: expected {want}" + (f"; there: {there}" if there else "") + "\n" for name, how, want, there in RESULTS)
sys.exit(0 if RESULTS and all(r[1] == "ok" for r in RESULTS) else 1)
