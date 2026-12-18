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
  'android.hardware.microphone',
  'android.hardware.camera',
  'android.hardware.location.gps',
  'android.hardware.sensor.compass'
]
  .filter((f) => !x.includes(`android:name="${f}"`))
  .map((f) => `    <uses-feature android:name="${f}" android:required="false" />`)
  .join('\n');

{
  const block = [add, features].filter(Boolean).join('\n');
  if (block && x.includes('</manifest>')) {
    x = x.replace('</manifest>', `${block}\n</manifest>`);
  }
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
    .replace(/versionCode\s+\d+/, 'versionCode 100808')
    .replace(/versionName\s+"[^"]*"/, 'versionName "10.8.8"');
  fs.writeFileSync(bg, g);
  if (!/versionName "10\.8\.8"/.test(g) || !/versionCode 100808/.test(g)) {
    throw new Error('تعذّر ضبط رقم الإصدار في build.gradle');
  }
  console.log('android version -> 10.8.8 (100808)');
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
    (match) => (match.includes('noorfp') ? '' : match)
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

  // 10.8.8: كتلة <queries> واحدة فقط — تُدمج الاستعلامات الناقصة داخل الكتلة الموجودة بدل إنشاء كتلة جديدة
  {
    const wanted = [
      ['RecognitionService', '        <intent><action android:name="android.speech.RecognitionService" /></intent>'],
      ['vnd.android.package-archive', '        <intent><action android:name="android.intent.action.VIEW" /><data android:mimeType="application/vnd.android.package-archive" /></intent>']
    ].filter(([key]) => !m.includes(key)).map(([, line]) => line);
    if (wanted.length > 0) {
      if (/<queries>/.test(m)) {
        m = m.replace('</queries>', `${wanted.join('\n')}\n    </queries>`);
      } else if (m.includes('</manifest>')) {
        m = m.replace('</manifest>', `    <queries>\n${wanted.join('\n')}\n    </queries>\n</manifest>`);
      }
    }
  }

  fs.writeFileSync(mf, m);

  // 10.8.8: فحص نهائي — أي تكرار في المانيفست يوقف البناء بدل أن يفشل لاحقاً في Gradle
  {
    const count = (re) => (m.match(re) || []).length;
    const checks = [
      ['<queries> blocks', count(/<queries>/g), 1],
      ['noorfp providers', count(/android:authorities="com\.noor\.islam\.noorfp"/g), 1],
      ['AlarmReceiver', count(/android:name="\.AlarmReceiver"/g), 1],
      ['BootReceiver', count(/android:name="\.BootReceiver"/g), 1],
      ['AudioService', count(/android:name="\.AudioService"/g), 1],
      ['PlayerService', count(/android:name="\.PlayerService"/g), 1],
      ['REQUEST_INSTALL_PACKAGES', count(/android\.permission\.REQUEST_INSTALL_PACKAGES"/g), 1],
      ['REQUEST_IGNORE_BATTERY_OPTIMIZATIONS', count(/android\.permission\.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"/g), 1],
      ['largeHeap', count(/android:largeHeap="true"/g), 1]
    ];
    const bad = checks.filter(([, got, want]) => got !== want);
    if (bad.length) {
      throw new Error('AndroidManifest conflict: ' + bad.map(([n, g, w]) => `${n}=${g} (expected ${w})`).join(', '));
    }
    const permNames = (m.match(/<uses-permission[^>]*android:name="([^"]+)"/g) || []).map((t) => t.match(/android:name="([^"]+)"/)[1]);
    const dup = permNames.filter((n, i) => permNames.indexOf(n) !== i);
    if (dup.length) throw new Error('Duplicate permissions: ' + [...new Set(dup)].join(', '));
    console.log('manifest validated (no duplicates)');
  }

  if (fs.existsSync('scripts/extract-audio.js')) {
    execSync('node scripts/extract-audio.js', { stdio: 'inherit' });
  }

  if (fs.existsSync('native/raw/pre_reminder.mp3')) {
    fs.mkdirSync('android/app/src/main/res/raw', { recursive: true });
    fs.copyFileSync('native/raw/pre_reminder.mp3', 'android/app/src/main/res/raw/pre_reminder.mp3');
  }

  console.log('native adhan layer installed');
}
