#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Mutants for scripts/check_workflows.py: each unsafe change to a real workflow must fail it. And what the emulator
slot scripts that check requires do before an emulator is touched (fake port tables, adb and emulator only).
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

    # a container on the shared build server: labelled suslik.ci and removed by the job (--rm, compose down -v)
    def test_a_docker_run_without_the_label_or_rm_fails_and_with_both_passes(self):
        step = "      - run: docker run{} alpine:3 true\n"
        def add(flags):
            return lambda s: s.replace("    steps:\n", "    steps:\n" + step.format(flags), 1)
        self.assertEqual(self.run_on(add(" --rm")).returncode, 1)
        self.assertEqual(self.run_on(add(' --label "suslik.ci=$GITHUB_RUN_ID"')).returncode, 1)
        self.assertEqual(self.run_on(add(' --rm --label "suslik.ci=$GITHUB_RUN_ID"')).returncode, 0)

    def test_a_compose_stack_nothing_takes_down_fails(self):
        up = "      - run: docker compose -p ci-$GITHUB_RUN_ID --label suslik.ci=x up -d\n"
        self.assertEqual(self.run_on(lambda s: s.replace("    steps:\n", "    steps:\n" + up, 1)).returncode, 1)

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
             "      GOOGLE_SERVICES_JSON_BASE64: ${{ secrets.GOOGLE_SERVICES_JSON_BASE64 }}\n")
    BUILD_GUARD = "if: github.repository_owner == 'jagajaga' && github.event_name != 'pull_request' && github.event_name != 'schedule'"

    def test_secrets_inherit_fails(self):
        r = self.run_on(lambda s: s.replace(self.NAMED, "    secrets: inherit\n", 1), "ci.yml")
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertIn("secrets: inherit", r.stdout)

    def test_the_whole_secrets_context_fails(self):
        for expr in ("${{ toJSON(secrets) }}", "${{ secrets[matrix.name] }}", "${{ secrets[format('K{0}', 1)] }}"):
            r = self.run_on(lambda s: s.replace("${{ secrets.GOOGLE_SERVICES_JSON_BASE64 }}", expr, 1), "ci.yml")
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


SCRIPTS = os.path.join(HERE, "..", ".github", "scripts")
HEAD4 = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
HEAD6 = "  sl  local_address                         remote_address                        st tx_queue rx_queue\n"
# Stand-ins, first on PATH. cat answers /proc/net/* from $FAKE/<table> (no such file: it fails; with a <table>.fail
# beside it: it fails after printing the table); the rest is real.
FAKE_CAT = """#!/bin/bash
case "$1" in /proc/net/*)
  /bin/cat "$FAKE/${1##*/}" || exit 1
  [ ! -e "$FAKE/${1##*/}.fail" ] || exit 1
  exit 0 ;;
esac
exec /bin/cat "$@"
"""
# adb and emulator only write down how they were called; the AVD's name is $FAKE_AVD.
FAKE_TOOL = """#!/bin/bash
echo "${0##*/} $*" >> "$FAKE/calls"
case "$*" in
  "shell cut -d. -f1 /proc/uptime") echo 100 ;;
  "emu avd name") [ -z "$FAKE_AVD" ] || printf '%s\\r\\nOK\\r\\n' "$FAKE_AVD" ;;
  "emu avd snapshot save default_boot") echo OK ;;
  "emu avd snapshot list") echo default_boot ;;
esac
"""


# Local addresses as the kernel prints them.
ANY4, ANY6 = "0" * 8, "0" * 32
LOOPBACK4 = "0100007F"                            # 127.0.0.1
LOOPBACK6 = "00000000000000000000000001000000"    # ::1
MAPPED = "0000000000000000FFFF00000100007F"       # ::ffff:127.0.0.1


def row(port, address=ANY4, state="0A"):
    remote = "0" * len(address)
    return f"   0: {address}:{port:04X} {remote}:0000 {state} 00000000:00000000 00:00000000 00000000  1001        0 1 1\n"


class Fakes(unittest.TestCase):
    """A temporary folder with the stand-ins; nothing here opens a port or reaches a real adb or emulator."""
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d)
        os.mkdir(self.path("bin"))
        self.search = self.path("bin") + ":/usr/bin:/bin"
        for name, text in (("cat", FAKE_CAT), ("adb", FAKE_TOOL), ("emulator", FAKE_TOOL), ("sleep", "#!/bin/bash\n")):
            self.write("bin/" + name, text)
            os.chmod(self.path("bin/" + name), 0o755)
        # A temporary folder that cannot run files (noexec) would leave the real tools next on PATH: no script runs.
        for name in ("cat", "adb", "emulator", "sleep"):
            self.assertEqual(shutil.which(name, path=self.search), self.path("bin/" + name))

    def path(self, name):
        return os.path.join(self.d, name)

    def write(self, name, text):
        with open(self.path(name), "w", encoding="utf-8") as f:
            f.write(text)

    def read(self, name):
        if not os.path.exists(self.path(name)):
            return ""
        with open(self.path(name), encoding="utf-8") as f:
            return f.read()

    def script(self, name, **env):
        env = dict({"PATH": self.search, "HOME": self.d, "FAKE": self.d,
                    "GITHUB_ENV": self.path("env"), "GITHUB_OUTPUT": self.path("out")}, **env)
        return subprocess.run(["bash", os.path.join(SCRIPTS, name)], capture_output=True, text=True, env=env, timeout=10)


