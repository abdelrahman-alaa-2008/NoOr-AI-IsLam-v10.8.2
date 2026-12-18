// يفحص روابط البث الإذاعي فعلياً (GET بنطاق صغير) ويكتب جدولاً في ملخص GitHub Actions.
// يغطي: الروابط الثابتة + ما يجلبه التطبيق ديناميكياً (MP3Quran / Radio Browser / صفحة surahquran) لمصر والسعودية والجزائر.
// الاستخدام: node scripts/check-radios.js   (STRICT=1 يجعل الخطوة تفشل لو إذاعة بلا أي مصدر حي)
const fs = require('fs');
const html = fs.readFileSync('www/index.html', 'utf8');

const stations = new Map(); // اسم -> [{url, src}]
const add = (name, urls, src) => {
  const cur = stations.get(name) || [];
  for (const url of urls) if (url && !cur.some((x) => x.url === url)) cur.push({ url, src });
  stations.set(name, cur);
};

// إذاعات qurango.net: مصدر رئيسي + backup.qurango.net
for (const m of html.matchAll(/qurango\('([\w-]+)'\)/g)) {
  add('qurango/' + m[1], [`https://qurango.net/radio/${m[1]}`, `https://backup.qurango.net/radio/${m[1]}`], 'ثابت');
}
// القاهرة والسعودية والجزائر: الروابط الثابتة من DYN_FALLBACK
const fb = html.match(/const DYN_FALLBACK = \{([\s\S]*?)\n\s*\};/);
for (const k of ['cairo', 'saudi', 'algeria']) {
  const mm = fb && fb[1].match(new RegExp(k + ':\\s*\\[([^\\]]*)\\]'));
  add('dyn:' + k, mm ? [...mm[1].matchAll(/'(https?:[^']+)'/g)].map((x) => x[1]) : [], 'ثابت');
}

const DYN = {
  cairo: { mq: /(القاهر|مصر|cairo|egypt)/i, cc: 'EG' },
  saudi: { mq: /(السعود|مكة|مكه|saudi|makkah|mecca)/i, cc: 'SA' },
  algeria: { mq: /(الجزائر|algeria|algerie)/i, cc: 'DZ' },
};
const jget = async (url) => {
  try {
    const r = await fetch(url, { headers: { 'User-Agent': 'Mozilla/5.0' }, signal: AbortSignal.timeout(12000) });
    return r.ok ? await r.json() : null;
  } catch (e) { return null; }
};

async function dynamicSources() {
  const mq = await jget('https://www.mp3quran.net/api/v3/radios?language=ar');
  const arr = (mq && (mq.radios || mq.radio)) || [];
  for (const [k, d] of Object.entries(DYN)) {
    add('dyn:' + k, arr.filter((r) => r && r.url && d.mq.test(String(r.name || '')) && /(قرآن|قران|quran)/i.test(String(r.name || ''))).map((r) => String(r.url).trim()), 'MP3Quran');
    const rb = await jget(`https://de1.api.radio-browser.info/json/stations/search?countrycode=${d.cc}&name=quran&hidebroken=true&order=clickcount&reverse=true&limit=8`);
    if (Array.isArray(rb)) add('dyn:' + k, rb.slice(0, 4).map((x) => String(x.url_resolved || x.url || '').trim()), 'Radio Browser');
  }
  // صفحة surahquran للجزائر (نفس منطق sqParse في التطبيق)
  try {
    const t = await (await fetch('https://surahquran.com/Radio-Quran-Algeria.html', { headers: { 'User-Agent': 'Mozilla/5.0' }, signal: AbortSignal.timeout(12000) })).text();
    const bad = /surahquran\.com|pinimg|wikipedia|googleapis|gstatic|\.(png|jpe?g|svg|webp|css|js)(\?|$)/i;
    const all = (t.match(/https?:\/\/[^\s"'<>)\]\\]+/g) || []).filter((x) => !bad.test(x));
    const f = all.find((x) => /radiojar\.com|qurango\.net/i.test(x)) || all.find((x) => /\.(mp3|aac|m3u8)(\?|$)|\/(stream|live|listen|radio)[\/?]|:\d{4}\/?/i.test(x));
    if (f) add('dyn:algeria', [f], 'surahquran');
  } catch (e) { /* يُسجَّل كغياب مصدر */ }
}

async function probe(url) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), 9000);
  const t0 = Date.now();
  try {
    const r = await fetch(url, { signal: ctl.signal, headers: { Range: 'bytes=0-4095', 'User-Agent': 'Mozilla/5.0', 'Icy-MetaData': '0' } });
    const ct = (r.headers.get('content-type') || '').toLowerCase();
    let bytes = 0;
    if (r.body) {
      const rd = r.body.getReader();
      const { value } = await rd.read();
      bytes = value ? value.length : 0;
      try { await rd.cancel(); } catch (e) {}
    }
    const audio = /audio|mpeg|aac|ogg|octet-stream|mpegurl/.test(ct);
    return { ok: r.status < 400 && bytes > 0 && audio, status: r.status, ct, bytes, ms: Date.now() - t0 };
  } catch (e) {
    return { ok: false, status: 0, ct: String(e.name || e.message), bytes: 0, ms: Date.now() - t0 };
  } finally { clearTimeout(t); }
}

(async () => {
  await dynamicSources();
  const rows = ['| الإذاعة | المصدر | الرابط | النتيجة | HTTP | النوع | البروتوكول | ms |', '|---|---|---|---|---|---|---|---|'];
  const strictFail = [];
  let live = 0, dead = 0;
  for (const [name, items] of stations) {
    const res = await Promise.all(items.map((x) => probe(x.url)));
    res.forEach((r, i) => {
      r.ok ? live++ : dead++;
      rows.push(`| ${name} | ${items[i].src} | ${items[i].url} | ${r.ok ? '✅ حي' : '❌ معطّل'} | ${r.status} | ${r.ct} | ${/^https:/i.test(items[i].url) ? 'https' : 'http (قد يُحجب كمحتوى مختلط)'} | ${r.ms} |`);
    });
    if (!res.some((r) => r.ok)) strictFail.push(name);
  }
  const out = rows.join('\n') + `\n\nحي: ${live} — معطّل: ${dead}\nإذاعات بلا أي مصدر حي: ${strictFail.length ? strictFail.join(', ') : 'لا يوجد'}\n`;
  console.log(out);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, '## فحص الإذاعات\n' + out);
  if (process.env.STRICT && strictFail.length) process.exit(1);
})();
