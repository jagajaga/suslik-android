"""Tests for drafts.py (CI's draft releases) and for the workflows that use it.

python3 .github/scripts/test_drafts.py
"""
import datetime
import os
import re
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
WORKFLOWS = os.path.join(HERE, "..", "workflows")
sys.path.insert(0, HERE)
import drafts  # noqa: E402

NOW = datetime.datetime(2026, 12, 5, 18, 0, tzinfo=datetime.timezone.utc)


def rel(name, hours_old, draft=True, tag=None, assets=1, body="a" * 40, rid=None):
    created = (NOW - datetime.timedelta(hours=hours_old)).strftime("%Y-%m-%dT%H:%M:%SZ")
    return {"id": rid or abs(hash((name, hours_old))), "name": name, "tag_name": tag or name, "draft": draft,
            "created_at": created, "body": body,
            "assets": [{"id": 7 + i, "name": "suslik-emulator.apk", "state": "uploaded"} for i in range(assets)]}


def names(doomed):
    return sorted(r["name"] for r, _ in doomed)


def workflow(name):
    with open(os.path.join(WORKFLOWS, name), encoding="utf-8") as f:
        return f.read()


def step(text, title):
    """The text of the step named `title`, up to the next step."""
    i = text.index(f"- name: {title}")
    indent = len(text[:i].rsplit("\n", 1)[1])
    nxt = re.compile(r"\n {%d}- " % indent).search(text, i + 1)
    return text[i:nxt.start() if nxt else len(text)]


class Slug(unittest.TestCase):
    def test_like_tr(self):
        self.assertEqual(drafts.slug("fix/ui-truth.time_2"), "fix-ui-truth-time-2")

    def test_branch_of(self):
        slugs = {"fix-a", "fix-a-b"}
        self.assertEqual(drafts.branch_of("emulator-apk-fix-a", slugs), "fix-a")
        self.assertEqual(drafts.branch_of("emulator-apk-fix-a-b", slugs), "fix-a-b")
        self.assertEqual(drafts.branch_of("captures-fix-a-b-shots", slugs), "fix-a-b")
        self.assertEqual(drafts.branch_of("captures-fix-a", slugs), "fix-a")
        self.assertIsNone(drafts.branch_of("emulator-apk-fix-a-c", slugs))
        self.assertIsNone(drafts.branch_of("v2.1.5", slugs))


class Cleanup(unittest.TestCase):
    def test_old_ci_drafts_go(self):
        rs = [rel("emulator-apk-fix-x", 30), rel("captures-fix-x-shots", 25), rel("emulator-apk-fix-y", 2)]
        self.assertEqual(names(drafts.to_delete(rs, set(), NOW)), ["captures-fix-x-shots", "emulator-apk-fix-x"])

    def test_releases_are_never_touched(self):
        rs = [rel("Suslik 2.1.101", 99, draft=False, tag="v2.1.101"), rel("v2.1.102", 99, tag="v2.1.102"),
              rel("emulator-apk-old", 99, draft=False), rel("Suslik 2.1.103", 99, tag="v2.1.103"),
              rel("emulator-apk-x", 99, tag="v2.1.104")]
        self.assertEqual(drafts.to_delete(rs, set(), NOW), [])
        self.assertEqual(drafts.to_delete(rs, set(), NOW, branch="x"), [])

    def test_spike_and_main_are_kept(self):
        rs = [rel("emulator-apk-spike", 99), rel("emulator-apk-main", 99), rel("captures-spike-ml11", 99)]
        self.assertEqual(drafts.to_delete(rs, set(), NOW), [])

    def test_busy_branch_is_kept(self):
        rs = [rel("emulator-apk-fix-ui-truth-time", 30), rel("captures-fix-ui-truth-time-arc", 30),
              rel("emulator-apk-other", 30)]
        self.assertEqual(names(drafts.to_delete(rs, {"fix/ui-truth.time"}, NOW)), ["emulator-apk-other"])

    def test_deleted_branch_goes_at_once(self):
        rs = [rel("emulator-apk-fix-x", 1), rel("captures-fix-x-a", 1), rel("emulator-apk-fix-x-y", 1)]
        self.assertEqual(names(drafts.to_delete(rs, set(), NOW, branch="fix/x")), ["captures-fix-x-a", "emulator-apk-fix-x"])

    def test_max_age(self):
        rs = [rel("emulator-apk-a", 5)]
        self.assertEqual(len(drafts.to_delete(rs, set(), NOW, max_age_hours=4)), 1)
        self.assertEqual(drafts.to_delete(rs, set(), NOW, max_age_hours=6), [])


class FindAsset(unittest.TestCase):
    def test_found(self):
        self.assertEqual(drafts.find_asset([rel("emulator-apk-spike", 1)], "emulator-apk-spike", "a" * 40), (7, None))

    def test_empty_draft_says_so(self):
        # 2026-12-05: the upload got HTTP 500, the draft stayed empty and the gate died on a bare curl 404.
        aid, err = drafts.find_asset([rel("emulator-apk-spike", 1, assets=0)], "emulator-apk-spike", "a" * 40)
        self.assertIsNone(aid)
        self.assertIn("has no APK", err)

    def test_other_commit(self):
        aid, err = drafts.find_asset([rel("emulator-apk-spike", 1, body="b" * 40)], "emulator-apk-spike", "a" * 40)
        self.assertIsNone(aid)
        self.assertIn("not " + "a" * 40, err)

    def test_missing(self):
        self.assertIn("no draft release", drafts.find_asset([], "emulator-apk-spike")[1])

    def test_newest_of_several(self):
        rs = [rel("emulator-apk-b", 5, body="old", rid=1), rel("emulator-apk-b", 1, body="new", rid=2)]
        rs[1]["assets"][0]["id"] = 99
        self.assertEqual(drafts.find_asset(rs, "emulator-apk-b", "new"), (99, None))


class Workflows(unittest.TestCase):
    """The gate of a push reads the APK its own run built; the drafts go through drafts.py."""

    def test_push_gate_reads_its_own_build(self):
        ci = workflow("ci.yml")
        get = step(ci, "The APK this run built (a push)")
        self.assertIn("if: github.event_name == 'push'", get)
        self.assertIn("uses: actions/download-artifact@", get)
        self.assertIn("name: built-apk", get)
        b = workflow("android-builder.yml")
        up = step(b, "The APK for ci.yml's gate (this run's artifact)")
        self.assertIn("if: inputs.called", up)
        self.assertIn("name: built-apk", up)
        self.assertNotIn("continue-on-error", up)

    def test_pull_request_gate_reads_the_draft_through_drafts_py(self):
        apk = step(workflow("ci.yml"), "The APK to check")
        self.assertIn("drafts.py asset", apk)
        self.assertIn("github.event_name != 'push'", apk)

    def test_builder_uploads_through_drafts_py(self):
        hand = step(workflow("android-builder.yml"), "Hand the APK to the emulator workflow")
        self.assertIn("drafts.py put", hand)
        self.assertNotIn("per_page=30", hand)

    def test_emulator_reads_through_drafts_py(self):
        self.assertIn("drafts.py asset", step(workflow("emulator.yml"), "The branch's APK"))

    def test_cleanup_workflow(self):
        w = workflow("drafts.yml")
        self.assertIn("schedule:", w)
        self.assertIn("delete:", w)
        self.assertIn("drafts.py cleanup", w)
        self.assertIn("actions: read", w)
        self.assertIn("contents: write", w)


if __name__ == "__main__":
    unittest.main()
