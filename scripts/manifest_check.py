#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""What the app asks Android for: its manifest, and the merged manifest inside the built APK.

  manifest_check.py source          app/src/main/AndroidManifest.xml (CI: Safety guards)
  manifest_check.py apk <apk> [standard|exp]
                                    the built APK, read with aapt2 from $ANDROID_HOME (CI: the build server); with
                                    the app it must be: Suslik (standard) or Suslik Exp (exp), by id and name

Rules:
  - no component plugs into Android's accounts or sync: no sync adapter, no syncable provider, and no account
    authenticator but LegacyAccount's (not exported; it only lets the app remove Telegram X's old "Telegram"
    system account after an update, and goes once installs have updated);
  - a permission is named once in the source manifest: a second line silently wins over `tools:node="remove"`
    (GET_ACCOUNTS reached the APK that way);
  - a foreground service's types are ones the app may use: each type's FOREGROUND_SERVICE_* permission is in
    scripts/apk-permissions.txt (Telegram X declared call, live location and special-use services without them);
  - only Suslik's own components are started by the system in the background, at boot or by a Google push message;
  - the app opens only its own links: a browsable VIEW filter is the suslik: scheme or the https /pair setup link
    (scripts/test_pair_intent_filters.py pins its hosts), and nothing asks Android to verify a domain (autoVerify), as
    Suslik owns none (Telegram X's t.me, telegram.me, telegram.dog, tx.me and tg: filters opened Suslik for nothing);
  - <queries> asks about web links only (VIEW with http or https), not every scheme;
  - no Android Auto declaration (an automotive app descriptor in res/xml, or meta-data pointing at one);
  - Android's "Manage space" button opens ManageSpaceActivity, which shows Suslik's storage page;
  - every content provider's authority is under the app's own id (`${applicationId}.` in the source, the APK's package
    in the build), libraries' included: Suslik Exp (application id + ".exp") installs next to Suslik only when no
    authority is shared (Android refuses the second app: INSTALL_FAILED_CONFLICTING_PROVIDER);
  - the APK asks for exactly the permissions in scripts/apk-permissions.txt, libraries' included. A permission
    that appears or goes away changes that file in the same pull request, where it is reviewed.

Tests: scripts/test_manifest_check.py. Stdlib only.
"""
from __future__ import annotations

import glob
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
ALLOWED = os.path.join(ROOT, "scripts", "apk-permissions.txt")
A = "{http://schemas.android.com/apk/res/android}"
T = "{http://schemas.android.com/tools}"

RES_XML = os.path.join(ROOT, "app", "src", "main", "res", "xml")
MANAGE_SPACE = os.path.join(ROOT, "app", "src", "main", "java", "org", "thunderdog", "challegram", "ManageSpaceActivity.java")
MANAGE_SPACE_CLASS = "org.thunderdog.challegram.ManageSpaceActivity"
OWN_SCHEME = "suslik"
PAIR_PATH = "/pair"
# The /peer invite link (circles phase 4): host "peer" only, on suslik: or, in Suslik Exp, suslik-exp: (the build sets
# the placeholder; app/build.gradle.kts).
PEER_SCHEME = "${peerLinkScheme}"
PEER_HOST = "peer"

# The system bindings an account or a sync adapter is declared with (intent action = meta-data name).
AUTHENTICATOR = "android.accounts.AccountAuthenticator"
SYNC = "android.content.SyncAdapter"
SYSTEM_BINDINGS = (AUTHENTICATOR, SYNC)
# The one authenticator allowed (see the rules above).
LEGACY_AUTHENTICATOR = "me.jagajaga.suslik.legacy.LegacyAccount$Service"


def binding_problems(kind: str, name: str, bound: set, exported: str | None) -> list[str]:
    out = []
    for b in SYSTEM_BINDINGS:
        if b not in bound:
            continue
        if b == AUTHENTICATOR and kind == "service" and name == LEGACY_AUTHENTICATOR and exported == "false":
            continue
        out.append(f"{kind} {name} binds to {b}")
    return out
COMPONENTS = ("activity", "activity-alias", "service", "receiver", "provider")


def allowed_permissions(path: str = ALLOWED) -> set[str]:
    with open(path, encoding="utf-8") as f:
        return {line.split("#", 1)[0].strip() for line in f} - {""}


def check_source(text: str, allowed: set[str], res_xml: str = RES_XML) -> list[str]:
    root = ET.fromstring(text)
    problems = []
    app = root.find("application")
    for kind in COMPONENTS:
        for c in (app.iter(kind) if app is not None else []):
            name = c.get(A + "name", "?")
            bound = {a.get(A + "name") for f in c.findall("intent-filter") for a in f.findall("action")}
            bound |= {m.get(A + "name") for m in c.findall("meta-data")}
            problems += binding_problems(kind, name, bound, c.get(A + "exported"))
            if kind == "provider" and c.get(A + "syncable") == "true":
                problems.append(f"provider {name} is syncable")
    seen: dict[str, int] = {}
    for p in root.findall("uses-permission"):
        name = p.get(A + "name", "")
        seen[name] = seen.get(name, 0) + 1
        if p.get(T + "node") != "remove" and name not in allowed:
            problems.append(f"uses-permission {name} is not in scripts/apk-permissions.txt")
    problems += [f"uses-permission {n} is named {k} times (the last line wins over tools:node=\"remove\")"
                 for n, k in seen.items() if k > 1]
    problems += check_background(root, allowed)
    problems += check_links(root)
    for m in root.iter("meta-data"):
        res = m.get(A + "resource", "")
        if res.startswith("@xml/") and res[5:] + ".xml" in automotive_descriptors(res_xml):
            problems.append(f"meta-data {m.get(A + 'name')} declares Android Auto ({res})")
    problems += [f"res/xml/{f} is an Android Auto descriptor" for f in automotive_descriptors(res_xml)]
    problems += check_authorities(root)
    return problems


OWN_AUTHORITY = "${applicationId}."


def check_authorities(root) -> list[str]:
    """Every provider authority in the source manifest is the app's own: `${applicationId}.<something>`."""
    problems = []
    app = root.find("application")
    for c in (app.iter("provider") if app is not None else []):
        for a in filter(None, (x.strip() for x in (c.get(A + "authorities") or "").split(";"))):
            if not a.startswith(OWN_AUTHORITY):
                problems.append(f"provider {c.get(A + 'name', '?')} has the fixed authority {a!r}: use {OWN_AUTHORITY}..., or "
                                f"Suslik Exp cannot be installed next to Suslik")
    return problems




# What starts a component without the user: the boot and a Google push message.
BACKGROUND_STARTS = ("android.intent.action.BOOT_COMPLETED", "com.google.firebase.MESSAGING_EVENT")
OWN_PACKAGE = "me.jagajaga."


def check_background(root, allowed: set[str]) -> list[str]:
    problems = []
    app = root.find("application")
    for kind in COMPONENTS:
        for c in (app.iter(kind) if app is not None else []):
            name = c.get(A + "name", "?")
            for t in filter(None, (x.strip() for x in (c.get(A + "foregroundServiceType") or "").split("|"))):
                # dataSync -> DATA_SYNC, as Android names the permission
                need = "android.permission.FOREGROUND_SERVICE_" + "".join("_" + ch if ch.isupper() else ch for ch in t).upper()
                if need not in allowed:
                    problems.append(f"{kind} {name} is a {t} foreground service, but {need} is not in scripts/apk-permissions.txt")
            starts = {a.get(A + "name") for f in c.findall("intent-filter") for a in f.findall("action")}
            for b in BACKGROUND_STARTS:
                if b in starts and not name.startswith(OWN_PACKAGE):
                    problems.append(f"{kind} {name} is not Suslik's, but {b} starts it")
    return problems


def check_links(root) -> list[str]:
    problems = []
    for f in root.iter("intent-filter"):
        if f.get(A + "autoVerify") is not None:
            problems.append("an intent filter asks Android to verify a domain (autoVerify): Suslik owns none")
        actions = {a.get(A + "name") for a in f.findall("action")}
        categories = {c.get(A + "name") for c in f.findall("category")}
        if "android.intent.action.VIEW" not in actions or "android.intent.category.BROWSABLE" not in categories:
            continue
        data = [d.attrib for d in f.findall("data")]
        schemes = {d.get(A + "scheme") for d in data if d.get(A + "scheme")}
        hosts = sorted(d.get(A + "host") for d in data if d.get(A + "host"))
        paths = {d.get(A + "path") for d in data if d.get(A + "path")}
        if schemes == {OWN_SCHEME} and not hosts:
            continue
        if schemes == {"https"} and paths == {PAIR_PATH}:
            continue
        if schemes == {PEER_SCHEME} and hosts == [PEER_HOST] and not paths:
            continue
        problems.append(f"a browsable link filter opens Suslik for schemes {sorted(schemes)} hosts {hosts}: only "
                        f"{OWN_SCHEME}:, the https {PAIR_PATH} setup link and the {PEER_HOST} invite link are Suslik's")
    queries = root.find("queries")
    for i in (queries.findall("intent") if queries is not None else []):
        if {a.get(A + "name") for a in i.findall("action")} != {"android.intent.action.VIEW"}:
            problems.append("<queries> asks about an intent other than VIEW")
            continue
        schemes = {d.get(A + "scheme") for d in i.findall("data")}
        if not schemes or not schemes <= {"http", "https"}:
            problems.append(f"<queries> asks about VIEW for schemes {sorted(s or '?' for s in schemes)}: web links only")
    return problems


def automotive_descriptors(res_xml: str = RES_XML) -> list[str]:
    out = []
    for f in sorted(glob.glob(os.path.join(res_xml, "*.xml"))):
        try:
            if ET.parse(f).getroot().tag == "automotiveApp":
                out.append(os.path.basename(f))
        except ET.ParseError:
            pass
    return out


def check_manage_space(root, activity_source: str) -> list[str]:
    app = root.find("application")
    target = app.get(A + "manageSpaceActivity") if app is not None else None
    # Fully qualified: Android resolves this attribute against the package (me.jagajaga.suslik), not the code's namespace.
    if target != MANAGE_SPACE_CLASS:
        return [f"application manageSpaceActivity is {target!r}, not {MANAGE_SPACE_CLASS}"]
    code = "\n".join(l.split("//", 1)[0] for l in activity_source.splitlines())
    if "initController(new SusStorageController(" not in code:
        return ["ManageSpaceActivity does not open SusStorageController"]
    if code.find("setTdlib(") < 0 or code.find("setTdlib(") > code.find("initController("):
        return ["ManageSpaceActivity opens its page before setting the account (setTdlib): it crashed on resume"]
    return []


def apk_permissions(dump: str) -> set[str]:
    """`aapt2 dump permissions` output: the uses-permission names."""
    out = set()
    for line in dump.splitlines():
        line = line.strip()
        if line.startswith("uses-permission:") and "name='" in line:
            out.add(line.split("name='", 1)[1].split("'", 1)[0])
    return out


def check_apk(permissions_dump: str, manifest_dump: str, allowed: set[str]) -> list[str]:
    package, authorities = xmltree_authorities(manifest_dump)
    # A permission under the APK's own id (a library's, e.g. androidx's DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) is
    # listed as ${applicationId}.<name>: the same line for Suslik and Suslik Exp.
    own = (package + ".") if package else None
    got = {OWN_AUTHORITY + p[len(own):] if own and p.startswith(own) else p for p in apk_permissions(permissions_dump)}
    problems = [f"the APK asks for {p}, which scripts/apk-permissions.txt does not list" for p in sorted(got - allowed)]
    problems += [f"scripts/apk-permissions.txt lists {p}, which the APK no longer asks for: drop it"
                 for p in sorted(allowed - got)]
    for kind, name, bound, exported in xmltree_components(manifest_dump):
        problems += [f"the APK's merged manifest: {p}" for p in binding_problems(kind, name, bound, exported)]
    for a in authorities:
        if not package or not a.startswith(package + "."):
            problems.append(f"the APK's merged manifest: the provider authority {a!r} is not under the app's id "
                            f"{package!r}: a second Suslik app (Suslik Exp) could not be installed next to it")
    return problems


AUTHORITIES = re.compile(r':authorities\([^)]*\)="([^"]*)"')
PACKAGE = re.compile(r'^A: package="([^"]*)"')


def xmltree_authorities(dump: str):
    """(the manifest's package, every provider authority) in `aapt2 dump xmltree` output."""
    package, out = None, []
    for line in dump.splitlines():
        text = line.strip()
        m = PACKAGE.match(text)
        if m and package is None:
            package = m.group(1)
        m = AUTHORITIES.search(text)
        if m:
            out += [a.strip() for a in m.group(1).split(";") if a.strip()]
    return package, out


def xmltree_components(dump: str):
    """(kind, name, actions and meta-data names, exported) of each component in `aapt2 dump xmltree` output."""
    out, cur, depth = [], None, -1
    for line in dump.splitlines():
        indent = len(line) - len(line.lstrip())
        text = line.strip()
        if text.startswith("E: "):
            tag = text[3:].split(" ", 1)[0]
            if cur is not None and indent <= depth:
                out.append(cur)
                cur = None
            if tag in COMPONENTS:
                cur, depth = [tag, "?", set(), None], indent
            elif cur is not None and tag in ("action", "meta-data"):
                cur.append(tag)  # the next android:name belongs to it
            continue
        if cur is None or not text.startswith("A: "):
            continue
        attr = text[3:].split("(", 1)[0].split("=", 1)[0]
        if attr.endswith(":exported"):
            # A literal (=true / =false) or a typed value; anything but a plain false counts as exported.
            cur[3] = "false" if text.split("=", 1)[1].strip().strip('"') in ("false", "0x0") else "true"
        elif attr.endswith(":name") and '="' in text:
            value = text.split('="', 1)[1].split('"', 1)[0]
            if len(cur) > 4:
                cur[2].add(value)
                del cur[4:]
            elif cur[1] == "?":
                cur[1] = value
    if cur is not None:
        out.append(cur)
    return [tuple(c[:4]) for c in out]


# The two apps CI builds (-PsuslikApp, app/build.gradle.kts): application id and launcher name. Suslik Exp is the
# experimental branch's, installed next to Suslik.
APPS = {"standard": ("me.jagajaga.suslik", "Suslik"), "exp": ("me.jagajaga.suslik.exp", "Suslik Exp")}


def check_identity(badging: str, app: str) -> list[str]:
    """`aapt2 dump badging` output is the app `app` of APPS: its package and its label."""
    want_id, want_label = APPS[app]
    first = badging.splitlines()[0] if badging else ""
    got_id = first.split("name='", 1)[1].split("'", 1)[0] if first.startswith("package:") and "name='" in first else None
    labels = {l.split(":", 1)[1].strip().strip("'") for l in badging.splitlines() if l.startswith("application-label:")}
    problems = []
    if got_id != want_id:
        problems.append(f"the APK is {got_id!r}, not {want_id!r} ({app})")
    if labels != {want_label}:
        problems.append(f"the APK is named {sorted(labels)}, not {want_label!r} ({app})")
    return problems


def aapt2(*args: str) -> str:
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    tools = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "aapt2")))
    if not tools:
        raise SystemExit("manifest_check: no aapt2 under $ANDROID_HOME/build-tools")
    return subprocess.run([tools[-1], *args], capture_output=True, text=True, errors="replace", check=True).stdout


def main(argv: list[str]) -> int:
    if argv[:1] == ["source"]:
        with open(MANIFEST, encoding="utf-8") as f:
            text = f.read()
        with open(MANAGE_SPACE, encoding="utf-8") as f:
            activity = f.read()
        problems = check_source(text, allowed_permissions()) + check_manage_space(ET.fromstring(text), activity)
    elif len(argv) in (2, 3) and argv[0] == "apk" and (len(argv) == 2 or argv[2] in APPS):
        problems = check_apk(aapt2("dump", "permissions", argv[1]),
                             aapt2("dump", "xmltree", "--file", "AndroidManifest.xml", argv[1]), allowed_permissions())
        if len(argv) == 3:
            problems += check_identity(aapt2("dump", "badging", argv[1]), argv[2])
    else:
        print(__doc__, file=sys.stderr)
        return 2
    for p in problems:
        print(f"::error::{p}")
    print(f"manifest_check {argv[0]}: {'ok' if not problems else f'{len(problems)} problem(s)'}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
