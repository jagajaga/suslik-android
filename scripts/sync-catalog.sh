#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copies the server's generated extension catalogue into the app (one extension standard, section 7):
#
#   scripts/sync-catalog.sh SERVER_CHECKOUT          copy, then check
#   scripts/sync-catalog.sh --check SERVER_CHECKOUT  only check: the app's copies equal the server's
#
# What is copied (the server generates or owns each; never edit the app's copies by hand):
#   SERVER/connectors/catalog.json                              -> sus/src/main/resources/connect/catalog.json
#   SERVER/connectors/enums.json                                -> sus/src/main/resources/connect/enums.json
#   SERVER/tests/fixtures/extensions/api/extension.schema.json  -> sus/src/test/resources/connect/extension.schema.json
#   SERVER/tests/fixtures/extensions/api/logins.json            -> sus/src/test/resources/connect/logins.json
#
# It fails when a copy differs from the server's (--check), or when the copies are not what the engine test
# (ExtensionsTest) expects to parse: catalogue version 1 with extensions, accounts and destinations; enums.json's
# sign-in kinds, facets, states and roles exactly the wire names of Extensions.java's enums (a new kind on the server
# needs its constant, and its block in the apps, before the app takes the catalogue); the shape fixture's enums equal
# to enums.json.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
check_only=0
if [ "${1:-}" = "--check" ]; then check_only=1; shift; fi
[ $# -eq 1 ] || { echo "usage: $0 [--check] SERVER_CHECKOUT" >&2; exit 2; }
SERVER=$1
MAIN="$ROOT/sus/src/main/resources/connect"
TEST="$ROOT/sus/src/test/resources/connect"

pairs="connectors/catalog.json:$MAIN/catalog.json
connectors/enums.json:$MAIN/enums.json
tests/fixtures/extensions/api/extension.schema.json:$TEST/extension.schema.json
tests/fixtures/extensions/api/logins.json:$TEST/logins.json"

failed=0
for p in $pairs; do
  from="$SERVER/${p%%:*}" to="${p#*:}"
  [ -f "$from" ] || { echo "missing in the server checkout: ${p%%:*}" >&2; exit 2; }
  if [ "$check_only" = 1 ]; then
    if ! cmp -s "$from" "$to"; then echo "differs from the server's ${p%%:*}: ${to#"$ROOT"/}" >&2; failed=1; fi
  else
    mkdir -p "$(dirname "$to")"
    cp "$from" "$to"
    echo "copied ${p%%:*} -> ${to#"$ROOT"/}"
  fi
done

python3 - "$MAIN/catalog.json" "$MAIN/enums.json" "$TEST/extension.schema.json" \
  "$ROOT/sus/src/main/java/me/jagajaga/suslik/core/Extensions.java" <<'EOF' || failed=1
import json, re, sys
catalog, enums, shape = (json.load(open(p)) for p in sys.argv[1:4])
src = open(sys.argv[4]).read()
bad = []
if catalog.get("v") != 1:
    bad.append(f"catalog.json: version {catalog.get('v')!r}, the app reads version 1")
for k in ("extensions", "accounts", "destinations"):
    if not isinstance(catalog.get(k), list):
        bad.append(f"catalog.json: no {k} list")
for name, java in (("authKind", "AuthKind"), ("facet", "Facet"), ("state", "State"), ("role", "Role")):
    body = re.search(r"enum " + java + r" \{(.*?);", src, re.S)
    have = re.findall(r'[A-Z0-9_]+\("([^"]+)"\)', body.group(1)) if body else []
    if have != enums.get(name):
        bad.append(f"enums.json {name} {enums.get(name)} is not Extensions.{java} {have}")
    if shape["$defs"][name]["enum"] != enums.get(name):
        bad.append(f"extension.schema.json {name} differs from enums.json")
for b in bad:
    print(b, file=sys.stderr)
sys.exit(1 if bad else 0)
EOF
[ "$failed" = 0 ] && echo "catalogue: in step with the server"
exit "$failed"
