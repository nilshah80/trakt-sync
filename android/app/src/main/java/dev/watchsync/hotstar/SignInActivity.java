package dev.watchsync.hotstar;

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

import dev.watchsync.shield.accounts.AccountSessionStore;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.UUID;

/** First-party sign-in only. No player page, media request or password interception. */
public final class SignInActivity extends Activity {
    WebView web;
    TextView message;
    volatile JSONObject captured;
    volatile boolean stopped;
    boolean saving;

    static String deviceCookie(String cookies) {
        if (cookies == null) return "";
        for (String pair : cookies.split(";")) {
            String value = pair.trim();
            if (value.startsWith("deviceId=")
                    || value.startsWith("device_id=")
                    || value.startsWith("deviceId_mig="))
                return value.length() <= 512 && !value.contains("\r") && !value.contains("\n")
                        ? value
                        : "";
        }
        return "";
    }

    static boolean page(String address) {
        try {
            Uri u = Uri.parse(address);
            String path = u.getPath() == null ? "" : u.getPath();
            return "https".equals(u.getScheme())
                    && "www.hotstar.com".equals(u.getHost())
                    && u.getUserInfo() == null
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && !path.matches(".*/(?:watch|video|live)/?$");
        } catch (Exception invalid) {
            return false;
        }
    }

    static boolean resource(String address) {
        try {
            Uri u = Uri.parse(address);
            if ("data".equals(u.getScheme())) return true;
            String host = u.getHost(), path = u.getPath();
            if (!"https".equals(u.getScheme())
                    || host == null
                    || path == null
                    || u.getUserInfo() != null
                    || u.getPort() != -1 && u.getPort() != 443) return false;
            if (path.matches(
                    "(?i).*(?:\\.(?:mpd|m3u8|mp4|m4s|webm|mp3)|/license|/playback|/pages/watch)(?:/.*)?$"))
                return false;
            return "www.hotstar.com".equals(host) && page(address)
                    || "hf-apix.hotstar.com".equals(host) && !path.contains("playback")
                    || host.matches("img[0-9]*\\.(?:hotstar|hotstarext)\\.com")
                    || "secure-media.hotstar.com".equals(host) && !path.contains("/videos/");
        } catch (Exception invalid) {
            return false;
        }
    }

