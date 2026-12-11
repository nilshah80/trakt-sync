package dev.watchsync.netflix;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated sign-in process. Credentials are entered into Netflix's own HTTPS page. */
public final class SignInActivity extends Activity {
    WebView web;
    TextView message;

    static boolean netflix(String url) {
        try {
            Uri u = Uri.parse(url);
            return "https".equals(u.getScheme())
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && u.getUserInfo() == null
                    && ("www.netflix.com".equals(u.getHost()) || "netflix.com".equals(u.getHost()));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean resource(String url) {
        try {
            Uri u = Uri.parse(url);
            String scheme = u.getScheme(), host = u.getHost();
            if ("data".equals(scheme) || "blob".equals(scheme)) return true;
            if (!"https".equals(scheme)
                    || host == null
                    || u.getUserInfo() != null
                    || u.getPort() != -1 && u.getPort() != 443) return false;
            return netflix(url)
                    || host.endsWith(".nflxext.com")
                    || host.endsWith(".nflximg.net")
                    || host.endsWith(".nflximg.com")
                    || "www.google.com".equals(host)
                    || "www.gstatic.com".equals(host);
        } catch (Exception e) {
            return false;
        }
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (android.os.Build.VERSION.SDK_INT >= 28)
            WebView.setDataDirectorySuffix("netflix-signin");
        getWindow()
                .setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE);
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
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(18, 25, 34));
        layout.setPadding(20, 8, 20, 8);
        message = new TextView(this);
        message.setText(
                "Sign in on Netflix's website, choose your profile, then select Save session. Your"
                        + " password is not stored by this connector.");
        message.setTextColor(Color.WHITE);
        message.setTextSize(16);
        layout.addView(message);
        LinearLayout actions = new LinearLayout(this);
        Button profiles = new Button(this);
        profiles.setText("Choose profile");
        profiles.setOnClickListener(
                v ->
                        web.loadUrl(
                                AccountClient.ORIGIN
                                        + "/profiles/gate?nextpage="
                                        + Uri.encode(AccountClient.ORIGIN + AccountClient.VIEWED)));
        actions.addView(profiles);
        Button activity = new Button(this);
        activity.setText("Viewing activity");
        activity.setOnClickListener(v -> web.loadUrl(AccountClient.ORIGIN + AccountClient.VIEWED));
        actions.addView(activity);
        Button save = new Button(this);
        save.setText("Save session & close");
        save.setOnClickListener(v -> save());
        actions.addView(save);
        layout.addView(actions);
        web = new WebView(this);
        WebView.setWebContentsDebuggingEnabled(false);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setSaveFormData(false);
        settings.setSavePassword(false);
        settings.setUserAgentString(AccountClient.AGENT);
        settings.setSafeBrowsingEnabled(true);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, false);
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
                    public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                        boolean blocked = !netflix(request.getUrl().toString());
                        if (blocked)
                            message.setText("This sign-in window opens only Netflix HTTPS pages.");
                        return blocked;
                    }

                    public void onPageStarted(WebView w, String url, Bitmap icon) {
                        if (!netflix(url)) {
                            w.stopLoading();
                            message.setText("Stopped navigation outside Netflix.");
                        }
                    }

                    public void onReceivedSslError(
                            WebView w, SslErrorHandler handler, SslError error) {
                        handler.cancel();
                        message.setText(
                                "Netflix connection could not be verified. Sign-in stopped.");
                    }

                    public WebResourceResponse shouldInterceptRequest(
                            WebView w, WebResourceRequest request) {
                        if (resource(request.getUrl().toString())) return null;
                        return new WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                403,
                                "Blocked",
                                new java.util.HashMap<String, String>(),
                                new ByteArrayInputStream(new byte[0]));
                    }
                });
        layout.addView(
                web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        try {
            JSONObject session = new SessionStore(this).load();
            String header = session.optString("cookies");
            if (!header.isEmpty()) {
                String[] pairs = header.split(";");
                AtomicInteger left = new AtomicInteger(pairs.length);
                for (String pair : pairs)
                    cookies.setCookie(
                            AccountClient.ORIGIN,
                            pair.trim()
                                    + "; Domain=.netflix.com; Path=/; Secure"
                                    + (pair.trim().startsWith("NetflixId=")
                                                    || pair.trim().startsWith("SecureNetflixId=")
                                            ? "; HttpOnly"
                                            : ""),
                            v -> {
                                if (left.decrementAndGet() == 0)
                                    web.loadUrl(AccountClient.ORIGIN + AccountClient.VIEWED);
                            });
            } else
                web.loadUrl(
                        AccountClient.ORIGIN
                                + "/login?nextpage="
                                + Uri.encode(AccountClient.ORIGIN + AccountClient.VIEWED));
        } catch (Exception e) {
            web.loadUrl(AccountClient.ORIGIN + "/login");
        }
    }

    void save() {
        if (web == null || !netflix(web.getUrl())) return;
        String cookies = CookieManager.getInstance().getCookie(AccountClient.ORIGIN);
        if (cookies == null
                || (!cookies.contains("NetflixId=") && !cookies.contains("SecureNetflixId="))) {
            message.setText("Finish signing in to Netflix first, then choose your profile.");
            return;
        }
        web.evaluateJavascript(
                "(function(){try{var"
                    + " n=window.netflix,m=n&&n.reactContext&&n.reactContext.models,u=m&&m.userInfo&&m.userInfo.data,b=m&&m.serverDefs&&m.serverDefs.data;return"
                    + " u?{profileName:u.name||'',userGuid:u.userGuid||'',authUrl:u.authURL||'',buildIdentifier:b&&b.BUILD_IDENTIFIER||''}:{};}catch(e){return"
                    + " {};}})()",
                value -> {
                    try {
                        JSONObject session = new JSONObject();
                        try {
                            JSONObject fields = new JSONObject(value);
                            for (String key :
                                    new String[] {
                                        "profileName", "userGuid", "authUrl", "buildIdentifier"
                                    })
                                if (!fields.optString(key).isEmpty())
                                    session.put(key, fields.getString(key));
                        } catch (Exception ignored) {
                        }
                        session.put("cookies", AccountClient.mergeCookies(cookies, null))
                                .put("user_agent", AccountClient.AGENT)
                                .put("saved_at_epoch_ms", System.currentTimeMillis());
                        new SessionStore(this).save(session);
                        SessionStore.status(
                                this,
                                new JSONObject()
                                        .put("phase", "session_saved")
                                        .put(
                                                "message",
                                                "Netflix session saved. Watch Sync checks playback"
                                                        + " automatically.")
                                        .put("profile", session.optString("profileName")));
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
                });
    }

    public void onBackPressed() {
        finish();
    }

    protected void onStop() {
        super.onStop();
        if (web != null) {
            web.stopLoading();
            web.onPause();
            ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        CookieManager.getInstance().flush();
        finish();
        new Handler()
                .postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 250);
    }
}
