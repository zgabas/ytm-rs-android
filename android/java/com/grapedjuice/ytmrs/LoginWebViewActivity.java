package com.grapedjuice.ytmrs;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class LoginWebViewActivity extends Activity {
    public static final String EXTRA_CALLBACK_ID = "callback_id";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_HOME_URL = "home_url";
    public static final String EXTRA_COOKIE_NAME = "cookie_name";
    public static final String EXTRA_TITLE = "title";

    private static final int STATUS_OK = 0;
    private static final int STATUS_CANCELLED = 1;
    private static final int STATUS_FAILED = 2;

    private long callbackId = 0L;
    private String homeUrl = "";
    private String cookieName = "";
    private boolean finishedDelivery = false;
    private WebView webView;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        callbackId = getIntent().getLongExtra(EXTRA_CALLBACK_ID, 0L);
        String startUrl = getIntent().getStringExtra(EXTRA_URL);
        homeUrl = getIntent().getStringExtra(EXTRA_HOME_URL);
        cookieName = getIntent().getStringExtra(EXTRA_COOKIE_NAME);
        String titleText = getIntent().getStringExtra(EXTRA_TITLE);

        if (TextUtils.isEmpty(startUrl) || TextUtils.isEmpty(homeUrl) || TextUtils.isEmpty(cookieName)) {
            deliverResult(STATUS_FAILED, "Missing login parameters");
            finish();
            return;
        }

        final String initialUrl = startUrl;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#121212"));
        root.setFitsSystemWindows(true);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#1C1C1E"));
        int padH = dp(14);
        int padV = dp(10);
        topBar.setPadding(padH, padV, padH, padV);

        TextView title = new TextView(this);
        title.setText(TextUtils.isEmpty(titleText) ? "Sign in" : titleText);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        topBar.addView(title, titleParams);

        Button cancelBtn = new Button(this);
        cancelBtn.setText("Cancel");
        cancelBtn.setAllCaps(false);
        cancelBtn.setTextColor(Color.WHITE);
        cancelBtn.setBackgroundColor(Color.parseColor("#2C2C2E"));
        cancelBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        cancelBtn.setOnClickListener(v -> {
            deliverResult(STATUS_CANCELLED, "");
            finish();
        });
        topBar.addView(cancelBtn);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        webView = new WebView(this);
        String defaultUa = WebSettings.getDefaultUserAgent(this);
        String cleanUa = defaultUa.replace("; wv)", ")").replace("; wv", "");
        configureSettings(webView.getSettings(), cleanUa);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                checkCookies(url);
                if (!finishedDelivery && isHomePage(url)) {
                    view.postDelayed(() -> {
                        if (!finishedDelivery && !isFinishing() && !isDestroyed() && webView != null) {
                            checkCookies(webView.getUrl());
                        }
                    }, 400L);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                checkCookies(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || !request.isForMainFrame()) {
                    return false;
                }
                Uri uri = request.getUrl();
                return uri == null || !"https".equalsIgnoreCase(uri.getScheme());
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                if (!(resultMsg.obj instanceof WebView.WebViewTransport)) {
                    return false;
                }
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                WebView popup = new WebView(view.getContext());
                configureSettings(popup.getSettings(), view.getSettings().getUserAgentString());
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageStarted(WebView popupView, String url, Bitmap favicon) {
                        super.onPageStarted(popupView, url, favicon);
                        if (url != null && url.startsWith("https://")) {
                            view.loadUrl(url);
                        }
                        cleanupPopup(popupView);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView popupView, WebResourceRequest request) {
                        if (request != null && request.isForMainFrame() && request.getUrl() != null) {
                            String target = request.getUrl().toString();
                            if (target.startsWith("https://")) {
                                view.loadUrl(target);
                            }
                            cleanupPopup(popupView);
                            return true;
                        }
                        return false;
                    }
                });
                transport.setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }
        });

        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        setContentView(root);
        // Clear any leftover partial cookies from cancelled or failed sign-in attempts before
        // loading Google Sign-In so it cannot bounce back to an unauthenticated home page.
        cm.removeAllCookies(ignored -> {
            cm.flush();
            if (!finishedDelivery && !isFinishing() && !isDestroyed() && webView != null) {
                webView.loadUrl(initialUrl);
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void configureSettings(WebSettings settings, String userAgent) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setSupportMultipleWindows(true);
        settings.setUserAgentString(userAgent);
    }

    private void cleanupPopup(WebView popup) {
        if (webView != null) {
            webView.post(() -> {
                popup.stopLoading();
                popup.removeAllViews();
                popup.destroy();
            });
        }
    }

    private boolean isHomePage(String currentUrl) {
        if (TextUtils.isEmpty(currentUrl)) {
            return false;
        }
        try {
            Uri cur = Uri.parse(currentUrl);
            Uri home = Uri.parse(homeUrl);
            String curHost = cur.getHost();
            String homeHost = home.getHost();
            return "https".equalsIgnoreCase(cur.getScheme())
                    && curHost != null
                    && homeHost != null
                    && curHost.equalsIgnoreCase(homeHost);
        } catch (Throwable ignored) {
            return currentUrl.startsWith(homeUrl);
        }
    }

    private void checkCookies(String currentUrl) {
        if (finishedDelivery || !isHomePage(currentUrl)) {
            return;
        }
        CookieManager cm = CookieManager.getInstance();
        String raw = cm.getCookie(homeUrl);
        if (TextUtils.isEmpty(raw)) {
            raw = cm.getCookie(currentUrl);
        }
        if (TextUtils.isEmpty(raw)) {
            return;
        }
        String cookieVal = extractCookie(raw, cookieName);
        if (TextUtils.isEmpty(cookieVal) && "SAPISID".equals(cookieName)) {
            cookieVal = extractCookie(raw, "__Secure-1PAPISID");
        }
        if (TextUtils.isEmpty(cookieVal)) {
            return;
        }
        cm.flush();
        String payload = "sp_dc".equals(cookieName) ? cookieVal : raw;
        deliverResult(STATUS_OK, payload);
        finish();
    }

    private static String extractCookie(String header, String targetName) {
        String[] parts = header.split(";");
        for (String part : parts) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                String name = trimmed.substring(0, eq).trim();
                if (targetName.equals(name)) {
                    return trimmed.substring(eq + 1).trim();
                }
            }
        }
        return null;
    }

    private synchronized void deliverResult(int status, String value) {
        if (finishedDelivery) {
            return;
        }
        finishedDelivery = true;
        if (callbackId != 0L) {
            AndroidBridge.nativeOnLoginResult(callbackId, status, value != null ? value : "");
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        deliverResult(STATUS_CANCELLED, "");
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.removeAllViews();
            webView.destroy();
            webView = null;
        }
        deliverResult(STATUS_CANCELLED, "");
        super.onDestroy();
    }

    private int dp(int value) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
