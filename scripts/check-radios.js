// يفحص روابط البث الإذاعي فعلياً (GET بنطاق صغير) ويكتب جدولاً في ملخص GitHub Actions.
// الاستخدام: node scripts/check-radios.js   (STRICT=1 يجعل الخطوة تفشل لو إذاعة بلا أي مصدر حي)
const fs = require('fs');
const html = fs.readFileSync('www/index.html', 'utf8');

const stations = new Map(); // اسم -> قائمة روابط
const add = (name, urls) => stations.set(name, [...new Set([...(stations.get(name) || []), ...urls])]);

// إذاعات qurango.net: مصدر رئيسي + backup.qurango.net
for (const m of html.matchAll(/qurango\('([\w-]+)'\)/g)) {
  add('qurango/' + m[1], [`https://qurango.net/radio/${m[1]}`, `https://backup.qurango.net/radio/${m[1]}`]);
}
// القاهرة والسعودية (روابط radiojar الثابتة)
const fb = html.match(/const DYN_FALLBACK = \{([\s\S]*?)\n\s*\};/);
if (fb) {
  for (const k of ['cairo', 'saudi']) {
    const mm = fb[1].match(new RegExp(k + ":\\s*\\[([^\\]]*)\\]"));
    if (mm) add('dyn:' + k, [...mm[1].matchAll(/'(https?:[^']+)'/g)].map((x) => x[1]));
  }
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
  const rows = ['| الإذاعة | الرابط | النتيجة | HTTP | النوع | ms |', '|---|---|---|---|---|---|'];
  let strictFail = [];
  for (const [name, urls] of stations) {
    const res = await Promise.all(urls.map(probe));
    res.forEach((r, i) => rows.push(`| ${name} | ${urls[i]} | ${r.ok ? '✅ حي' : '❌ لا يعمل'} | ${r.status} | ${r.ct} | ${r.ms} |`));
    if (!res.some((r) => r.ok)) strictFail.push(name);
  }
  const out = rows.join('\n') + `\n\nإذاعات بلا أي مصدر حي: ${strictFail.length ? strictFail.join(', ') : 'لا يوجد'}\n`;
  console.log(out);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, '## فحص الإذاعات\n' + out);
  if (process.env.STRICT && strictFail.length) process.exit(1);
})();
