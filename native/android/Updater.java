// Noor Islam 10.9.1 — الإصدار يُقرأ من version.json (لا رقم ثابت هنا) وسرعة التحميل الداخلي دون تغيير.
package com.noor.islam;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** تنزيل APK التحديث من داخل التطبيق والتحقق من سلامته ثم فتح شاشة التثبيت. */
final class Updater {
    private static volatile boolean busy = false;
    private static final int BUFFER_SIZE = 65536; // 64 KB مناسب للشبكات البطيئة
    private static final int CONNECT_TIMEOUT_MS = 30000;
    private static final int READ_TIMEOUT_MS = 240000; // 4 دقائق للاتصال البطيء
    private static final long STALL_TIMEOUT_MS = 180000L; // 3 دقائق بدون أي بايت جديد
    private static final int MAX_DOWNLOAD_ATTEMPTS = 5;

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
            File tempOut = new File(dir, "Noor-Islam-update.apk.part");
            File out = new File(dir, "Noor-Islam-update.apk");
            try {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new RuntimeException("cannot create updates dir");
                }
                deleteIfExists(out);

                String resolvedUrl = url;
                boolean downloadedOk = false;

                for (int attempt = 1; attempt <= MAX_DOWNLOAD_ATTEMPTS; attempt++) {
                    try {
                        if (attempt > 1) {
                            // فقط بعد أول فشل نحاول فك التوجيه مرة واحدة كبديل
                            if (attempt == 2) {
                                resolvedUrl = resolveFinalUrl(url);
                            }
                            Thread.sleep(Math.min(8000L, 1500L * attempt));
                        }
                        downloadResumable(a, resolvedUrl, tempOut);
                        if (isValidApk(a, tempOut)) {
                            downloadedOk = true;
                            break;
                        }
                        android.util.Log.w("noor", "apk invalid after attempt " + attempt);
                        deleteIfExists(tempOut);
                    } catch (Throwable attemptErr) {
                        android.util.Log.w("noor", "download attempt " + attempt + " failed", attemptErr);
                        if (tempOut.exists() && tempOut.length() < 1024) {
                            deleteIfExists(tempOut);
                        }
                    }
                }

                if (!downloadedOk) {
                    deleteIfExists(tempOut);
                    js(a, "bad_apk", 0);
                    openInBrowser(a, url);
                    return;
                }

                if (!moveFile(tempOut, out)) {
                    throw new RuntimeException("failed to move apk into place");
                }

