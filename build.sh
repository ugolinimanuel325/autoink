#!/bin/bash
# Builds AutoInk.apk. Needs the Ubuntu packages aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 and a JDK.
set -euo pipefail
cd "$(dirname "$0")"
SDK=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf out; mkdir -p out/gen out/classes
aapt package -f -m -J out/gen -M AndroidManifest.xml -S res -I $SDK -0 arsc -F out/raw.apk
javac -nowarn -source 8 -target 8 -bootclasspath $SDK -d out/classes $(find src out/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=out/classes.dex out/classes
(cd out && aapt add raw.apk classes.dex >/dev/null)
zipalign -f 4 out/raw.apk out/aligned.apk
# The signing key and its password live outside this folder and are never published.
KEYS="${AUTOINK_KEYS:?Set AUTOINK_KEYS to the folder with key.jks and password.txt}"
apksigner sign --ks "$KEYS/key.jks" --ks-pass "file:$KEYS/password.txt" --out AutoInk.apk out/aligned.apk
apksigner verify --verbose AutoInk.apk | head -5
aapt dump badging AutoInk.apk | head -4
ls -l AutoInk.apk
