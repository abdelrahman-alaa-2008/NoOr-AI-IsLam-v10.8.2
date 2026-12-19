// نور الإسلام 10.9.1 — فحص حقيقي للبث الإذاعي (وليس مجرد HTTP 200).
// لكل رابط: GET بلا كاش → نقرأ ~24KB فعلياً → نتحقق أن البايتات إطار صوت حقيقي (MP3/ADTS/OGG/ICY)
// ثم نحكم هل هو «بث حي» (بلا Content-Length ولا Content-Range إجمالي) أم «ملف مسجّل» (مصحف قارئ).
// إذاعات QRP_* (القاهرة/السعودية) يجب أن يكون لها مصدر «بث حي» واحد على الأقل، وإلا يفشل الفحص مع STRICT=1.
// الاستخدام: node scripts/check-radios.js        (STRICT=1 يُفشل الخطوة عند إذاعة QRP بلا بث حي)
const fs = require('fs');
const html = fs.readFileSync('www/index.html', 'utf8');

const stations = new Map(); // اسم -> {kind, items:[{url, src}]}
const add = (name, urls, src, kind) => {
  const cur = stations.get(name) || { kind: kind || 'live', items: [] };
  for (const url of urls) if (url && /^https?:/i.test(url) && !cur.items.some((x) => x.url === url)) cur.items.push({ url, src });
  stations.set(name, cur);
};

// إذاعات qurango.net (قرّاء/مواضيع) — تُفحص كمرجع، وليست بديلاً للقاهرة/السعودية
for (const m of html.matchAll(/qurango\('([\w-]+)'\)/g)) {
  add('qurango/' + m[1], [`https://qurango.net/radio/${m[1]}`, `https://backup.qurango.net/radio/${m[1]}`], 'ثابت', 'reciter');
}
// الروابط الثابتة لإذاعات QRP_* من QRP_STREAMS في التطبيق
const fb = html.match(/const QRP_STREAMS = \{([\s\S]*?)\n\s*\};/);
const QRP = { cairo: 'QRP_CAIRO', saudi: 'QRP_SAUDI' };
for (const [k, id] of Object.entries(QRP)) {
  const mm = fb && fb[1].match(new RegExp(k + ':\\s*\\[([^\\]]*)\\]'));
  add(id, mm ? [...mm[1].matchAll(/'(https?:[^']+)'/g)].map((x) => x[1]) : [], 'ثابت', 'live');
}
add('dyn:algeria', [], 'ثابت', 'live');

// نفس فلتر التطبيق الصارم (يرفض أسماء القرّاء/المصاحف)
const DYN = {
  cairo: { id: 'QRP_CAIRO', mq: /(القاهر|مصر|cairo|egypt)/i, cc: 'EG' },
  saudi: { id: 'QRP_SAUDI', mq: /(السعود|مكة|مكه|saudi|makkah|mecca)/i, cc: 'SA' },
  algeria: { id: 'dyn:algeria', mq: /(الجزائر|algeria|algerie)/i, cc: 'DZ' },
};
const QURAN_RE = /(قرآن|قران|quran|koran)/i;
const QRP_REJECT = /(الشيخ|القارئ|قارئ|بصوت|مرتل|مجود|معلم|مصحف|تلاوات|الحصري|الحصرى|المنشاوي|عبد الباسط|عبدالباسط|مصطفى إسماعيل|البنا|العفاسي|السديس|الشريم|المعيقلي|الدوسري|الغامدي|العجمي|الرفاعي|reciter|sheikh|sheik|husary|hussary|minshawi|abdulbasit|abdul basit|ismail|banna|afasy|sudais|shuraim|dosari|ghamdi|ajmy|ajmi)/i;
const okName = (d, n) => d.mq.test(n) && QURAN_RE.test(n) && /(إذاعة|اذاعة|radio|راديو)/i.test(n) && !QRP_REJECT.test(n);
const jget = async (url) => {
  try {
    const r = await fetch(url, { cache: 'no-store', headers: { 'User-Agent': 'Mozilla/5.0' }, signal: AbortSignal.timeout(12000) });
    return r.ok ? await r.json() : null;
  } catch (e) { return null; }
};
async function dynamicSources() {
  const mq = await jget('https://www.mp3quran.net/api/v3/radios?language=ar');
  const arr = (mq && (mq.radios || mq.radio)) || [];
  for (const d of Object.values(DYN)) {
    add(d.id, arr.filter((r) => r && r.url && okName(d, String(r.name || ''))).map((r) => String(r.url).trim()), 'MP3Quran', 'live');
    const rb = await jget(`https://de1.api.radio-browser.info/json/stations/search?countrycode=${d.cc}&name=quran&hidebroken=true&order=clickcount&reverse=true&limit=25`);
    if (Array.isArray(rb)) add(d.id, rb.filter((x) => x && okName(d, String(x.name || ''))).slice(0, 4).map((x) => String(x.url_resolved || x.url || '').trim()), 'Radio Browser', 'live');
  }
}

// هل البايتات إطار صوت حقيقي؟
function sniff(buf) {
  if (!buf || buf.length < 4) return '';
  const s4 = buf.slice(0, 4).toString('latin1');
  if (s4 === 'OggS') return 'ogg';
  if (s4.slice(0, 3) === 'ID3') return 'mp3(id3)';
  if (s4 === 'ICY ') return 'icy';
  if (s4 === 'RIFF' || s4 === 'fLaC') return s4.toLowerCase();
  for (let i = 0; i < Math.min(buf.length - 1, 4096); i++) {
    if (buf[i] === 0xff && (buf[i + 1] & 0xf6) === 0xf0) return 'aac(adts)';
    if (buf[i] === 0xff && (buf[i + 1] & 0xe0) === 0xe0 && ((buf[i + 1] >> 1) & 3) !== 0) return 'mp3';
  }
  return '';
}

async function probe(url) {
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), 10000);
  const t0 = Date.now();
  try {
    // لا Range: البث الحي يتجاهله، والملف المسجّل سيكشف حجمه فنفرّق بينهما. ونمنع أي كاش.
    const r = await fetch(url, { signal: ctl.signal, cache: 'no-store', headers: { 'Cache-Control': 'no-cache', Pragma: 'no-cache', 'User-Agent': 'Mozilla/5.0', 'Icy-MetaData': '0' } });
    const ct = (r.headers.get('content-type') || '').toLowerCase();
    const len = r.headers.get('content-length');
    const cr = r.headers.get('content-range');
    let got = 0; const chunks = [];
    if (r.body) {
      const rd = r.body.getReader();
      while (got < 24576 && Date.now() - t0 < 8000) {
        const { value, done } = await rd.read();
        if (done) break;
        if (value) { chunks.push(Buffer.from(value)); got += value.length; }
      }
      try { await rd.cancel(); } catch (e) { /* لا شيء */ }
    }
    const buf = Buffer.concat(chunks);
    const fmt = sniff(buf);
    const audioCT = /audio|mpeg|aac|ogg|octet-stream|mpegurl/.test(ct);
    const finite = (len && Number(len) > 0) || (cr && /\/\d+$/.test(cr));
    const ok = r.status < 400 && got >= 8192 && audioCT && !!fmt;
    return { ok, live: ok && !finite, status: r.status, ct, fmt, bytes: got, ms: Date.now() - t0, finite: !!finite };
  } catch (e) {
    return { ok: false, live: false, status: 0, ct: String(e.name || e.message), fmt: '', bytes: 0, ms: Date.now() - t0, finite: false };
  } finally { clearTimeout(timer); }
}

