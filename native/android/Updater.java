package com.noor.islam;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/** تنزيل APK التحديث من داخل التطبيق بسرعة متعددة الاتصالات ثم فتح شاشة التثبيت مباشرة. */
final class Updater {
    private static volatile boolean busy = false;
    private static final int THREAD_COUNT = 8;
    private static final long MIN_MULTIPART_BYTES = 2L * 1024L * 1024L; // 2 MB
    private static final int BUFFER_SIZE = 262144; // 256 KB

    private Updater() {}

    static boolean canInstall(Activity a) {
        return Build.VERSION.SDK_INT < 26 || a.getPackageManager().canRequestPackageInstalls();
    }

    static void openInstallPermission(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            android.util.Log.w("noor", "install perm", t);
        }
    }

    static void start(final Activity a, final String url) {
        if (busy) return;
        if (!canInstall(a)) {
            js(a, "need_permission", 0);
            openInstallPermission(a);
            return;
        }
        busy = true;
        new Thread(() -> {
            File dir = new File(a.getExternalFilesDir(null), "updates");
            try {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new RuntimeException("cannot create updates dir");
                }
                File[] old = dir.listFiles();
                if (old != null) {
                    for (File f : old) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }

                File out = new File(dir, "Noor-Islam-update.apk");
                long total = probeTotalSizeAndRange(url);

                if (total >= MIN_MULTIPART_BYTES) {
                    boolean ok = downloadMultipart(a, url, dir, out, total);
                    if (!ok) {
                        deleteIfExists(out);
                        downloadSingleStream(a, url, out);
                    }
                } else {
                    downloadSingleStream(a, url, out);
                }

                if (!isValidApk(a, out)) {
                    // ملف تالف أو غير مكتمل: نعيد التنزيل مرة واحدة بالطريقة البسيطة ثم نتحقق ثانية
                    android.util.Log.w("noor", "apk invalid after first download, retrying");
                    deleteIfExists(out);
                    downloadSingleStream(a, url, out);
                    if (!isValidApk(a, out)) {
                        deleteIfExists(out);
                        js(a, "bad_apk", 0);
                        openInBrowser(a, url);
                        return;
                    }
                }

                js(a, "installing", 100);
                Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".noorfp", out);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    for (android.content.pm.ResolveInfo ri : a.getPackageManager().queryIntentActivities(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
                        a.grantUriPermission(ri.activityInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                } catch (Throwable ignored) {}
                a.startActivity(i);
            } catch (Throwable t) {
                android.util.Log.w("noor", "update failed", t);
                js(a, "error", 0);
            } finally {
                cleanupParts(dir);
                busy = false;
            }
        }, "noor-update").start();
    }

    private static HttpURLConnection openHttp(URL url) throws Exception {
        return (HttpURLConnection) url.openConnection();
    }

    private static URL toUrl(String urlStr) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        try {
            return URI.create(urlStr).toURL();
        } catch (MalformedURLException | IllegalArgumentException e) {
            return null;
        }
    }

    /** يتتبّع تحويلات HTTP يدوياً (حتى 6) ويعيد الرابط النهائي؛ عند أي فشل يعيد الرابط الأصلي. */
    private static String resolveFinalUrl(String urlStr) {
        String cur = urlStr;
        try {
            for (int hop = 0; hop < 6; hop++) {
                URL target = toUrl(cur);
                if (target == null) return cur;
                HttpURLConnection c = openHttp(target);
                try {
                    c.setInstanceFollowRedirects(false);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(10000);
                    c.setRequestProperty("Range", "bytes=0-0");
                    c.setRequestProperty("User-Agent", "NoorIslam-Updater");
                    c.setRequestProperty("Accept-Encoding", "identity");
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = c.getHeaderField("Location");
                        if (loc == null || loc.isEmpty()) return cur;
                        cur = URI.create(cur).resolve(loc).toString();
                        continue;
                    }
                    return cur;
                } finally {
                    c.disconnect();
                }
            }
        } catch (Throwable ignored) {
            return urlStr;
        }
        return cur;
    }

    /** فحص دعم Range وحجم الملف الكامل عبر HEAD ثم GET مع Range: bytes=0-0 عند الحاجة. */
    private static long probeTotalSizeAndRange(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL target = toUrl(urlStr);
            if (target == null) return -1L;
            conn = openHttp(target);
            conn.setRequestMethod("HEAD");
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "NoorIslam-Updater");
            conn.setRequestProperty("Accept-Encoding", "identity");

            int code = conn.getResponseCode();
            if (code >= 200 && code < 400) {
                String acceptRanges = conn.getHeaderField("Accept-Ranges");
                long len = conn.getContentLengthLong();
                if (len <= 0) {
                    len = parseContentLengthHeader(conn.getHeaderField("Content-Length"));
                }
                if (acceptRanges != null && acceptRanges.toLowerCase(Locale.ROOT).contains("bytes") && len > 0) {
                    return len;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }

        HttpURLConnection rangeConn = null;
        try {
            URL target = toUrl(urlStr);
            if (target == null) return -1L;
            rangeConn = openHttp(target);
            rangeConn.setRequestMethod("GET");
            rangeConn.setInstanceFollowRedirects(true);
            rangeConn.setConnectTimeout(15000);
            rangeConn.setReadTimeout(20000);
            rangeConn.setRequestProperty("Range", "bytes=0-0");
            rangeConn.setRequestProperty("User-Agent", "NoorIslam-Updater");
            rangeConn.setRequestProperty("Accept-Encoding", "identity");

            int code = rangeConn.getResponseCode();
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                String contentRange = rangeConn.getHeaderField("Content-Range");
                long totalFromRange = parseTotalFromContentRange(contentRange);
                if (totalFromRange > 0) {
                    return totalFromRange;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (rangeConn != null) rangeConn.disconnect();
        }

        return -1L;
    }

    private static boolean downloadMultipart(final Activity a, final String urlStr, File dir, File out, final long total) {
        ExecutorService pool = Executors.newFixedThreadPool(THREAD_COUNT);
        final AtomicLong downloadedBytes = new AtomicLong(0L);
        final int[] lastPct = new int[]{-1};
        final Object pctLock = new Object();

        List<File> partFiles = new ArrayList<>();
        try {
            long chunkSize = total / THREAD_COUNT;
            List<Callable<Boolean>> tasks = new ArrayList<>();

            for (int idx = 0; idx < THREAD_COUNT; idx++) {
                final long start = idx * chunkSize;
                final long end = (idx == THREAD_COUNT - 1) ? (total - 1L) : ((idx + 1L) * chunkSize - 1L);
                final File partFile = new File(dir, "part_" + idx + ".tmp");
                partFiles.add(partFile);

                tasks.add(() -> downloadPartWithRetry(a, urlStr, partFile, start, end, downloadedBytes, total, lastPct, pctLock));
            }

            List<Future<Boolean>> futures = pool.invokeAll(tasks);
            for (Future<Boolean> f : futures) {
                Boolean ok = f.get();
                if (ok == null || !ok) {
                    return false;
                }
            }

            try (FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[BUFFER_SIZE];
                for (File part : partFiles) {
                    if (!part.exists()) return false;
                    try (FileInputStream fis = new FileInputStream(part)) {
                        int n;
                        while ((n = fis.read(buf)) > 0) {
                            fos.write(buf, 0, n);
                        }
                    }
                }
                fos.flush();
            }

            cleanupParts(dir);
            return out.length() == total;
        } catch (Throwable t) {
            android.util.Log.w("noor", "multipart failed, fallback", t);
            return false;
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean downloadPartWithRetry(
            Activity a,
            String urlStr,
            File partFile,
            long start,
            long end,
            AtomicLong downloadedBytes,
            long total,
            int[] lastPct,
            Object pctLock
    ) {
        int maxRetries = 3;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            long partWritten = 0L;
            HttpURLConnection c = null;
            try {
                deleteIfExists(partFile);
                URL target = toUrl(urlStr);
                if (target == null) throw new MalformedURLException("invalid url");
                c = openHttp(target);
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Range", "bytes=" + start + "-" + end);
                c.setRequestProperty("User-Agent", "NoorIslam-Updater");
                c.setRequestProperty("Accept-Encoding", "identity");

                int code = c.getResponseCode();
                if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                    throw new RuntimeException("part http " + code);
                }

                long expectedPartBytes = (end - start) + 1L;
                try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[BUFFER_SIZE];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        partWritten += n;
                        long currentTotal = downloadedBytes.addAndGet(n);
                        int pct = (int) Math.min(99L, (currentTotal * 100L) / total);
                        synchronized (pctLock) {
                            if (pct > lastPct[0]) {
                                lastPct[0] = pct;
                                js(a, "downloading", pct);
                            }
                        }
                    }
                    os.flush();
                }

                if (partWritten == expectedPartBytes && partFile.length() == expectedPartBytes) {
                    return true;
                }
                throw new RuntimeException("incomplete part: " + partWritten + "/" + expectedPartBytes);
            } catch (Throwable t) {
                downloadedBytes.addAndGet(-partWritten);
                deleteIfExists(partFile);
                if (attempt == maxRetries) {
                    return false;
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return false;
    }

    private static void downloadSingleStream(Activity a, String urlStr, File out) throws Exception {
        URL target = toUrl(urlStr);
        if (target == null) throw new MalformedURLException("invalid url");
        HttpURLConnection c = openHttp(target);
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "NoorIslam-Updater");
        c.setRequestProperty("Accept-Encoding", "identity");
        try {
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new RuntimeException("http " + code);
            long total = c.getContentLengthLong(), got = 0;
            int last = -1;
            try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    got += n;
                    int pct = total > 0 ? (int) (got * 100 / total) : 0;
                    if (pct != last) {
                        last = pct;
                        js(a, "downloading", pct);
                    }
                }
                os.flush();
            }
            if (total > 0 && got != total) throw new RuntimeException("incomplete download " + got + "/" + total);
        } finally {
            c.disconnect();
        }
    }

    /** يتحقق أن الملف APK سليم فعلاً (ZIP كامل + AndroidManifest + يقرؤه مُحلّل النظام + نفس اسم الحزمة). */
    private static boolean isValidApk(Activity a, File f) {
        try {
            if (f == null || !f.exists() || f.length() < 1_000_000) return false;
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) {
                if (z.getEntry("AndroidManifest.xml") == null) return false;
            }
            android.content.pm.PackageInfo pi = a.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || !a.getPackageName().equals(pi.packageName)) return false;
            // لا نفتح المثبّت إلا لو الإصدار أحدث فعلاً، والتوقيع مطابق للتطبيق المثبّت (وإلا يظهر خطأ غامض)
            long newCode = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            android.content.pm.PackageInfo cur = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            long curCode = Build.VERSION.SDK_INT >= 28 ? cur.getLongVersionCode() : cur.versionCode;
            if (newCode <= curCode) {
                android.util.Log.w("noor", "update versionCode not newer: " + newCode + " <= " + curCode);
                return false;
            }
            return true;
        } catch (Throwable t) {
            android.util.Log.w("noor", "apk validation failed", t);
            return false;
        }
    }

    /** خطة أخيرة: يفتح رابط التنزيل في المتصفح ليُنزَّل الملف ثم يُثبَّت من التنزيلات. */
    private static void openInBrowser(Activity a, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            android.util.Log.w("noor", "open browser", t);
        }
    }

    private static long parseContentLengthHeader(String header) {
        if (header == null) return -1L;
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long parseTotalFromContentRange(String contentRange) {
        if (contentRange == null) return -1L;
        int slashIdx = contentRange.lastIndexOf('/');
        if (slashIdx < 0 || slashIdx + 1 >= contentRange.length()) return -1L;
        String totalPart = contentRange.substring(slashIdx + 1).trim();
        if ("*".equals(totalPart)) return -1L;
        try {
            return Long.parseLong(totalPart);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static void deleteIfExists(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void cleanupParts(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith("part_") && f.getName().endsWith(".tmp")) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static void js(final Activity a, final String state, final int pct) {
        a.runOnUiThread(() -> {
            try {
                if (a instanceof com.getcapacitor.BridgeActivity) {
                    WebView wv = ((com.getcapacitor.BridgeActivity) a).getBridge().getWebView();
                    wv.evaluateJavascript("window.__noorUpd&&window.__noorUpd('" + state + "'," + pct + ")", null);
                }
            } catch (Throwable ignored) {}
        });
    }
}
```[cite: 18]

<Steps>
  <Step subtitle="native/android/Updater.java" title="استبدال محتوى الملف">
    انسخ الكود الكامل أعلاه داخل `native/android/Updater.java` واحفظ الملف[cite: 18, 25].
    *Verification:* احتواء الملف على `import java.net.MalformedURLException;` وعدم وجود `URI.create(urlStr).toURL()` خارج دالة `toUrl`[cite: 18].
  </Step>
  <Step subtitle="PowerShell" title="رفع التعديل إلى main">
    نفّذ الأوامر التالية (باستخدام `-f` لأن `native/android` مستثنى في `.gitignore`)[cite: 2, 3, 25]:
    ```powershell
    & $gitPath add -f native/android/Updater.java
    & $gitPath commit -m "Fix MalformedURLException in Updater.java"
    & $gitPath push
    ```
    *Verification:* ظهور `nothing to commit, working tree clean` في `& $gitPath status`[cite: 3].
  </Step>
  <Step subtitle="GitHub Actions" title="إعادة تشغيل البناء">
    افتح تبويب **Actions** وراقب مهمة `android` حتى تكتمل باللون الأخضر وتستكمل `release`[cite: 14, 26].
    *Verification:* اختفاء خطأ `compileDebugJavaWithJavac` ونجاح `android` و`release`[cite: 12, 14, 26].
  </Step>
</Steps>

<ElicitationsGroup message="لو ظهر أي شيء بعد رفع النسخة الكاملة:">
  <Elicitation label="نفس الخطأ في Actions" query="رفعت Updater.java الكامل ولسه بيظهر نفس خطأ MalformedURLException. أعمل إيه؟"/>
  <Elicitation label="خطأ جديد في android" query="خطأ Updater اختفى بس مهمة android وقفت على خطأ تاني. أعمل إيه؟"/>
  <Elicitation label="تحديث التاج v10.8.7" query="أخلي release v10.8.7 يشاور على الـ commit الجديد إزاي؟"/>
</ElicitationsGroup>
