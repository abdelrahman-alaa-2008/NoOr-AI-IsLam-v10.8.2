package com.noor.islam;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** تنزيل APK التحديث من داخل التطبيق والتحقق من سلامته ثم فتح شاشة التثبيت. */
final class Updater {
    private static volatile boolean busy = false;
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
            File tempOut = new File(dir, "Noor-Islam-update.apk.part");
            File out = new File(dir, "Noor-Islam-update.apk");
            try {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new RuntimeException("cannot create updates dir");
                }
                cleanupDir(dir);

                String finalUrl = resolveFinalUrl(url);
                downloadSingleStream(a, finalUrl, tempOut);

                if (!isValidApk(a, tempOut)) {
                    android.util.Log.w("noor", "apk invalid after first download, retrying");
                    deleteIfExists(tempOut);
                    downloadSingleStream(a, url, tempOut);
                    if (!isValidApk(a, tempOut)) {
                        deleteIfExists(tempOut);
                        js(a, "bad_apk", 0);
                        openInBrowser(a, url);
                        return;
                    }
                }

                deleteIfExists(out);
                if (!moveFile(tempOut, out)) {
                    throw new RuntimeException("failed to move apk into place");
                }

                js(a, "installing", 100);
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
            } catch (Throwable t) {
                android.util.Log.w("noor", "update failed", t);
                deleteIfExists(tempOut);
                js(a, "error", 0);
            } finally {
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
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(15000);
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

    private static void downloadSingleStream(Activity a, String urlStr, File out) throws Exception {
        URL target = toUrl(urlStr);
        if (target == null) throw new MalformedURLException("invalid url");
        HttpURLConnection c = openHttp(target);
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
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
                    int pct = total > 0 ? (int) Math.min(99L, (got * 100L) / total) : 0;
                    if (pct != last) {
                        last = pct;
                        js(a, "downloading", pct);
                    }
                }
                os.flush();
            }
            if (total > 0 && got != total) {
                throw new RuntimeException("incomplete download " + got + "/" + total);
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

    private static void cleanupDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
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
