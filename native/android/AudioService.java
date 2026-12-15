package com.noor.islam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

/** خدمة أمامية تشغّل صوت الأذان / التذكير حتى لو التطبيق مغلق. */
public class AudioService extends Service {
    static volatile boolean adhanPlaying = false;
    private static final int NID = 4242;
    private MediaPlayer mp;
    private PowerManager.WakeLock wl;
    private AudioManager am;
    private AudioFocusRequest focus;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "noor.STOP".equals(intent.getAction())) {
            stopAll();
            return START_NOT_STICKY;
        }
        String kind = intent == null ? "adhan" : intent.getStringExtra("kind");
        String sound = intent == null ? null : intent.getStringExtra("sound");
        String name = intent == null ? "" : intent.getStringExtra("name");
        boolean adhan = "adhan".equals(kind);
        try { startFg(kind, adhan, name); } catch (Throwable t) { stopSelf(); return START_NOT_STICKY; }
        stopPlayer();
        int res = sound == null ? 0 : getResources().getIdentifier(sound, "raw", getPackageName());
        java.io.File own = new java.io.File(getFilesDir(), sound + ".mp3");
        // النداء المسجّل بصوت بشري يسبق الأذان، ثم يبدأ الأذان بعد انتهائه
        java.io.File intro = adhan ? sayFile(this, "now", name) : null;
        if (res == 0 && !own.exists()) {
            // الملف المطلوب غير موجود (مثلاً صوت مخصص حُذف): نستخدم صوتاً مدمجاً بدل أن يمرّ الموعد بصمت
            String fb = adhan ? "refaat" : "pre".equals(kind) ? "pre_reminder" : "salawat_n";
            res = getResources().getIdentifier(fb, "raw", getPackageName());
            if (res == 0) { stopAll(); return START_NOT_STICKY; }
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "noor:audio");
            wl.acquire(6 * 60 * 1000L);
            am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            focus = new AudioFocusRequest.Builder(adhan ? AudioManager.AUDIOFOCUS_GAIN : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs).build();
            am.requestAudioFocus(focus);
            adhanPlaying = adhan;
            if (intro != null) {
                playIntro(intro, attrs, res, own);
            } else {
                playMain(attrs, res, own);
            }
        } catch (Exception e) {
            stopAll();
        }
        return START_NOT_STICKY;
    }

    static java.io.File sayFile(Context c, String kind, String name) {
        String n = name == null ? "" : name;
        String k = n.equals("الفجر") ? "fajr" : n.equals("الظهر") || n.equals("تجربة الأذان") ? "dhuhr" : n.equals("العصر") ? "asr"
                : n.equals("المغرب") ? "maghrib" : n.equals("العشاء") ? "isha" : null;
        if (k == null) return null;
        java.io.File f = new java.io.File(c.getFilesDir(), "say_" + kind + "_" + k + ".mp3");
        return f.exists() ? f : null;
    }

    private void playIntro(java.io.File intro, AudioAttributes attrs, int res, java.io.File own) {
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(intro.getAbsolutePath());
            mp.setOnCompletionListener(m -> { stopPlayer(); startMain(attrs, res, own); });
            mp.setOnErrorListener((m, w, e) -> { stopPlayer(); startMain(attrs, res, own); return true; });
            mp.prepare();
            mp.start();
        } catch (Exception e) {
            stopPlayer();
            startMain(attrs, res, own);
        }
    }

    private void startMain(AudioAttributes attrs, int res, java.io.File own) {
        try { playMain(attrs, res, own); } catch (Exception e) { stopAll(); }
    }

    private void playMain(AudioAttributes attrs, int res, java.io.File own) throws Exception {
            mp = new MediaPlayer();
            mp.setAudioAttributes(attrs);
            if (res == 0) {
                mp.setDataSource(own.getAbsolutePath());
            } else {
                AssetFileDescriptor afd = getResources().openRawResourceFd(res);
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            }
            mp.setOnCompletionListener(m -> stopAll());
            mp.setOnErrorListener((m, w, e) -> { stopAll(); return true; });
            mp.prepare();
            mp.start();
    }

    private void startFg(String kind, boolean adhan, String name) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Channels.ensure(this);
        Intent stop = new Intent(this, AudioService.class).setAction("noor.STOP");
        PendingIntent sp = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent op = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = adhan ? ("حان الآن موعد أذان " + (name == null ? "" : name)) : "pre".equals(kind) ? ("اقترب موعد أذان " + (name == null ? "" : name)) : "صلِّ على النبي ﷺ";
        Notification n = new NotificationCompat.Builder(this, Channels.forKind(kind))
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("نور الإسلام")
                .setContentText(text)
                .setContentIntent(op)
                .addAction(0, "إيقاف", sp)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NID, n);
    }

    private void stopPlayer() {
        if (mp != null) { try { mp.stop(); } catch (Exception ignored) {} try { mp.release(); } catch (Exception ignored) {} mp = null; }
    }

    private void stopAll() {
        stopPlayer();
        adhanPlaying = false;
        try { if (am != null && focus != null) am.abandonAudioFocusRequest(focus); } catch (Exception ignored) {}
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) {}
        stopForeground(true);
        stopSelf();
    }

    @Override public void onDestroy() { stopPlayer(); adhanPlaying = false; super.onDestroy(); }
}
