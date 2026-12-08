#!/usr/bin/env bash
# Builds the Android app as a separate app, "Mekha Next" (com.mekha.pos.dev), so it sits beside
# the old Mekha (com.mekha.pos) and never replaces it or its data. The project files are changed
# only for the build and put back afterwards.
# Usage: android-device.sh [--apk-only] [--release] [device serial]
set -euo pipefail
FFI=$(cd "$(dirname "$0")/.." && pwd)
APP=$FFI/app
MOD=$APP/androidApp/module.yaml
MANIFEST=$APP/androidApp/src/AndroidManifest.xml
STRINGS=$APP/androidApp/res/values/strings.xml
DEV_ID=com.mekha.pos.dev

APK_ONLY=0
VARIANT=debug
while [ $# -gt 0 ]; do
  case "$1" in
    --apk-only) APK_ONLY=1; shift ;;
    --release) VARIANT=release; shift ;;
    *) break ;;
  esac
done
SERIAL=${1:-}
if [ "$VARIANT" = release ]; then
  OUT_APK=$FFI/../target/mekha-next-dev-release.apk
else
  OUT_APK=$FFI/../target/mekha-next-dev.apk
fi

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
ADB=$(command -v adb 2>/dev/null || echo "$SDK/platform-tools/adb")
AAPT2=$(ls -1 "$SDK"/build-tools/*/aapt2 2>/dev/null | tail -n 1 || true)
APKSIGNER=$(ls -1 "$SDK"/build-tools/*/apksigner 2>/dev/null | tail -n 1 || true)

if [ "$APK_ONLY" -eq 0 ]; then
  [ -x "$ADB" ] || { echo "android-device.sh: adb not found under $SDK/platform-tools" >&2; exit 1; }
  if [ -z "$SERIAL" ]; then
    SERIAL=$("$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')
  fi
  [ -n "$SERIAL" ] || { echo "android-device.sh: no connected Android device. Plug in the tablet and turn on USB debugging (or pass --apk-only)." >&2; exit 1; }
fi

"$FFI/scripts/ffi.sh" build >/dev/null
"$FFI/scripts/ffi.sh" apk >/dev/null

BAK=$(mktemp -d)
cp "$MOD" "$BAK/module.yaml"; cp "$MANIFEST" "$BAK/AndroidManifest.xml"; cp "$STRINGS" "$BAK/strings.xml"
restore() {
  mv -f "$BAK/module.yaml" "$MOD"
  mv -f "$BAK/AndroidManifest.xml" "$MANIFEST"
  mv -f "$BAK/strings.xml" "$STRINGS"
  rm -rf "$BAK" "$APP"/build/tasks/_androidApp_buildAndroid*
}
trap restore EXIT

sed -i '' "s/applicationId: com\.mekha\.pos$/applicationId: $DEV_ID/" "$MOD"
sed -i '' "s/abiFilters: \[ arm64-v8a, x86_64 \]/abiFilters: [ arm64-v8a ]/" "$MOD"
sed -i '' "s/android:authorities=\"com\.mekha\.pos\.files\"/android:authorities=\"$DEV_ID.files\"/" "$MANIFEST"
sed -i '' "s|>Mekha<|>Mekha Next<|" "$STRINGS"

rm -rf "$APP"/build/tasks/_androidApp_buildAndroid*
(cd "$APP" && ./kotlin build -m androidApp -v "$VARIANT")
BUILT=$(find "$APP/build/tasks" -maxdepth 2 -path "*_androidApp_buildAndroid*/*.apk" | head -n 1)
[ -n "$BUILT" ] && [ -f "$BUILT" ] || { echo "android-device.sh: built APK not found under $APP/build/tasks" >&2; exit 1; }

if [ -n "$AAPT2" ] && [ -x "$AAPT2" ]; then
  PKG=$("$AAPT2" dump badging "$BUILT" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
  [ "$PKG" = "$DEV_ID" ] || { echo "android-device.sh: built APK package is '$PKG', not $DEV_ID; refusing to install over the old Mekha" >&2; exit 1; }
fi
if [ -n "$APKSIGNER" ] && [ -x "$APKSIGNER" ]; then
  "$APKSIGNER" verify "$BUILT"
fi

cp "$BUILT" "$OUT_APK"
echo "android-device.sh: built $OUT_APK ($DEV_ID, $VARIANT)"

if [ "$APK_ONLY" -eq 0 ]; then
  "$ADB" -s "$SERIAL" install -r "$OUT_APK"
  "$ADB" -s "$SERIAL" shell monkey -p "$DEV_ID" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
  echo "android-device.sh: installed and launched $DEV_ID on $SERIAL"
fi
