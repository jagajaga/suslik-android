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
OWN_PR = ("github.repository_owner == 'jagajaga' && (github.event_name != 'pull_request' || "
          "github.event.pull_request.head.repo.full_name == github.repository)")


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

    def test_a_guard_opened_up_by_an_or_fails(self):
        self.assertEqual(self.run_on(lambda s: s.replace(GUARD, GUARD + "true || ", 1)).returncode, 1)

    def run_extra(self, cond, labels="[self-hosted, suslik-linux]"):
        job = f"\n  extra:\n    runs-on: {labels}\n    if: {cond}\n    steps:\n      - run: true\n"
        return self.run_on(lambda s: s.rstrip("\n") + "\n" + job, "ci.yml")

    def test_a_job_for_this_repositorys_pull_requests_passes(self):
        r = self.run_extra(OWN_PR + " && needs.changes.outputs.unit == 'true'")
        self.assertEqual(r.returncode, 0, r.stdout)
        self.assertEqual(self.run_extra(OWN_PR).returncode, 0)
        self.assertEqual(self.run_extra(OWN_PR + " && always()").returncode, 0)

    def test_a_pull_request_guard_without_the_fork_check_fails(self):
        self.assertEqual(self.run_extra("github.repository_owner == 'jagajaga'").returncode, 1)
        weaker = OWN_PR.replace("github.event.pull_request.head.repo.full_name == github.repository",
                                "github.event.pull_request.head.repo.full_name != ''")
        self.assertEqual(self.run_extra(weaker).returncode, 1)
        self.assertEqual(self.run_extra("always() && " + OWN_PR).returncode, 1)
        self.assertEqual(self.run_extra(OWN_PR + " && always() || true").returncode, 1)
        self.assertEqual(self.run_extra(OWN_PR + " || true").returncode, 1)

    def test_a_new_self_hosted_job_without_the_guard_fails(self):
        job = "\n  extra:\n    runs-on: [self-hosted, suslik-linux]\n    steps:\n      - run: true\n"
        self.assertEqual(self.run_on(lambda s: s.rstrip("\n") + "\n" + job, "ci.yml").returncode, 1)

    # Secrets: named only, and only for this repository's own runs (never a fork's pull request).
    NAMED = ("    secrets:\n      KEYSTORE_BASE64: ${{ secrets.KEYSTORE_BASE64 }}\n"
             "      KEYSTORE_PASSWORD: ${{ secrets.KEYSTORE_PASSWORD }}\n"
             "      GOOGLE_SERVICES_JSON_BASE64: ${{ secrets.GOOGLE_SERVICES_JSON_BASE64 }}\n"
             "      SUSLIK_SERVER: ${{ secrets.SUSLIK_SERVER }}\n")
    BUILD_GUARD = "if: github.repository_owner == 'jagajaga' && github.event_name != 'pull_request' && github.event_name != 'schedule'"

    def test_secrets_inherit_fails(self):
        r = self.run_on(lambda s: s.replace(self.NAMED, "    secrets: inherit\n", 1), "ci.yml")
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertIn("secrets: inherit", r.stdout)

    def test_the_whole_secrets_context_fails(self):
        for expr in ("${{ toJSON(secrets) }}", "${{ secrets[matrix.name] }}", "${{ secrets[format('K{0}', 1)] }}"):
            r = self.run_on(lambda s: s.replace("${{ secrets.SUSLIK_SERVER }}", expr, 1), "ci.yml")
            self.assertEqual(r.returncode, 1, expr + r.stdout)

    def test_a_reusable_call_without_the_guard_fails(self):
        r = self.run_on(lambda s: s.replace(self.BUILD_GUARD, "if: github.event_name != 'pull_request' && github.event_name != 'schedule'", 1), "ci.yml")
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertIn("'build'", r.stdout)

    def test_a_hosted_job_reading_a_secret_without_the_guard_fails(self):
        job = "\n  extra:\n    runs-on: ubuntu-latest\n    steps:\n      - run: true\n        env:\n          K: ${{ secrets['KEYSTORE_PASSWORD'] }}\n"
        self.assertEqual(self.run_on(lambda s: s.rstrip("\n") + "\n" + job, "ci.yml").returncode, 1)
        guarded = job.replace("    steps:", "    if: " + OWN_PR + "\n    steps:")
        self.assertEqual(self.run_on(lambda s: s.rstrip("\n") + "\n" + guarded, "ci.yml").returncode, 0)
        token_only = job.replace("secrets['KEYSTORE_PASSWORD']", "secrets.GITHUB_TOKEN")
        self.assertEqual(self.run_on(lambda s: s.rstrip("\n") + "\n" + token_only, "ci.yml").returncode, 0)

    # Emulators: each job in its runner's own slot (port, adb server, AVD), never the action's shared defaults.
    def test_an_emulator_step_without_its_slot_port_or_avd_fails(self):
        for wf in ("ci.yml", "emulator.yml"):
            for line in ("          emulator-port: ${{ steps.slot.outputs.port }}\n",
                         "          avd-name: ${{ steps.slot.outputs.avd }}\n"):
                r = self.run_on(lambda s: s.replace(line, "", 1), wf)
                self.assertEqual(r.returncode, 1, wf + line + r.stdout)
            r = self.run_on(lambda s: s.replace("${{ steps.slot.outputs.port }}", "5554", 1), wf)
            self.assertEqual(r.returncode, 1, wf + r.stdout)

    def test_an_emulator_job_without_the_slot_step_fails(self):
        for wf in ("ci.yml", "emulator.yml"):
            r = self.run_on(lambda s: s.replace("        run: bash .github/scripts/emulator-slot.sh\n", "        run: true\n", 1), wf)
            self.assertEqual(r.returncode, 1, wf + r.stdout)
            self.assertIn("emulator-slot.sh", r.stdout)

    def test_a_new_emulator_job_on_the_defaults_fails(self):
        job = ("\n  extra:\n    runs-on: ubuntu-latest\n    steps:\n      - uses: reactivecircus/android-emulator-runner@v2\n"
               "        with:\n          api-level: 34\n          script: true\n")
        r = self.run_on(lambda s: s.rstrip("\n") + "\n" + job, "ci.yml")
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertIn("'extra'", r.stdout)


if __name__ == "__main__":
    unittest.main()
