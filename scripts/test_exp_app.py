#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Guards for Suslik Exp, the experimental branch's app: a separate app installed next to Suslik, with a feed of its own.

  - the build (-PsuslikApp=exp, app/build.gradle.kts): Suslik's application id + ".exp", the name "Suslik Exp", the
    EXP launcher icon (app/src/exp/res: the same file names and sizes as Suslik's, nothing else), and no fixed package;
  - CI (ci.yml): experimental builds Suslik Exp and only the job release-exp releases it, as the prerelease
    exp-<version>, never latest, with suslik-exp.apk, update-exp.json and SHA256SUMS and never Suslik's suslik.apk or
    update.json (which stable and upstream servers read); Suslik's job never releases from experimental;
  - promote.yml never makes an exp- release stable (run here against a fake gh);
  - next-version.sh android-exp counts the exp- releases too, and Suslik's numbers never count them;
  - experimental-sync.yml merges spike into experimental, never with a force push, and only in this repository.
  python3 scripts/test_exp_app.py"""
import json
import os
import re
import struct
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import test_release_job as trj  # noqa: E402  (its ci.yml job reader and fake curl)

WF = os.path.join(ROOT, ".github", "workflows")
EXP_RES = os.path.join(ROOT, "app", "src", "exp", "res")
MAIN_RES = os.path.join(ROOT, "app", "src", "main", "res")
EXP_ID, EXP_NAME = "me.jagajaga.suslik.exp", "Suslik Exp"
ASSETS = ("suslik-exp.apk", "update-exp.json", "SHA256SUMS")
# Suslik's own asset names, as a word (suslik-exp.apk and update-exp.json are not them)
SUSLIK_ASSET = re.compile(r"(?<![\w.-])(suslik\.apk|update\.json)(?![\w-])")


def read(*path):
    with open(os.path.join(ROOT, *path), encoding="utf-8") as f:
        return f.read()


def code(text):
    """The text without its comment lines (what runs)."""
    return "\n".join(l for l in text.splitlines() if not l.lstrip().startswith("#"))


def publish_problems(job):
    """Why the release-exp job text could publish something an experimental server must not see, or a stable or
    upstream server could take; empty when it is right."""
    out = []
    run = code(job)
    for m in SUSLIK_ASSET.finditer(run):
        out.append(f"names Suslik's {m.group(1)}: an exp release never carries it")
    creates = re.findall(r'gh release (?:create|upload) "\$tag" ([^\n\\]*)', run)
    if not creates:
        out.append("creates no release")
    for c in creates:
        files = [w for w in c.split() if not w.startswith("-")][:3]
        if sorted(files) != sorted(ASSETS):
            out.append(f"publishes {files}, not exactly {list(ASSETS)}")
    if 'tag="exp-$NAME"' not in run:
        out.append("the tag is not exp-<version>")
    if '--title "Suslik Exp $NAME"' not in run:
        out.append('the title is not "Suslik Exp <version>"')
    if "--prerelease --latest=false" not in run or re.search(r"--latest(?!=false)|--prerelease=false", run):
        out.append("not a prerelease, or marked latest")
    if "sha256sum suslik-exp.apk > SHA256SUMS" not in run:
        out.append("SHA256SUMS is not of suslik-exp.apk")
    if not re.search(r"--update-json suslik-exp\.apk [^\n>]*> update-exp\.json", run):
        out.append("update-exp.json is not made from suslik-exp.apk")
    if f"\"package: name='{EXP_ID}' \"" not in run:
        out.append(f"does not check the APK is {EXP_ID}")
    return out


class Release(unittest.TestCase):
    def test_release_exp_publishes_only_exp_names(self):
        self.assertEqual(publish_problems(trj.block("release-exp")), [])

    def test_mutants_of_the_publish_step_fail(self):
        job = trj.block("release-exp")
        create = 'gh release create "$tag" suslik-exp.apk SHA256SUMS update-exp.json'
        self.assertIn(create, job)
        for mutant in (job.replace(create, 'gh release create "$tag" suslik.apk SHA256SUMS update.json'),
                       job.replace(create, create + " update.json"),
                       job.replace("> update-exp.json", "> update.json"),
                       job.replace('mv gated/* suslik-exp.apk', 'mv gated/* suslik-exp.apk && cp suslik-exp.apk suslik.apk'),
                       job.replace('tag="exp-$NAME"', 'tag="v$NAME"'),
                       job.replace("--prerelease --latest=false", "--prerelease"),
                       job.replace("--latest=false", "--latest"),
                       job.replace(f"name='{EXP_ID}' ", "name='me.jagajaga.suslik' ")):
            self.assertNotEqual(mutant, job)
            self.assertTrue(publish_problems(mutant), mutant[-400:])

    def test_release_exp_runs_on_experimental_after_the_gate(self):
        job = trj.block("release-exp")
        self.assertIn("needs: gate", job)
        self.assertIn("github.ref == 'refs/heads/experimental' && needs.gate.result == 'success'", job)
        self.assertIn("!cancelled() && (github.event_name == 'push' || github.event_name == 'workflow_dispatch')", job)
        self.assertRegex(job, r"concurrency:\n\s+group: github-release\n\s+cancel-in-progress: false")
        self.assertIn("is not signed with the release key", job)
        self.assertIn("--tags 'exp-[0-9]*'", job)   # its notes count from its own previous release
        self.assertEqual(re.findall(r"secrets\.(\w+)", job), ["GITHUB_TOKEN"])
        self.assertIn('[ "$info" = "true SHA256SUMS,suslik-exp.apk,update-exp.json" ]', job)
        self.assertIn("is marked latest; a Suslik Exp release never is", job)

    def test_suslik_release_never_runs_on_experimental_and_checks_its_id(self):
        job = trj.block("release")
        self.assertIn("needs.gate.result == 'success' && github.ref != 'refs/heads/experimental'", job)
        self.assertIn("\"package: name='me.jagajaga.suslik' \"", job)

    def test_no_other_job_publishes_exp_names_or_tags(self):
        ci = read(".github", "workflows", "ci.yml")
        for job in re.findall(r"(?m)^  ([\w-]+):$", ci.split("\njobs:\n", 1)[1]):
            if job != "release-exp":
                self.assertNotRegex(code(trj.block(job)), r"suslik-exp\.apk|update-exp\.json|exp-\$", job)

    def test_experimental_builds_and_gates_suslik_exp(self):
        ci = read(".github", "workflows", "ci.yml")
        self.assertIn("branches: [spike, main, experimental]", ci)
        self.assertIn("app: ${{ github.ref == 'refs/heads/experimental' && 'exp' || 'standard' }}", trj.block("build"))
        gate = trj.block("gate")
        self.assertIn("SUSLIK_PKG: ${{ github.ref == 'refs/heads/experimental' && 'me.jagajaga.suslik.exp' || 'me.jagajaga.suslik' }}", gate)
        self.assertIn("(github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/experimental' && needs.build.result == 'success')", gate)
        self.assertIn("PKG=${SUSLIK_PKG:-me.jagajaga.suslik}", read(".github", "scripts", "smoke.sh"))
        v = trj.block("verdict")
        self.assertRegex(v, r"needs: \[[^\]]*\brelease-exp\b")
        self.assertIn('"release-exp" if exp else "release"', v)

    def test_the_builder_builds_the_app_it_is_asked_for(self):
        b = read(".github", "workflows", "android-builder.yml")
        self.assertIn("branches-ignore: [spike, main, experimental]", b)  # experimental builds through ci.yml only
        self.assertIn('-PsuslikApp="$SUSLIK_APP" :app:assembleLatestRelease', b)
        self.assertIn('next-version.sh "$([ "$SUSLIK_APP" = exp ] && echo android-exp || echo android)"', b)
        self.assertIn('manifest_check.py apk "$(ls -t app/build/outputs/apk/latest/release/$APK_GLOB | head -1)" "$SUSLIK_APP"', b)
        self.assertNotIn("release/*.apk", b)   # Suslik's and Suslik Exp's APKs share the folder: always by name
        # every branch builds Suslik Exp too, and checks it is Suslik Exp
        self.assertIn("-PsuslikApp=exp :app:assembleLatestRelease", b)
        self.assertIn('manifest_check.py apk "$apk" exp', b)


class Promote(unittest.TestCase):
    """promote.yml's script, run against a fake gh: an exp- release is never made stable."""
    FAKE = r"""import json, os, sys
s = json.loads(os.environ["FAKE_STATE"]); a = sys.argv[1:]
log = open(os.environ["FAKE_LOG"], "a"); log.write(" ".join(a) + "\n"); log.close()
def latest():
    try: return open(os.environ["FAKE_LOG"] + ".latest").read()
    except OSError: return s.get("latest")
if a[0] == "api" and "/releases?" in a[1]:
    print("\n".join(r["tag"] for r in s["releases"] if r["pre"] and not r["draft"]))
elif a[0] == "api" and a[1].endswith("/releases/latest"):
    t = latest()
    if not t: sys.stderr.write("gh: Not Found (HTTP 404)\n"); sys.exit(1)
    print(t)
elif a[:2] == ["release", "view"]:
    r = next((r for r in s["releases"] if r["tag"] == a[2]), None)
    if r is None: sys.stderr.write("release not found\n"); sys.exit(1)
    print(" ".join(r["assets"]) if "assets" in a[a.index("--json") + 1] else f"{str(r['draft']).lower()} {str(r['pre']).lower()}")
elif a[:2] == ["release", "edit"]:
    open(os.environ["FAKE_LOG"] + ".latest", "w").write(a[2])
else:
    sys.exit(f"fake gh: {a}")
"""

    def promote(self, releases, tag="", latest=None):
        text = read(".github", "workflows", "promote.yml")
        script = text.split("        run: |\n", 1)[1]
        script = "\n".join(l[10:] for l in script.splitlines())
        with tempfile.TemporaryDirectory() as d:
            fake = os.path.join(d, "gh")
            with open(fake, "w", encoding="utf-8") as f:
                f.write(f"#!{sys.executable}\n" + self.FAKE)
            os.chmod(fake, 0o755)
            log = os.path.join(d, "log")
            env = dict(os.environ, PATH=d + os.pathsep + os.environ["PATH"], TAG=tag, GH_REPO="o/r", RUNNER_TEMP=d,
                       GITHUB_STEP_SUMMARY=os.path.join(d, "summary"), FAKE_LOG=log,
                       FAKE_STATE=json.dumps({"releases": releases, "latest": latest}))
            r = subprocess.run(["bash", "-c", script], capture_output=True, text=True, env=env)
            promoted = open(log + ".latest").read() if os.path.exists(log + ".latest") else None
        return r, promoted

    @staticmethod
    def rel(tag, pre=True, draft=False, assets=None):
        exp = tag.startswith("exp-")
        return {"tag": tag, "pre": pre, "draft": draft,
                "assets": assets if assets is not None else (list(ASSETS) if exp else ["suslik.apk", "update.json", "SHA256SUMS"])}

    def test_the_newest_prerelease_is_suslik_s_never_an_exp_one(self):
        r, promoted = self.promote([self.rel("exp-2.1.140"), self.rel("v2.1.130"), self.rel("v2.1.129"), self.rel("exp-2.1.141")])
        self.assertEqual((r.returncode, promoted), (0, "v2.1.130"), r.stdout + r.stderr)

    def test_only_exp_releases_promote_nothing(self):
        r, promoted = self.promote([self.rel("exp-2.1.140")])
        self.assertNotEqual(r.returncode, 0)
        self.assertIsNone(promoted)

    def test_an_exp_tag_by_hand_is_refused(self):
        r, promoted = self.promote([self.rel("exp-2.1.140"), self.rel("v2.1.130")], tag="exp-2.1.140")
        self.assertNotEqual(r.returncode, 0)
        self.assertIsNone(promoted)
        self.assertIn("is a Suslik Exp release", r.stdout)

    def test_a_v_tag_with_exp_files_is_refused(self):
        for assets in (list(ASSETS), ["suslik.apk", "update.json", "suslik-exp.apk"], ["SHA256SUMS", "suslik.apk"]):
            r, promoted = self.promote([self.rel("v2.1.130", assets=assets)], tag="v2.1.130")
            self.assertNotEqual(r.returncode, 0, assets)
            self.assertIsNone(promoted, assets)

    def test_suslik_s_release_is_still_promoted(self):
        r, promoted = self.promote([self.rel("v2.1.130", assets=["update.json", "SHA256SUMS", "suslik.apk"])], tag="v2.1.130", latest="v2.1.120")
        self.assertEqual((r.returncode, promoted), (0, "v2.1.130"), r.stdout + r.stderr)


class Version(unittest.TestCase):
    RELEASES = trj.RELEASES
    VTAGS = trj.TAGS
    EXPTAGS = "repos/o/r/git/matching-refs/tags/exp-"

    def test_exp_counts_its_own_and_suslik_s_releases(self):
        answers = {self.RELEASES: (200, [trj.rel("v2.1.130", pre=True), trj.rel("exp-2.1.133", pre=True)]),
                   self.VTAGS: (200, [{"ref": "refs/tags/v2.1.131"}]), self.EXPTAGS: (200, [{"ref": "refs/tags/exp-2.1.134"}])}
        r = trj.next_version(answers, app="android-exp")
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.135"), r.stderr)
        # Suslik's own numbers never count Suslik Exp's
        r = trj.next_version(answers)
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.132"), r.stderr)

    def test_exp_above_upstream_when_it_has_none_yet(self):
        r = trj.next_version({self.RELEASES: (200, [trj.rel("v2.1.130", pre=True)]), self.VTAGS: (200, []),
                              self.EXPTAGS: (404, {"message": "Not Found"})}, app="android-exp")
        self.assertEqual((r.returncode, r.stdout.strip()), (0, "2.1.131"), r.stderr)

    def test_exp_fails_loudly_when_its_tags_cannot_be_read(self):
        r = trj.next_version({self.RELEASES: (200, []), self.VTAGS: (200, []), self.EXPTAGS: (502, "{}")}, app="android-exp")
        self.assertNotEqual(r.returncode, 0)
        self.assertEqual(r.stdout, "")


def png_size(path):
    with open(path, "rb") as f:
        head = f.read(24)
    assert head[:8] == b"\x89PNG\r\n\x1a\n", path
    return struct.unpack(">II", head[16:24])


class Build(unittest.TestCase):
    def test_the_exp_app_is_its_own_app(self):
        g = read("app", "build.gradle.kts")
        self.assertIn('val appId = if (isExpApp) "${config.applicationId}.exp" else config.applicationId', g)
        self.assertIn('val appName = if (isExpApp) "${config.applicationName} Exp" else config.applicationName', g)
        self.assertIn('providers.gradleProperty("suslikApp")', g)
        self.assertIn("    applicationId = appId\n", g)
        self.assertIn('resValue("string", "AppName", appName)', g)
        self.assertIn('resValue("string", "legacy_account_type", "$appId.sync.account")', g)
        # Suslik Exp's resources only in its own build
        self.assertRegex(g, r'if \(isExpApp\) \{\n\s+buildTypes\.configureEach \{\n\s+sourceSets\.maybeCreate\(name\)\.res\.directories \+= "src/exp/res"')
        self.assertEqual([l.strip() for l in g.splitlines() if "src/exp/res" in l and not l.lstrip().startswith("//")],
                         ['sourceSets.maybeCreate(name).res.directories += "src/exp/res"'])
        # no fixed package anywhere in the build: everything follows appId
        self.assertNotIn('"me.jagajaga.suslik"', g)

    def test_the_manifest_has_no_fixed_authority(self):
        import manifest_check as mc
        self.assertEqual(mc.check_authorities(mc.ET.fromstring(read("app", "src", "main", "AndroidManifest.xml"))), [])

    def test_exp_icons_replace_suslik_s_one_for_one(self):
        # The same names and sizes as Suslik's, in every density Suslik has, and nothing else: they replace Suslik's
        # in the exp build, and no resource id changes between the two apps.
        names = ("suslik_icon_photo.png", "app_launcher.png", "app_launcher_round.png")
        dens = sorted(d for d in os.listdir(MAIN_RES) if re.fullmatch(r"mipmap-\w+dpi", d)
                      and all(os.path.exists(os.path.join(MAIN_RES, d, n)) for n in names))
        self.assertEqual(dens, ["mipmap-hdpi", "mipmap-mdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"])
        self.assertEqual(sorted(os.listdir(EXP_RES)), dens)
        for d in dens:
            self.assertEqual(sorted(os.listdir(os.path.join(EXP_RES, d))), sorted(names), d)
            for n in names:
                exp, main = os.path.join(EXP_RES, d, n), os.path.join(MAIN_RES, d, n)
                self.assertEqual(png_size(exp), png_size(main), f"{d}/{n}")
                with open(exp, "rb") as a, open(main, "rb") as b:
                    self.assertNotEqual(a.read(), b.read(), f"{d}/{n} is Suslik's own icon")
        # the adaptive icon draws the file Suslik Exp replaces
        for f in ("app_launcher.xml", "app_launcher_round.xml"):
            self.assertIn('android:drawable="@mipmap/suslik_icon_photo"', read("app", "src", "sinceOreo", "res", "mipmap-anydpi-v26", f))


class Sync(unittest.TestCase):
    def test_merges_spike_never_forced_in_this_repository_only(self):
        text = read(".github", "workflows", "experimental-sync.yml")
        run = code(text)
        self.assertIn("if: github.repository_owner == 'jagajaga' && github.event_name != 'pull_request' && "
                      "github.repository == 'jagajaga/suslik-android' && (github.event_name == 'schedule' || github.event_name == 'push' || "
                      "github.actor == 'jagajaga')", text)
        self.assertIn("git merge --no-edit", run)
        self.assertIn("origin/spike", run)
        pushes = [p.strip() for p in re.findall(r"(?m)^\s*git push[^\n]*", run)]
        self.assertEqual(pushes, ["git push origin HEAD:refs/heads/experimental"])
        self.assertNotRegex(run, r"--force|push -f|\+HEAD|\+refs|reset --hard|--force-with-lease")
        self.assertIn("gh workflow run ci.yml --ref experimental", run)
        self.assertIn("schedule:", text)
        self.assertIn("workflow_dispatch:", text)
        self.assertIn("gh issue create", run)

    def test_a_push_to_spike_syncs_but_waits_until_spike_has_waited(self):
        # GitHub's schedules fire hours late or not at all, so a push to spike keeps experimental going; a push merges
        # only once spike's oldest commit that experimental lacks is MIN_LAG_HOURS old (one Exp build a day, not one per
        # push), and a manual or scheduled run merges at once.
        text = read(".github", "workflows", "experimental-sync.yml")
        on = text.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertRegex(on, r"(?m)^  push:\n    branches: \[spike\]$")
        self.assertIn("MIN_LAG_HOURS: ${{ github.event_name == 'push' && '20' || '' }}", text)
        run = code(text)
        gate = run.index('if [ -n "$MIN_LAG_HOURS" ]')
        self.assertLess(run.index("git merge-base --is-ancestor origin/spike HEAD"), gate)
        self.assertLess(gate, run.index("git merge --no-edit"))
        self.assertIn("git log --reverse --format=%ct HEAD..origin/spike | head -1", run)
        self.assertIn('echo "result=waiting"', run)
        # waiting is not a merge: an open conflict issue stays open
        self.assertIn("if: steps.merge.outputs.result == 'merged' || steps.merge.outputs.result == 'current'", text)

    def test_safety_job_runs_this_guard(self):
        self.assertIn("scripts/test_exp_app.py", trj.block("safety"))


if __name__ == "__main__":
    unittest.main()
