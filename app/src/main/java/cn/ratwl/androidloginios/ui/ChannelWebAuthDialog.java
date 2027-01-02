package cn.ratwl.androidloginios.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import cn.ratwl.androidloginios.channel.provider.UcChannelProvider;

/**
 * 渠道登录过程中需要内嵌网页完成的验证（纯平台 View，对齐上游 v2.2.5）：
 * OPPO 扫码风控滑块、OPPO 二次安全校验、九游 / UC 短信登录二次安全验证。
 */
public final class ChannelWebAuthDialog {

    public interface OppoCaptchaCallback {
        void onSuccess(String token);
        void onFail();
        void onLoadError(String message);
    }

    public interface OppoVerifyCallback {
        void onSuccess(String ticket, String processToken);
        void onCancel();
    }

    public interface UcRecheckCallback {
        void onSuccess(String authCode);
        void onCancel();
    }

    private static final String DEFAULT_CAPTCHA_DOMAIN = "https://captcha-sec.heytapmobi.com";
    private static final String DEFAULT_CAPTCHA_APP_ID = "4060aaa7cc8011b8664cb83cf655c3c0";
    private static final String DEFAULT_VERIFY_ORIGIN = "https://id.heytap.com";
    private static final String UC_RECHECK_DONE_HTML =
            "<html><body>安全验证已通过，正在返回...</body></html>";

    private ChannelWebAuthDialog() {
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void configureWebView(WebView webView) {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);
        webView.setWebChromeClient(new WebChromeClient());
    }