class EmulatorSlot(Fakes):
    def slot(self, runner="host-suslik-android-3", tcp="", tcp6=""):
        for name, head, rows in (("tcp", HEAD4, tcp), ("tcp6", HEAD6, tcp6)):
            if rows is not None:
                self.write(name, rows if rows.startswith("raw:") else head + rows)
        r = self.script("emulator-slot.sh", RUNNER_NAME=runner)
        self.assertEqual(self.read("calls"), "", "it ran adb or an emulator")
        self.assertNotRegex((r.stdout + r.stderr).lower(), r"\b(clear|safe)\b")
        return r

    def stops(self, says, **kw):
        r = self.slot(**kw)
        self.assertEqual(r.returncode, 1, r.stdout + r.stderr)
        self.assertIn("::error::", r.stdout)
        self.assertIn(says, r.stdout)
        self.assertEqual(self.read("env") + self.read("out"), "", "a stopped job got a slot")

    def test_a_numbered_runner_gets_its_slot_as_before(self):
        r = self.slot()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(self.read("out"), "port=5560\navd=suslik-slot3\nsnapshot=none\n")
        self.assertTrue(self.read("env").startswith(
            "ANDROID_SERIAL=emulator-5560\nANDROID_ADB_SERVER_PORT=15040\nSUSLIK_AVD=suslik-slot3\n"), self.read("env"))

    def test_the_first_and_last_slots_pass(self):
        for n in (1, 15):
            self.assertEqual(self.slot(runner=f"host-suslik-android-{n}").returncode, 0, n)

    def test_no_slot_number_stops(self):
        for runner in ("", "host", "host-android-0", "host-android-00", "host-android-16", "host-" + "9" * 30,
                       "host-android-01", "host-android-08", "host-android-010", "host-android-015"):
            self.stops("no slot number", runner=runner)

    def test_a_listener_on_either_port_over_ipv4_or_ipv6_stops(self):
        for port in (5560, 5561):
            self.stops("already listens", tcp=row(port))
            self.stops("already listens", tcp6=row(port, ANY6))
            self.stops("already listens", tcp=row(22) + row(port) + row(80))
        self.stops("an earlier job of ours left behind", tcp=row(5560))

    def test_a_loopback_or_mapped_listener_stops_but_not_on_the_adb_server_port(self):
        listeners = (("tcp", LOOPBACK4), ("tcp6", LOOPBACK6), ("tcp6", MAPPED))
        for table, address in listeners:
            for port in (5560, 5561):
                self.stops("already listens", **{table: row(port, address)})
        for table, address in listeners:      # last: a job that passes writes its slot, which stops() checks for
            r = self.slot(**{table: row(15040, address)})
            self.assertEqual(r.returncode, 0, address + r.stdout + r.stderr)

    def test_idle_adb_servers_neighbours_and_unfinished_connections_never_stop(self):
        others = row(15038) + row(15040) + row(5037) + row(5559) + row(5562)
        r = self.slot(tcp=others + row(5560, state="06") + row(5561, state="01"), tcp6=row(15040, ANY6))
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def test_a_table_that_cannot_be_read_stops(self):
        for name in ("tcp", "tcp6"):
            self.stops("cannot read", **{name: "raw:"})
            self.write(name, "")
            self.stops("cannot read", **{name: None})
            os.remove(self.path(name))
            self.stops("cannot read", **{name: None})
        self.stops("cannot read", tcp="garbage\n")
        self.stops("cannot read", tcp=row(5560)[:20] + "\n")

    def test_a_read_that_fails_after_good_rows_stops(self):
        rows = {"tcp": row(22), "tcp6": row(22, ANY6)}
        for name in rows:
            self.write(name + ".fail", "")
            self.stops("cannot read", **rows)
            os.remove(self.path(name + ".fail"))
        # The same rows pass when both reads succeed: only the failed read stopped it.
        r = self.slot(**rows)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)


class EmulatorSnapshot(Fakes):
    READS = ["adb shell cut -d. -f1 /proc/uptime", "adb emu avd name"]

    def snapshot(self, **env):
        self.write("suslik-snapshot.ok", "old")
        self.write("calls", "")
        r = self.script("emulator-snapshot.sh", SUSLIK_AVD_DIR=self.d, SUSLIK_SNAPSHOT_STAMP="new", **env)
        return r, self.read("calls").splitlines()

    def test_the_expected_emulator_is_saved_after_the_name_check(self):
        r, calls = self.snapshot(SUSLIK_AVD="suslik-slot3", FAKE_AVD="suslik-slot3")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(calls[:2], self.READS)
        self.assertIn("adb emu avd snapshot save default_boot", calls)
        self.assertEqual(self.read("suslik-snapshot.ok"), "new")

    def test_another_or_unnamed_emulator_fails_and_is_not_changed(self):
        for want, got in (("suslik-slot3", "suslik-slot4"), ("suslik-slot3", "suslik-slot33"), ("suslik-slot3", ""),
                          ("suslik-slot3", "foreign-avd"), ("", "suslik-slot3"), ("", "")):
            r, calls = self.snapshot(SUSLIK_AVD=want, FAKE_AVD=got)
            self.assertEqual(r.returncode, 1, (want, got))
            self.assertIn("::error::", r.stdout)
            self.assertEqual(calls, self.READS, (want, got))
            self.assertEqual(self.read("suslik-snapshot.ok"), "old")
            if got and got != want:
                self.assertNotIn(got, r.stdout + r.stderr)


if __name__ == "__main__":
    unittest.main()
