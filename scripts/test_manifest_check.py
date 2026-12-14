#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""scripts/manifest_check.py on the real manifest, and on mutants of it that must fail.
python3 scripts/test_manifest_check.py"""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import manifest_check as mc  # noqa: E402

with open(mc.MANIFEST, encoding="utf-8") as f:
    REAL = f.read()
ALLOWED = mc.allowed_permissions()


def mutant(xml: str, before: str, insert: str) -> str:
    """The real manifest with `insert` put right before the first `before`."""
    assert before in xml, before
    return xml.replace(before, insert + before, 1)


SYNC_SERVICE = """
    <service android:name=".sync.SyncService" android:exported="true">
      <intent-filter><action android:name="android.content.SyncAdapter" /></intent-filter>
      <meta-data android:name="android.content.SyncAdapter" android:resource="@xml/syncadapter" />
    </service>
"""
AUTHENTICATOR = """
    <service android:name=".sync.StubAuthenticatorService" android:exported="false">
      <intent-filter><action android:name="android.accounts.AccountAuthenticator" /></intent-filter>
    </service>
"""
SYNCABLE = """
    <provider android:name=".sync.StubProvider" android:authorities="x.sync.provider" android:exported="false" android:syncable="true" />
"""


class Source(unittest.TestCase):
    def test_the_manifest_passes(self):
        self.assertEqual(mc.check_source(REAL, ALLOWED), [])

    def test_mutant_sync_adapter_fails(self):
        p = mc.check_source(mutant(REAL, "</application>", SYNC_SERVICE), ALLOWED)
        self.assertTrue(any("android.content.SyncAdapter" in x for x in p), p)

    def test_mutant_account_authenticator_fails(self):
        p = mc.check_source(mutant(REAL, "</application>", AUTHENTICATOR), ALLOWED)
        self.assertTrue(any("android.accounts.AccountAuthenticator" in x for x in p), p)

    def test_mutant_exported_legacy_authenticator_fails(self):
        name = 'android:name="me.jagajaga.suslik.legacy.LegacyAccount$Service"\n      android:exported="false"'
        self.assertIn(name, REAL, "LegacyAccount's authenticator is declared, not exported")
        p = mc.check_source(REAL.replace(name, name.replace('"false"', '"true"')), ALLOWED)
        self.assertTrue(any("LegacyAccount" in x and "AccountAuthenticator" in x for x in p), p)

    def test_mutant_syncable_provider_fails(self):
        p = mc.check_source(mutant(REAL, "</application>", SYNCABLE), ALLOWED)
        self.assertTrue(any("syncable" in x for x in p), p)

    def test_mutant_duplicate_of_a_removed_permission_fails(self):
        # The way GET_ACCOUNTS reached the APK: a second, plain line next to tools:node="remove".
        removed = [l for l in REAL.splitlines() if 'tools:node="remove"' in l and "uses-permission" in l]
        self.assertTrue(removed, "the manifest strips some library permission with tools:node=\"remove\"")
        plain = removed[0].replace(' tools:node="remove"', "")
        p = mc.check_source(mutant(REAL, "<queries>", plain.strip() + "\n  "), ALLOWED | {plain.split('"')[1]})
        self.assertTrue(any("named 2 times" in x for x in p), p)

    def test_mutant_unlisted_permission_fails(self):
        line = '<uses-permission android:name="android.permission.READ_SYNC_SETTINGS" />\n  '
        p = mc.check_source(mutant(REAL, "<queries>", line), ALLOWED)
        self.assertTrue(any("READ_SYNC_SETTINGS" in x for x in p), p)


TME = """
      <intent-filter android:autoVerify="true">
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="https" />
        <data android:host="t.me" />
      </intent-filter>
"""
TG = """
      <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="tg" />
      </intent-filter>
"""
EVERY_SCHEME = """
    <intent>
      <action android:name="android.intent.action.VIEW" />
      <data android:scheme="*" />
    </intent>
"""
CAR = """
    <meta-data android:name="com.google.android.gms.car.application" android:resource="@xml/car_desc" />
