#!/usr/bin/env bash
# Builds the iOS app and installs it on a connected iPhone or iPad as a separate app,
# "Mekha Next" (com.pos.mekha.dev), so it sits beside the old Mekha (com.pos.mekha) and never replaces
# it or its data. The project files are changed only for the build and put back afterwards.
# Usage: device.sh [device UDID]   (default: the first connected physical device)
set -euo pipefail
FFI=$(cd "$(dirname "$0")/.." && pwd)
APP=$FFI/app
PBX=$APP/iosApp/module.xcodeproj/project.pbxproj
PLIST=$APP/iosApp/src/Info.plist
DEV_ID=com.pos.mekha.dev

DEVICE=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && $0 !~ /unavailable/ { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { print $i; exit } }')}
[ -n "$DEVICE" ] || { echo "device.sh: no connected device. Plug in the phone, unlock it, trust this Mac, and turn on Developer Mode." >&2; exit 1; }

"$FFI/scripts/ffi.sh" build >/dev/null
cp "$PBX" "$PBX.orig"; cp "$PLIST" "$PLIST.orig"
restore() { mv "$PBX.orig" "$PBX"; mv "$PLIST.orig" "$PLIST"; }
trap restore EXIT
sed -i '' "s/PRODUCT_BUNDLE_IDENTIFIER = \"com.pos.mekha\";/PRODUCT_BUNDLE_IDENTIFIER = \"$DEV_ID\";/" "$PBX"
/usr/libexec/PlistBuddy -c "Delete :CFBundleDisplayName" "$PLIST" 2>/dev/null || true
/usr/libexec/PlistBuddy -c "Add :CFBundleDisplayName string 'Mekha Next'" "$PLIST"

(cd "$APP" && ./kotlin build -m iosApp -p iosArm64)
BUILT=$APP/build/tasks/_iosApp_buildIosAppIosArm64Debug/bin/Debug-iphoneos/app.app
[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$BUILT/Info.plist")" = "$DEV_ID" ] || { echo "device.sh: built app is not $DEV_ID; refusing to install over the old Mekha" >&2; exit 1; }

xcrun devicectl device install app --device "$DEVICE" "$BUILT"
xcrun devicectl device process launch --device "$DEVICE" "$DEV_ID" || echo "device.sh: installed; open Mekha Next on the phone (a first install may need the developer to be trusted in Settings › General › VPN & Device Management)."
