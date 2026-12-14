package com.noor.islam;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;

public class Updater {
    private static long activeDownloadId = -1;

    public static boolean canInstall(Activity act) {
        if (act == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return act.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    public static void start(Activity act, String url) {
        if (act == null || url == null || url.trim().isEmpty()) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.getPackageManager().canRequestPackageInstalls()) {
            act.runOnUiThread(() -> {
                Toast.makeText(act, "يرجى السماح بتثبيت التطبيقات من هذا المصدر أولاً", Toast.LENGTH_LONG).show();
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .setData(Uri.parse("package:" + act.getPackageName()));
                    act.startActivity(i);
                } catch (Exception ignored) {}
            });
            return;
        }

        try {
            File outFile = new File(act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Noor-Islam-update.apk");
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }

            DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;

            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url.trim()))
                    .setTitle("تحديث نور الإسلام")
                    .setDescription("جاري تحميل حزمة التحديث...")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationUri(Uri.fromFile(outFile))
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(true);

            activeDownloadId = dm.enqueue(req);
            act.runOnUiThread(() -> Toast.makeText(act, "بدأ تحميل التحديث...", Toast.LENGTH_SHORT).show());

            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                    if (id != activeDownloadId) return;

                    try {
                        context.unregisterReceiver(this);
                    } catch (Exception ignored) {}

                    DownloadManager.Query q = new DownloadManager.Query().setFilterById(id);
                    try (Cursor c = dm.query(q)) {
                        if (c != null && c.moveToFirst()) {
                            int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                            if (statusIdx >= 0 && c.getInt(statusIdx) == DownloadManager.STATUS_SUCCESSFUL) {
                                installApk(act, outFile);
                            } else {
                                act.runOnUiThread(() -> Toast.makeText(act, "تعذّر تحميل ملف التحديث", Toast.LENGTH_LONG).show());
                            }
                        }
                    } catch (Exception e) {
                        act.runOnUiThread(() -> Toast.makeText(act, "حدث خطأ أثناء متابعة التحميل", Toast.LENGTH_LONG).show());
                    }
                }
            };

            if (Build.VERSION.SDK_INT >= 33) {
                act.registerReceiver(receiver, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_EXPORTED);
            } else {
                act.registerReceiver(receiver, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
            }
        } catch (Exception e) {
            act.runOnUiThread(() -> Toast.makeText(act, "تعذّر بدء التحديث: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private static void installApk(Activity act, File apkFile) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    act,
                    act.getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(install);
        } catch (Exception e) {
            act.runOnUiThread(() -> Toast.makeText(act, "تعذّر فتح شاشة التثبيت تلقائياً", Toast.LENGTH_LONG).show());
        }
    }
}
