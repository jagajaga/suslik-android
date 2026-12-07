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
    on one line, followed by nothing or by ` && ` and more conditions (those only make it stricter);
  - every job that calls a reusable workflow (job-level `uses:`) or reads a secret other than GITHUB_TOKEN
    carries the same guard, wherever it runs: a fork's pull request never reaches a secret;
  - no workflow hands over all secrets at once: `secrets: inherit`, `toJSON(secrets)` or a computed
    `secrets[...]` index (any of them can name every secret). A called workflow declares the secrets it reads
    under `workflow_call: secrets:` and the caller passes those by name. (jagajaga/suslik's
    scripts/check_workflows.py, run on release day against this repository, rejects them too.)
  - every reactivecircus/android-emulator-runner step runs in this runner's own emulator slot: the job has a step
    `id: slot` that runs .github/scripts/emulator-slot.sh, and the emulator step takes `emulator-port` and
    `avd-name` from it. With the action's defaults the CI host's runners shared port 5554, one adb server and one
    AVD, and overlapping jobs drove each other's emulator.

Usage: check_workflows.py [DIR]   (default .github/workflows)
"""
import os
import re
import sys

# The whole `secrets` context inside a `${{ }}` expression: `toJSON(secrets)`, or an index that is not a quoted
# literal (`secrets[matrix.name]`), which can name any secret. Same pattern as jagajaga/suslik's guard.
EXPRESSION = re.compile(r"\$\{\{(.*?)\}\}", re.DOTALL)
WHOLE_SECRETS = re.compile(r"\bsecrets\b(?!\s*\.|\s*\[\s*'[^']*'\s*\]|\s*\[\s*\"[^\"]*\"\s*\])", re.IGNORECASE)
INHERIT = re.compile(r"^\s*secrets\s*:\s*['\"]?inherit['\"]?\s*$")
# A named secret read: `secrets.X` or `secrets['X']`; GITHUB_TOKEN is the run's own token (read-only for a fork).
SECRET_READ = re.compile(r"\bsecrets\s*(?:\.\s*([A-Za-z_][\w-]*)|\[\s*['\"]([^'\"]+)['\"]\s*\])")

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
        cur[1]["_body"] = cur[1].get("_body", "") + line + "\n"
        m = re.match(r"^ {4}([\w-]+):\s*(.*)$", line)
        if m:
            key, value = m.group(1), m.group(2)
            cur[1][key] = value
            cur[1]["_last"] = key
        elif indent > 4 and cur[1].get("_last") in ("runs-on", "if"):
            k = cur[1]["_last"]
            cur[1][k] = (cur[1][k] + " " + line.strip()).strip()
    return found


EMULATOR_STEP = re.compile(r"^(\s*)-?\s*uses:\s*reactivecircus/android-emulator-runner@")
SLOT_STEP = re.compile(r"^\s*id:\s*slot\s*\n\s*run:\s*bash \.github/scripts/emulator-slot\.sh\s*$", re.MULTILINE)
SLOT_INPUTS = ("emulator-port: ${{ steps.slot.outputs.port }}", "avd-name: ${{ steps.slot.outputs.avd }}")


def emulator_errors(path, name, body):
    """The job's emulator steps take their port and AVD from its emulator-slot.sh step."""
    errors, lines = [], body.splitlines()
    for i, line in enumerate(lines):
        if not EMULATOR_STEP.match(line):
            continue
        # The step: up to the next line at a step's indent that starts another step (`- `).
        step_indent = len(line) - len(line.lstrip()) - (0 if line.lstrip().startswith("-") else 2)
        step = []
        for nxt in lines[i + 1:]:
            ind = len(nxt) - len(nxt.lstrip())
            if ind <= step_indent and nxt.lstrip().startswith("- "):
                break
            step.append(nxt.strip())
        for want in SLOT_INPUTS:
            if want not in step:
                errors.append(f"{path}: job '{name}': the emulator step needs `{want}` (its own emulator slot)")
        if not SLOT_STEP.search(body):
            errors.append(f"{path}: job '{name}': runs an emulator without a step `id: slot` running "
                          f"`bash .github/scripts/emulator-slot.sh`")
    return errors


# The CI build server's disk is shared with other tenants and filled on 7 Dec (jagajaga/suslik): a container, image or
# volume a workflow makes there carries the label suslik.ci=<run id> (a cleanup by it can touch nothing of anyone
# else's) and is removed by the job itself (--rm, or `docker compose down -v`). This repository's workflows make none
# today; the first one must say how it is cleaned up.
DOCKER_MAKES = re.compile(r"(?<![\w-])docker\s+(?:run|build|create|volume\s+create)\b|\bcompose\b[^\n]*\bup\b")


def docker_errors(path, code):
    errors = []
    joined = re.sub(r"\\\n\s*", " ", "\n".join(code))
    for line in joined.splitlines():
        if not DOCKER_MAKES.search(line):
            continue
        if "suslik.ci" not in line:
            errors.append(f"{path}: `{line.strip()[:80]}` makes something on the shared daemon without the label suslik.ci=<run id>")
        if re.search(r"docker\s+run\b", line) and "--rm" not in line:
            errors.append(f"{path}: `{line.strip()[:80]}` runs a container without --rm")
        if re.search(r"\bcompose\b.*\bup\b", line) and "down -v" not in joined:
            errors.append(f"{path}: `{line.strip()[:80]}` brings a stack up that no `docker compose down -v` takes down")
    return errors


def check(path):
    with open(path, encoding="utf-8") as f:
        text = f.read()
    lines = text.splitlines()
    errors = []
    code = [strip_comment(l) for l in lines]
    if re.search(r"\bpull_request_target\b", "\n".join(code)):
        errors.append(f"{path}: uses pull_request_target")
    for no, line in enumerate(code, 1):
        if INHERIT.match(line):
            errors.append(f"{path}:{no}: `secrets: inherit` passes every secret; pass the ones needed by name")
        elif any(WHOLE_SECRETS.search(x) for x in EXPRESSION.findall(line)):
            errors.append(f"{path}:{no}: reads the whole `secrets` context; read each secret by name")
    for name, keys, no in jobs(lines):
        why = []
        if "self-hosted" in keys.get("runs-on", ""):
            why.append("self-hosted")
        if "uses" in keys:
            why.append("calls a reusable workflow")
        if any((a or b) != "GITHUB_TOKEN" for a, b in SECRET_READ.findall(keys.get("_body", ""))):
            why.append("reads secrets")
        if why and not guarded(keys.get("if", "")):
            errors.append(f"{path}:{no}: job '{name}' ({', '.join(why)}) needs an `if:` starting with "
                          f"`{NO_PR}` or `{OWN_PR}`")
        errors += emulator_errors(path, name, keys.get("_body", ""))
    errors += docker_errors(path, code)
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
