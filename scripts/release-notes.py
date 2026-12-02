#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""The user-facing notes of an app build: the `Changelog:` paragraphs of the commits since the previous app tag.

Every PR description ends with `Changelog: <plain words>` (or `Changelog: none` for internal work); the squash merge
keeps it in the commit body. A paragraph starts at a line `Changelog: ...` and continues onto the following lines until
a blank line; its lines are joined with spaces. `none` is skipped, as are repeats. Newest first, at most 40 notes of
at most 300 characters (the server's limits for POST /api/v1/app/publish?notes=).

The range: from the newest `v*` tag before HEAD (`git describe` from HEAD's parent, so a re-run of an already tagged
commit still counts from the tag before it), or the last 14 days when there is none. Plain `git log`: the checkout
needs its history and tags (fetch-depth: 0).

  release-notes.py [--repo DIR] [--rev REV] [--query]
    prints the JSON array; with --query, `notes=<URL-encoded JSON>` (nothing when there are no notes)
"""
import argparse
import json
import re
import subprocess
import sys
import urllib.parse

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


def since_tag(repo, rev):
    """The newest v* tag reachable from REV's parent, or None."""
    r = git(repo, "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*", rev + "^")
    return r.stdout.strip() if r.returncode == 0 and r.stdout.strip() else None


def messages(repo, rev, tag):
    args = ["log", "--no-merges", "--format=%B%x00"]
    args += [f"{tag}..{rev}"] if tag else [f"--since={FALLBACK_DAYS}.days", rev]
    r = git(repo, *args)
    if r.returncode != 0:
        sys.exit(f"release-notes: git log failed: {r.stderr.strip()}")
    return [m for m in r.stdout.split("\x00") if m.strip()]


def notes(repo=".", rev="HEAD"):
    seen = set()
    out = []
    for message in messages(repo, rev, since_tag(repo, rev)):
        for n in paragraphs(message):
            n = clip(n)
            if n not in seen:
                seen.add(n)
                out.append(n)
    return out[:MAX_NOTES]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--rev", default="HEAD")
    ap.add_argument("--query", action="store_true")
    a = ap.parse_args()
    found = notes(a.repo, a.rev)
    text = json.dumps(found, ensure_ascii=False)
    if a.query:
        if found:
            print("notes=" + urllib.parse.quote(text, safe=""))
    else:
        print(text)


if __name__ == "__main__":
    main()
