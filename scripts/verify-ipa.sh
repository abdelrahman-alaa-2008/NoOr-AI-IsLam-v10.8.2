#!/bin/bash
# 10.8.5: يوقف البناء إذا كانت حزمة iOS بلا أيقونة أو ببيانات خاطئة
set -euo pipefail
T=$(mktemp -d); unzip -q "${1:-Noor-Islam-iOS-unsigned.ipa}" -d "$T"
APP="$T/Payload/App.app"; PL="$APP/Info.plist"
get() { /usr/libexec/PlistBuddy -c "Print :$1" "$PL"; }
fail() { echo "::error::$1"; exit 1; }
[ -s "$APP/Assets.car" ] || fail "Assets.car missing"
[ "$(get CFBundleIcons:CFBundlePrimaryIcon:CFBundleIconName)" = "AppIcon" ] || fail "AppIcon not linked"
[ "$(get CFBundleIdentifier)" = "com.noor.islam" ] || fail "wrong bundle id"
[ "$(get CFBundleShortVersionString)" = "10.8.5" ] || fail "wrong version"
[ "$(get CFBundleVersion)" = "100805" ] || fail "wrong build"
[ -x "$APP/$(get CFBundleExecutable)" ] || fail "executable missing"
[ -s "$APP/public/index.html" ] || fail "web files missing"
echo "IPA OK (minimum iOS $(get MinimumOSVersion))"