(async () => {
  await dynamicSources();
  const rows = ['| الإذاعة | المصدر | الرابط | النتيجة | HTTP | النوع | الصيغة | KB | ms |', '|---|---|---|---|---|---|---|---|---|'];
  const strictFail = [];
  let live = 0, dead = 0, file = 0;
  for (const [name, st] of stations) {
    const res = await Promise.all(st.items.map((x) => probe(x.url)));
    res.forEach((r, i) => {
      const tag = !r.ok ? '❌ معطّل' : r.live ? '✅ بث حي' : '⚠️ ملف مسجّل (ليس بثاً)';
      if (!r.ok) dead++; else if (r.live) live++; else file++;
      rows.push(`| ${name} | ${st.items[i].src} | ${st.items[i].url} | ${tag} | ${r.status} | ${r.ct} | ${r.fmt || '-'} | ${(r.bytes / 1024).toFixed(1)} | ${r.ms} |`);
    });
    const need = /^QRP_/.test(name) ? res.some((r) => r.live) : res.some((r) => r.ok);
    if (!need && (/^QRP_/.test(name) || st.items.length)) strictFail.push(name + (/^QRP_/.test(name) ? ' (يتطلب بثاً حياً)' : ''));
  }
  const out = rows.join('\n') + `\n\nبث حي: ${live} — ملف مسجّل: ${file} — معطّل: ${dead}\nإذاعات بلا مصدر صالح: ${strictFail.length ? strictFail.join(', ') : 'لا يوجد'}\n`;
  console.log(out);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, '## فحص الإذاعات (10.9.1)\n' + out);
  if (process.env.STRICT && strictFail.length) process.exit(1);
})();
