#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Guards for the `release` job in .github/workflows/ci.yml (the gated APK as a GitHub prerelease, the upstream
channel), for promote.yml (a prerelease made stable) and for scripts/next-version.sh (the next version number).
  python3 scripts/test_release_job.py"""
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
CI = os.path.join(HERE, "..", ".github", "workflows", "ci.yml")
CERT = os.path.join(HERE, "..", ".github", "release-cert.sha256")
DIGEST = os.path.join(HERE, "apk-signer-digest.sh")
TAG_CHECK = os.path.join(HERE, "release-tag-check.sh")
NEXT_VERSION = os.path.join(HERE, "next-version.sh")
PROMOTE = os.path.join(HERE, "..", ".github", "workflows", "promote.yml")
SHA = "a" * 40
OTHER = "b" * 40
NOT_FOUND = (1, '{"message":"Not Found","status":"404"}', "gh: Not Found (HTTP 404)")
# What `gh api` does for a fake: FAKE_GH maps "repos/o/r/<path>" to [status, stdout, stderr]; a path not in it is a 404.
FAKE_GH = """import json, os, sys
answers = json.loads(os.environ["FAKE_GH"])
rc, out, err = answers.get(sys.argv[2], %r)
sys.stdout.write(out + ("\\n" if out else ""))
sys.stderr.write(err + ("\\n" if err else ""))
sys.exit(rc)
""" % (list(NOT_FOUND),)
D1 = "91d030232d27cfcb7fc09a59cf5a2a6e9c5c5d77175279c71ed5f04ec210bde6"
D2 = "00" * 32


def digest(out):
    return subprocess.run([DIGEST], input=out, capture_output=True, text=True)


def tag_check(answers):
    """Runs release-tag-check.sh v2.1.5 SHA against a fake gh answering `answers` ({path: (rc, out, err)})."""
    with tempfile.TemporaryDirectory() as d:
        fake = os.path.join(d, "fake_gh.py")
        with open(fake, "w", encoding="utf-8") as f:
            f.write(FAKE_GH)
        env = dict(os.environ, GITHUB_REPOSITORY="o/r", GH=f"{sys.executable} -I {fake}",
                   FAKE_GH=json.dumps({f"repos/o/r/{k}": list(v) for k, v in answers.items()}))
        return subprocess.run([TAG_CHECK, "v2.1.5", SHA], capture_output=True, text=True, env=env)


# What `curl ... -o FILE -w '%{http_code}' URL` does for a fake: FAKE_CURL maps a URL's path and query (after the API
# root) to [status, body]; a URL not in it is a 404.
FAKE_CURL = """import json, os, sys
answers = json.loads(os.environ["FAKE_CURL"])
args = sys.argv[1:]
out, url = args[args.index("-o") + 1], args[-1]
code, body = answers.get(url.replace("https://api.test/", "", 1), [404, '{"message":"Not Found"}'])
open(out, "w").write(body)
sys.stdout.write(str(code))
"""


def next_version(answers, token="t", app="android"):
    """Runs next-version.sh <app> against a fake curl answering `answers` ({path?query: (status, json)})."""
    with tempfile.TemporaryDirectory() as d:
        fake = os.path.join(d, "fake_curl.py")
        with open(fake, "w", encoding="utf-8") as f:
            f.write(FAKE_CURL)
        env = dict(os.environ, GITHUB_REPOSITORY="o/r", GITHUB_TOKEN=token, GITHUB_API_URL="https://api.test",
                   CURL=f"{sys.executable} -I {fake}",
                   FAKE_CURL=json.dumps({k: [v[0], json.dumps(v[1]) if not isinstance(v[1], str) else v[1]] for k, v in answers.items()}))
        if not token:
            env.pop("GITHUB_TOKEN")
        return subprocess.run(["sh", NEXT_VERSION, app], capture_output=True, text=True, env=env)


def rel(tag, draft=False, pre=False):
    return {"tag_name": tag, "draft": draft, "prerelease": pre}


RELEASES = "repos/o/r/releases?per_page=100&page=1"
TAGS = "repos/o/r/git/matching-refs/tags/v"


def block(name):
    """The text of the top-level job `name:` (two-space indent), up to the next job."""
    with open(CI, encoding="utf-8") as f:
        lines = f.read().split("\n")
    start = next((i for i, l in enumerate(lines) if l == f"  {name}:"), None)
    if start is None:
        raise AssertionError(f"job block {name!r} not found in ci.yml")
    end = len(lines)
    for i in range(start + 1, len(lines)):
        if re.match(r"  \S", lines[i]) or re.match(r"\S", lines[i]):
            end = i
            break
    return "\n".join(lines[start:end])


class ReleaseJob(unittest.TestCase):
    def test_release_runs_after_the_gate_on_pushes_only(self):
        job = block("release")
        self.assertIn("needs: gate", job)
        self.assertIn("github.event_name == 'push'", job)
        self.assertIn("needs.gate.result == 'success'", job)
        self.assertIn("runs-on: [self-hosted, suslik-linux]", job)
        self.assertIn("!cancelled()", job)

    def test_release_runs_past_skipped_ancestors(self):
        # Without a status function GitHub adds an implicit success() over every ancestor, and the gate runs after
        # skipped ones (branch-build), so the job would be skipped even when the gate passed.
        self.assertIn("!cancelled() && github.event_name == 'push'", block("release"))

    def test_rerun_completes_missing_assets(self):
        job = block("release")
        self.assertIn('[ "$have" = "SHA256SUMS,suslik.apk,update.json" ]', job)
        self.assertIn('gh release upload "$tag" suslik.apk SHA256SUMS update.json --clobber', job)

    def test_stable_asset_name_and_prerelease_never_latest(self):
        # Every CI build is upstream (a prerelease); only promote.yml makes one stable (latest).
        job = block("release")
        self.assertIn('gh release create "$tag" suslik.apk SHA256SUMS update.json ', job)
        self.assertIn("--prerelease --latest=false", job)
        self.assertIsNone(re.search(r"--latest(?!=false)", job), "the release job must never mark a release latest")
        self.assertNotIn("--prerelease=false", job)
        self.assertIn("release-cert.sha256", job)
        self.assertIn("is marked latest; only promote.yml makes a release stable", job)

    def test_no_workflow_but_promote_marks_a_release_latest(self):
        wf = os.path.join(HERE, "..", ".github", "workflows")
        for name in sorted(os.listdir(wf)):
            if name == "promote.yml":
                continue
            with open(os.path.join(wf, name), encoding="utf-8") as f:
                text = f.read()
            self.assertIsNone(re.search(r"--latest(?!=false)|make_latest:\s*['\"]?true|--prerelease=false", text),
                              f"{name} makes a release stable; only promote.yml does")

    def test_promote_flips_an_existing_release_without_rebuilding(self):
        with open(PROMOTE, encoding="utf-8") as f:
            text = f.read()
        self.assertIn("workflow_dispatch:", text)
        self.assertIn("      tag:", text)
        self.assertIn('gh release edit "$tag" --prerelease=false --latest', text)
        self.assertIn("if: github.repository_owner == 'jagajaga' && github.event_name != 'pull_request'", text)
        self.assertIn("runs-on: [self-hosted, suslik-linux]", text)
        self.assertIn("group: github-release", text)   # never at the same time as ci.yml's release job
        self.assertIn("contents: write", text)
        for word in ("gradlew", "upload", "gh release create", "actions/checkout"):
            self.assertNotIn(word, text)
        # refusals: a draft, a missing release, an older one; the default skips drafts and takes prereleases only
        self.assertIn("is a draft", text)
        self.assertIn("no release $tag", text)
        self.assertIn("is older than the stable release", text)
        self.assertIn("select(.draft | not) | select(.prerelease)", text)
        # the input reaches the script only through the environment, never pasted into it
        self.assertNotRegex(text.split("run: |", 1)[1], r"\$\{\{")

    def test_next_version_counts_prereleases(self):
        r = next_version({RELEASES: (200, [rel("v2.1.95"), rel("v2.1.97", pre=True), rel("v2.1.99", draft=True),
                                           rel("emulator-apk-spike", draft=True), rel("captures-x", pre=True)]),
                          TAGS: (200, [{"ref": "refs/tags/v2.1.96"}])})
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.98"), r.stderr)

    def test_next_version_counts_a_bare_tag(self):
        r = next_version({RELEASES: (200, [rel("v2.1.95")]), TAGS: (200, [{"ref": "refs/tags/v2.1.120"}, {"ref": "refs/tags/v2.1.9x"}])})
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.121"), r.stderr)

    def test_next_version_compares_numbers_not_text(self):
        r = next_version({RELEASES: (200, [rel("v2.1.9"), rel("v2.1.10", pre=True)]), TAGS: (404, {"message": "Not Found"})})
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.11"), r.stderr)

    def test_next_version_never_below_the_version_file(self):
        with open(os.path.join(HERE, "..", "VERSION"), encoding="utf-8") as f:
            base = f.read().strip()
        r = next_version({RELEASES: (200, []), TAGS: (404, "")})
        self.assertEqual((r.returncode, r.stdout.strip()), (0, base), r.stderr)
        r = next_version({}, token="")
        self.assertEqual((r.returncode, r.stdout.strip()), (0, base), r.stderr)

    def test_next_version_reads_every_page(self):
        page1 = [rel("v1.0.%d" % i) for i in range(100)]
        r = next_version({RELEASES: (200, page1), "repos/o/r/releases?per_page=100&page=2": (200, [rel("v2.1.150", pre=True)]),
                          TAGS: (200, [])})
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.151"), r.stderr)

    def test_next_version_fails_loudly(self):
        for answers in ({RELEASES: (500, "{}"), TAGS: (200, [])}, {RELEASES: (200, []), TAGS: (502, "{}")}):
            r = next_version(answers)
            self.assertNotEqual(r.returncode, 0, r.stdout)
            self.assertEqual(r.stdout, "")

    def test_no_secret_but_the_github_token(self):
        self.assertEqual(re.findall(r"secrets\.(\w+)", block("release")), ["GITHUB_TOKEN"])

    def test_verdict_requires_release_on_push(self):
        v = block("verdict")
        self.assertRegex(v, r"needs: \[[^\]]*\brelease\b")
        self.assertIn('"release"', v)

    def test_signature_checks_are_in_the_release_job(self):
        # Only that the checks are there; the digest script's own behaviour is tested below.
        job = block("release")
        self.assertIn("is not signed with the release key", job)
        self.assertIn("application-debuggable", job)

    def test_release_job_checks_the_tag_with_the_script_before_creating(self):
        job = block("release")
        self.assertIn('state=$(scripts/release-tag-check.sh "$tag" "$GITHUB_SHA") || exit 1', job)
        self.assertLess(job.index("scripts/release-tag-check.sh"), job.index("gh release create \"$tag\""))
        self.assertNotIn("2>/dev/null", job)  # no API call whose failure reads as "not there"

    def test_releases_run_one_at_a_time(self):
        job = block("release")
        self.assertRegex(job, r"concurrency:\n\s+group: github-release\n\s+cancel-in-progress: false")

    def test_tag_check_nothing_there_is_new(self):
        r = tag_check({})
        self.assertEqual((r.returncode, r.stdout), (0, "new\n"), r.stderr)

    def test_tag_check_released_from_this_commit_is_a_rerun(self):
        r = tag_check({"releases/tags/v2.1.5": (0, SHA, "")})
        self.assertEqual((r.returncode, r.stdout), (0, "rerun\n"), r.stderr)

    def test_tag_check_released_from_another_commit_fails(self):
        r = tag_check({"releases/tags/v2.1.5": (0, OTHER, "")})
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("already released from another commit", r.stderr)

    def test_tag_check_bare_tag_at_this_commit_is_new(self):
        r = tag_check({"git/ref/tags/v2.1.5": (0, f"commit {SHA}", "")})
        self.assertEqual((r.returncode, r.stdout), (0, "new\n"), r.stderr)

    def test_tag_check_bare_tag_at_another_commit_fails(self):
        for answers in ({"git/ref/tags/v2.1.5": (0, f"commit {OTHER}", "")},
                        {"git/ref/tags/v2.1.5": (0, "tag 1234", ""), "git/tags/1234": (0, OTHER, "")}):
            r = tag_check(answers)
            self.assertNotEqual(r.returncode, 0, answers)
            self.assertIn("points at " + OTHER, r.stderr)

    def test_tag_check_annotated_tag_at_this_commit_is_new(self):
        r = tag_check({"git/ref/tags/v2.1.5": (0, "tag 1234", ""), "git/tags/1234": (0, SHA, "")})
        self.assertEqual((r.returncode, r.stdout), (0, "new\n"), r.stderr)

    def test_tag_check_fails_loudly_on_any_api_error_but_a_404(self):
        # R13: an API error used to read as "no tag", so a bare tag at another commit could take the release.
        errors = [(1, '{"message":"Server Error"}', "gh: Server Error (HTTP 502)"),
                  (1, '{"message":"API rate limit exceeded"}', "gh: API rate limit exceeded (HTTP 403)"),
                  (1, "", "error connecting to api.github.com")]
        for e in errors:
            for answers in ({"releases/tags/v2.1.5": e},
                            {"git/ref/tags/v2.1.5": e},
                            {"git/ref/tags/v2.1.5": (0, "tag 1234", ""), "git/tags/1234": e},
                            {"git/ref/tags/v2.1.5": (0, "tag 1234", "")}):  # the tag object itself is gone: a 404 there
                r = tag_check(answers)
                self.assertNotEqual(r.returncode, 0, (e, answers))
                self.assertEqual(r.stdout, "", (e, answers))
                self.assertIn("::error::", r.stderr, (e, answers))

    def test_checkout_keeps_no_credentials_and_digest_is_reported(self):
        job = block("release")
        self.assertIn("persist-credentials: false", job)
        self.assertIn("signer digest: ${got", job)
        self.assertNotIn("Signer #1 certificate:", job)  # never apksigner's subject

    def test_release_job_reads_the_digest_with_the_script(self):
        self.assertIn("scripts/apk-signer-digest.sh", block("release"))

    def test_digest_of_a_v3_only_apk(self):
        # apksigner 37 on the release APK (v3 only, minSdk 33): no "Signer #1" lines.
        r = digest(f"V3.0 Signer: certificate DN: CN=Suslik, O=Example\n"
                   f"V3.0 Signer: certificate SHA-256 digest: {D1}\n"
                   f"V3.0 Signer: certificate SHA-1 digest: bef9f2310d80518d57041af06acce4ab881020a8\n")
        self.assertEqual((r.returncode, r.stdout), (0, D1 + "\n"))

    def test_digest_of_a_v2_apk(self):
        r = digest(f"Signer #1 certificate DN: CN=Suslik\nSigner #1 certificate SHA-256 digest: {D1}\n")
        self.assertEqual((r.returncode, r.stdout), (0, D1 + "\n"))

    def test_digest_fails_without_exactly_one_certificate(self):
        for out in ("", "Verifies\n", f"Signer #1 certificate SHA-256 digest: {D1}\nSigner #2 certificate SHA-256 digest: {D2}\n",
                    f"V3.0 Signer: certificate SHA-256 digest: {D1}\nV3.1 Signer: certificate SHA-256 digest: {D2}\n",
                    f"Source Stamp Signer: certificate SHA-256 digest: {D1}\n"):
            r = digest(out)
            self.assertNotEqual(r.returncode, 0, out)
            self.assertEqual(r.stdout, "", out)

    def test_update_json_is_made_from_the_verified_apk_with_the_full_history(self):
        job = block("release")
        self.assertIn('scripts/release-notes.py --update-json suslik.apk --version-code "$code" --version-name "$name" > update.json', job)
        self.assertLess(job.index("is not signed with the release key"), job.index("--update-json"))
        self.assertIn("fetch-depth: 0", job)

    def test_ci_publishes_only_to_github_releases(self):
        # Every Suslik server fetches the latest release itself: no workflow posts the APK to a server, and none
        # names the old publish secrets.
        wf = os.path.join(HERE, "..", ".github", "workflows")
        for name in sorted(os.listdir(wf)):
            with open(os.path.join(wf, name), encoding="utf-8") as f:
                text = f.read()
            for word in ("SUSLIK_SERVER", "SUSLIK_PUBLISH_TOKEN", "/api/v1/app/publish"):
                self.assertIsNone(re.search(re.escape(word) + r"\b", text), f"{name} names {word}")
        with open(CI, encoding="utf-8") as f:
            self.assertNotRegex(f.read(), r"(?m)^  publish:$")

    def test_verdict_does_not_wait_for_a_publish_job(self):
        self.assertNotIn("publish", block("verdict"))

    def test_certificate_digest_is_one_lowercase_hex_line(self):
        with open(CERT, encoding="utf-8") as f:
            self.assertRegex(f.read(), r"\A[0-9a-f]{64}\n\Z")

    def test_safety_job_runs_this_guard(self):
        self.assertIn("scripts/test_release_job.py", block("safety"))


if __name__ == "__main__":
    unittest.main()
