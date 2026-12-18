const fs = require('fs');
const path = require('path');
const { execSync } = require('child_process');

const mf = 'android/app/src/main/AndroidManifest.xml';
let x = fs.readFileSync(mf, 'utf8');

const perms = [
  'INTERNET',
  'ACCESS_NETWORK_STATE',
  'RECORD_AUDIO',
  'MODIFY_AUDIO_SETTINGS',
  'CAMERA',
  'POST_NOTIFICATIONS',
  'ACCESS_FINE_LOCATION',
  'ACCESS_COARSE_LOCATION',
  'VIBRATE',
  'WAKE_LOCK',
  'FOREGROUND_SERVICE',
  'FOREGROUND_SERVICE_MEDIA_PLAYBACK',
  'SCHEDULE_EXACT_ALARM',
  'USE_EXACT_ALARM',
  'RECEIVE_BOOT_COMPLETED',
  'READ_EXTERNAL_STORAGE',
  'WRITE_EXTERNAL_STORAGE'
];

const add = perms
  .filter((p) => !x.includes(`android.permission.${p}"`))
  .map((p) => {
    if (p === 'READ_EXTERNAL_STORAGE') {
      return `    <uses-permission android:name="android.permission.${p}" android:maxSdkVersion="32" />`;
    }
    if (p === 'WRITE_EXTERNAL_STORAGE') {
      return `    <uses-permission android:name="android.permission.${p}" android:maxSdkVersion="28" />`;
    }
    return `    <uses-permission android:name="android.permission.${p}" />`;
  })
  .join('\n');

const features = [
  '    <uses-feature android:name="android.hardware.microphone" android:required="false" />',
  '    <uses-feature android:name="android.hardware.camera" android:required="false" />',
  '    <uses-feature android:name="android.hardware.location.gps" android:required="false" />',
  '    <uses-feature android:name="android.hardware.sensor.compass" android:required="false" />'
].join('\n');

if (add.length > 0 && x.includes('</manifest>')) {
  x = x.replace('</manifest>', `${add}\n${features}\n</manifest>`);
} else if (!x.includes('android.hardware.microphone') && x.includes('</manifest>')) {
  x = x.replace('</manifest>', `${features}\n</manifest>`);
}

if (x.includes('<application') && !x.includes('android:largeHeap="true"')) {
  x = x.replace('<application', '<application android:largeHeap="true"');
}

fs.writeFileSync(mf, x);

const vg = 'android/variables.gradle';
if (fs.existsSync(vg)) {
  let v = fs.readFileSync(vg, 'utf8');
  v = v.replace(/minSdkVersion = \d+/, 'minSdkVersion = 26');
  fs.writeFileSync(vg, v);
}

// ===== رقم الإصدار المعتمد (يظهر في معلومات التطبيق) =====
{
  const bg = 'android/app/build.gradle';
  let g = fs.readFileSync(bg, 'utf8');
  g = g
    .replace(/versionCode\s+\d+/, 'versionCode 100807')
    .replace(/versionName\s+"[^"]*"/, 'versionName "10.8.7"');
  fs.writeFileSync(bg, g);
  if (!/versionName "10\.8\.7"/.test(g) || !/versionCode 100807/.test(g)) {
    throw new Error('تعذّر ضبط رقم الإصدار في build.gradle');
  }
  console.log('android version -> 10.8.7 (100807)');
}

console.log('android patched');

