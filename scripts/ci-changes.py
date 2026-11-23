#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Decide which jobs of a CI run need to run (.github/workflows/ci.yml, android-builder.yml).

    ci-changes.py --event EVENT [--base SHA] [--head SHA] [--minified] [--summary FILE]

Prints `key=value` lines for $GITHUB_OUTPUT, each `true` or `false`:

    unit      the engine's unit tests (scripts/engine-tests.sh)
    checks    the source guards (scripts/check-native.sh, scripts/check-features.sh)
    build     the APK (the build server; on a pull request, the branch's own build-server run)
    minified  the minified (R8) release
    smoke     the launch smoke on the emulator (on a pull request; pushes to spike/main run it as the publish gate)

The public-safety guards (keyed deny list, gitleaks, scripts/check_workflows.py) are not decided here: they run
on every pull request and push.

`--base` is what the change is measured against: the pull request's base, or the commit before a push. With no
usable base (a new branch, a force push, a manual run) everything but the minified build runs. The schedule runs
the unit tests, the guards and the minified build. `--minified` (a manual run's input) adds the minified build.

A changed file counts as (first match):

    docs       *.md, docs/, images/, LICENSE, NOTICE: nothing but the safety guards
    smoke      .github/scripts/ (the emulator's scripts): the smoke
    manual     .github/workflows/emulator.yml (run by hand only): nothing
    plumbing   ci.yml and this script: the unit tests and the guards (the jobs it moves)
    builder    android-builder.yml, .github/builder/: the build
    tests      scripts/engine-tests.sh, scripts/EngineTestShard.java: the unit tests
    safety     the safety guards' own files: nothing more
    guards     the rest of scripts/, features.yml: the guards
    engine     sus/, tdlib/, app/src/ (engine tests also read the app's sources): unit tests, guards, build
    native     app/jni/, tgcalls/, vkryl/, the build scripts and everything else: guards and build

R8 rules (*.pro) and the version catalog / wrapper (gradle/) also run the minified build. Stdlib only.
"""
from __future__ import annotations

import argparse
import fnmatch
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
KEYS = ("unit", "checks", "build", "minified", "smoke")

RULES = [  # (area, patterns), first match wins
    ("docs", ["*.md", "docs/*", "images/*", "LICENSE", "NOTICE"]),
    ("smoke", [".github/scripts/*"]),
    ("manual", [".github/workflows/emulator.yml"]),
    ("plumbing", [".github/workflows/ci.yml", "scripts/ci-changes.py", "scripts/test_ci_changes.py"]),
    ("builder", [".github/workflows/android-builder.yml", ".github/builder/*"]),
    ("tests", ["scripts/engine-tests.sh", "scripts/EngineTestShard.java"]),
    ("safety", ["scripts/check_public_safety.py", "scripts/test_check_public_safety.py", "scripts/check_workflows.py",
                "scripts/test_check_workflows.py", ".public-safety/*", ".gitleaks.toml"]),
    ("guards", ["scripts/*", "features.yml"]),
    ("engine", ["sus/*", "tdlib/*", "app/src/*"]),
]
RUNS = {
    "docs": set(),
    "smoke": {"smoke"},
    "manual": set(),
    "plumbing": {"unit", "checks"},
    "builder": {"build"},
    "tests": {"unit"},
    "safety": set(),
    "guards": {"checks"},
    "engine": {"unit", "checks", "build"},
    "native": {"checks", "build"},
}
MINIFIED = ["*.pro", "gradle/*"]


def area(path: str) -> str:
    for name, patterns in RULES:
        if any(fnmatch.fnmatchcase(path, p) for p in patterns):
            return name
    return "native"


def plan(event: str, changed: list[str] | None, minified: bool = False) -> tuple[dict, list[str]]:
    """What to run and why. `changed` is None when there is no usable base."""
    if event == "schedule":
        return {"unit": True, "checks": True, "build": False, "minified": True, "smoke": False}, ["nightly"]
    if changed is None:
        out = {k: True for k in KEYS}
        out["minified"] = minified
        out["smoke"] = event == "pull_request"
        return out, ["no base to compare with: everything"]
    out = {k: False for k in KEYS}
    why = []
    for p in changed:
        a = area(p)
        runs = set(RUNS[a])
        if any(fnmatch.fnmatchcase(p, m) for m in MINIFIED):
            runs.add("minified")
        new = [k for k in KEYS if k in runs and not out[k]]
        for k in new:
            out[k] = True
        if new:
            why.append(f"{p} ({a}): {', '.join(new)}")
    if event != "pull_request":
        out["smoke"] = False      # a push's smoke is the publish gate, after its build
    out["minified"] = out["minified"] or minified
    return out, why


def _git(*args: str) -> str:
    return subprocess.run(["git", "-C", ROOT, *args], capture_output=True, text=True, check=True).stdout


def changed_files(base: str, head: str) -> list[str] | None:
    if not base or set(base) == {"0"}:
        return None
    try:
        return [p for p in _git("diff", "--name-only", f"{base}...{head}").splitlines() if p]
    except subprocess.CalledProcessError as e:
        print(f"ci-changes: cannot compare with {base} ({e.stderr.strip()}): everything runs", file=sys.stderr)
        return None


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--event", required=True)
    ap.add_argument("--base", default="")
    ap.add_argument("--head", default="HEAD")
    ap.add_argument("--minified", action="store_true")
    ap.add_argument("--summary")
    a = ap.parse_args(argv)
    changed = None if a.event == "schedule" else changed_files(a.base, a.head)
    out, why = plan(a.event, changed, a.minified)
    for k in KEYS:
        print(f"{k}={'true' if out[k] else 'false'}")
    if a.summary:
        with open(a.summary, "a", encoding="utf-8") as f:
            f.write("### What runs\n\n")
            f.write("| job | runs |\n|---|---|\n")
            for k in KEYS:
                f.write(f"| {k} | {'yes' if out[k] else 'no'} |\n")
            n = "all" if changed is None else len(changed)
            f.write(f"\nChanged files: {n}. Why:\n\n")
            for line in why[:40] or ["nothing but the safety guards"]:
                f.write(f"- {line}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