                js(a, "installing", 100);
                try {
                    installWithSession(a, out);
                } catch (Throwable st) {
                    android.util.Log.w("noor", "session install failed, falling back to intent", st);
                    installWithIntent(a, out);
                }
            } catch (Throwable t) {
                android.util.Log.w("noor", "update failed", t);
                deleteIfExists(tempOut);
                js(a, "error", 0);
            } finally {
                busy = false;
            }
        }, "noor-update").start();
    }

    private static void installWithIntent(Activity a, File out) {
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".noorfp", out);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            for (ResolveInfo ri : a.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)) {
                a.grantUriPermission(ri.activityInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        } catch (Throwable ignored) {}
        a.startActivity(i);
    }

    private static void installWithSession(final Activity a, File apk) throws Exception {
        final Context app = a.getApplicationContext();
        final PackageInstaller pi = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(app.getPackageName());
        params.setSize(apk.length());
        final int sessionId = pi.createSession(params);
        final String action = app.getPackageName() + ".NOOR_INSTALL_RESULT";

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try { c.startActivity(confirm); } catch (Throwable t) { android.util.Log.w("noor", "confirm start", t); }
                    }
                    return;
                }
                try { c.unregisterReceiver(this); } catch (Throwable ignored) {}
                if (status != PackageInstaller.STATUS_SUCCESS) {
                    android.util.Log.w("noor", "install status " + status + ": " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                    js(a, "error", 0);
                }
            }
        };
        IntentFilter filter = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }

        PackageInstaller.Session session = pi.openSession(sessionId);
        try {
            try (InputStream in = new FileInputStream(apk); OutputStream os = session.openWrite("noor-update.apk", 0, apk.length())) {
                byte[] buf = new byte[BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
                session.fsync(os);
            }
            Intent cb = new Intent(action).setPackage(app.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pend = PendingIntent.getBroadcast(app, sessionId, cb, flags);
            session.commit(pend.getIntentSender());
        } catch (Throwable t) {
            try { session.abandon(); } catch (Throwable ignored) {}
            try { app.unregisterReceiver(receiver); } catch (Throwable ignored) {}
            throw t instanceof Exception ? (Exception) t : new RuntimeException(t);
        } finally {
            try { session.close(); } catch (Throwable ignored) {}
        }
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

    private static String resolveFinalUrl(String urlStr) {
        String cur = urlStr;
        try {
            for (int hop = 0; hop < 6; hop++) {
                URL target = toUrl(cur);
                if (target == null) return urlStr;
                HttpURLConnection c = openHttp(target);
                try {
                    c.setInstanceFollowRedirects(false);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(CONNECT_TIMEOUT_MS);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("Range", "bytes=0-0");
                    c.setRequestProperty("User-Agent", "Mozilla/5.0");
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

    private static void downloadResumable(Activity a, String urlStr, File out) throws Exception {
        URL target = toUrl(urlStr);
        if (target == null) throw new MalformedURLException("invalid url");

        long existing = out.exists() ? out.length() : 0L;
        HttpURLConnection c = openHttp(target);
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (existing > 0) {
            c.setRequestProperty("Range", "bytes=" + existing + "-");
        }

        try {
            int code = c.getResponseCode();
            boolean append = false;
            long total = -1L;
            long got = 0L;

            if (code == HttpURLConnection.HTTP_PARTIAL && existing > 0) {
                append = true;
                got = existing;
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try {
                        total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim());
                    } catch (NumberFormatException ignored) {}
                }
            } else if (code / 100 == 2) {
                append = false;
                existing = 0L;
                long len = c.getContentLengthLong();
                total = len > 0 ? len : -1L;
            } else {
                throw new RuntimeException("http " + code);
            }

            int lastPct = -1;
            long lastUiAt = 0L;
            long lastProgressAt = SystemClock.elapsedRealtime();

            try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(out, append)) {
                byte[] buf = new byte[BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    got += n;
                    long now = SystemClock.elapsedRealtime();
                    lastProgressAt = now;
                    if (total > 0) {
                        int pct = (int) Math.min(99L, (got * 100L) / total);
                        if (pct != lastPct && (now - lastUiAt >= 1500L || pct - lastPct >= 2)) {
                            lastPct = pct;
                            lastUiAt = now;
                            js(a, "downloading", pct);
                        }
                    }
                    if (now - lastProgressAt > STALL_TIMEOUT_MS) {
                        throw new RuntimeException("download stalled");
                    }
                }
                os.flush();
            }

            if (total > 0 && got != total) {
                throw new RuntimeException("incomplete download " + got + "/" + total);
            }
            if (total > 0) {
                js(a, "downloading", 99);
            }
        } finally {
            c.disconnect();
        }
    }

    private static boolean isValidApk(Activity a, File f) {
        try {
            if (f == null || !f.exists() || f.length() < 1_000_000) return false;
            boolean hasManifest = false;
            try (ZipFile z = new ZipFile(f)) {
                ZipEntry manifest = z.getEntry("AndroidManifest.xml");
                hasManifest = manifest != null;
            }
            if (!hasManifest) return false;

            PackageInfo pi = a.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || !a.getPackageName().equals(pi.packageName)) return false;

            long newCode = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            PackageInfo cur = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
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

    private static boolean moveFile(File src, File dst) {
        if (src.renameTo(dst)) return true;
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            deleteIfExists(src);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("noor", "copy fallback failed", t);
            deleteIfExists(dst);
            return false;
        }
    }

    private static void openInBrowser(Activity a, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            android.util.Log.w("noor", "open browser", t);
        }
    }

    private static void deleteIfExists(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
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
