package com.duatrun.game;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.content.Intent;
import androidx.webkit.WebViewAssetLoader;
import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.webkit.JavascriptInterface;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> fileCb;
    private static final int PICK = 7;
    private volatile boolean inBackground = false;
    private int aiPending = 0;
    private SharedPreferences prefs;

    private static int oriCode(String o) {
        if ("portrait".equals(o)) return ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        if ("auto".equals(o)) return ActivityInfo.SCREEN_ORIENTATION_FULL_USER;
        return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    /** 게임(JS)에서 window.DuatApp 으로 부르는 기능들 */
    public class Bridge {
        @JavascriptInterface
        public void setOrientation(String o) {
            prefs.edit().putString("orient", o).apply();
            runOnUiThread(() -> setRequestedOrientation(oriCode(o)));
        }
        @JavascriptInterface
        public void aiBusy(boolean on) {
            runOnUiThread(() -> {
                aiPending = Math.max(0, aiPending + (on ? 1 : -1));
                Intent svc = new Intent(MainActivity.this, AiWaitService.class);
                try {
                    if (aiPending > 0 && on) {
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
                    } else if (aiPending == 0) stopService(svc);
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface
        public void aiDone(String title, String body) {
            if (!inBackground) return;   // 게임 화면을 보고 있으면 알림 안 띄움
            AiWaitService.channels(MainActivity.this);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(MainActivity.this, AiWaitService.CH_DONE)
                    : new Notification.Builder(MainActivity.this);
            Notification n = b.setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle(title).setContentText(body)
                    .setContentIntent(AiWaitService.openApp(MainActivity.this))
                    .setAutoCancel(true).build();
            try { getSystemService(NotificationManager.class).notify(2, n); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("duat", MODE_PRIVATE);
        setRequestedOrientation(oriCode(prefs.getString("orient", "landscape")));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        setContentView(web);
        hideBars();

        // https://appassets.androidplatform.net/assets/index.html 로 게임을 띄움 (localStorage·AI 요청이 정상 동작하도록)
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);                 // 휴대폰 글자 크기 설정에 영향받지 않게
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setHapticFeedbackEnabled(false);
        web.setOnLongClickListener(v -> true); // 길게 누르기 메뉴(복사 등) 끔

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            @Override
            public void onPageFinished(WebView v, String url) {
                // 웹 느낌 지우기: 누를 때 파란 하이라이트, 글자 선택, 길게 누르기 메뉴, 당겨서 튕김 제거
                v.evaluateJavascript(
                    "(function(){var st=document.createElement('style');st.textContent=" +
                    "'*{-webkit-tap-highlight-color:transparent!important;-webkit-touch-callout:none!important;}" +
                    "html,body{-webkit-user-select:none;user-select:none;overscroll-behavior:none;touch-action:manipulation;}" +
                    "input,textarea,select,[contenteditable]{-webkit-user-select:text;user-select:text;}" +
                    "button:focus,a:focus,.choice:focus{outline:none;}';" +
                    "document.head.appendChild(st);})()", null);
            }
        });
        // 세이브 불러오기(파일 선택) 지원
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), PICK); }
                catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "DuatApp");

        if (b != null) web.restoreState(b);
        else web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        }
        super.onActivityResult(req, res, data);
    }

    private void hideBars() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }

    @Override
    protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }

    @Override
    protected void onStop() { super.onStop(); inBackground = true; }   // 백그라운드에서도 웹뷰를 멈추지 않음(AI 답장 계속 받기)

    @Override
    protected void onStart() { super.onStart(); inBackground = false;
        try { getSystemService(NotificationManager.class).cancel(2); } catch (Exception ignored) { } }

    @Override
    public void onBackPressed() {
        // 뒤로 가기로 실수로 게임이 꺼지지 않게: 게임 안의 창을 닫는 Esc로 전달
        web.evaluateJavascript("document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}))", null);
    }
}
