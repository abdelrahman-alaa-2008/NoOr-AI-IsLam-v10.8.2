// ينسخ أصوات الأذان من www/audio والصلاة على النبي من www/index.html إلى res/raw
const fs = require('fs');
const out = 'android/app/src/main/res/raw';
fs.mkdirSync(out, { recursive: true });
for (const f of fs.readdirSync('www/audio')) if (!f.startsWith('tauba_')) fs.copyFileSync('www/audio/' + f, out + '/' + f);
const html = fs.readFileSync('www/index.html', 'utf8');
const snd = JSON.parse(html.match(/window\.NOOR_SND=(\{[\s\S]*?\});?\s*<\/script>/)[1].replace(/;$/, ''));
for (const k in snd) fs.writeFileSync(out + '/salawat_' + k + '.mp3', Buffer.from(snd[k], 'base64'));
console.log('audio ok', fs.readdirSync(out).length);
