#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""The setup-link intent filters in the manifest.  python3 scripts/test_pair_intent_filters.py"""
import os
import unittest
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
MANIFEST = os.path.join(HERE, "..", "app", "src", "main", "AndroidManifest.xml")
A = "{http://schemas.android.com/apk/res/android}"


def filters():
    root = ET.parse(MANIFEST).getroot()
    for activity in root.iter("activity"):
        if activity.get(A + "name", "").endswith(".MainActivity"):
            return activity.findall("intent-filter")
    raise AssertionError("MainActivity not found")


def data_of(f):
    return [d.attrib for d in f.findall("data")]


class PairFilters(unittest.TestCase):
    def https_pair(self):
        found = [f for f in filters() if any(d.get(A + "scheme") == "https" and d.get(A + "path") == "/pair" for d in data_of(f))]
        self.assertEqual(len(found), 1, "exactly one https /pair filter")
        return found[0]

    def test_https_pair_filter_has_exactly_the_three_hosts(self):
        hosts = sorted(d[A + "host"] for d in data_of(self.https_pair()) if A + "host" in d)
        self.assertEqual(hosts, ["*.nip.io", "*.sslip.io", "*.ts.net"])

    def test_https_pair_filter_is_the_exact_path(self):
        # the landing link is /pair?code=...; a prefix would also offer the app for /pairing, /pair-help, ...
        for d in data_of(self.https_pair()):
            for k in ("pathPrefix", "pathPattern", "pathAdvancedPattern", "pathSuffix"):
                self.assertNotIn(A + k, d)

    def test_https_pair_filter_is_not_verified(self):
        # these hosts belong to the users, so there is no assetlinks file to verify (contract section 5)
        self.assertIsNone(self.https_pair().get(A + "autoVerify"))

    def test_https_pair_filter_is_browsable_view(self):
        f = self.https_pair()
        self.assertEqual({a.get(A + "name") for a in f.findall("action")}, {"android.intent.action.VIEW"})
        self.assertEqual({c.get(A + "name") for c in f.findall("category")},
                         {"android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"})

    def test_suslik_scheme_filter_is_still_there(self):
        self.assertTrue(any([d.get(A + "scheme") for d in data_of(f)] == ["suslik"] for f in filters()))


if __name__ == "__main__":
    unittest.main()
