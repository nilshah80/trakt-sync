package dev.watchsync.apple;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.*;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.HashMap;

/** User enters credentials only into Apple's HTTPS pages, in an isolated process. */
public final class SignInActivity extends Activity {
    WebView web;
    TextView message;

    static boolean apple(String address) {
        try {
            Uri u = Uri.parse(address);
            String h = u.getHost();
            return "https".equals(u.getScheme())
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && u.getUserInfo() == null
                    && h != null
                    && (h.equals("apple.com") || h.endsWith(".apple.com"));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean resource(String address) {
        try {
            Uri u = Uri.parse(address);
            String h = u.getHost();
            if ("data".equals(u.getScheme()) || "blob".equals(u.getScheme())) return true;
            return apple(address)
                    || ("https".equals(u.getScheme())
                            && (u.getPort() == -1 || u.getPort() == 443)
                            && u.getUserInfo() == null
                            && h != null
                            && (h.equals("mzstatic.com")
                                    || h.endsWith(".mzstatic.com")
                                    || h.equals("cdn-apple.com")
                                    || h.endsWith(".cdn-apple.com")));
        } catch (Exception e) {
            return false;
        }
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (android.os.Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix("apple-signin");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if ("clear".equals(getIntent().getAction())) {
            CookieManager.getInstance()
                    .removeAllCookies(
                            v -> {
                                CookieManager.getInstance().flush();
                                WebStorage.getInstance().deleteAllData();
                                finish();
                            });
            return;
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(1);
        layout.setPadding(20, 8, 20, 8);
        layout.setBackgroundColor(Color.rgb(18, 25, 34));
        message = new TextView(this);
        message.setText(
                "Sign in on Apple's website using the same account/profile as the TV app, then Save session. This connector does not read your password or change watch history.");
        message.setTextColor(Color.WHITE);
        message.setTextSize(16);
        layout.addView(message);
        LinearLayout buttons = new LinearLayout(this);
        Button home = new Button(this);
        home.setText("Apple TV website");
        home.setOnClickListener(v -> web.loadUrl(AccountClient.ORIGIN + "/in"));
        buttons.addView(home);
        Button save = new Button(this);
        save.setText("Save session & close");
        save.setOnClickListener(v -> save());
        buttons.addView(save);
        layout.addView(buttons);
        web = new WebView(this);
        WebView.setWebContentsDebuggingEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSaveFormData(false);
        s.setSavePassword(false);
        s.setUserAgentString(AccountClient.AGENT);
        s.setSafeBrowsingEnabled(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);
        web.setWebChromeClient(
                new WebChromeClient() {
                    public boolean onConsoleMessage(ConsoleMessage m) {
                        return true;
                    }

                    public void onPermissionRequest(PermissionRequest request) {
                        request.deny();
                    }
                });
        web.setWebViewClient(
                new WebViewClient() {
                    public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                        boolean blocked = !apple(r.getUrl().toString());
                        if (blocked) message.setText("This window opens only Apple's HTTPS pages.");
                        return blocked;
                    }

                    public void onReceivedSslError(WebView w, SslErrorHandler h, SslError e) {
                        h.cancel();
                        message.setText("Apple connection could not be verified. Sign-in stopped.");
                    }

                    public WebResourceResponse shouldInterceptRequest(
                            WebView w, WebResourceRequest r) {
                        return resource(r.getUrl().toString())
                                ? null
                                : new WebResourceResponse(
                                        "text/plain",
                                        "UTF-8",
                                        403,
                                        "Blocked",
                                        new HashMap<String, String>(),
                                        new ByteArrayInputStream(new byte[0]));
                    }
                });
        layout.addView(
                web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        web.loadUrl(AccountClient.ORIGIN + "/in");
    }

    void save() {
        if (web == null || !apple(web.getUrl())) return;
        String cookies = CookieManager.getInstance().getCookie(AccountClient.ORIGIN);
        if (AccountClient.cookie(cookies, "media-user-token").isEmpty()) {
            message.setText(
                    "Complete Apple sign-in, return to the Apple TV website, then save. No signed-in media session is present yet.");
            return;
        }
        try {
            new SessionStore(this)
                    .save(
                            new JSONObject()
                                    .put("cookies", AccountClient.mergeCookies(cookies, null))
                                    .put("saved_at_epoch_ms", System.currentTimeMillis()));
            SessionStore.status(
                    this,
                    new JSONObject()
                            .put("phase", "session_saved")
                            .put(
                                    "message",
                                    "Apple session saved on Shield. Return to Apple TV; Shield Watch Sync reads metadata automatically during playback."));
            web.stopLoading();
            web.clearCache(true);
            WebStorage.getInstance().deleteAllData();
            CookieManager.getInstance()
                    .removeAllCookies(
                            v -> {
                                CookieManager.getInstance().flush();
                                finish();
                            });
        } catch (Exception e) {
            message.setText("Could not save the session securely. Please try again.");
        }
    }

    public void onBackPressed() {
        finish();
    }

    protected void onStop() {
        super.onStop();
        if (web != null) {
            web.stopLoading();
            web.onPause();
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) parent.removeView(web);
            web.destroy();
            web = null;
        }
        CookieManager.getInstance().flush();
        finish();
        new Handler()
                .postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 250);
    }
}
