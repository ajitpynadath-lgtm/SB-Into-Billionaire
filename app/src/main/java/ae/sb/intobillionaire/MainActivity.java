package ae.sb.intobillionaire;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int REQ_SMS = 11, REQ_NOTIF = 12;
    private WebView web;
    private Vault vault;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#06402F"));
        // Hide app contents in the recent-apps screen and block screenshots of financial data.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        vault = new Vault(this);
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
        boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        vault.allowUnlockOnce(); // permission dialog closed
        if (requestCode == REQ_SMS) {
            web.evaluateJavascript("window.SB&&SB.onPerm('sms'," + ok + ")", null);
        }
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

        @JavascriptInterface public boolean hasSms() {
            return checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface public void requestSms() {
            runOnUiThread(() -> {
                vault.keepUnlockedDuringDialog();
                requestPermissions(new String[]{Manifest.permission.READ_SMS}, REQ_SMS);
            });
        }

        @JavascriptInterface public void requestNotif() {
            if (Build.VERSION.SDK_INT >= 33) {
                runOnUiThread(() -> {
                    vault.keepUnlockedDuringDialog();
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
                });
            }
        }

        /** Reads up to 300 inbox SMS newer than sinceMs. Processed locally; nothing leaves the phone. */
        @JavascriptInterface public String readSms(String sinceMs) {
            JSONArray out = new JSONArray();
            if (!vault.isUnlocked() || !hasSms()) return out.toString();
            Cursor c = null;
            try {
                c = getContentResolver().query(Uri.parse("content://sms/inbox"),
                        new String[]{"_id", "address", "body", "date"},
                        "date > ?", new String[]{sinceMs}, "date DESC");
                if (c != null) {
                    int n = 0;
                    while (c.moveToNext() && n < 300) {
                        JSONObject o = new JSONObject();
                        o.put("id", c.getString(0));
                        o.put("address", c.getString(1));
                        o.put("body", c.getString(2));
                        o.put("date", c.getLong(3));
                        out.put(o);
                        n++;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
            return out.toString();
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
