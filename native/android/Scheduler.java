package com.noor.islam;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/** يجدول تنبيهات الأذان والتذكيرات عبر AlarmManager حتى تعمل والتطبيق مغلق. */
final class Scheduler {
    static final String PREFS = "noor_native";
    static final int PRE_MINUTES = 10;           // القيمة الافتراضية لتنبيه ما قبل الأذان
    static int preMinutes(Context c) { return Math.max(1, Math.min(60, c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("pre_min", PRE_MINUTES))); }
    private static final int ADHAN_BASE = 1000;  // 1000..1999
    private static final int PRE_BASE = 2000;    // 2000..2999
    private static final int SALAWAT_CODE = 3000;   // قديم: يُلغى فقط للتوافق مع الإصدارات السابقة
    private static final int SAL_BASE = 5000;       // 5000..5119 دفعة تنبيهات الصلاة على النبي
    private static final int SAL_MAX = 120;
    private static final int TEST_CODE = 3001;

    private Scheduler() {}

    /** نغمة التذكير: ملف رفعه المستخدم إن وُجد، وإلا النغمة المدمجة. */
    static String salSound(Context c) { return new java.io.File(c.getFilesDir(), "salawat_custom.mp3").exists() ? "salawat_custom" : "salawat_n"; }

    /** نغمة تنبيه ما قبل الصلاة: ملف رفعه المستخدم إن وُجد، وإلا النغمة المدمجة. */
    static String preSound(Context c) { return new java.io.File(c.getFilesDir(), "pre_custom.mp3").exists() ? "pre_custom" : "pre_reminder"; }

    private static PendingIntent pi(Context c, int code, String kind, String sound, String name) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("noor." + kind + "." + code);
        i.putExtra("kind", kind);
        i.putExtra("sound", sound);
        i.putExtra("name", name);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent showApp(Context c) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setExact(AlarmManager am, long at, PendingIntent p) {
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    static void scheduleAdhan(Context c, String json) { try { scheduleAdhan0(c, json); } catch (Throwable e) { android.util.Log.w("noor", "scheduleAdhan", e); } }
    private static void scheduleAdhan0(Context c, String json) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        cancelAdhan(c);
        int n = 0;
        try {
            JSONArray arr = new JSONArray(json == null ? "[]" : json);
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length() && i < 150; i++) {   // ٣٠ يوماً × ٥ صلوات؛ كل موعد = تنبيهان، وحد أندرويد 500 تنبيه
              try {
                JSONObject o = arr.getJSONObject(i);
                long at = o.getLong("at");
                if (at <= now) continue;
                String sound = o.optString("sound", "refaat");
                String name = o.optString("name", "");
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showApp(c)), pi(c, ADHAN_BASE + i, "adhan", sound, name));
                long pre = at - preMinutes(c) * 60000L;
                if (pre > now) am.setAlarmClock(new AlarmManager.AlarmClockInfo(pre, showApp(c)), pi(c, PRE_BASE + i, "pre", preSound(c), name));
                n = i + 1;
              } catch (Exception skip) { n = i + 1; }
            }
        } catch (Exception ignored) {}
        sp.edit().putString("adhan_json", json == null ? "[]" : json).putInt("adhan_n", n).apply();
    }

    static void cancelAdhan(Context c) { try { cancelAdhan0(c); } catch (Throwable e) { android.util.Log.w("noor", "cancelAdhan", e); } }
    private static void cancelAdhan0(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        int n = sp.getInt("adhan_n", 0);
        for (int i = 0; i < n; i++) {
            am.cancel(pi(c, ADHAN_BASE + i, "adhan", "", ""));
            am.cancel(pi(c, PRE_BASE + i, "pre", "", ""));
        }
        sp.edit().putInt("adhan_n", 0).apply();
    }

    /**
     * الصلاة على النبي: بدل تنبيه واحد يعيد جدولة نفسه (وتنقطع السلسلة لو فُقد تنبيه واحد)،
     * نجدول دفعة كاملة مسبقاً (حتى ٤٨ ساعة) على نقاط ثابتة من نقطة بداية محفوظة،
     * ثم نعيد ملء الدفعة عند كل تنبيه وعند فتح التطبيق وعند الإقلاع وتغيّر الوقت.
     * وكل تنبيه عبر setAlarmClock فلا يتأخر في Doze ولا يحتاج إذن المنبهات الدقيقة.
     */
    static void scheduleSalawat(Context c) { try { scheduleSalawat0(c); } catch (Throwable e) { android.util.Log.w("noor", "scheduleSalawat", e); } }
    private static synchronized void scheduleSalawat0(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        cancelSalawat(c, am, sp);
        int mins = sp.getInt("sal_min", 0);
        if (mins <= 0) return;
        long step = mins * 60000L;
        long now = System.currentTimeMillis();
        long anchor = sp.getLong("sal_anchor", 0);
        if (anchor <= 0 || anchor > now) { anchor = now; sp.edit().putLong("sal_anchor", anchor).apply(); }
        long first = anchor + ((now - anchor) / step + 1) * step;     // أول موعد قادم على الشبكة الثابتة
        int count = (int) Math.max(4, Math.min(SAL_MAX, (48L * 60L) / mins));
        for (int i = 0; i < count; i++) {
            long at = first + i * step;
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showApp(c)), pi(c, SAL_BASE + i, "salawat", salSound(c), "صلِّ على النبي ﷺ"));
        }
        sp.edit().putInt("sal_n", count).apply();
    }

    private static void cancelSalawat(Context c, AlarmManager am, SharedPreferences sp) {
        int n = Math.max(sp.getInt("sal_n", 0), SAL_MAX);
        for (int i = 0; i < n; i++) am.cancel(pi(c, SAL_BASE + i, "salawat", "", ""));
        am.cancel(pi(c, SALAWAT_CODE, "salawat", "", ""));   // تنبيه الإصدار القديم إن كان معلّقاً
        sp.edit().putInt("sal_n", 0).apply();
    }

    static void setSalawatMinutes(Context c, int mins) { try { setSalawatMinutes0(c, mins); } catch (Throwable e) { android.util.Log.w("noor", "setSalawatMinutes", e); } }
    private static void setSalawatMinutes0(Context c, int mins) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean changed = sp.getInt("sal_min", -1) != Math.max(0, mins);
        SharedPreferences.Editor ed = sp.edit().putInt("sal_min", Math.max(0, mins));
        if (changed) ed.remove("sal_anchor");          // تغيير المدة أو التفعيل يبدأ العدّ من الآن
        ed.apply();
        scheduleSalawat(c);
    }

    static void testAdhan(Context c, String voice) { try { testAdhan0(c, voice); } catch (Throwable e) { android.util.Log.w("noor", "testAdhan", e); } }
    private static void testAdhan0(Context c, String voice) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long at = System.currentTimeMillis() + 10000;
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showApp(c)), pi(c, TEST_CODE, "adhan", voice, "تجربة الأذان"));
    }

    static void testSalawat(Context c) { try { testSalawat0(c); } catch (Throwable e) { android.util.Log.w("noor", "testSalawat", e); } }
    private static void testSalawat0(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long at = System.currentTimeMillis() + 3000;
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showApp(c)), pi(c, TEST_CODE + 1, "test", salSound(c), "صلِّ على النبي ﷺ"));
    }

    static void rescheduleAll(Context c) { try { rescheduleAll0(c); } catch (Throwable e) { android.util.Log.w("noor", "rescheduleAll", e); } }
    private static void rescheduleAll0(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        scheduleAdhan(c, sp.getString("adhan_json", "[]"));
        scheduleSalawat(c);
    }
}
