#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# The signing certificate's SHA-256 digest, read from `apksigner verify --print-certs` on stdin; fails unless the APK
# has exactly one signing certificate. apksigner names the signer "Signer #1" for v1/v2 signatures and
# "V3.0 Signer:" for a v3-only APK (minSdk 33+, the release build), so both forms count.
#   apksigner verify --print-certs suslik.apk | scripts/apk-signer-digest.sh
set -euo pipefail
digests=$(sed -nE 's/^(Signer #[0-9]+|V[0-9.]+ Signer:) certificate SHA-256 digest: //p')
n=$(printf '%s' "$digests" | grep -c . || true)
[ "$n" = 1 ] || { echo "expected exactly one signing certificate, found $n" >&2; exit 1; }
printf '%s\n' "$digests"
