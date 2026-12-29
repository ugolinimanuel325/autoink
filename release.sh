#!/bin/bash
# Puts the built AutoInk.apk into release/ for the update button. Usage: ./release.sh "What is new"
set -euo pipefail
cd "$(dirname "$0")"
read -r code name < <(aapt dump badging AutoInk.apk | sed -n "s/^package:.*versionCode='\([0-9]*\)' versionName='\([^']*\)'.*/\1 \2/p")
mkdir -p release
rm -f release/AutoInk-*.apk
cp AutoInk.apk "release/AutoInk-$code.apk"
printf '%s\n%s\n%s\n%s\n' "$code" "$name" "$(sha256sum AutoInk.apk | cut -d' ' -f1)" "${1:-}" > release/latest.txt
cat release/latest.txt