    void button(LinearLayout layout, String title, android.view.View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(title);
        b.setOnClickListener(listener);
        layout.addView(b);
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (android.os.Build.VERSION.SDK_INT >= 28)
            WebView.setDataDirectorySuffix("hotstar-signin");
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
        message.setTextColor(Color.WHITE);
        message.setTextSize(16);
        message.setText(
                "Sign in to JioHotstar and choose the profile used on TV. Then open Continue"
                        + " Watching and Save session. No video will play here.");
        layout.addView(message);
        LinearLayout buttons = new LinearLayout(this);
        button(
                buttons,
                "Account / profiles",
                v -> web.loadUrl(AccountClient.ORIGIN + "/in/mypage"));
        button(
                buttons,
                "Continue Watching",
                v -> {
                    captured = null;
                    web.loadUrl(AccountClient.ORIGIN + AccountClient.FEED);
                });
        button(buttons, "Save session & close", v -> save());
        layout.addView(buttons);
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
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setWebChromeClient(
                new WebChromeClient() {
                    public boolean onConsoleMessage(ConsoleMessage m) {
                        return true;
                    }

                    public void onPermissionRequest(PermissionRequest r) {
                        r.deny();
                    }
                });
        web.setWebViewClient(
                new WebViewClient() {
                    public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                        boolean allowed = page(r.getUrl().toString());
                        if (!allowed)
                            message.setText("This sign-in window does not open player pages.");
                        return !allowed;
                    }

                    public void onReceivedSslError(WebView w, SslErrorHandler h, SslError e) {
                        h.cancel();
                        message.setText("JioHotstar connection could not be verified.");
                    }

                    public WebResourceResponse shouldInterceptRequest(
                            WebView w, WebResourceRequest r) {
                        String address = r.getUrl().toString();
                        if (!resource(address))
                            return new WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    403,
                                    "Blocked",
                                    new HashMap<String, String>(),
                                    new ByteArrayInputStream(new byte[0]));
                        if (AccountClient.allowed(address, r.getMethod(), "")
                                || (AccountClient.ORIGIN + "/api/internal/bff/v2/start")
                                                .equals(address)
                                        && "POST".equals(r.getMethod())) {
                            String referer = "";
                            for (java.util.Map.Entry<String, String> e :
                                    r.getRequestHeaders().entrySet())
                                if ("referer".equalsIgnoreCase(e.getKey())) referer = e.getValue();
                            if (referer.equals(AccountClient.ORIGIN + AccountClient.FEED)) {
                                try {
                                    captured = AccountClient.headers(r.getRequestHeaders());
                                } catch (Exception ignored) {
                                }
                            }
                        }
                        return null;
                    }
                });
        layout.addView(
                web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        try {
            String device = new SessionStore(this).load().optString("device_cookie");
            if (!deviceCookie(device).isEmpty()) {
                CookieManager.getInstance()
                        .setCookie(
                                AccountClient.ORIGIN,
                                device + "; Path=/; Secure; SameSite=Lax",
                                v -> web.loadUrl(AccountClient.ORIGIN + "/in/mypage"));
                return;
            }
        } catch (Exception ignored) {
        }
        web.loadUrl(AccountClient.ORIGIN + "/in/mypage");
    }

    void save() {
        if (web == null || saving) return;
        if (captured == null || !(AccountClient.ORIGIN + AccountClient.FEED).equals(web.getUrl())) {
            message.setText(
                    "Finish signing in, select your profile, then open Continue Watching before"
                            + " saving.");
            return;
        }
        try {
            String cookies = CookieManager.getInstance().getCookie(AccountClient.ORIGIN);
            JSONObject session =
                    new JSONObject()
                            .put("cookies", cookies == null ? "" : cookies)
                            .put("headers", new JSONObject(captured.toString()))
                            .put("session_generation", UUID.randomUUID().toString())
                            .put(
                                    "device_cookie",
                                    deviceCookie(
                                            CookieManager.getInstance()
                                                    .getCookie(AccountClient.ORIGIN + "/in")))
                            .put("saved_at_epoch_ms", System.currentTimeMillis());
            String token = AccountClient.cookieToken(session);
            if (!token.isEmpty()) session.getJSONObject("headers").put("x-hs-usertoken", token);
            if (!AccountSessionStore.validSession("hotstar", session)) {
                message.setText(
                        "No usable account session yet. Open Continue Watching again after signing"
                                + " in.");
                return;
            }
            new SessionStore(this).save(session);
            saving = true;
            message.setText("Checking your Continue Watching metadata…");
            new Thread(
                            () -> {
                                JSONObject result;
                                boolean checked = false;
                                try {
                                    result = new AccountClient(this).read(session);
                                    checked = result.getJSONArray("rows").length() > 0;
                                    if (!checked) result.put("phase", "profile_required");
                                } catch (Exception e) {
                                    result = new JSONObject();
                                    try {
                                        result.put(
                                                "phase",
                                                e instanceof AccountClient.Failure
                                                        ? ((AccountClient.Failure) e).phase
                                                        : "read_failed");
                                    } catch (Exception ignored) {
                                    }
                                }
                                final boolean success = checked;
                                try {
                                    if (!stopped) SessionStore.status(this, result);
                                } catch (Exception ignored) {
                                }
                                runOnUiThread(
                                        () -> {
                                            if (stopped || web == null) return;
                                            saving = false;
                                            if (!success) {
                                                message.setText(
                                                        "Session captured, but the metadata check"
                                                            + " has not passed. You can return to"
                                                            + " TV; existing tracking is"
                                                            + " unchanged.");
                                                return;
                                            }
                                            web.stopLoading();
                                            web.clearCache(true);
                                            WebStorage.getInstance().deleteAllData();
                                            CookieManager.getInstance()
                                                    .removeAllCookies(
                                                            v -> {
                                                                String device =
                                                                        session.optString(
                                                                                "device_cookie");
                                                                if (!device.isEmpty())
                                                                    CookieManager.getInstance()
                                                                            .setCookie(
                                                                                    AccountClient
                                                                                            .ORIGIN,
                                                                                    device
                                                                                            + "; Path=/;"
                                                                                            + " Secure;"
                                                                                            + " SameSite=Lax");
                                                                CookieManager.getInstance().flush();
                                                                finish();
                                                            });
                                        });
                            },
                            "hotstar-session-check")
                    .start();
        } catch (Exception e) {
            message.setText("Could not save the session securely. Please retry.");
        }
    }

    public void onBackPressed() {
        finish();
    }

    protected void onStop() {
        stopped = true;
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
