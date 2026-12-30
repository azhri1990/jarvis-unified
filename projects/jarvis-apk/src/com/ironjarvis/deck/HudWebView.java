package com.ironjarvis.deck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

/** Owns the persistent, non-reloading HUD WebView and its offline recovery page. */
public final class HudWebView {
    public interface Callbacks {
        String serverBaseUrl();
        void onDeepLink(Uri uri);
        void onOpenExternal(String url);
        boolean onGrantAudioPermission(PermissionRequest request);
        boolean onShowFileChooser(ValueCallback<Uri[]> callback);
        void onHudLoadState(boolean loading, String message);
        void onRenderProcessRecovered();
        JarvisBridge.Host bridgeHost();
        String mcuTheme();
        void onTabRequest(String tab);
    }

    private final Context ctx;
    private final Callbacks callbacks;
    private final LinearLayout rootView;
    private final ProgressBar progressBar;
    private final FrameLayout holder;
    private final TextView stripLabel;

    private WebView web;
    private boolean offlinePageActive = false;
    private String currentUrl = "";
    private int fileReqCounter = 0;

    @SuppressLint("SetJavaScriptEnabled")
    public HudWebView(Context ctx, Callbacks callbacks) {
        this.ctx = ctx;
        this.callbacks = callbacks;

        rootView = UiKit.col(ctx);
        rootView.setBackgroundColor(UiKit.col(ctx, R.color.bg_deep));

        LinearLayout strip = UiKit.row(ctx);
        strip.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4));
        strip.setBackgroundColor(UiKit.col(ctx, R.color.bg_bar));
        stripLabel = UiKit.tv(ctx, "HUD", 11f, UiKit.col(ctx, R.color.muted));
        strip.addView(stripLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.Button reloadBtn = UiKit.btn(ctx, "Reload", UiKit.col(ctx, R.color.panel_alt), UiKit.col(ctx, R.color.cyan), UiKit.col(ctx, R.color.stroke));
        reloadBtn.setTextSize(11f);
        reloadBtn.setMinHeight(0);
        reloadBtn.setMinimumHeight(UiKit.dp(ctx, 28));
        reloadBtn.setOnClickListener(v -> reloadHome());
        strip.addView(reloadBtn);

        progressBar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        holder = new FrameLayout(ctx);

        rootView.addView(strip);
        rootView.addView(progressBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, UiKit.dp(ctx, 2))));
        rootView.addView(holder, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        createWebView();
    }

    public View getView() {
        return rootView;
    }

    public WebView getWebView() {
        return web;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void createWebView() {
        WebView w = new WebView(ctx);
        w.setBackgroundColor(Color.rgb(5, 11, 20));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setUserAgentString(s.getUserAgentString() + " IronJarvisDeck/1.0");
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        try { CookieManager.getInstance().setAcceptThirdPartyCookies(w, false); } catch (Exception ignored) {}

        JarvisBridge bridge = new JarvisBridge(callbacks.bridgeHost(), ctx);
        w.addJavascriptInterface(bridge, "DeckBridge");
        w.addJavascriptInterface(bridge, "DeckNative");
        w.addJavascriptInterface(bridge, "JarvisNative");

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                if (scheme.equals("agentdeck") || scheme.equals("jarvis")) {
                    callbacks.onDeepLink(uri);
                    return true;
                }
                if (scheme.equals("http") || scheme.equals("https")) {
                    String host = uri.getHost() == null ? "" : uri.getHost();
                    String baseHost = Uri.parse(callbacks.serverBaseUrl()).getHost();
                    boolean localHost = host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1")
                        || (baseHost != null && host.equals(baseHost));
                    if (!localHost) {
                        callbacks.onOpenExternal(uri.toString());
                        return true;
                    }
                    String p = uri.getPath() == null ? "" : uri.getPath();
                    String tab = null;
                    if ("/chat.html".equals(p)) tab = "chat";
                    else if ("/voice.html".equals(p)) tab = "voice";
                    else if ("/selfhealstatus.html".equals(p)) tab = "system";
                    else if ("/docs.html".equals(p)) tab = "docs";
                    else if ("/settings.html".equals(p)) tab = "settings";
                    if (tab != null) {
                        callbacks.onTabRequest(tab);
                        return true;
                    }
                    offlinePageActive = false;
                    return false;
                }
                callbacks.onOpenExternal(uri.toString());
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                currentUrl = url == null ? "" : url;
                if (!offlinePageActive) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(10);
                    callbacks.onHudLoadState(true, "Loading HUD…");
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                currentUrl = url == null ? "" : url;
                progressBar.setVisibility(View.GONE);
                if (offlinePageActive) {
                    stripLabel.setText("HUD offline — auto-retry active");
                    callbacks.onHudLoadState(false, "offline page");
                } else {
                    stripLabel.setText("HUD · " + currentUrl);
                    injectMcuTheme(view);
                    callbacks.onHudLoadState(false, "loaded");
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame() && !offlinePageActive) {
                    String desc = error != null && error.getDescription() != null
                        ? error.getDescription().toString() : "connection failed";
                    showOfflinePage(desc);
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.w("JarvisHUD", "WebView render process gone; recovering cleanly");
                destroyWebViewOnly();
                createWebView();
                loadHome();
                callbacks.onRenderProcessRecovered();
                return true;
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                if (newProgress >= 100) progressBar.setVisibility(View.GONE);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                boolean grant = callbacks.onGrantAudioPermission(request);
                if (grant) {
                    request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                } else {
                    request.deny();
                }
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback, FileChooserParams fileChooserParams) {
                return callbacks.onShowFileChooser(callback);
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.d("JarvisHUD", "console: " + consoleMessage.message());
                }
                return true;
            }
        });

        holder.removeAllViews();
        holder.addView(w, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web = w;
    }

    private void destroyWebViewOnly() {
        if (web == null) return;
        try {
            holder.removeView(web);
            web.stopLoading();
            web.setWebChromeClient(null);
            web.setWebViewClient(null);
            web.removeAllViews();
            web.destroy();
        } catch (Exception ignored) {}
        web = null;
    }

    public void loadHome() {
        loadUrl(callbacks.serverBaseUrl());
    }

    public void loadUrl(String url) {
        if (web == null) createWebView();
        offlinePageActive = false;
        currentUrl = url == null ? callbacks.serverBaseUrl() : url;
        stripLabel.setText("HUD · " + currentUrl);
        web.loadUrl(currentUrl);
    }

    public void reloadHome() {
        if (web != null && !offlinePageActive && web.getUrl() != null && web.getUrl().startsWith("http")) {
            offlinePageActive = false;
            web.reload();
        } else {
            loadHome();
        }
    }

    public void showOfflinePage(String reason) {
        if (web == null) createWebView();
        offlinePageActive = true;
        progressBar.setVisibility(View.GONE);
        String base = callbacks.serverBaseUrl();
        String jsBase = JSONObject.quote(base);
        String safeReason = htmlEscape(reason == null ? "server unreachable" : reason);
        String safeBase = htmlEscape(base);
        String html = "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<style>body{background:#050B14;color:#E6F4FF;font-family:sans-serif;padding:20px;margin:0}"
            + "h1{color:#00E5FF;font-weight:300;letter-spacing:2px;margin-bottom:4px}"
            + ".card{background:#0C1726;border:1px solid #1E3A56;border-radius:10px;padding:16px;margin:14px 0}"
            + ".muted{color:#8BA7C4;font-size:13px}.err{color:#FFB300;font-size:13px;word-break:break-word}"
            + "a.btn{display:inline-block;margin:5px 6px 0 0;padding:11px 14px;border-radius:8px;text-decoration:none;"
            + "background:#122236;color:#00E5FF;border:1px solid #1E3A56;font-size:13px;font-weight:bold}"
            + "a.primary{background:#00323d;color:#7CEBFF;border-color:#00E5FF}code{color:#7CEBFF}</style></head><body>"
            + "<h1>J.A.R.V.I.S.</h1><div class='muted'>Local deck online · HUD server not reachable yet</div>"
            + "<div class='card'><div class='err'>" + safeReason + "</div>"
            + "<p class='muted'>Server: <code>" + safeBase + "</code></p>"
            + "<p class='muted' id='cd'>Auto-retrying health check…</p>"
            + "<a class='btn primary' href='agentdeck://reload-hud'>Retry now</a>"
            + "<a class='btn' href='agentdeck://set-server'>Change server</a>"
            + "<a class='btn' href='agentdeck://fix-connection'>Fix connection</a><br>"
            + "<a class='btn' href='agentdeck://local-diagnostics'>Diagnostics</a>"
            + "<a class='btn' href='agentdeck://selfheal-last'>Self-heal last</a>"
            + "<a class='btn' href='agentdeck://quick-actions'>Quick actions</a><br>"
            + "<a class='btn' href='agentdeck://copy-start'>Copy start command</a>"
            + "<a class='btn' href='agentdeck://open-termux'>Open Termux</a>"
            + "</div><div class='card muted'>Native Deck, Chat, Voice and System tabs work below. "
            + "Start server in Termux/PRoot: <code>cd /workspace/iron-jarvis &amp;&amp; ./bin/iron-jarvis start</code></div>"
            + "<script>(function(){var base=" + jsBase + ";var n=4;var el=document.getElementById('cd');"
            + "setInterval(function(){n=Math.max(1,n-1);el.textContent='Auto-retry in '+n+'s…';},1000);"
            + "setInterval(function(){n=4;fetch(base+'api/version',{cache:'no-store'}).then(function(r){"
            + "if(r.ok){window.location.replace(base);}}).catch(function(){});},4000);})();</script>"
            + "</body></html>";
        web.loadDataWithBaseURL(base, html, "text/html", "utf-8", null);
        callbacks.onHudLoadState(false, "offline page");
    }

    public boolean goBack() {
        if (web != null && !offlinePageActive && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return false;
    }

    public void onPauseWebView() {
        if (web != null) {
            try { web.onPause(); } catch (Exception ignored) {}
        }
    }

    public void onResumeWebView() {
        if (web != null) {
            try { web.onResume(); } catch (Exception ignored) {}
        }
    }

    public void clearWebData() {
        if (web != null) {
            try {
                web.clearCache(true);
                web.clearHistory();
                web.clearFormData();
            } catch (Exception ignored) {}
        }
        try {
            CookieManager.getInstance().removeAllCookies(null);
        } catch (Exception ignored) {}
    }

    public void destroy() {
        destroyWebViewOnly();
    }

    /** Non-destructive Mark VII / Mark LV cinematic accent overlay. Idempotent. */
    private void injectMcuTheme(WebView view) {
        String css = ":root[data-jarvis-theme='mk7']{--jarvis-pri:#00E5FF;--jarvis-acc:#FFC34D}"
            + ":root[data-jarvis-theme='mklv']{--jarvis-pri:#FFC34D;--jarvis-acc:#00E5FF}"
            + "body{--jarvis-cyan:var(--jarvis-pri);--jarvis-gold:var(--jarvis-acc)}"
            + "#jarvis-mcu-theme{position:fixed;inset:0;pointer-events:none;z-index:9999;"
            + "box-shadow:inset 0 0 0 1px rgba(0,229,255,.14),inset 0 0 52px rgba(0,229,255,.05)}"
            + "#jarvis-mcu-theme:before,#jarvis-mcu-theme:after{content:'';position:absolute;width:26px;height:26px;"
            + "border:2px solid var(--jarvis-gold);opacity:.55}"
            + "#jarvis-mcu-theme:before{top:12px;left:12px;border-right:0;border-bottom:0}"
            + "#jarvis-mcu-theme:after{bottom:12px;right:12px;border-left:0;border-top:0}"
            + "#jarvis-mcu-theme>i{position:absolute;left:0;right:0;height:1px;background:var(--jarvis-pri);opacity:.10;"
            + "animation:jarvis-scan 9s linear infinite}"
            + "@keyframes jarvis-scan{from{top:0}to{top:100%}}";
        String js = "(function(){document.documentElement.setAttribute('data-jarvis-theme',"
            + JSONObject.quote(callbacks.mcuTheme()) + ");"
            + "if(document.getElementById('jarvis-mcu-theme'))return;"
            + "var s=document.createElement('style');s.id='jarvis-mcu-style';"
            + "var d=document.createElement('div');d.id='jarvis-mcu-theme';"
            + "d.appendChild(document.createElement('i'));"
            + "s.textContent=" + JSONObject.quote(css) + ";"
            + "document.head.appendChild(s);document.body.appendChild(d);})();";
        try {
            view.evaluateJavascript(js, null);
        } catch (Exception ignored) {
        }
    }

    public void applyTheme() {
        if (web == null) return;
        try {
            web.evaluateJavascript("document.documentElement.setAttribute('data-jarvis-theme',"
                + JSONObject.quote(callbacks.mcuTheme()) + ");", null);
        } catch (Exception ignored) {
        }
    }

    /** Re-run the single HUD device-telemetry consumer after a permission grant. */
    public void reloadTelemetry() {
        if (web == null) return;
        try { web.evaluateJavascript("refreshDeviceTelemetry()", null); } catch (Exception ignored) {}
    }

    /** Sync Focus mode with the HUD power-save animation throttle. */
    public void applyFocus(boolean on) {
        if (web == null) return;
        try {
            web.evaluateJavascript("document.body.classList.toggle('mcu-powersave',"
                + on + ");localStorage.setItem('jarvis_hud_powersave'," + JSONObject.quote(on ? "1" : "0") + ");", null);
        } catch (Exception ignored) {
        }
    }

    private static String htmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
