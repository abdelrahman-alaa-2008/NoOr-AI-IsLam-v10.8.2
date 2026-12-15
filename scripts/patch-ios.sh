#!/bin/bash
set -e

PL="ios/App/App/Info.plist"
pb() { /usr/libexec/PlistBuddy -c "$1" "$PL" 2>/dev/null || true; }

pb "Add :NSMicrophoneUsageDescription string للبحث الصوتي والتسجيل"
pb "Add :NSCameraUsageDescription string للكاميرا"
pb "Add :NSLocationWhenInUseUsageDescription string لحساب مواقيت الصلاة واتجاه القبلة"
pb "Add :NSLocationAlwaysAndWhenInUseUsageDescription string لحساب مواقيت الصلاة واتجاه القبلة"
pb "Add :NSMotionUsageDescription string لبوصلة القبلة"

pb "Set :MinimumOSVersion 16.0"
pb "Add :MinimumOSVersion string 16.0"

pb "Add :UIBackgroundModes array"
pb "Add :UIBackgroundModes:0 string audio"
pb "Add :UIBackgroundModes:1 string fetch"
pb "Add :UIBackgroundModes:2 string remote-notification"

sed -i '' 's/IPHONEOS_DEPLOYMENT_TARGET = [0-9.]*;/IPHONEOS_DEPLOYMENT_TARGET = 16.0;/g' ios/App/App.xcodeproj/project.pbxproj
sed -i '' "s/platform :ios, '[0-9.]*'/platform :ios, '16.0'/" ios/App/Podfile

# ===== رقم الإصدار المعتمد (يظهر في معلومات التطبيق) =====
sed -i '' 's/MARKETING_VERSION = [^;]*;/MARKETING_VERSION = 10.8.3;/g' ios/App/App.xcodeproj/project.pbxproj
sed -i '' 's/CURRENT_PROJECT_VERSION = [^;]*;/CURRENT_PROJECT_VERSION = 100803;/g' ios/App/App.xcodeproj/project.pbxproj

/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString 10.8.3" "$PL" 2>/dev/null || /usr/libexec/PlistBuddy -c "Add :CFBundleShortVersionString string 10.8.3" "$PL"
/usr/libexec/PlistBuddy -c "Set :CFBundleVersion string 100803" "$PL" 2>/dev/null || /usr/libexec/PlistBuddy -c "Add :CFBundleVersion string 100803" "$PL"

echo "ios version -> 10.8.3 (100803)"
echo "ios patched"

# ===== أصوات الإشعارات المحلية (التذكير + الأذان) داخل حزمة التطبيق =====
if [ -f "native/sounds/salawat.wav" ]; then
  cp "native/sounds/salawat.wav" "ios/App/App/salawat.wav"
fi

if compgen -G "native/sounds/adhan/*.wav" > /dev/null; then
  cp native/sounds/adhan/*.wav ios/App/App/
fi

if compgen -G "ios/App/App/*.wav" > /dev/null; then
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
fi

echo "ios sounds installed"
