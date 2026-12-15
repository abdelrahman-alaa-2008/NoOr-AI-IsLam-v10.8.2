package com.noor.islam;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** تنزيل APK التحديث من داخل التطبيق ثم فتح شاشة التثبيت مباشرة (ضغطة واحدة من المستخدم). */
final class Updater {
    private static volatile boolean busy = false;
    private Updater() {}

    static boolean canInstall(Activity a) {
        return Build.VERSION.SDK_INT < 26 || a.getPackageManager().canRequestPackageInstalls();
    }

    static void openInstallPermission(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) { android.util.Log.w("noor", "install perm", t); }
    }

    static void start(final Activity a, final String url) {
        if (busy) return;
        if (!canInstall(a)) { js(a, "need_permission", 0); openInstallPermission(a); return; }
        busy = true;
        new Thread(() -> {
            try {
                File dir = new File(a.getExternalFilesDir(null), "updates");
                if (!dir.exists()) dir.mkdirs();
                File[] old = dir.listFiles(); if (old != null) for (File f : old) f.delete();
                File out = new File(dir, "Noor-Islam-update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true); c.setConnectTimeout(20000); c.setReadTimeout(30000);
                int code = c.getResponseCode();
                if (code / 100 != 2) throw new RuntimeException("http " + code);
                long total = c.getContentLengthLong(), got = 0; int last = -1;
                try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n); got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : 0;
                        if (pct != last) { last = pct; js(a, "downloading", pct); }
                    }
                }
                if (out.length() < 1_000_000) throw new RuntimeException("file too small");
                js(a, "installing", 100);
                Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".noorfp", out);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable t) {
                android.util.Log.w("noor", "update failed", t);
                js(a, "error", 0);
            } finally { busy = false; }
        }, "noor-update").start();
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
