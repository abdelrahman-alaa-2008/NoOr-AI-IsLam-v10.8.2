// ينسخ أصوات الأذان من www/audio والصلاة على النبي من www/index.html إلى res/raw
const fs = require('fs');
const path = require('path');

const out = 'android/app/src/main/res/raw';
fs.mkdirSync(out, { recursive: true });

const audioDir = 'www/audio';
if (fs.existsSync(audioDir)) {
  for (const f of fs.readdirSync(audioDir)) {
    if (!f.startsWith('tauba_')) {
      const srcFile = path.join(audioDir, f);
      if (fs.statSync(srcFile).isFile()) {
        fs.copyFileSync(srcFile, path.join(out, f));
      }
    }
  }
}

const indexPath = 'www/index.html';
if (fs.existsSync(indexPath)) {
  const html = fs.readFileSync(indexPath, 'utf8');
  const m = html.match(/window\.NOOR_SND=(\{[\s\S]*?\});?\s*<\/script>/);
  if (m && m[1]) {
    const snd = JSON.parse(m[1].replace(/;$/, ''));
    for (const k in snd) {
      if (Object.prototype.hasOwnProperty.call(snd, k) && snd[k]) {
        fs.writeFileSync(path.join(out, 'salawat_' + k + '.mp3'), Buffer.from(snd[k], 'base64'));
      }
    }
  }
}

console.log('audio ok', fs.readdirSync(out).length);
