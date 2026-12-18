#!/bin/bash
set -e

PL="ios/App/App/Info.plist"
PBX="ios/App/App.xcodeproj/project.pbxproj"
pb() { /usr/libexec/PlistBuddy -c "$1" "$PL" 2>/dev/null || true; }

pb "Add :NSMicrophoneUsageDescription string للبحث الصوتي والتسجيل"
pb "Add :NSCameraUsageDescription string للكاميرا"
pb "Add :NSLocationWhenInUseUsageDescription string لحساب مواقيت الصلاة واتجاه القبلة"
pb "Add :NSLocationAlwaysAndWhenInUseUsageDescription string لحساب مواقيت الصلاة واتجاه القبلة"
pb "Add :NSMotionUsageDescription string للبوصلة والقبلة"

pb "Set :MinimumOSVersion 15.0"
pb "Add :MinimumOSVersion string 15.0"

pb "Add :UIBackgroundModes array"
pb "Add :UIBackgroundModes:0 string audio"

pb "Set :CFBundleIconName AppIcon"
pb "Add :CFBundleIconName string AppIcon"

if [ -f "$PBX" ]; then
  sed -i '' 's/IPHONEOS_DEPLOYMENT_TARGET = [0-9.]*;/IPHONEOS_DEPLOYMENT_TARGET = 15.0;/g' "$PBX"
  sed -i '' 's/MARKETING_VERSION = [^;]*;/MARKETING_VERSION = 10.8.6;/g' "$PBX"
  sed -i '' 's/CURRENT_PROJECT_VERSION = [^;]*;/CURRENT_PROJECT_VERSION = 100806;/g' "$PBX"
  sed -i '' 's/ASSETCATALOG_COMPILER_APPICON_NAME = [^;]*;/ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;/g' "$PBX"
fi

if [ -f "ios/App/Podfile" ]; then
  sed -i '' "s/platform :ios, '[0-9.]*'/platform :ios, '15.0'/g" "ios/App/Podfile"
fi

/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString 10.8.6" "$PL" 2>/dev/null || /usr/libexec/PlistBuddy -c "Add :CFBundleShortVersionString string 10.8.6" "$PL"
/usr/libexec/PlistBuddy -c "Set :CFBundleVersion 100806" "$PL" 2>/dev/null || /usr/libexec/PlistBuddy -c "Add :CFBundleVersion string 100806" "$PL"

echo "ios version -> 10.8.6 (100806)"
echo "ios patched"

if [ -f "native/sounds/salamat.wav" ]; then
  cp "native/sounds/salamat.wav" "ios/App/App/salamat.wav"
fi

if compgen -G "native/sounds/adhan/*.wav" > /dev/null; then
  cp native/sounds/adhan/*.wav ios/App/App/
fi

if compgen -G "ios/App/App/*.wav" > /dev/null; then
  if ruby -e 'require "xcodeproj"' 2>/dev/null; then
    ruby -e '
require "xcodeproj"
proj = Xcodeproj::Project.open("ios/App/App.xcodeproj")
target = proj.targets.find { |t| t.name == "App" }
group = proj.main_group.find_subpath("App", true)
Dir["ios/App/App/*.wav"].sort.each do |f|
  name = File.basename(f)
  next if group.files.any? { |x| x.path == name }
  ref = group.new_reference(name)
  target.resources_build_phase.add_file_reference(ref, true)
end
proj.save
puts "sounds added to Xcode project"
'
  else
    echo "xcodeproj gem not installed; wav files copied to ios/App/App"
  fi
fi

echo "ios sounds installed"
