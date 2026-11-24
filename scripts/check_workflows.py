#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fail when a GitHub workflow could run untrusted code on the owner's own machines.

Rules (no dependencies; reads the YAML by indentation, which is all these files need):
  - no workflow uses `pull_request_target`;
  - every job whose `runs-on` names `self-hosted` has a job-level `if:` that starts with one of
        github.repository_owner == 'jagajaga' && github.event_name != 'pull_request'
            (the build server, which keeps its workspace and the keystore: pushes and manual runs only)
        github.repository_owner == 'jagajaga' && (github.event_name != 'pull_request' ||
            github.event.pull_request.head.repo.full_name == github.repository)
            (the CI runners: also a pull request from a branch of this repository, never a fork's)
    on one line, followed by nothing or by ` && ` and more conditions (those only make it stricter).

Usage: check_workflows.py [DIR]   (default .github/workflows)
"""
import os
import re
import sys

NO_PR = "github.repository_owner == 'jagajaga' && github.event_name != 'pull_request'"
OWN_PR = ("github.repository_owner == 'jagajaga' && (github.event_name != 'pull_request' || "
          "github.event.pull_request.head.repo.full_name == github.repository)")


def guarded(cond):
    """True when the `if:` text starts with one of the guards and adds only `&&` terms after it."""
    cond = re.sub(r"^[>|][-+]?\s*", "", cond.strip())
    if len(cond) > 1 and cond[0] == cond[-1] and cond[0] in "'\"":
        cond = cond[1:-1]
    cond = re.sub(r"^\$\{\{\s*(.*?)\s*\}\}$", r"\1", cond)
    for g in (NO_PR, OWN_PR):
        if cond == g:
            return True
        if cond.startswith(g + " && "):
            # `GUARD && a || b` is `(GUARD && a) || b`: an `||` outside parentheses opens it up again.
            depth, rest = 0, cond[len(g):]
            for i, ch in enumerate(rest):
                depth += {"(": 1, ")": -1}.get(ch, 0)
                if depth < 0 or (depth == 0 and rest.startswith("||", i)):
                    return False
            return depth == 0
    return False


def strip_comment(line):
    out, quote = [], None
    for ch in line:
        if quote:
            if ch == quote:
                quote = None
        elif ch in "'\"":
            quote = ch
        elif ch == "#":
            break
        out.append(ch)
    return "".join(out).rstrip()


def jobs(lines):
    """[(name, {key: value-text}, first line number)] of the top-level `jobs:` map."""
    found, inside, cur = [], False, None
    for no, raw in enumerate(lines, 1):
        line = strip_comment(raw)
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip())
        if indent == 0:
            inside = line.startswith("jobs:")
            cur = None
            continue
        if not inside:
            continue
        if indent == 2 and line.strip().endswith(":"):
            cur = (line.strip()[:-1], {}, no)
            found.append(cur)
            continue
        if cur is None:
            continue
        m = re.match(r"^ {4}([\w-]+):\s*(.*)$", line)
        if m:
            key, value = m.group(1), m.group(2)
            cur[1][key] = value
            cur[1]["_last"] = key
        elif indent > 4 and cur[1].get("_last") in ("runs-on", "if"):
            k = cur[1]["_last"]
            cur[1][k] = (cur[1][k] + " " + line.strip()).strip()
    return found


def check(path):
    with open(path, encoding="utf-8") as f:
        text = f.read()
    lines = text.splitlines()
    errors = []
    if re.search(r"\bpull_request_target\b", "\n".join(strip_comment(l) for l in lines)):
        errors.append(f"{path}: uses pull_request_target")
    for name, keys, no in jobs(lines):
        if "self-hosted" not in keys.get("runs-on", ""):
            continue
        if not guarded(keys.get("if", "")):
            errors.append(f"{path}:{no}: self-hosted job '{name}' needs an `if:` starting with "
                          f"`{NO_PR}` or `{OWN_PR}`")
    return errors


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else ".github/workflows"
    errors = []
    for fn in sorted(os.listdir(root)):
        if fn.endswith((".yml", ".yaml")):
            errors += check(os.path.join(root, fn))
    for e in errors:
        print(e)
    if errors:
        return 1
    print("workflows: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
