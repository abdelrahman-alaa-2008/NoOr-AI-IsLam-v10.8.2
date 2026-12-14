package com.noor.islam;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.webkit.WebView;

import androidx.core.app.NotificationCompat;

public class PlayerService extends Service {
    public static WebView web;
    private static final int NID = 4243;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String title = intent.getStringExtra("title");
        String artist = intent.getStringExtra("artist");
        boolean playing = intent.getBooleanExtra("playing", false);

        if ((title == null || title.trim().isEmpty()) && !playing) {
            stopClean();
            return START_NOT_STICKY;
        }

        try {
            startFg(
                    (title == null || title.trim().isEmpty()) ? "نور الإسلام" : title,
                    artist == null ? "" : artist,
                    playing
            );
        } catch (Throwable t) {
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    private void startFg(String title, String artist, boolean playing) {
        try {
            Channels.ensure(this);
        } catch (Throwable ignored) {}

        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent op = open == null
                ? null
                : PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, Channels.forKind("media"))
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist.isEmpty() ? (playing ? "جاري التشغيل" : "متوقف مؤقتاً") : artist)
                .setOngoing(playing);

        if (op != null) {
            b.setContentIntent(op);
        }

        Notification n = b.build();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NID, n);
        }
        if (nm != null) {
            nm.notify(NID, n);
        }
    }

    private void stopClean() {
        try {
            stopForeground(true);
        } catch (Throwable ignored) {}
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopClean();
        super.onDestroy();
    }
}
