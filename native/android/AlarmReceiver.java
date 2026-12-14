package com.noor.islam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        try { handle(c, intent); } catch (Throwable t) { android.util.Log.w("noor", "alarm", t); }
    }

    private void handle(Context c, Intent intent) {
        String kind = intent.getStringExtra("kind");
        String name = intent.getStringExtra("name");
        String sound = intent.getStringExtra("sound");
        if ("pre".equals(kind)) {
            if (!c.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE).getBoolean("pre_on", false)) return;
            notifyPre(c, name);
            java.io.File said = AudioService.sayFile(c, "pre", name);
            if (AudioService.adhanPlaying) return;
            if (said != null) {
                sound = said.getName().replace(".mp3", "");
            } else if (sound == null || sound.isEmpty()) {
                // لا توجد مقدمة صوتية: استخدم الصوت الممرر من المجدول (قد يكون pre_custom) أو النغمة المدمجة
                if (c.getResources().getIdentifier("pre_reminder", "raw", c.getPackageName()) != 0) sound = "pre_reminder";
                else return;
            }
            // إن كان sound = "pre_custom" من المجدول، نمرره كما هو للخدمة
        }
        if ("salawat".equals(kind)) {
            Scheduler.scheduleSalawat(c);          // الدورة التالية
            if (AudioService.adhanPlaying) return;  // لا نقاطع الأذان
        }
        Intent s = new Intent(c, AudioService.class);
        s.putExtra("kind", kind);
        s.putExtra("sound", sound);
        s.putExtra("name", name);
        try {
            ContextCompat.startForegroundService(c, s);
        } catch (Exception e) {
            android.util.Log.w("noor", "service blocked", e);
            notifyFallback(c, kind, name);   // لا نترك التذكير يضيع لو منع النظام تشغيل الخدمة
        }
    }

    private void notifyPre(Context c, String name) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        Channels.ensure(c);
        Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(c, Channels.PRE)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("نور الإسلام")
                .setContentText("باقي " + Scheduler.preMinutes(c) + " دقيقة على أذان " + (name == null ? "" : name))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify((int) (System.currentTimeMillis() % 100000) + 10, n);
    }

    private void notifyFallback(Context c, String kind, String name) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Channels.ensure(c);
            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String text = "adhan".equals(kind) ? ("حان الآن موعد أذان " + (name == null ? "" : name)) : "صلِّ على النبي ﷺ";
            Notification n = new NotificationCompat.Builder(c, Channels.FALLBACK)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("نور الإسلام").setContentText(text)
                    .setPriority(NotificationCompat.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
                    .setContentIntent(pi).setAutoCancel(true).build();
            nm.notify((int) (System.currentTimeMillis() % 100000) + 100, n);
        } catch (Throwable t) { android.util.Log.w("noor", "fallback", t); }
    }
}