// ===== الطبقة الأصلية: الأذان والتذكيرات في الخلفية =====
{
  const src = 'native/android';
  const dst = 'android/app/src/main/java/com/noor/islam';
  fs.mkdirSync(dst, { recursive: true });

  if (fs.existsSync(src)) {
    for (const f of fs.readdirSync(src)) {
      const fullSrc = path.join(src, f);
      if (fs.statSync(fullSrc).isFile()) {
        fs.copyFileSync(fullSrc, path.join(dst, f));
      }
    }
  }

  let m = fs.readFileSync(mf, 'utf8');

  if (!m.includes('REQUEST_IGNORE_BATTERY_OPTIMIZATIONS') && m.includes('</manifest>')) {
    m = m.replace(
      '</manifest>',
      '    <uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />\n</manifest>'
    );
  }

  if (!m.includes('.AlarmReceiver') && m.includes('</application>')) {
    m = m.replace(
      '</application>',
      '    <receiver android:name=".AlarmReceiver" android:exported="false" />\n' +
        '    <receiver android:name=".BootReceiver" android:exported="true"><intent-filter>' +
        '<action android:name="android.intent.action.BOOT_COMPLETED" />' +
        '<action android:name="android.intent.action.MY_PACKAGE_REPLACED" />' +
        '<action android:name="android.intent.action.TIME_SET" />' +
        '<action android:name="android.intent.action.TIMEZONE_CHANGED" />' +
        '<action android:name="android.intent.action.QUICKBOOT_POWERON" /></intent-filter></receiver>\n' +
        '    <service android:name=".AudioService" android:exported="false" android:foregroundServiceType="mediaPlayback" />\n' +
        '</application>'
    );
  }

  if (!m.includes('.PlayerService') && m.includes('</application>')) {
    m = m.replace(
      '</application>',
      '    <service android:name=".PlayerService" android:exported="false" android:foregroundServiceType="mediaPlayback" />\n' +
        '</application>'
    );
  }

  // ===== تحديث التطبيق من داخله: إذن التثبيت + FileProvider =====
  if (!m.includes('REQUEST_INSTALL_PACKAGES') && m.includes('</manifest>')) {
    m = m.replace(
      '</manifest>',
      '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n</manifest>'
    );
  }

  // إزالة أي تعريف سابق متعارض لـ FileProvider خاص بالتحديث قبل الإضافة
  m = m.replace(
    /\s*<provider[^>]*FileProvider[^>]*(?:\/>|>[\s\S]*?<\/provider>)/g,
    (match) => (match.includes('noorfp') || match.includes('FILE_PROVIDER_PATHS') ? '' : match)
  );

  const fpAuthority = 'com.noor.islam.noorfp';
  if (m.includes('</application>')) {
    m = m.replace(
      '</application>',
      `    <provider android:name="androidx.core.content.FileProvider" android:authorities="${fpAuthority}" android:exported="false" android:grantUriPermissions="true">` +
        `<meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/noor_file_paths" /></provider>\n</application>`
    );
  }

  fs.mkdirSync('android/app/src/main/res/xml', { recursive: true });
  fs.writeFileSync(
    'android/app/src/main/res/xml/noor_file_paths.xml',
    '<?xml version="1.0" encoding="utf-8"?>\n<paths><external-files-path name="updates" path="updates/" /></paths>\n'
  );

  // 10.8.7: تجميع استعلامات التطبيقات المطلوبة في كتلة <queries> واحدة
  const queriesToAdd = [];
  if (!m.includes('RecognitionService')) {
    queriesToAdd.push('        <intent><action android:name="android.speech.RecognitionService" /></intent>');
  }
  if (!m.includes('vnd.android.package-archive')) {
    queriesToAdd.push('        <intent><action android:name="android.intent.action.VIEW" /><data android:mimeType="application/vnd.android.package-archive" /></intent>');
  }
  if (queriesToAdd.length > 0 && m.includes('</manifest>')) {
    m = m.replace(
      '</manifest>',
      `    <queries>\n${queriesToAdd.join('\n')}\n    </queries>\n</manifest>`
    );
  }

  fs.writeFileSync(mf, m);

  if (fs.existsSync('scripts/extract-audio.js')) {
    execSync('node scripts/extract-audio.js', { stdio: 'inherit' });
  }

  if (fs.existsSync('native/raw/pre_reminder.mp3')) {
    fs.mkdirSync('android/app/src/main/res/raw', { recursive: true });
    fs.copyFileSync('native/raw/pre_reminder.mp3', 'android/app/src/main/res/raw/pre_reminder.mp3');
  }

  console.log('native adhan layer installed');
}
