#!/bin/bash
# 10.8.5: يولّد كل مقاسات AppIcon من assets/icon.png (بلا شفافية) على macOS
set -euo pipefail
SRC="assets/icon.png"
DST="ios/App/App/Assets.xcassets/AppIcon.appiconset"
[ -s "$SRC" ] || { echo "::error::$SRC missing"; exit 1; }
rm -rf "$DST"; mkdir -p "$DST"
items=()
add() { # idiom size scale
  local px name
  px=$(awk "BEGIN{printf \"%d\", $2*$3}")
  name="Icon-$px.png"
  sips -s format png -z "$px" "$px" "$SRC" --out "$DST/$name" >/dev/null
  items+=("{\"idiom\":\"$1\",\"size\":\"${2}x${2}\",\"scale\":\"${3}x\",\"filename\":\"$name\"}")
}
for s in 20 29 40 60; do add iphone $s 2; add iphone $s 3; done
for s in 20 29 40 76; do add ipad $s 1; add ipad $s 2; done
add ipad 83.5 2
add ios-marketing 1024 1
( IFS=,; echo "{\"images\":[${items[*]}],\"info\":{\"author\":\"xcode\",\"version\":1}}" ) > "$DST/Contents.json"
echo "AppIcon: ${#items[@]} entries"
