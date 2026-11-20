#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Mutants for scripts/check_workflows.py: each unsafe change to a real workflow must fail it.
  python3 scripts/test_check_workflows.py"""
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
WORKFLOWS = os.path.join(HERE, "..", ".github", "workflows")
BUILDER = "android-builder.yml"
GUARD = "github.repository_owner == 'jagajaga' && github.event_name != 'pull_request' && "


class Mutants(unittest.TestCase):
    def run_on(self, edit=None, name=BUILDER):
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)
        for f in os.listdir(WORKFLOWS):
            shutil.copy(os.path.join(WORKFLOWS, f), d)
        if edit:
            p = os.path.join(d, name)
            with open(p, encoding="utf-8") as f:
                s = f.read()
            t = edit(s)
            self.assertNotEqual(s, t, "the mutant changed nothing")
            with open(p, "w", encoding="utf-8") as f:
                f.write(t)
        return subprocess.run([sys.executable, os.path.join(HERE, "check_workflows.py"), d], capture_output=True, text=True)

    def test_the_real_workflows_pass(self):
        r = self.run_on()
        self.assertEqual(r.returncode, 0, r.stdout)

    def test_pull_request_target_fails(self):
        self.assertEqual(self.run_on(lambda s: s.replace("on:\n  push:\n", "on:\n  pull_request_target:\n  push:\n")).returncode, 1)

    def test_a_missing_guard_fails(self):
        self.assertEqual(self.run_on(lambda s: s.replace(GUARD, "", 1)).returncode, 1)

    def test_a_weaker_guard_fails(self):
        self.assertEqual(self.run_on(lambda s: s.replace(GUARD, "github.repository_owner == 'jagajaga' && ", 1)).returncode, 1)

    def test_a_new_self_hosted_job_without_the_guard_fails(self):
        job = "\n  extra:\n    runs-on: [self-hosted, suslik-builder-mac]\n    steps:\n      - run: true\n"
        self.assertEqual(self.run_on(lambda s: s.rstrip("\n") + "\n" + job, "android.yml").returncode, 1)


if __name__ == "__main__":
    unittest.main()
