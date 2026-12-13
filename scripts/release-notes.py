#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""The user-facing notes of an app build: the `Changelog:` paragraphs of the commits since the previous app tag.

Every PR description ends with `Changelog: <plain words>` (or `Changelog: none` for internal work); the squash merge
keeps it in the commit body. A paragraph starts at a line `Changelog: ...` and continues onto the following lines until
a blank line; its lines are joined with spaces. `none` is skipped, as are repeats. Newest first, at most 40 notes of
at most 300 characters (what a Suslik server accepts as an update's notes).

The range: from the newest `v*` tag before HEAD (`git describe` from HEAD's parent, so a re-run of an already tagged
commit still counts from the tag before it), or the last 14 days when there is none. Suslik Exp (the experimental
branch) counts from its own previous release: `--tags 'exp-[0-9]*'`. Plain `git log`: the checkout needs its history
and tags (fetch-depth: 0).

  release-notes.py [--repo DIR] [--rev REV] [--tags GLOB]
    prints the JSON array (GLOB: the app's release tags, default 'v[0-9]*')
  release-notes.py [--repo DIR] [--rev REV] --update-json APK --version-code N --version-name X.Y.Z
    prints the release's update.json, which every Suslik server reads to serve /app/version.json:
    {"versionCode":N,"versionName":"X.Y.Z","sha256":"<hex of APK>","size":<bytes>,"notes":[...]}
"""
import argparse
import hashlib
import json
import re
import subprocess
import sys

MAX_NOTES = 40
MAX_CHARS = 300
FALLBACK_DAYS = 14
LINE = re.compile(r"^\s*changelog\s*:\s*(.*)$", re.IGNORECASE)


def paragraphs(message):
    """The `Changelog:` paragraphs of one commit message, each joined into one line ('none' left out)."""
    out = []
    current = None
    for raw in message.splitlines():
        m = LINE.match(raw)
        if m:
            if current is not None:
                out.append(current)
            current = [m.group(1).strip()]
        elif current is not None:
            if raw.strip():
                current.append(raw.strip())
            else:
                out.append(current)
                current = None
    if current is not None:
        out.append(current)
    notes = []
    for parts in out:
        text = " ".join(p for p in parts if p).strip()
        if text and text.rstrip(".").strip().lower() != "none":
            notes.append(text)
    return notes


def clip(text):
    return text if len(text) <= MAX_CHARS else text[:MAX_CHARS - 1].rstrip() + "…"


def git(repo, *args):
    return subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, encoding="utf-8")


TAGS = "v[0-9]*"


def since_tag(repo, rev, tags=TAGS):
    """The newest tag matching `tags` reachable from REV's parent, or None."""
    r = git(repo, "describe", "--tags", "--abbrev=0", "--match", tags, rev + "^")
    return r.stdout.strip() if r.returncode == 0 and r.stdout.strip() else None


def messages(repo, rev, tag):
    args = ["log", "--no-merges", "--format=%B%x00"]
    args += [f"{tag}..{rev}"] if tag else [f"--since={FALLBACK_DAYS}.days", rev]
    r = git(repo, *args)
    if r.returncode != 0:
        sys.exit(f"release-notes: git log failed: {r.stderr.strip()}")
    return [m for m in r.stdout.split("\x00") if m.strip()]


def notes(repo=".", rev="HEAD", tags=TAGS):
    seen = set()
    out = []
    for message in messages(repo, rev, since_tag(repo, rev, tags)):
        for n in paragraphs(message):
            n = clip(n)
            if n not in seen:
                seen.add(n)
                out.append(n)
    return out[:MAX_NOTES]


def update_json(apk, version_code, version_name, found):
    """The release's update.json (one line, no spaces) for the APK file `apk`."""
    h = hashlib.sha256()
    size = 0
    with open(apk, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
            size += len(chunk)
    if not re.fullmatch(r"\d+\.\d+\.\d+", version_name):
        sys.exit(f"release-notes: version name must be like 2.1.4, got {version_name!r}")
    return json.dumps({"versionCode": int(version_code), "versionName": version_name, "sha256": h.hexdigest(),
                       "size": size, "notes": found}, ensure_ascii=False, separators=(",", ":"))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--rev", default="HEAD")
    ap.add_argument("--tags", default=TAGS, help="the app's release tags (git describe --match)")
    ap.add_argument("--update-json", metavar="APK")
    ap.add_argument("--version-code", type=int)
    ap.add_argument("--version-name")
    a = ap.parse_args()
    if a.update_json and (a.version_code is None or not a.version_name):
        ap.error("--update-json needs --version-code and --version-name")
    found = notes(a.repo, a.rev, a.tags)
    if a.update_json:
        print(update_json(a.update_json, a.version_code, a.version_name, found))
        return
    print(json.dumps(found, ensure_ascii=False))


if __name__ == "__main__":
    main()
