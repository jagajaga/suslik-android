#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""What the app asks Android for: its manifest, and the merged manifest inside the built APK.

  manifest_check.py source          app/src/main/AndroidManifest.xml (CI: Safety guards)
  manifest_check.py apk <apk>       the built APK, read with aapt2 from $ANDROID_HOME (CI: the build server)

Rules:
  - no component plugs into Android's accounts or sync: no sync adapter, no syncable provider, and no account
    authenticator but LegacyAccount's (not exported; it only lets the app remove Telegram X's old "Telegram"
    system account after an update, and goes once installs have updated);
  - a permission is named once in the source manifest: a second line silently wins over `tools:node="remove"`
    (GET_ACCOUNTS reached the APK that way);
  - the APK asks for exactly the permissions in scripts/apk-permissions.txt, libraries' included. A permission
    that appears or goes away changes that file in the same pull request, where it is reviewed.

Tests: scripts/test_manifest_check.py. Stdlib only.
"""
from __future__ import annotations

import glob
import os
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(ROOT, "app", "src", "main", "AndroidManifest.xml")
ALLOWED = os.path.join(ROOT, "scripts", "apk-permissions.txt")
A = "{http://schemas.android.com/apk/res/android}"
T = "{http://schemas.android.com/tools}"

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


def check_source(text: str, allowed: set[str]) -> list[str]:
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
    return problems


def apk_permissions(dump: str) -> set[str]:
    """`aapt2 dump permissions` output: the uses-permission names."""
    out = set()
    for line in dump.splitlines():
        line = line.strip()
        if line.startswith("uses-permission:") and "name='" in line:
            out.add(line.split("name='", 1)[1].split("'", 1)[0])
    return out


def check_apk(permissions_dump: str, manifest_dump: str, allowed: set[str]) -> list[str]:
    got = apk_permissions(permissions_dump)
    problems = [f"the APK asks for {p}, which scripts/apk-permissions.txt does not list" for p in sorted(got - allowed)]
    problems += [f"scripts/apk-permissions.txt lists {p}, which the APK no longer asks for: drop it"
                 for p in sorted(allowed - got)]
    for kind, name, bound, exported in xmltree_components(manifest_dump):
        problems += [f"the APK's merged manifest: {p}" for p in binding_problems(kind, name, bound, exported)]
    return problems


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


def aapt2(*args: str) -> str:
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    tools = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "aapt2")))
    if not tools:
        raise SystemExit("manifest_check: no aapt2 under $ANDROID_HOME/build-tools")
    return subprocess.run([tools[-1], *args], capture_output=True, text=True, errors="replace", check=True).stdout


def main(argv: list[str]) -> int:
    if argv[:1] == ["source"]:
        with open(MANIFEST, encoding="utf-8") as f:
            problems = check_source(f.read(), allowed_permissions())
    elif len(argv) == 2 and argv[0] == "apk":
        problems = check_apk(aapt2("dump", "permissions", argv[1]),
                             aapt2("dump", "xmltree", "--file", "AndroidManifest.xml", argv[1]), allowed_permissions())
    else:
        print(__doc__, file=sys.stderr)
        return 2
    for p in problems:
        print(f"::error::{p}")
    print(f"manifest_check {argv[0]}: {'ok' if not problems else f'{len(problems)} problem(s)'}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
