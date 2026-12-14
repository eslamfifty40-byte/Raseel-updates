#!/usr/bin/env bash
# Raseel APK builder — manual pipeline (no Gradle), same toolchain as fleet apps.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}"
BT="$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)"
BT="${BT%/}"
BTVER="$(basename "$BT" | cut -d. -f1)"
AJAR="$SDK/platforms/android-$BTVER/android.jar"
[ -f "$AJAR" ] || AJAR="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"
KS="${KEYSTORE:-$HOME/workspace/fleet-keys/raseel.keystore}"
KS_PASS="${KEYSTORE_PASS:-raseel123}"
WORK="$PWD/build/work"
OUT="$PWD/Raseel.apk"
echo "build-tools: $BT"
echo "android.jar: $AJAR"
rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/assets"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/compiled.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$AJAR" \
  --manifest app/src/main/AndroidManifest.xml -A "$WORK/assets" \
  --min-sdk-version 24 --target-sdk-version 35 "$WORK/compiled.zip"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJAR" \
  -d "$WORK/classes" $(find app/src/main/java -name '*.java')
jar --create --file "$WORK/classes.jar" -C "$WORK/classes" .
"$BT/d8" --min-api 24 --output "$WORK/dex" "$WORK/classes.jar"
(cd "$WORK/dex" && "$BT/aapt" add ../unsigned.apk classes.dex >/dev/null)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify "$OUT"
"$BT/aapt" dump badging "$OUT" | head -5
ls -la "$OUT"
echo "DONE: $OUT"
