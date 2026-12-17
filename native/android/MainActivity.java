package com.noor.islam;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

public class MainActivity extends BridgeActivity {
    private static final String TAG = "noor";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private NoorBridge noor;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // أي استثناء غير ملتقط في خيوط جسر الصفحة (JavaBridge) كان يغلق التطبيق فوراً على أجهزة Oppo/ColorOS؛ نسجّله ونتابع
        try {
            final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
                String n = th == null ? "" : String.valueOf(th.getName());
                if (n.contains("JavaBridge") || n.startsWith("noor-")) { Log.w(TAG, "swallowed in " + n, ex); return; }
                if (prev != null) prev.uncaughtException(th, ex);
            });
        } catch (Throwable ignored) {}
        super.onCreate(savedInstanceState);
        // كل شيء بعد الإقلاع محميّ: أي خطأ هنا يجب ألا يغلق التطبيق (Oppo/ColorOS تغلق التطبيق عند أي استثناء مبكر)
        try {
            WebView wv = getBridge().getWebView();
            noor = new NoorBridge(this);
            PlayerService.web = wv;
            wv.addJavascriptInterface(new NoorBridge.Adhan(noor), "AndroidAdhan");
            wv.addJavascriptInterface(new NoorBridge.Nat(noor), "AndroidNative");
            wv.addJavascriptInterface(new SpeechBridge(this, wv), "AndroidSpeech");
        } catch (Throwable t) { Log.w(TAG, "bridge init", t); }

        // الصفحة كبيرة (~25MB): إذا قتل النظام عملية العرض على جهاز ضعيف الذاكرة نعيد التحميل بدل إغلاق التطبيق
        try {
            getBridge().setWebViewClient(new BridgeWebViewClient(getBridge()) {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                    try {
                        if (openExternal(request.getUrl())) return true;
                    } catch (Throwable t) { Log.w(TAG, "external link", t); }
                    return super.shouldOverrideUrlLoading(view, request);
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    try { view.reload(); } catch (Throwable ignored) {}
                    return true;
                }
            });
        } catch (Throwable t) { Log.w(TAG, "webview client", t); }

        try { Channels.ensure(this); } catch (Throwable t) { Log.w(TAG, "channels", t); }

        // الأعمال الثقيلة بعد ظهور الواجهة وخارج مسار الإقلاع
        new Thread(() -> {
            try { Scheduler.rescheduleAll(getApplicationContext()); } catch (Throwable t) { Log.w(TAG, "reschedule", t); }
        }, "noor-reschedule").start();

        // نافذة صلاحيات التشغيل (إشعارات/موقع) بعد ثانيتين، وشاشات الإعدادات مرة واحدة فقط وبعد 12 ثانية
        ui.postDelayed(() -> {
            if (isFinishing() || noor == null) return;
            try { noor.askPermissions(false); } catch (Throwable t) { Log.w(TAG, "perms", t); }
        }, 2000);
        ui.postDelayed(() -> {
            if (isFinishing() || noor == null) return;
            try {
                android.content.SharedPreferences sp = getSharedPreferences(Scheduler.PREFS, MODE_PRIVATE);
                if (sp.getBoolean("settings_prompted", false)) return;
                sp.edit().putBoolean("settings_prompted", true).apply();
                noor.askPermissions(true);
            } catch (Throwable t) { Log.w(TAG, "perms2", t); }
        }, 12000);
    }

    /** روابط واتساب والاتصال والبريد وأي بروتوكول لا يفهمه الـ WebView تُفتح في التطبيق المناسب بدل صفحة الخطأ. */
    private boolean openExternal(android.net.Uri u) {
        if (u == null) return false;
        String sch = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
        boolean web = sch.equals("http") || sch.equals("https");
        boolean wa = host.equals("wa.me") || host.equals("api.whatsapp.com") || host.equals("chat.whatsapp.com") || sch.equals("whatsapp");
        if (web && !wa) return false;                                   // بقية روابط الويب كما كانت
        if (sch.equals("file") || sch.equals("capacitor") || sch.equals("data") || sch.equals("blob") || sch.equals("about") || sch.equals("javascript")) return false;
        try {
            android.content.Intent i;
            if (sch.equals("intent")) i = android.content.Intent.parseUri(u.toString(), android.content.Intent.URI_INTENT_SCHEME);
            else i = new android.content.Intent(android.content.Intent.ACTION_VIEW, u);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable e) {
            // واتساب غير مثبّت أو لا يوجد تطبيق يفتح الرابط: نفتحه في المتصفح إن كان رابط ويب
            try {
                if (wa) {
                    android.net.Uri w = u;
                    if (sch.equals("whatsapp")) w = android.net.Uri.parse("https://wa.me/" + (u.getQueryParameter("phone") == null ? "" : u.getQueryParameter("phone")));
                    startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, w).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).setPackage(null));
                } else {
                    android.widget.Toast.makeText(this, "لا يوجد تطبيق يفتح هذا الرابط", android.widget.Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {}
        }
        return true;
    }

    @Override
    public void onResume() {
        super.onResume();
        new Thread(() -> { try { Scheduler.scheduleSalawat(getApplicationContext()); } catch (Throwable t) { Log.w(TAG, "resume", t); } }, "noor-resume").start();
    }

    @Override
    public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
