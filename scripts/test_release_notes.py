#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""scripts/release-notes.py: the Changelog paragraphs of an app release, and its update.json.
  python3 scripts/test_release_notes.py"""
import importlib.util
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "release-notes.py")
spec = importlib.util.spec_from_file_location("release_notes", SCRIPT)
rn = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rn)


class Paragraphs(unittest.TestCase):
    def test_one_line(self):
        self.assertEqual(rn.paragraphs("feat(x): y\n\nBody.\n\nChangelog: Chats open faster.\n"), ["Chats open faster."])

    def test_none_is_skipped(self):
        for v in ("none", "None", "none.", " NONE "):
            self.assertEqual(rn.paragraphs("ci: z\n\nChangelog: " + v + "\n"), [])

    def test_continues_until_a_blank_line(self):
        msg = "fix: a\n\nChangelog: Voice notes no longer\n  cut off the last second\nwhen the screen turns off.\n\nNot this.\n"
        self.assertEqual(rn.paragraphs(msg), ["Voice notes no longer cut off the last second when the screen turns off."])

    def test_russian_untouched(self):
        msg = "feat: b\n\nChangelog: Ответы приходят быстрее — «даже ночью»\nи без ошибок ё.\n"
        self.assertEqual(rn.paragraphs(msg), ["Ответы приходят быстрее — «даже ночью» и без ошибок ё."])

    def test_two_paragraphs_and_no_changelog(self):
        msg = "x\n\nChangelog: One\nChangelog: Two\n"
        self.assertEqual(rn.paragraphs(msg), ["One", "Two"])
        self.assertEqual(rn.paragraphs("x\n\nNo changelog here.\nChangelog-Security: not this one\n"), [])

    def test_clip(self):
        self.assertEqual(len(rn.clip("a" * 500)), 300)
        self.assertEqual(rn.clip("short"), "short")


class FromGit(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.repo = self.tmp.name
        self.git("init", "-q", "-b", "main")

    def tearDown(self):
        self.tmp.cleanup()

    def git(self, *args, env=None):
        e = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@example.com",
                 GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@example.com",
                 GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1", **(env or {}))
        return subprocess.run(["git", "-C", self.repo, *args], check=True, capture_output=True, text=True, env=e).stdout

    def commit(self, message, date=None):
        env = {"GIT_AUTHOR_DATE": date, "GIT_COMMITTER_DATE": date} if date else None
        self.git("commit", "-q", "--allow-empty", "-m", message, env=env)

    def run_script(self, *args):
        r = subprocess.run([sys.executable, SCRIPT, "--repo", self.repo, *args], capture_output=True, text=True, encoding="utf-8")
        self.assertEqual(r.returncode, 0, r.stderr)
        return r.stdout.strip()

    def test_since_the_previous_tag_newest_first(self):
        self.commit("feat: old\n\nChangelog: Before the tag")
        self.git("tag", "v2.1.87")
        self.commit("feat: a\n\nChangelog: First\ncontinued")
        self.commit("ci: b\n\nChangelog: none")
        self.commit("fix: c\n\nChangelog: Голосовые не обрываются")
        self.commit("fix: d\n\nChangelog: First continued")  # a repeat
        self.assertEqual(json.loads(self.run_script()), ["First continued", "Голосовые не обрываются"])

    def test_a_tagged_head_counts_from_the_tag_before_it(self):
        self.commit("feat: old\n\nChangelog: Old")
        self.git("tag", "v2.1.87")
        self.commit("feat: new\n\nChangelog: New")
        self.git("tag", "v2.1.88")  # a re-run of the job after the release tagged this commit
        self.assertEqual(json.loads(self.run_script()), ["New"])

    def test_exp_counts_from_its_own_previous_release(self):
        # Suslik Exp (the experimental branch): since its previous exp- release, whatever upstream released in between
        self.commit("feat: old\n\nChangelog: Before the exp release")
        self.git("tag", "exp-2.1.90")
        self.commit("feat: a\n\nChangelog: Upstream feature")
        self.git("tag", "v2.1.91")
        self.commit("feat: b\n\nChangelog: Experimental feature")
        self.assertEqual(json.loads(self.run_script("--tags", "exp-[0-9]*")), ["Experimental feature", "Upstream feature"])
        self.assertEqual(json.loads(self.run_script()), ["Experimental feature"])  # Suslik's own: since v2.1.91

    def test_no_tag_falls_back_to_14_days(self):
        self.commit("feat: ancient\n\nChangelog: Too old", date="2000-01-01T00:00:00Z")
        self.commit("feat: recent\n\nChangelog: Recent")
        self.assertEqual(json.loads(self.run_script()), ["Recent"])

    def update_json(self, apk=b"apk bytes", code="123", name="1.2.3"):
        path = os.path.join(self.repo, "suslik.apk")
        with open(path, "wb") as f:
            f.write(apk)
        return self.run_script("--update-json", path, "--version-code", code, "--version-name", name)

    def test_update_json_has_exactly_the_shape_servers_read(self):
        self.commit("feat: a\n\nChangelog: Ответы & «тест»")
        out = self.update_json()
        self.assertNotIn("\n", out)
        self.assertEqual(json.loads(out), {"versionCode": 123, "versionName": "1.2.3",
                                           "sha256": hashlib.sha256(b"apk bytes").hexdigest(), "size": 9,
                                           "notes": ["Ответы & «тест»"]})
        self.assertEqual(list(json.loads(out)), ["versionCode", "versionName", "sha256", "size", "notes"])

    def test_update_json_without_notes_has_an_empty_list(self):
        self.commit("ci: b\n\nChangelog: none")
        self.git("tag", "v1.0.0")
        self.commit("ci: c\n\nChangelog: none")
        self.assertEqual(json.loads(self.update_json())["notes"], [])
        self.assertEqual(self.run_script(), "[]")

    def test_update_json_refuses_a_bad_version(self):
        self.commit("ci: c")
        path = os.path.join(self.repo, "suslik.apk")
        open(path, "wb").close()
        for args in (["--version-code", "1"], ["--version-name", "1.2.3"],
                     ["--version-code", "x", "--version-name", "1.2.3"], ["--version-code", "1", "--version-name", "1.2"]):
            r = subprocess.run([sys.executable, SCRIPT, "--repo", self.repo, "--update-json", path, *args],
                               capture_output=True, text=True)
            self.assertNotEqual(r.returncode, 0, args)
            self.assertEqual(r.stdout, "", args)

    def test_at_most_40(self):
        for i in range(45):
            self.commit(f"feat: {i}\n\nChangelog: Note {i}")
        out = json.loads(self.run_script())
        self.assertEqual(len(out), 40)
        self.assertEqual(out[0], "Note 44")


if __name__ == "__main__":
    unittest.main()
