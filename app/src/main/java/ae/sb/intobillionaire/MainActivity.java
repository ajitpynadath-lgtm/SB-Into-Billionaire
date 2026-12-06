package ae.sb.intobillionaire;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int REQ_NOTIF = 12;
    private String sharedText = null;
    private WebView web;
    private Vault vault;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#06402F"));
        // Hide app contents in the recent-apps screen and block screenshots of financial data.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        vault = new Vault(this);
        takeShare(getIntent());
        Reminders.ensureChannel(this);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(false);       // data lives in the encrypted vault, not WebView storage
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setTextZoom(100);
        web.setBackgroundColor(Color.parseColor("#06402F"));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // never navigate away from the app's own page
            }
        });
        web.addJavascriptInterface(new Bridge(), "SBN");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    private boolean started = false;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        takeShare(intent);
        if (vault.isUnlocked()) web.evaluateJavascript("window.SB&&SB.shared()", null);
    }

    /** Text shared from another app (e.g. a bank SMS from Messages). Kept in memory only. */
    private void takeShare(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction()) && "text/plain".equals(i.getType())) {
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && !t.trim().isEmpty()) sharedText = t.length() > 4000 ? t.substring(0, 4000) : t;
        }
    }

    /** Lock whenever the app leaves the screen (home button, switching apps, screen off). */
    @Override
    protected void onStop() {
        super.onStop();
        vault.lock();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (started && web != null && !vault.isUnlocked()) web.evaluateJavascript("window.SB&&SB.lock()", null);
        started = true;
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.SB?SB.back():false", value -> {
            if (!"true".equals(value)) finish();
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        vault.allowUnlockOnce(); // permission dialog closed
    }

    private void js(final String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    class Bridge {
        @JavascriptInterface public boolean hasPin() { return vault.hasPin(); }

        @JavascriptInterface public boolean setPin(String pin) { return vault.setPin(pin); }

        @JavascriptInterface public String verifyPin(String pin) {
            try {
                JSONObject o = new JSONObject();
                long wait = vault.verifyPin(pin);
                o.put("ok", wait == 0);
                o.put("wait", Math.max(0, wait));
                return o.toString();
            } catch (Exception e) { return "{\"ok\":false,\"wait\":0}"; }
        }

        @JavascriptInterface public void lock() { vault.lock(); }

        @JavascriptInterface public String load() { return vault.load(); }

        @JavascriptInterface public boolean save(String json) { return vault.save(json); }

        @JavascriptInterface public void schedule(String json) {
            if (vault.isUnlocked()) Reminders.scheduleAll(MainActivity.this, json);
        }

        @JavascriptInterface public void requestNotif() {
            if (Build.VERSION.SDK_INT >= 33) {
                runOnUiThread(() -> {
                    vault.keepUnlockedDuringDialog();
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
                });
            }
        }

        /** Returns text shared into the app since the last call, then forgets it. */
        @JavascriptInterface public String takeShared() {
            if (!vault.isUnlocked()) return "";
            String t = sharedText;
            sharedText = null;
            return t == null ? "" : t;
        }

        @JavascriptInterface public String exportEnc(String password, String json) {
            if (!vault.isUnlocked()) return "";
            return Vault.passwordEncrypt(password, json);
        }

        @JavascriptInterface public String importEnc(String text, String password) {
            if (!vault.isUnlocked()) return "";
            return Vault.passwordDecrypt(password, text);
        }

        @JavascriptInterface public void copy(final String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("SB backup", text));
            });
        }
    }
}
