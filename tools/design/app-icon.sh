#!/usr/bin/env bash
# Renders the app icon (the design's cloud mark on the Orion Nebula gradient) and writes it into
# the iOS asset catalog and the Android mipmaps. Needs a Chromium browser (BROWSER) and sips.
# Usage: tools/design/app-icon.sh <design dir>
set -euo pipefail
DESIGN=$(cd "${1:?design dir}" && pwd)
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
APP=$ROOT/mekha-ffi/app
BROWSER=${BROWSER:-"/Applications/Brave Browser.app/Contents/MacOS/Brave Browser"}
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
MARK=$(sed 's/width="96" height="96"/width="600" height="600"/' "$DESIGN/assets/Logos/mekha-mark.svg")
render() { # $1 background css, $2 out png
  printf '<html><body style="margin:0;width:1024px;height:1024px;display:grid;place-items:center;background:%s">%s</body></html>' "$1" "$MARK" > "$TMP/icon.html"
  "$BROWSER" --headless=new --disable-gpu --hide-scrollbars --window-size=1024,1024 --screenshot="$2" "file://$TMP/icon.html" >/dev/null 2>&1
}
render "linear-gradient(180deg,#5C3976 0%,#4E2F6A 33%,#2A1E56 67%,#1D164D 100%)" "$TMP/full.png"
render "transparent" "$TMP/fg.png"
ICONS=$APP/iosApp/src/Assets.xcassets/AppIcon.appiconset
for f in app-icon-1024.png app-icon-1024-dark.png app-icon-1024-tinted.png; do cp "$TMP/full.png" "$ICONS/$f"; done
for d in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  dir=$APP/androidApp/res/mipmap-${d%%:*}; px=${d##*:}
  sips -z "$px" "$px" "$TMP/full.png" --out "$dir/ic_launcher.png" >/dev/null
  sips -z "$px" "$px" "$TMP/full.png" --out "$dir/ic_launcher_round.png" >/dev/null
  fg=$((px * 9 / 4))
  sips -z "$fg" "$fg" "$TMP/fg.png" --out "$dir/ic_launcher_foreground.png" >/dev/null
  sips -z "$fg" "$fg" "$TMP/fg.png" --out "$dir/ic_launcher_monochrome.png" >/dev/null
done
sed -i '' 's/<color name="ic_launcher_background">[^<]*</<color name="ic_launcher_background">#2A1E56</' "$APP/androidApp/res/values/ic_launcher_background.xml"
echo "icon written to $ICONS and androidApp/res/mipmap-*"