"""
MANAGE = mc.MANAGE_SPACE


class Links(unittest.TestCase):
    def check(self, xml):
        return mc.check_source(xml, ALLOWED)

    def test_mutant_tme_filter_fails(self):
        p = self.check(mutant(REAL, "    </activity>", TME))
        self.assertTrue(any("t.me" in x for x in p), p)
        self.assertTrue(any("autoVerify" in x for x in p), p)

    def test_mutant_tg_scheme_fails(self):
        p = self.check(mutant(REAL, "    </activity>", TG))
        self.assertTrue(any("'tg'" in x for x in p), p)

    def test_mutant_verified_pair_link_fails(self):
        marker = "        <data android:scheme=\"https\" android:path=\"/pair\" />"
        self.assertIn(marker, REAL)
        i = REAL.rindex("<intent-filter>", 0, REAL.index(marker))
        xml = REAL[:i] + '<intent-filter android:autoVerify="true">' + REAL[i + len("<intent-filter>"):]
        self.assertTrue(any("autoVerify" in x for x in self.check(xml)))

    def test_mutant_peer_filter_on_another_scheme_or_host_fails(self):
        marker = '        <data android:scheme="${peerLinkScheme}" android:host="peer" />'
        self.assertIn(marker, REAL)
        for other in ('<data android:scheme="https" android:host="peer" />', '<data android:scheme="${peerLinkScheme}" android:host="*" />',
                      '<data android:scheme="${peerLinkScheme}" />', '<data android:scheme="tg" android:host="peer" />'):
            p = self.check(REAL.replace(marker, "        " + other))
            self.assertTrue(any("browsable link filter" in x for x in p), (other, p))

    def test_mutant_query_every_scheme_fails(self):
        p = self.check(mutant(REAL, "  </queries>", EVERY_SCHEME))
        self.assertTrue(any("'*'" in x for x in p), p)

    def test_mutant_android_auto_fails(self):
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "car_desc.xml"), "w") as f:
                f.write('<automotiveApp><uses name="notification" /></automotiveApp>')
            p = mc.check_source(mutant(REAL, "  </application>", CAR), ALLOWED, d)
        self.assertTrue(any("Android Auto" in x and "meta-data" in x for x in p), p)
        self.assertTrue(any("car_desc.xml" in x for x in p), p)

    def test_manage_space_opens_suslik_storage(self):
        with open(MANAGE, encoding="utf-8") as f:
            source = f.read()
        root = mc.ET.fromstring(REAL)
        self.assertEqual(mc.check_manage_space(root, source), [])
        no_account = source.replace("setTdlib(tdlib);", "")
        self.assertTrue(mc.check_manage_space(root, no_account), "no setTdlib before the page must fail")
        old = source.replace("new SusStorageController(", "new SettingsCacheController(")
        self.assertTrue(mc.check_manage_space(root, old), "Telegram X's cache page must fail")
        wired = f'android:manageSpaceActivity="{mc.MANAGE_SPACE_CLASS}"'
        self.assertIn(wired, REAL)
        unwired = mc.ET.fromstring(REAL.replace(wired, ""))
        self.assertTrue(mc.check_manage_space(unwired, source), "an unwired Manage space button must fail")
        relative = mc.ET.fromstring(REAL.replace(wired, 'android:manageSpaceActivity=".ManageSpaceActivity"'))
        self.assertTrue(mc.check_manage_space(relative, source), "a relative name (resolved against the package) must fail")


def service(attrs="", action=""):
    f = f'<intent-filter><action android:name="{action}" /></intent-filter>' if action else ""
    return f'    <service android:exported="false" {attrs}>{f}</service>\n'


class Background(unittest.TestCase):
    def check(self, xml):
        return mc.check_source(mutant(REAL, "  </application>", xml), ALLOWED)

    def test_the_real_services_pass(self):
        root = mc.ET.fromstring(REAL)
        types = [s.get(mc.A + "foregroundServiceType") for s in root.iter("service") if s.get(mc.A + "foregroundServiceType")]
        self.assertTrue(types, "the manifest has foreground services to check")
        self.assertEqual(mc.check_background(root, ALLOWED), [])

    def test_mutant_service_types_without_their_permission_fail(self):
        for t, perm in (("phoneCall|microphone", "PHONE_CALL"), ("location", "LOCATION"), ("specialUse", "SPECIAL_USE")):
            p = self.check(service(f'android:name="x.AnyService" android:foregroundServiceType="{t}"'))
            self.assertEqual([x for x in p if "FOREGROUND_SERVICE_" + perm in x][:1], p[:1], (t, p))
            self.assertTrue(p, t)

    def test_mutant_foreign_boot_or_push_component_fails(self):
        for action in mc.BACKGROUND_STARTS:
            p = self.check(service('android:name="org.other.AnyService"', action))
            self.assertTrue(any("org.other.AnyService" in x and action in x for x in p), (action, p))
            self.assertEqual(self.check(service('android:name="me.jagajaga.suslik.AnyService"', action)), [])


def dump(perms):
    return "package: me.jagajaga.suslik\n" + "".join(f"uses-permission: name='{p}'\n" for p in sorted(perms))


class Apk(unittest.TestCase):
    def test_exactly_the_listed_permissions_pass(self):
        self.assertEqual(mc.check_apk(dump(ALLOWED), "", ALLOWED), [])

    def test_maxsdk_suffix_is_read(self):
        self.assertEqual(mc.apk_permissions("uses-permission: name='a.B' maxSdkVersion='32'\n"), {"a.B"})

    def test_mutant_library_permission_fails(self):
        p = mc.check_apk(dump(ALLOWED | {"android.permission.GET_ACCOUNTS"}), "", ALLOWED)
        self.assertTrue(any("GET_ACCOUNTS" in x for x in p), p)

    def test_mutant_stale_list_fails(self):
        gone = sorted(ALLOWED)[0]
        p = mc.check_apk(dump(ALLOWED - {gone}), "", ALLOWED)
        self.assertTrue(any(gone in x and "drop it" in x for x in p), p)

    def test_legacy_authenticator_passes(self):
        self.assertEqual(mc.check_apk(dump(ALLOWED), merged(mc.LEGACY_AUTHENTICATOR, "false", mc.AUTHENTICATOR), ALLOWED), [])

    def test_mutant_merged_sync_adapter_fails(self):
        p = mc.check_apk(dump(ALLOWED), merged("x.sync.SyncService", "true", mc.SYNC), ALLOWED)
        self.assertTrue(any("x.sync.SyncService" in x and "SyncAdapter" in x for x in p), p)

    def test_mutant_merged_other_authenticator_fails(self):
        p = mc.check_apk(dump(ALLOWED), merged("x.sync.StubAuthenticatorService", "false", mc.AUTHENTICATOR), ALLOWED)
        self.assertTrue(any("StubAuthenticatorService" in x for x in p), p)

    def test_mutant_merged_exported_legacy_authenticator_fails(self):
        p = mc.check_apk(dump(ALLOWED), merged(mc.LEGACY_AUTHENTICATOR, "true", mc.AUTHENTICATOR), ALLOWED)
        self.assertTrue(any("LegacyAccount" in x for x in p), p)


class Authorities(unittest.TestCase):
    """Suslik Exp (application id + ".exp") installs next to Suslik only when no provider authority is shared."""

    def test_the_real_providers_are_under_the_application_id(self):
        self.assertIn('android:authorities="${applicationId}.provider"', REAL)
        self.assertEqual(mc.check_authorities(mc.ET.fromstring(REAL)), [])

    def test_mutant_fixed_authority_fails(self):
        fixed = '<provider android:name=".X" android:authorities="me.jagajaga.suslik.files" android:exported="false" />\n'
        p = mc.check_source(mutant(REAL, "</application>", fixed), ALLOWED)
        self.assertTrue(any("me.jagajaga.suslik.files" in x and "Suslik Exp" in x for x in p), p)

    def test_mutant_second_authority_of_a_list_fails(self):
        two = '<provider android:name=".X" android:authorities="${applicationId}.a;shared.b" android:exported="false" />\n'
        p = mc.check_source(mutant(REAL, "</application>", two), ALLOWED)
        self.assertTrue(any("'shared.b'" in x for x in p), p)

    def test_apk_authorities_under_its_package_pass(self):
        for pkg in ("me.jagajaga.suslik", "me.jagajaga.suslik.exp"):
            self.assertEqual(mc.check_apk(dump(ALLOWED), providers(pkg, f"{pkg}.provider", f"{pkg}.androidx-startup"), ALLOWED), [])

    def test_mutant_apk_authority_of_the_other_app_fails(self):
        # Suslik Exp with Suslik's authority (a hard-coded one, or a library's): Android refuses to install it
        p = mc.check_apk(dump(ALLOWED), providers("me.jagajaga.suslik.exp", "me.jagajaga.suslik.provider"), ALLOWED)
        self.assertTrue(any("'me.jagajaga.suslik.provider'" in x for x in p), p)
        p = mc.check_apk(dump(ALLOWED), providers("me.jagajaga.suslik", "me.jagajaga.suslikx.provider"), ALLOWED)
        self.assertTrue(any("suslikx" in x for x in p), p)

    def test_own_permission_is_listed_once_for_both_apps(self):
        own = "${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        self.assertIn(own, ALLOWED)
        for pkg in ("me.jagajaga.suslik", "me.jagajaga.suslik.exp"):
            perms = (ALLOWED - {own}) | {f"{pkg}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
            self.assertEqual(mc.check_apk(dump(perms), providers(pkg), ALLOWED), [], pkg)
        # the other app's permission is not this one's
        perms = (ALLOWED - {own}) | {"me.jagajaga.suslik.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
        p = mc.check_apk(dump(perms), providers("me.jagajaga.suslik.exp"), ALLOWED)
        self.assertTrue(any("asks for me.jagajaga.suslik.DYNAMIC" in x for x in p), p)

    def test_mutant_apk_without_a_package_fails(self):
        p = mc.check_apk(dump(ALLOWED), providers(None, "x.provider"), ALLOWED)
        self.assertTrue(any("'x.provider'" in x for x in p), p)


class Identity(unittest.TestCase):
    """The APK is the app it was built as: Suslik, or Suslik Exp (its own id, so both install side by side)."""
    STD = "package: name='me.jagajaga.suslik' versionCode='1' versionName='2.1.1'\napplication-label:'Suslik'\n"
    EXP = "package: name='me.jagajaga.suslik.exp' versionCode='1' versionName='2.1.1'\napplication-label:'Suslik Exp'\n"

    def test_each_app_passes_as_itself(self):
        self.assertEqual(mc.check_identity(self.STD, "standard"), [])
        self.assertEqual(mc.check_identity(self.EXP, "exp"), [])

    def test_mutant_the_other_app_fails(self):
        self.assertTrue(any("me.jagajaga.suslik.exp" in x for x in mc.check_identity(self.STD, "exp")))
        self.assertTrue(any("not 'me.jagajaga.suslik'" in x for x in mc.check_identity(self.EXP, "standard")))

    def test_mutant_exp_id_with_suslik_name_fails(self):
        p = mc.check_identity(self.EXP.replace("'Suslik Exp'", "'Suslik'"), "exp")
        self.assertEqual(len(p), 1, p)
        self.assertIn("'Suslik Exp'", p[0])


def providers(package, *authorities):
    """A manifest with providers in `aapt2 dump xmltree` form."""
    a = "A: http://schemas.android.com/apk/res/android"
    out = "N: android=http://schemas.android.com/apk/res/android (line=2)\n  E: manifest (line=2)\n"
    if package:
        out += f'    A: package="{package}" (Raw: "{package}")\n'
    out += "      E: application (line=3)\n"
    for i, auth in enumerate(authorities):
        out += (f"        E: provider (line={4 + i})\n"
                f'          {a}:name(0x01010003)="x.P{i}" (Raw: "x.P{i}")\n'
                f'          {a}:authorities(0x01010018)="{auth}" (Raw: "{auth}")\n')
    return out


def merged(name, exported, binding):
    """A service in `aapt2 dump xmltree` form (indentation and value styles as aapt2 prints them)."""
    a = "A: http://schemas.android.com/apk/res/android"
    return (f"      E: service (line=1)\n"
            f'        {a}:name(0x01010003)="{name}" (Raw: "{name}")\n'
            f"        {a}:exported(0x01010010)={exported}\n"
            f"          E: intent-filter (line=2)\n"
            f"              E: action (line=3)\n"
            f'                {a}:name(0x01010003)="{binding}" (Raw: "{binding}")\n'
            f"      E: service (line=4)\n"
            f'        {a}:name(0x01010003)="x.Other" (Raw: "x.Other")\n')


if __name__ == "__main__":
    unittest.main()
