package com.noor.islam;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** الجسور التي تتوقعها صفحة التطبيق: window.AndroidAdhan و window.AndroidNative */
public class NoorBridge {
    private final Activity act;
    private final Context ctx;

    NoorBridge(Activity a) { act = a; ctx = a.getApplicationContext(); }

    /* ---------- AndroidAdhan ---------- */
    public static class Adhan {
        private final NoorBridge b;
        Adhan(NoorBridge b) { this.b = b; }

        @JavascriptInterface public void schedule(String json) { Scheduler.scheduleAdhan(b.ctx, json); }

        @JavascriptInterface public void stop() {
            Intent s = new Intent(b.ctx, AudioService.class).setAction("noor.STOP");
            try { b.ctx.startService(s); } catch (Exception ignored) {}
        }

        @JavascriptInterface public void test(String voice) { Scheduler.testAdhan(b.ctx, voice); }

        @JavascriptInterface public boolean saveVoice(String id, String base64) {
            if (id == null || !id.matches("custom_[0-9]+|salawat_custom|pre_custom|say_(pre|now)_(fajr|dhuhr|asr|maghrib|isha)")) return false;
            if (base64 == null || base64.isEmpty()) {
                //noinspection ResultOfMethodCallIgnored
                new File(b.ctx.getFilesDir(), id + ".mp3").delete();
                return true;
            }
            try (FileOutputStream out = new FileOutputStream(new File(b.ctx.getFilesDir(), id + ".mp3"))) {
                out.write(android.util.Base64.decode(base64, android.util.Base64.DEFAULT));
                return true;
            } catch (Exception e) { return false; }
        }

        @JavascriptInterface public void download(String id, String name) {
            try {
                int res = b.ctx.getResources().getIdentifier(id, "raw", b.ctx.getPackageName());
                if (res == 0) return;

                Uri mediaUri = null;
                OutputStream out;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, "audio/mpeg");
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    mediaUri = b.ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (mediaUri == null) throw new IllegalStateException("null media uri");
                    out = b.ctx.getContentResolver().openOutputStream(mediaUri);
                } else {
                    File dir = b.ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null || (!dir.exists() && !dir.mkdirs())) throw new IllegalStateException("no download dir");
                    out = new FileOutputStream(new File(dir, name));
                }

                if (out == null) throw new IllegalStateException("null output stream");

