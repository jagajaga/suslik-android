#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""CI's draft releases: the emulator's APK (emulator-apk-<branch>) and screenshots (captures-<branch>[-<tag>]).

    drafts.py put NAME FILE ASSET BODY   replace the draft NAME by one holding FILE as ASSET (body BODY, the commit);
                                         the upload is retried and checked, and a draft left without it is deleted
    drafts.py asset NAME [SHA]           print the id of the draft NAME's asset; with SHA, the draft must be that
                                         commit's build (its body)
    drafts.py cleanup [--max-age-hours H] [--branch B] [--dry-run]
                                         delete old drafts: emulator-apk-* and captures-* drafts older than H hours
                                         (default 24), or, with --branch, every such draft of branch B (the
                                         branch was deleted)

Never touched: a published release (v*: only drafts are deleted, and only by these two names), the drafts of spike
and main (emulator-apk-spike: a smoke-only pull request's gate reads it), and the drafts of a branch that has a run
queued or in progress (a job may be reading them). Reads the whole release list, page by page: with a few dozen drafts
the newest one of a branch is not always on the first page.

Environment: GH_TOKEN (or TOKEN, GITHUB_TOKEN), GITHUB_REPOSITORY. Stdlib only. Tests: test_drafts.py.
"""
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"
PREFIXES = ("emulator-apk-", "captures-")
KEEP_BRANCHES = ("spike", "main")
BUSY_STATES = ("queued", "in_progress", "waiting", "requested", "pending")


def slug(branch):
    """The branch as it appears in a draft's name (the workflows' `tr -c 'a-zA-Z0-9\\n' '-'`)."""
    return re.sub(r"[^a-zA-Z0-9]", "-", branch)


def branch_of(name, slugs):
    """The slug of the branch the draft `name` belongs to, among `slugs` (longest match), or None.
    captures-<branch>-<tag> drafts make the branch ambiguous: any slug the name starts with counts."""
    for prefix in PREFIXES:
        if name.startswith(prefix):
            rest = name[len(prefix):]
            hits = [s for s in slugs if rest == s or (prefix == "captures-" and rest.startswith(s + "-"))]
            return max(hits, key=len) if hits else None
    return None


def is_ci_draft(release):
    return bool(release.get("draft")) and str(release.get("name") or "").startswith(PREFIXES) \
        and str(release.get("tag_name") or "") == str(release.get("name") or "")


def age_hours(release, now):
    created = datetime.datetime.strptime(release["created_at"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc)
    return (now - created).total_seconds() / 3600


def to_delete(releases, busy_branches, now, max_age_hours=24.0, branch=None):
    """[(release, why)] of the CI drafts to delete. `busy_branches`: branches with a run queued or in progress."""
    keep = {slug(b) for b in KEEP_BRANCHES}
    busy = {slug(b) for b in busy_branches}
    out = []
    for r in releases:
        if not is_ci_draft(r):
            continue
        name = r["name"]
        if branch_of(name, keep):
            continue
        if branch_of(name, busy):
            continue
        if branch is not None:
            if branch_of(name, {slug(branch)}):
                out.append((r, f"branch {branch} closed or deleted"))
        elif age_hours(r, now) >= max_age_hours:
            out.append((r, f"{age_hours(r, now):.0f} h old"))
    return out


class GitHub:
    def __init__(self, repo, token):
        self.repo, self.token = repo, token

    def call(self, method, url, data=None, headers=None, tries=1):
        if not url.startswith("https://"):
            url = f"{API}/repos/{self.repo}/{url}"
        last = None
        for attempt in range(tries):
            if attempt:
                time.sleep(min(60, 5 * 2 ** attempt))
            req = urllib.request.Request(url, data=data, method=method, headers={
                "Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28", **(headers or {})})
            try:
                with urllib.request.urlopen(req, timeout=600) as resp:
                    body = resp.read()
                    return json.loads(body) if body else None
            except urllib.error.HTTPError as e:
                last = e
                print(f"{method} {url.split('?')[0]}: HTTP {e.code} (try {attempt + 1} of {tries})", file=sys.stderr)
                if e.code < 500 and e.code != 429:
                    raise
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                last = e
                print(f"{method} {url.split('?')[0]}: {e} (try {attempt + 1} of {tries})", file=sys.stderr)
        raise last

    def pages(self, path, key=None):
        out, page = [], 1
        while True:
            sep = "&" if "?" in path else "?"
            got = self.call("GET", f"{path}{sep}per_page=100&page={page}", tries=3)
            items = got[key] if key else got
            out += items
            if len(items) < 100:
                return out
            page += 1

    def releases(self):
        return self.pages("releases")

    def busy_branches(self):
        out = set()
        for state in BUSY_STATES:
            for run in self.pages(f"actions/runs?status={state}", key="workflow_runs"):
                if run.get("head_branch"):
                    out.add(run["head_branch"])
                # emulator.yml runs from spike on another branch's APK: its run-name is "Emulator <branch>".
                title = run.get("display_title") or ""
                if run.get("name") == "Emulator" and title.startswith("Emulator "):
                    out.add(title[len("Emulator "):].strip())
        return out


def put(gh, name, path, asset, body):
    for r in gh.releases():
        if r.get("draft") and r.get("name") == name:
            gh.call("DELETE", f"releases/{r['id']}", tries=3)
    rel = gh.call("POST", "releases", json.dumps({"tag_name": name, "name": name, "draft": True, "body": body}).encode(),
                  tries=3)
    size = os.path.getsize(path)
    with open(path, "rb") as f:
        data = f.read()
    for attempt in range(5):
        if attempt:
            time.sleep(10 * attempt)
        # A failed upload can leave a half-made asset under the name: a retry would be refused (422).
        for a in gh.call("GET", f"releases/{rel['id']}/assets", tries=3) or []:
            if a["name"] == asset:
                gh.call("DELETE", f"releases/assets/{a['id']}", tries=3)
        try:
            gh.call("POST", f"{UPLOADS}/repos/{gh.repo}/releases/{rel['id']}/assets?name={asset}", data,
                    {"Content-Type": "application/octet-stream", "Content-Length": str(size)})
        except Exception as e:  # noqa: BLE001 (any failure: retried, then the draft goes)
            print(f"upload of {asset}: {e}", file=sys.stderr)
            continue
        have = [a for a in gh.call("GET", f"releases/{rel['id']}/assets", tries=3) or []
                if a["name"] == asset and a.get("state") == "uploaded" and a.get("size") == size]
        if have:
            print(f"draft {name}: {asset}, {size} bytes, built from {body}")
            return 0
        print(f"upload of {asset}: not on the draft after the upload", file=sys.stderr)
    # Never leave a draft without its APK: a gate reading it would fail with a bare 404.
    gh.call("DELETE", f"releases/{rel['id']}", tries=3)
    print(f"::error::could not upload {asset} to the draft {name}; deleted the draft")
    return 1


def find_asset(releases, name, sha=None):
    """(asset id, None) or (None, error) for the draft `name` (newest first when there are several)."""
    drafts = sorted((r for r in releases if r.get("draft") and r.get("name") == name),
                    key=lambda r: r.get("created_at", ""), reverse=True)
    if not drafts:
        return None, f"no draft release {name}: has the branch built on the build server?"
    rel = drafts[0]
    if sha and (rel.get("body") or "").strip() != sha:
        return None, f"draft {name} holds {(rel.get('body') or '').strip()}, not {sha}"
    assets = [a for a in rel.get("assets") or [] if a.get("state", "uploaded") == "uploaded"]
    if not assets:
        return None, f"draft {name} has no APK (its upload failed): build the branch again"
    return assets[0]["id"], None


def main(argv):
    token = os.environ.get("GH_TOKEN") or os.environ.get("TOKEN") or os.environ.get("GITHUB_TOKEN")
    repo = os.environ.get("GITHUB_REPOSITORY")
    if not token or not repo or len(argv) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    gh = GitHub(repo, token)
    cmd, args = argv[1], argv[2:]
    if cmd == "put" and len(args) == 4:
        return put(gh, *args)
    if cmd == "asset" and len(args) in (1, 2):
        releases = gh.releases()
        aid, err = find_asset(releases, args[0], args[1] if len(args) == 2 else None)
        if err:
            print(f"::error::{err}", file=sys.stderr)  # stdout is the caller's $(…)
            return 1
        body = next(r.get("body") for r in releases if any(a["id"] == aid for a in r.get("assets") or []))
        line = f"APK: {args[0]}, built from {(body or '').strip()}"
        print(line, file=sys.stderr)
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
                f.write(line + "\n")
        print(aid)
        return 0
    if cmd == "cleanup":
        max_age, branch, dry = 24.0, None, False
        it = iter(args)
        for a in it:
            if a == "--max-age-hours":
                max_age = float(next(it))
            elif a == "--branch":
                branch = next(it)
            elif a == "--dry-run":
                dry = True
            else:
                print(__doc__, file=sys.stderr)
                return 2
        now = datetime.datetime.now(datetime.timezone.utc)
        busy = gh.busy_branches()
        doomed = to_delete(gh.releases(), busy, now, max_age, branch)
        failed = 0
        for r, why in doomed:
            print(f"{'would delete' if dry else 'delete'} {r['name']} ({why})")
            if dry:
                continue
            try:
                gh.call("DELETE", f"releases/{r['id']}", tries=3)
            except urllib.error.HTTPError as e:
                # A read-only token (a Dependabot event) cannot delete: the scheduled run will.
                print(f"::warning::could not delete {r['name']}: HTTP {e.code}")
                failed += e.code >= 500
        print(f"{len(doomed)} draft(s){' to delete' if dry else ' deleted'}; busy branches: {', '.join(sorted(busy)) or 'none'}")
        return 1 if failed else 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
