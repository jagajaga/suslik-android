#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""scripts/ci-changes.py: what each kind of change runs.  python3 scripts/test_ci_changes.py"""
import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ci_changes", os.path.join(HERE, "ci-changes.py"))
cc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cc)


def runs(files, event="pull_request", minified=False):
    out, _ = cc.plan(event, files, minified)
    return {k for k, v in out.items() if v}


class Plan(unittest.TestCase):
    def test_docs_only_runs_nothing_but_the_guards_run_elsewhere(self):
        self.assertEqual(runs(["README.md", "docs/GUIDE.md", "app/src/main/README.md", "images/x.png"]), set())

    def test_app_code_runs_unit_tests_guards_and_the_build(self):
        self.assertEqual(runs(["app/src/main/java/org/thunderdog/challegram/ui/X.java"]), {"unit", "checks", "build"})

    def test_the_engine_runs_the_same(self):
        self.assertEqual(runs(["sus/src/main/java/me/jagajaga/suslik/core/SusEngine.java"]), {"unit", "checks", "build"})
        self.assertEqual(runs(["tdlib/src/main/java/org/drinkless/tdlib/TdApi.java"]), {"unit", "checks", "build"})
        # The engine tests compile meetingsync's plain Java (UploadOwner), so a change there runs them.
        self.assertEqual(runs(["meetingsync/core/src/main/java/me/jagajaga/meetingsync/UploadOwner.java"]), {"unit", "checks", "build"})

    def test_native_code_builds_without_the_engine_tests(self):
        self.assertEqual(runs(["app/jni/video.cpp"]), {"checks", "build"})
        self.assertEqual(runs(["buildSrc/src/main/kotlin/tgx/gradle/task/BuildFfmpegTask.kt"]), {"checks", "build"})
        self.assertEqual(runs(["vkryl/core"]), {"checks", "build"})

    def test_r8_rules_and_versions_also_build_minified(self):
        self.assertEqual(runs(["app/proguard-rules.pro"]), {"checks", "build", "minified"})
        self.assertEqual(runs(["gradle/libs.versions.toml"]), {"checks", "build", "minified"})

    def test_workflow_changes_run_what_they_move(self):
        self.assertEqual(runs([".github/workflows/ci.yml"]), {"unit", "checks"})
        self.assertEqual(runs([".github/workflows/android-builder.yml"]), {"build"})
        self.assertEqual(runs([".github/workflows/emulator.yml"]), set())
        self.assertEqual(runs([".github/scripts/smoke.sh"]), {"smoke"})

    def test_guard_and_safety_files(self):
        self.assertEqual(runs(["scripts/check-native.sh", "features.yml"]), {"checks"})
        self.assertEqual(runs(["scripts/check_workflows.py", ".gitleaks.toml"]), set())
        self.assertEqual(runs(["scripts/engine-tests.sh"]), {"unit"})

    def test_a_push_never_runs_the_pull_request_smoke(self):
        self.assertEqual(runs([".github/scripts/smoke.sh", "app/src/main/x.kt"], event="push"), {"unit", "checks", "build"})

    def test_no_base_runs_everything_but_minified(self):
        self.assertEqual(runs(None, event="push"), {"unit", "checks", "build"})
        self.assertEqual(runs(None, event="pull_request"), {"unit", "checks", "build", "smoke"})
        self.assertEqual(runs(None, event="workflow_dispatch", minified=True), {"unit", "checks", "build", "minified"})

    def test_nightly(self):
        self.assertEqual(runs(["app/src/x.kt"], event="schedule"), {"unit", "checks", "minified"})

    def test_an_unknown_file_builds(self):
        self.assertIn("build", runs(["something-new.txt"]))

    def test_every_area_has_a_rule(self):
        for name, _ in cc.RULES:
            self.assertIn(name, cc.RUNS)
        self.assertIn("native", cc.RUNS)


if __name__ == "__main__":
    unittest.main()