                try (InputStream in = b.ctx.getResources().openRawResource(res); OutputStream target = out) {
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        target.write(buf, 0, r);
                    }
                    target.flush();
                }

                final String msg = "تم الحفظ في التنزيلات";
                b.act.runOnUiThread(() -> Toast.makeText(b.ctx, msg, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                b.act.runOnUiThread(() -> Toast.makeText(b.ctx, "تعذّر الحفظ", Toast.LENGTH_SHORT).show());
            }
        }
    }

    /* ---------- AndroidNative ---------- */
    public static class Nat {
        private final NoorBridge b;
        Nat(NoorBridge b) { this.b = b; }

        @JavascriptInterface public void mediaUpdate(String title, String artist, boolean playing) {
            try { b.ctx.startForegroundService(new Intent(b.ctx, PlayerService.class).putExtra("title", title).putExtra("artist", artist).putExtra("playing", playing)); }
            catch (Exception e) { android.util.Log.w("noor", "player", e); }
        }

        @JavascriptInterface public void mediaClear() { b.ctx.stopService(new Intent(b.ctx, PlayerService.class)); }

        @JavascriptInterface public void setReminderMinutes(int mins) { Scheduler.setSalawatMinutes(b.ctx, mins); }

        @JavascriptInterface public void setPreReminder(boolean on) {
            b.ctx.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE).edit().putBoolean("pre_on", on).apply();
        }

        @JavascriptInterface public void setPreMinutes(int mins) {
            b.ctx.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE).edit().putInt("pre_min", Math.max(1, Math.min(60, mins))).apply();
        }

        @JavascriptInterface public void updateWidget(String json) { /* لا يوجد ودجت */ }

        @JavascriptInterface public void requestAllPerms() { b.act.runOnUiThread(() -> b.askPermissions(true)); }

        /* حالة الصلاحيات (لمركز الصلاحيات) */
        @JavascriptInterface public boolean hasNotificationPermission() {
            try { return NotificationManagerCompat.from(b.ctx).areNotificationsEnabled(); } catch (Exception e) { return true; }
        }
        @JavascriptInterface public boolean hasLocationPermission() {
            return ContextCompat.checkSelfPermission(b.ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(b.ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        }
        @JavascriptInterface public boolean canScheduleExactAlarms() {
            if (Build.VERSION.SDK_INT < 31) return true;
            try { return ((AlarmManager) b.ctx.getSystemService(Context.ALARM_SERVICE)).canScheduleExactAlarms(); } catch (Exception e) { return true; }
        }
        @JavascriptInterface public boolean isIgnoringBatteryOptimizations() {
            try { return ((PowerManager) b.ctx.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(b.ctx.getPackageName()); } catch (Exception e) { return true; }
        }
        @JavascriptInterface public boolean isBackgroundRestricted() {
            if (Build.VERSION.SDK_INT < 28) return false;
            try { return ((ActivityManager) b.ctx.getSystemService(Context.ACTIVITY_SERVICE)).isBackgroundRestricted(); } catch (Exception e) { return false; }
        }

        /* طلب الصلاحيات */
        @JavascriptInterface public void requestNotificationPermission() {
            b.act.runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(b.act, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        ActivityCompat.requestPermissions(b.act, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 78);
                    else if (!hasNotificationPermission()) b.openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, b.act.getPackageName()));
                } catch (Exception ignored) {}
            });
        }
        @JavascriptInterface public void requestLocationPermission() {
            b.act.runOnUiThread(() -> { try {
                if (!hasLocationPermission()) ActivityCompat.requestPermissions(b.act, new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 79);
            } catch (Exception ignored) {} });
        }
        @JavascriptInterface public void requestExactAlarmPermission() {
            if (Build.VERSION.SDK_INT >= 31) b.openSettings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(Uri.parse("package:" + b.act.getPackageName())));
        }
        @JavascriptInterface public void requestIgnoreBatteryOptimizations() {
            b.openSettings(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:" + b.act.getPackageName())));
        }
        @JavascriptInterface public void openAppSettings() {
            b.openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:" + b.act.getPackageName())));
        }
        @JavascriptInterface public String deviceBrand() { return (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER).toLowerCase(java.util.Locale.ROOT); }

        /** يفتح شاشة «التشغيل التلقائي / الحماية من الإغلاق» الخاصة بالشركة المصنّعة (شاومي، هواوي، أوبو، فيفو، سامسونج...). */
        @JavascriptInterface public boolean openAutoStart() {
            final String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
                {"com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity"},
                {"com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettings"},
                {"com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"},
                {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}
            };
            for (String[] t : targets) {
                try {
                    Intent i = new Intent().setComponent(new android.content.ComponentName(t[0], t[1])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (b.ctx.getPackageManager().resolveActivity(i, 0) == null) continue;
                    b.ctx.startActivity(i);
                    return true;
                } catch (Exception ignored) {}
            }
            openAppSettings();
            return false;
        }
        @JavascriptInterface public void testSalawat() { Scheduler.testSalawat(b.ctx); }
        @JavascriptInterface public void installUpdate(String url) { Updater.start(b.act, url); }
        @JavascriptInterface public boolean canInstallPackages() { return Updater.canInstall(b.act); }

        /* تنزيل سورة كاملة من جهة النظام */
        private final java.util.concurrent.ConcurrentHashMap<Integer, double[]> dls = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.concurrent.atomic.AtomicInteger dlSeq = new java.util.concurrent.atomic.AtomicInteger(0);

        @JavascriptInterface public int startDownload(final String name, final String urlsJson, final boolean optionalFirst, final boolean concat) {
            try {
                final org.json.JSONArray arr = new org.json.JSONArray(urlsJson);
                if (arr.length() == 0) return -1;
                final int sid = beginSave(name, "audio/mpeg");
                if (sid <= 0) return -1;
                final int id = dlSeq.incrementAndGet();
                final double[] st = new double[]{0, 0};
                dls.put(id, st);
                new Thread(() -> {
                    boolean ok = false;
                    try {
                        final int n = arr.length();
                        OutputStream out;
                        synchronized (Nat.this) { Object[] sv = saves.get(sid); out = (OutputStream) sv[0]; }
                        for (int i = 0; i < n; i++) {
                            if (st[0] == 3) break;
                            boolean got = false; Exception last = null;
                            for (int k = 0; k < 3 && !got && st[0] != 3; k++) {
                                try { fetchTo(arr.getString(i), out, concat && i > 0, concat, st, i, n); got = true; }
                                catch (Exception e) { last = e; try { Thread.sleep(400L * (k + 1)); } catch (InterruptedException ie) {} }
                            }
                            if (!got) { if (i == 0 && optionalFirst) continue; throw last != null ? last : new Exception("fail"); }
                            st[1] = (i + 1) / (double) n;
                        }
                        ok = st[0] != 3;
                    } catch (Throwable t) { ok = false; }
                    boolean saved = endSave(sid, ok);
                    st[0] = st[0] == 3 ? 3 : (ok && saved ? 1 : 2);
                }, "noor-dl-" + id).start();
                return id;
            } catch (Throwable t) { return -1; }
        }

        private void fetchTo(String url, OutputStream out, boolean stripHead, boolean concat, double[] st, int idx, int n) throws Exception {
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "NoorIslam/10.9.1");
                if (c.getResponseCode() / 100 != 2) throw new java.io.IOException("http " + c.getResponseCode());
                long total = c.getContentLengthLong();
                InputStream in = new java.io.BufferedInputStream(c.getInputStream(), 65536);
                if (concat) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        if (st[0] == 3) throw new java.io.IOException("stopped");
                        bo.write(buf, 0, r);
                    }
                    byte[] d = bo.toByteArray();
                    int s = 0, e = d.length;
                    if (d.length > 10 && d[0] == 'I' && d[1] == 'D' && d[2] == '3') {
                        s = 10 + (((d[6] & 127) << 21) | ((d[7] & 127) << 14) | ((d[8] & 127) << 7) | (d[9] & 127));
                    }
                    if (e > 128 && d[e - 128] == 'T' && d[e - 127] == 'A' && d[e - 126] == 'G') e -= 128;
                    if (s >= e) throw new java.io.IOException("empty");
                    out.write(d, s, e - s);
                } else {
                    byte[] buf = new byte[65536];
                    int r;
                    long got = 0;
                    while ((r = in.read(buf)) > 0) {
                        if (st[0] == 3) throw new java.io.IOException("stopped");
                        out.write(buf, 0, r);
                        got += r;
                        if (total > 0) st[1] = Math.min(0.99, got / (double) total);
                    }
                    if (got == 0) throw new java.io.IOException("empty");
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }

        @JavascriptInterface public String downloadStatus(int id) {
            double[] st = dls.get(id);
            if (st == null) return "{\"s\":2,\"p\":0}";
            if (st[0] != 0) dls.remove(id);
            return "{\"s\":" + (int) st[0] + ",\"p\":" + st[1] + "}";
        }

        @JavascriptInterface public void cancelDownload(int id) { double[] st = dls.get(id); if (st != null) st[0] = 3; }

        /* حفظ ملف كبير في التنزيلات على دفعات */
        private final java.util.HashMap<Integer, Object[]> saves = new java.util.HashMap<>();
        private int saveSeq = 0;

        @JavascriptInterface public synchronized int beginSave(String name, String mime) {
            try {
                String safe = (name == null || name.trim().isEmpty() ? "noor.mp3" : name).replaceAll("[\\\\/:*?\"<>|]", "_");
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                v.put(MediaStore.Downloads.MIME_TYPE, mime == null ? "audio/mpeg" : mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri u = b.ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return -1;
                OutputStream out = b.ctx.getContentResolver().openOutputStream(u);
                if (out == null) return -1;
                int id = ++saveSeq;
                saves.put(id, new Object[]{new java.io.BufferedOutputStream(out, 65536), u});
                return id;
            } catch (Throwable e) { return -1; }
        }

        @JavascriptInterface public synchronized boolean appendSave(int id, String base64) {
            Object[] s = saves.get(id);
            if (s == null) return false;
            try {
                ((OutputStream) s[0]).write(android.util.Base64.decode(base64, android.util.Base64.DEFAULT));
                return true;
            } catch (Throwable e) { return false; }
        }

        @JavascriptInterface public synchronized boolean endSave(int id, boolean ok) {
            Object[] s = saves.remove(id);
            if (s == null) return false;
            boolean done = false;
            try { ((OutputStream) s[0]).close(); done = ok; } catch (Throwable ignored) {}
            try {
                Uri u = (Uri) s[1];
                if (done) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    b.ctx.getContentResolver().update(u, v, null, null);
                } else {
                    b.ctx.getContentResolver().delete(u, null, null);
                }
            } catch (Throwable ignored) {}
            final String msg = done ? "تم حفظ السورة كاملة في التنزيلات" : "تعذّر حفظ السورة";
            b.act.runOnUiThread(() -> Toast.makeText(b.ctx, msg, Toast.LENGTH_LONG).show());
            return done;
        }
    }

    void openSettings(Intent i) {
        act.runOnUiThread(() -> { try { act.startActivity(i); } catch (Exception e) {
            try { act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) {} } });
    }

    void askPermissions(boolean full) {
        try {
            java.util.ArrayList<String> need = new java.util.ArrayList<>();
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.POST_NOTIFICATIONS);
            if (ContextCompat.checkSelfPermission(act, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            if (!need.isEmpty()) ActivityCompat.requestPermissions(act, need.toArray(new String[0]), 77);
            if (!full) return;
            if (Build.VERSION.SDK_INT >= 31) {
                android.app.AlarmManager am = (android.app.AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
                if (!am.canScheduleExactAlarms()) {
                    try { act.startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) {}
                }
            }
            PowerManager pm = (PowerManager) act.getSystemService(Context.POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(act.getPackageName())) {
                try { act.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:" + act.getPackageName()))); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }
}