    /** OPPO 滑块 WebView：加载 dx-captcha 组件，通过 OppoQrBridge 回传结果。 */
    @SuppressLint("SetJavaScriptEnabled")
    public static WebView buildOppoCaptchaWebView(Context context, String captchaDomain,
                                                   String captchaAppId,
                                                   final OppoCaptchaCallback callback) {
        String domain = captchaDomain == null || captchaDomain.trim().isEmpty()
                ? DEFAULT_CAPTCHA_DOMAIN : captchaDomain.trim();
        while (domain.endsWith("/")) {
            domain = domain.substring(0, domain.length() - 1);
        }
        String appId = captchaAppId == null || captchaAppId.trim().isEmpty()
                ? DEFAULT_CAPTCHA_APP_ID : captchaAppId.trim();
        String html = buildCaptchaHtml(JSONObject.quote(domain), JSONObject.quote(appId));

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        WebView webView = new WebView(context);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        configureWebView(webView);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onCaptchaSuccess(final String token) {
                mainHandler.post(() -> {
                    if (callback != null) callback.onSuccess(token == null ? "" : token);
                });
            }

            @JavascriptInterface
            public void onCaptchaFail() {
                mainHandler.post(() -> {
                    if (callback != null) callback.onFail();
                });
            }

            @JavascriptInterface
            public void onLoadError(final String msg) {
                mainHandler.post(() -> {
                    String text = msg == null ? "" : msg.trim();
                    if (callback != null) {
                        callback.onLoadError(text.isEmpty() ? "滑块加载失败" : text);
                    }
                });
            }
        }, "OppoQrBridge");
        webView.loadDataWithBaseURL(domain + "/", html, "text/html", "UTF-8", null);
        return webView;
    }

    public static void destroyWebView(WebView webView) {
        if (webView == null) {
            return;
        }
        try {
            webView.stopLoading();
            webView.removeJavascriptInterface("OppoQrBridge");
            webView.destroy();
        } catch (Throwable ignored) {
        }
    }

    /** OPPO 二次安全校验：全屏内嵌 iframe + MessageChannel 桥接。 */
    public static Dialog showOppoVerify(Activity activity, Palette p, String verifyUrl,
                                        String verifyOrigin, final OppoVerifyCallback callback) {
        String origin = verifyOrigin == null || verifyOrigin.trim().isEmpty()
                ? DEFAULT_VERIFY_ORIGIN : verifyOrigin.trim();
        while (origin.endsWith("/")) {
            origin = origin.substring(0, origin.length() - 1);
        }
        String wrapperHtml = buildVerifyWrapperHtml(JSONObject.quote(origin),
                JSONObject.quote(verifyUrl == null ? "" : verifyUrl));

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final AtomicBoolean fired = new AtomicBoolean(false);
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final WebView webView = new WebView(activity);
        webView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        configureWebView(webView);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onVerifySuccess(final String ticket, final String processToken) {
                mainHandler.post(() -> {
                    if (fired.compareAndSet(false, true)) {
                        dismissQuietly(dialog);
                        if (callback != null) {
                            callback.onSuccess(ticket == null ? "" : ticket,
                                    processToken == null ? "" : processToken);
                        }
                    }
                });
            }

            @JavascriptInterface
            public void onVerifyClose() {
                mainHandler.post(() -> {
                    if (fired.compareAndSet(false, true)) {
                        dismissQuietly(dialog);
                        if (callback != null) callback.onCancel();
                    }
                });
            }
        }, "OppoQrBridge");
        webView.loadDataWithBaseURL("https://id-cn.heytap.com/", wrapperHtml,
                "text/html", "UTF-8", null);

        LinearLayout root = buildFullScreenShell(activity, "OPPO 二次安全校验", dialog, fired, callback, webView);
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            destroyWebView(webView);
            if (fired.compareAndSet(false, true) && callback != null) {
                callback.onCancel();
            }
        });
        showFullScreen(dialog);
        return dialog;
    }

    /** 九游 / UC 短信登录二次安全验证：监听回调地址取 authCode。 */
    public static Dialog showUcRecheck(Activity activity, Palette p, String authUrl,
                                       final UcRecheckCallback callback) {
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final AtomicBoolean fired = new AtomicBoolean(false);
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final WebView webView = new WebView(activity);
        webView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        configureWebView(webView);

        webView.setWebViewClient(new WebViewClient() {
            private boolean tryComplete(final String url) {
                if (!UcChannelProvider.isRecheckCallbackUrl(url)) {
                    return false;
                }
                final String code = UcChannelProvider.extractRecheckAuthCode(url == null ? "" : url);
                if (code != null && !code.trim().isEmpty() && fired.compareAndSet(false, true)) {
                    mainHandler.post(() -> {
                        dismissQuietly(dialog);
                        if (callback != null) callback.onSuccess(code.trim());
                    });
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request == null || request.getUrl() == null
                        ? "" : request.getUrl().toString();
                if (tryComplete(url)) {
                    return true;
                }
                String lower = url.toLowerCase();
                return !lower.startsWith("http://") && !lower.startsWith("https://");
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request == null || request.getUrl() == null
                        ? "" : request.getUrl().toString();
                if (tryComplete(url)) {
                    byte[] bytes = UC_RECHECK_DONE_HTML.getBytes(StandardCharsets.UTF_8);
                    return new WebResourceResponse("text/html", "UTF-8",
                            new ByteArrayInputStream(bytes));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                tryComplete(url);
            }
        });
        webView.loadUrl(authUrl == null ? "" : authUrl);

        LinearLayout root = buildFullScreenShell(activity, "九游安全验证", dialog, fired, callback, webView);
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            destroyWebView(webView);
            if (fired.compareAndSet(false, true) && callback != null) {
                callback.onCancel();
            }
        });
        showFullScreen(dialog);
        return dialog;
    }

    private static LinearLayout buildFullScreenShell(Activity activity, String title,
                                                     final Dialog dialog,
                                                     final AtomicBoolean fired,
                                                     final Object callback,
                                                     final WebView webView) {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xFF111827);
        int padH = UiKit.dp(activity, 16);
        int padV = UiKit.dp(activity, 10);
        topBar.setPadding(padH, padV, padH, padV);

        TextView titleView = UiKit.text(activity, title, 14f, Color.WHITE, true);
        topBar.addView(titleView, UiKit.weightedWrap(1f));

        TextView cancel = UiKit.text(activity, "取消", 13.5f, Color.WHITE, true);
        cancel.setPadding(UiKit.dp(activity, 10), UiKit.dp(activity, 4),
                UiKit.dp(activity, 2), UiKit.dp(activity, 4));
        cancel.setOnClickListener(v -> {
            if (fired.compareAndSet(false, true)) {
                dismissQuietly(dialog);
                if (callback instanceof OppoVerifyCallback) {
                    ((OppoVerifyCallback) callback).onCancel();
                } else if (callback instanceof UcRecheckCallback) {
                    ((UcRecheckCallback) callback).onCancel();
                }
            }
        });
        topBar.addView(cancel);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (webView.getParent() != null) {
            ((ViewGroup) webView.getParent()).removeView(webView);
        }
        webView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(webView);
        return root;
    }

    private static void showFullScreen(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.WHITE));
            window.setGravity(Gravity.CENTER);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private static void dismissQuietly(Dialog dialog) {
        if (dialog == null) {
            return;
        }
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String buildCaptchaHtml(String domainLit, String appIdLit) {
        return """
                <!doctype html>
                <html>
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
                  <style>
                    html,body{margin:0;padding:0;background:#fff;width:100%;height:100%;overflow:hidden;font-family:-apple-system,sans-serif;}
                    #wrap{display:flex;align-items:center;justify-content:center;width:100%;min-height:240px;padding:8px;box-sizing:border-box;}
                    #msg{color:#6b7280;font-size:13px;text-align:center;}
                  </style>
                </head>
                <body>
                  <div id="wrap"><div id="msg">正在加载 OPPO 安全滑块...</div></div>
                  <script>
                    (function(){
                      var d = __DOMAIN_JSON__;
                      var aid = __APPID_JSON__;
                      var settled = false;
                      var sc = document.createElement('script');
                      sc.src = d + '/dx-captcha/index.js';
                      sc.crossOrigin = 'anonymous';
                      var timer = setTimeout(function(){
                        if (!settled) {
                          settled = true;
                          if (window.OppoQrBridge) window.OppoQrBridge.onLoadError('滑块组件加载超时');
                        }
                      }, 12000);
                      sc.onload = function(){
                        if (settled) return;
                        settled = true;
                        clearTimeout(timer);
                        if (!window._dx || typeof window._dx.Captcha !== 'function') {
                          if (window.OppoQrBridge) window.OppoQrBridge.onLoadError('滑块组件初始化失败');
                          return;
                        }
                        var wrap = document.getElementById('wrap');
                        wrap.innerHTML = '';
                        var host = document.createElement('div');
                        wrap.appendChild(host);
                        var w = Math.min(280, Math.max(220, (document.body.clientWidth || 296) - 16));
                        window._dx.Captcha(host, {
                          appId: aid,
                          language: 'zh_CN',
                          width: w,
                          isSaaS: false,
                          apiServer: d,
                          constIDServer: d + '/udid/c1',
                          constID_js: d + '/dx-captcha/libs/const-id.js',
                          ua_js: d + '/dx-captcha/libs/greenseer.js',
                          publicPath: d + '/dx-captcha/',
                          style: 'embed',
                          constID_options: { iframeUrl: false },
                          success: function(token) {
                            if (window.OppoQrBridge) window.OppoQrBridge.onCaptchaSuccess(String(token || ''));
                          },
                          fail: function() {
                            if (window.OppoQrBridge) window.OppoQrBridge.onCaptchaFail();
                          }
                        });
                      };
                      sc.onerror = function(){
                        if (settled) return;
                        settled = true;
                        clearTimeout(timer);
                        if (window.OppoQrBridge) window.OppoQrBridge.onLoadError('滑块组件加载失败');
                      };
                      document.body.appendChild(sc);
                    })();
                  </script>
                </body>
                </html>
                """.replace("__DOMAIN_JSON__", domainLit).replace("__APPID_JSON__", appIdLit);
    }

    private static String buildVerifyWrapperHtml(String originLit, String urlLit) {
        return """
                <!doctype html>
                <html>
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
                  <style>
                    html,body,#fr{margin:0;padding:0;width:100%;height:100%;border:0;background:#fff;overflow:hidden;}
                  </style>
                </head>
                <body>
                  <iframe id="fr" allow="clipboard-read; clipboard-write"></iframe>
                  <script>
                    (function(){
                      var origin = __ORIGIN_JSON__;
                      var fr = document.getElementById('fr');
                      var port = null;
                      var msgFn = null;
                      function bindChannel(){
                        if (msgFn) { window.removeEventListener('message', msgFn); msgFn = null; }
                        if (port) { try { port.onmessage = null; port.close(); } catch (_) {} port = null; }
                        var mc = new MessageChannel();
                        port = mc.port1;
                        mc.port1.onmessage = function(ev) {
                          var d = ev && ev.data;
                          if (!d || typeof d !== 'object') return;
                          if (d.type === 'validate_success' && d.ticket) {
                            if (window.OppoQrBridge) {
                              window.OppoQrBridge.onVerifySuccess(String(d.ticket), d.processToken ? String(d.processToken) : '');
                            }
                          } else if (d.type === 'close') {
                            if (window.OppoQrBridge) window.OppoQrBridge.onVerifyClose();
                          }
                        };
                        msgFn = function(ev) {
                          if (ev.origin !== origin) return;
                          if (ev.data === '[MessageChannelDelegator-name]: identify$$channel_loaded$$') {
                            if (fr.contentWindow) {
                              try {
                                fr.contentWindow.postMessage(
                                  '[MessageChannelDelegator-name]: identify$$message_channel_port_passed$$',
                                  origin,
                                  [mc.port2]
                                );
                              } catch (_) {}
                            }
                            window.removeEventListener('message', msgFn);
                            msgFn = null;
                          }
                        };
                        window.addEventListener('message', msgFn);
                      }
                      bindChannel();
                      var firstLoad = true;
                      fr.addEventListener('load', function(){
                        if (firstLoad) { firstLoad = false; return; }
                        bindChannel();
                      });
                      fr.src = __URL_JSON__;
                    })();
                  </script>
                </body>
                </html>
                """.replace("__ORIGIN_JSON__", originLit).replace("__URL_JSON__", urlLit);
    }
}
