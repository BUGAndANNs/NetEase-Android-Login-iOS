package cn.ratwl.androidloginios.channel.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelSessionManager;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.JsonUtil;
import cn.ratwl.androidloginios.channel.provider.AppleChannelProvider;
import cn.ratwl.androidloginios.channel.provider.M4399ChannelProvider;
import cn.ratwl.androidloginios.channel.provider.MyAppQqChannelProvider;
import cn.ratwl.androidloginios.channel.provider.OppoChannelProvider;
import cn.ratwl.androidloginios.channel.provider.QQChannelProvider;
import cn.ratwl.androidloginios.channel.provider.VivoChannelProvider;
import cn.ratwl.androidloginios.proxy.ProxyLog;
import cn.ratwl.androidloginios.ui.UiKit;

/** 渠道内置网页登录页（上游 Kotlin ChannelWebLoginActivity.kt 的 Java 移植，纯 Android View 实现）。 */
public final class ChannelWebLoginActivity extends Activity {

    public static final String EXTRA_CHANNEL_ID = "extra_channel_id";
    public static final String EXTRA_PACKAGE_NAME = "extra_package_name";
    public static final String EXTRA_GAME_ID = "extra_game_id";
    public static final String EXTRA_QR_WEB_URL = "extra_qr_web_url";
    public static final String EXTRA_FRESH_SESSION = "extra_fresh_session";
    public static final String EXTRA_NICK = "extra_nick";

    /** 对应上游 ProxyDebugFlags.ENABLE_DEBUG_SETTINGS（源码中的编译期常量 false）。 */
    private static final boolean ENABLE_DEBUG_SETTINGS = false;

    private WebView webView;
    private FrameLayout webContainer;
    private LinearLayout popupContainer;
    private WebView popupWebView;
    private TextView statusView;
    private final AtomicBoolean handled = new AtomicBoolean(false);
    private final AtomicBoolean pollingActive = new AtomicBoolean(false);

    private ChannelType channel;
    private String packageNameTarget;
    private String gameKey;
    private ChannelConfig config;
    private String qrWebUrl;

    // Apple MPay WebView login state
    private AppleChannelProvider.AppleDeviceState appleDevState;
    private String appleGameId = "";
    private String appleJfGameId = "";

    // OPPO JSBridge popup state
    private OppoChannelProvider.OppoDeviceState oppoDevState;
    private String pendingObservedCallbackId;
    private String pendingCallExecutorCallbackId;
    private String pendingCallExecutorBusinessId = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String chId = getIntent().getStringExtra(EXTRA_CHANNEL_ID);
        String pkg = orEmpty(getIntent().getStringExtra(EXTRA_PACKAGE_NAME));
        String detectedGameId = getIntent().getStringExtra(EXTRA_GAME_ID);
        qrWebUrl = getIntent().getStringExtra(EXTRA_QR_WEB_URL);

        ChannelType parsedChannel = ChannelType.fromId(chId);
        if (parsedChannel == null || isBlank(pkg)) {
            finish();
            return;
        }
        channel = parsedChannel;
        packageNameTarget = pkg;
        gameKey = GameChannelCatalog.resolveGameIdForPackage(this, pkg, detectedGameId);
        ChannelConfig resolvedConfig = GameChannelCatalog.resolveConfig(this, pkg, detectedGameId, channel);
        if (resolvedConfig == null || !resolvedConfig.isConfigured()) {
            Toast.makeText(this, channel.displayName + " 未配置渠道参数", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        config = resolvedConfig;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        // 统一全面屏 + 安全区：状态栏 / 底部导航栏 / 挖孔均按实际 Insets 留白
        UiKit.setupEdgeToEdge(this, false, root, 0, 0, 0);

        root.addView(buildBrandHeader(channelWebTitle()), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout container = new FrameLayout(this);
        webContainer = container;

        WebView wv = new WebView(this);
        webView = wv;
        configureWebView(wv, false);

        container.addView(wv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        boolean freshSession = getIntent().getBooleanExtra(EXTRA_FRESH_SESSION, true);
        if (freshSession) {
            try { WebStorage.getInstance().deleteAllData(); } catch (Throwable ignored) {}
            final CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(new android.webkit.ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean value) {
                    cm.flush();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) startLoading();
                        }
                    });
                }
            });
        } else {
            startLoading();
        }
    }

    // ── 品牌头部（随渠道换色，替代旧的纯蓝条 + 系统灰按钮） ──────────────

    private String channelWebTitle() {
        switch (channel) {
            case APPLE: return "Apple ID 登录";
            case M4399: return "4399 账号登录";
            case BILIBILI: return "哔哩哔哩账号登录";
            case HUAWEI: return "华为账号登录";
            case HONOR: return "荣耀账号登录";
            case VIVO: return "vivo 账号登录";
            case OPPO: return "OPPO 欢太账号登录";
            case MYAPP: return "微信账号登录";
            case MYAPP_QQ: return "QQ 账号授权";
            case IOS_QQ: return "iOS QQ 登录";
            case UC: return "九游账号登录";
            default: return channel.displayName + " 登录";
        }
    }

    private int brandColor() {
        switch (channel) {
            case APPLE: return 0xFF1E293B;
            case M4399: return 0xFF16A34A;
            case BILIBILI: return 0xFFFB7299;
            case HUAWEI: return 0xFFCF0A2C;
            case HONOR: return 0xFF2563EB;
            case VIVO: return 0xFF415FFF;
            case OPPO: return 0xFF059669;
            case MYAPP: return 0xFF07C160;
            case MYAPP_QQ: return 0xFF0EA5E9;
            case IOS_QQ: return 0xFF12B7F5;
            case UC: return 0xFFEA580C;
            default: return 0xFF1D4ED8;
        }
    }

    private static int darken(int color, float factor) {
        return Color.rgb(
                Math.round(Color.red(color) * factor),
                Math.round(Color.green(color) * factor),
                Math.round(Color.blue(color) * factor));
    }

    private static int brandDrawable(ChannelType ch) {
        switch (ch) {
            case APPLE: return R.drawable.ic_brand_apple;
            case M4399: return R.drawable.ic_brand_4399;
            case BILIBILI: return R.drawable.ic_brand_bilibili;
            case HUAWEI: return R.drawable.ic_brand_huawei;
            case HONOR: return R.drawable.ic_brand_honor;
            case VIVO: return R.drawable.ic_brand_vivo;
            case OPPO: return R.drawable.ic_brand_oppo;
            case MYAPP: return R.drawable.ic_brand_wechat;
            case MYAPP_QQ: return R.drawable.ic_brand_qq;
            case IOS_QQ: return R.drawable.ic_brand_qq;
            case UC: return R.drawable.ic_brand_uc;
            default: return 0;
        }
    }

    /** 品牌渐变底 + 底部大圆角 + 轻投影的头部容器。 */
    private LinearLayout buildHeaderSurface() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int brand = brandColor();
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{brand, darken(brand, 0.80f)});
        float radius = UiKit.dp(this, 22);
        bg.setCornerRadii(new float[]{0, 0, 0, 0, radius, radius, radius, radius});
        header.setBackground(bg);
        header.setElevation(UiKit.dp(this, 4));
        header.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14),
                UiKit.dp(this, 14), UiKit.dp(this, 18));
        return header;
    }

    private View buildBrandBadge(int sizeDp) {
        FrameLayout box = new FrameLayout(this);
        int res = brandDrawable(channel);
        boolean fullColor = channel == ChannelType.M4399 || channel == ChannelType.UC;
        box.setBackground(UiKit.solid(this, 0x2EFFFFFF, 12f));
        if (res != 0) {
            ImageView icon = new ImageView(this);
            icon.setImageResource(res);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (!fullColor) {
                icon.setColorFilter(Color.WHITE);
            }
            int padDp = (channel == ChannelType.HONOR || channel == ChannelType.VIVO
                    || channel == ChannelType.OPPO) ? 8 : 9;
            int px = UiKit.dp(this, padDp);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(px, px, px, px);
            box.addView(icon, lp);
        }
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                UiKit.dp(this, sizeDp), UiKit.dp(this, sizeDp));
        boxLp.rightMargin = UiKit.dp(this, 12);
        box.setLayoutParams(boxLp);
        return box;
    }

    private View buildPillButton(String label, View.OnClickListener listener) {
        TextView btn = UiKit.text(this, label, 12.5f, Color.WHITE, true);
        GradientDrawable fill = UiKit.stroked(this, 0x26FFFFFF, 0x59FFFFFF, 18f, 1f);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4DFFFFFF), fill, null));
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        btn.setMinWidth(0);
        btn.setMinHeight(0);
        btn.setIncludeFontPadding(false);
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setOnClickListener(listener);
        return btn;
    }

    private LinearLayout buildBrandHeader(String titleText) {
        LinearLayout header = buildHeaderSurface();
        header.addView(buildBrandBadge(40));

        LinearLayout col = UiKit.column(this);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(UiKit.text(this, titleText, 16f, Color.WHITE, true));
        statusView = UiKit.text(this, "正在加载 " + channel.displayName + " 登录页...",
                12f, 0xD9FFFFFF, false);
        statusView.setMaxLines(2);
        LinearLayout.LayoutParams subLp = UiKit.matchWrap();
        subLp.topMargin = UiKit.dp(this, 3);
        col.addView(statusView, subLp);
        header.addView(col);

        header.addView(buildPillButton("关闭", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        return header;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView(WebView wv, final boolean isPopup) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        switch (channel) {
            case M4399:
                ws.setUserAgentString(M4399ChannelProvider.USER_AGENT);
                break;
            case VIVO:
                ws.setUserAgentString(VivoChannelProvider.USER_AGENT);
                break;
            case OPPO:
                ws.setUserAgentString(OppoChannelProvider.WEBVIEW_UA);
                OppoChannelProvider.OppoDeviceState dev = oppoDevState;
                if (dev == null) {
                    try {
                        dev = OppoChannelProvider.ensureDevice(this, gameKey);
                        oppoDevState = dev;
                    } catch (Throwable t) {
                        ProxyLog.add("[OPPO] 设备初始化失败: " + String.valueOf(t.getMessage()));
                        dev = new OppoChannelProvider.OppoDeviceState("", "", "", "");
                    }
                }
                wv.addJavascriptInterface(new OppoNativeBridge(dev, isPopup), "HeytapNativeApi");
                break;
            case APPLE:
                if (!isPopup) wv.addJavascriptInterface(new AppleMpayBridge(), "NeteaseAppleWebBridge");
                break;
            default:
                break;
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                if (!isPopup && channel == ChannelType.APPLE && view != null && newProgress >= 80) {
                    maybeInjectAppleMpayBridge(view, view.getUrl());
                }
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                if (!isPopup && channel == ChannelType.APPLE && isNetEaseMkeyUrl(url)
                        && message != null && !message.trim().isEmpty()) {
                    if (handleAppleMpayAlertPayload(message)) {
                        if (result != null) result.confirm();
                        return true;
                    }
                }
                return super.onJsAlert(view, url, message, result);
            }
        });
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (isPopup) return false;
                String url = request.getUrl().toString();
                return handleNavigationUrl(url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (isPopup) return super.shouldInterceptRequest(view, request);
                String url = request.getUrl().toString();
                if (channel == ChannelType.M4399 && url.startsWith(M4399ChannelProvider.CALLBACK_PREFIX)) {
                    complete4399(url);
                    byte[] html = "<html><body>正在完成 4399 授权...</body></html>".getBytes(StandardCharsets.UTF_8);
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(html));
                }
                if (channel == ChannelType.VIVO && isVivoCallback(url)) {
                    completeVivo(url);
                    byte[] html = "<html><body>正在读取 VIVO 小号...</body></html>".getBytes(StandardCharsets.UTF_8);
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(html));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (isPopup) return;
                if (url == null) return;
                if (channel == ChannelType.VIVO && isVivoCallback(url)) {
                    completeVivo(url);
                } else if (channel == ChannelType.MYAPP_QQ || channel == ChannelType.IOS_QQ) {
                    handleNavigationUrl(url);
                } else if (channel == ChannelType.APPLE) {
                    maybeInjectAppleMpayBridge(view, url);
                }
            }
        });
    }

    private void startLoading() {
        final WebView wv = webView;
        if (wv == null) return;
        String externalQrWebUrl = qrWebUrl;
        if (!isBlank(externalQrWebUrl) && (channel == ChannelType.HUAWEI || channel == ChannelType.HONOR)) {
            statusView.setText("请在下方登录并确认授权（完成后自动返回）");
            wv.loadUrl(externalQrWebUrl);
            startQrWebPolling();
            return;
        }
        switch (channel) {
            case M4399:
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            ProxyLog.add("[4399] 请求登录页...");
                            final String loginUrl = M4399ChannelProvider.requestLoginUrl(
                                    ChannelWebLoginActivity.this, gameKey, config);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText("请在下方完成 4399 账号登录");
                                    wv.loadUrl(loginUrl);
                                }
                            });
                        } catch (final Throwable err) {
                            ProxyLog.add("[4399] 获取登录页失败: " + String.valueOf(err.getMessage()));
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText("获取失败: " + String.valueOf(err.getMessage()));
                                    Toast.makeText(ChannelWebLoginActivity.this,
                                            blankTo(err.getMessage(), "获取失败"), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
                break;
            case VIVO:
                statusView.setText("请在下方登录 VIVO 账号");
                wv.loadUrl(VivoChannelProvider.LOGIN_URL);
                break;
            case OPPO:
                statusView.setText("请在下方登录 OPPO 欢太账号");
                wv.loadUrl(OppoChannelProvider.LOGIN_URL);
                break;
            case MYAPP_QQ:
                statusView.setText("请在下方完成 QQ 账号授权");
                wv.loadUrl(MyAppQqChannelProvider.buildLoginUrl(config));
                break;
            case IOS_QQ:
                statusView.setText("请在下方完成 iOS QQ 账号授权");
                wv.loadUrl(QQChannelProvider.buildLoginUrl(config));
                break;
            case APPLE:
                statusView.setText("正在初始化 Apple ID 网页登录...");
                final String gid = blankTo(config.get("game_id"), gameKey);
                final String jfGid = blankTo(config.get("jf_game_id"),
                        GameChannelCatalog.normalizeShortGameId(gid));
                appleGameId = gid;
                appleJfGameId = jfGid;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            AppleChannelProvider.AppleDeviceState dev =
                                    AppleChannelProvider.ensureDevice(
                                            ChannelWebLoginActivity.this, gameKey, gid, jfGid);
                            appleDevState = dev;
                            final String loginUrl = AppleChannelProvider.buildWebLoginUrl(
                                    gid, jfGid, dev.deviceId);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText("请在下方使用 Apple ID 登录（完成后自动返回）");
                                    wv.loadUrl(loginUrl);
                                }
                            });
                        } catch (final Throwable err) {
                            ProxyLog.add("[Apple] 初始化网页登录失败: " + String.valueOf(err.getMessage()));
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText("初始化失败: " + String.valueOf(err.getMessage()));
                                    Toast.makeText(ChannelWebLoginActivity.this,
                                            blankTo(err.getMessage(), "初始化失败"), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
                break;
            default:
                finish();
                break;
        }
    }

    // ── OPPO HeytapNativeApi JSBridge ───────────────────────────────────

    private final class OppoNativeBridge {
        private final OppoChannelProvider.OppoDeviceState dev;
        private final boolean isPopup;

        OppoNativeBridge(OppoChannelProvider.OppoDeviceState dev, boolean isPopup) {
            this.dev = dev;
            this.isPopup = isPopup;
        }

        @JavascriptInterface
        public int getNavBarType() {
            return 0;
        }

        @JavascriptInterface
        public boolean invoke(String method, String paramStr, String callbackId) {
            String m = orEmpty(method);
            String cb = null;
            if (callbackId != null && !isBlank(callbackId)
                    && !"null".equals(callbackId) && !"undefined".equals(callbackId)) {
                cb = callbackId;
            }
            JSONObject paramObj;
            try {
                paramObj = !isBlank(paramStr) ? new JSONObject(paramStr) : new JSONObject();
            } catch (Throwable t) {
                paramObj = new JSONObject();
            }

            if ("vip.makeToast".equals(m)) {
                final String content = paramObj.optString("content");
                if (!isBlank(content)) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(ChannelWebLoginActivity.this, content, Toast.LENGTH_LONG).show();
                        }
                    });
                }
                sendJsCallback(isPopup, cb,
                        JsonUtil.obj("code", 0, "msg", "success!", "data", new JSONObject()));
                return true;
            }

            if ("vip.openAndObserveWebview".equals(m)) {
                final String url = paramObj.optString("content");
                if (isBlank(url)) {
                    sendJsCallback(isPopup, cb,
                            JsonUtil.obj("code", 5999, "msg", "content is empty", "data", new JSONObject()));
                    return true;
                }
                pendingObservedCallbackId = cb;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        openOppoPopupWebView(url);
                    }
                });
                return true;
            }

            if ("account.CallMethodExecutor".equals(m)) {
                pendingCallExecutorCallbackId = cb;
                pendingCallExecutorBusinessId = paramObj.optString("businessId");
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        statusView.setText("正在拉起 OPPO 安全校验...");
                    }
                });
                final JSONObject params = paramObj;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final String verifyUrl = OppoChannelProvider.buildVerifyUrlFromCallExecutor(dev, params);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    openOppoPopupWebView(verifyUrl);
                                }
                            });
                        } catch (final Throwable err) {
                            ProxyLog.add("[OPPO] 安全校验初始化失败: " + String.valueOf(err.getMessage()));
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText("安全校验失败: " + String.valueOf(err.getMessage()));
                                    Toast.makeText(ChannelWebLoginActivity.this,
                                            blankTo(err.getMessage(), "安全校验失败"), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
                return true;
            }

            if ("vip.onFinish".equals(m) && isPopup) {
                String obsCb = pendingObservedCallbackId;
                if (obsCb != null) {
                    pendingObservedCallbackId = null;
                    sendJsCallback(false, obsCb,
                            JsonUtil.obj("code", 0, "msg", "success!", "data", paramObj));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            closeOppoPopupWebView(false);
                        }
                    });
                    return true;
                }
                JSONObject dataObj = paramObj.optJSONObject("data");
                String ticket = dataObj == null ? "" : orEmpty(dataObj.optString("ticket"));
                String execCb = pendingCallExecutorCallbackId;
                if ("200".equals(paramObj.optString("code")) && !isBlank(ticket) && !isBlank(execCb)) {
                    JSONObject inner = JsonUtil.obj(
                            "businessId", pendingCallExecutorBusinessId,
                            "code", "VERIFY_RESULT_CODE_SUCCESS",
                            "msg", "success",
                            "requestCode", "",
                            "ticket", ticket);
                    JSONObject cbPayload = JsonUtil.obj("code", 0, "msg", "success!", "data", inner);
                    pendingCallExecutorCallbackId = null;
                    pendingCallExecutorBusinessId = "";
                    sendJsCallback(false, execCb, cbPayload);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            closeOppoPopupWebView(true);
                        }
                    });
                    return true;
                }
                JSONObject operate = dataObj == null ? null : dataObj.optJSONObject("operate");
                if (operate != null && "loginVerify".equals(operate.optString("operateType"))
                        && operate.optBoolean("operateSuccess", false)
                        && dataObj.optBoolean("needResult", false)) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            closeOppoPopupWebView(true);
                        }
                    });
                }
                return true;
            }

            if (("vip.onFinish".equals(m) || "accountExternalSdk.setToken".equals(m)) && !isPopup) {
                JSONObject loginResp = paramObj.optJSONObject("loginResp");
                if (loginResp == null) loginResp = paramObj;
                JSONObject accountToken = loginResp.optJSONObject("accountToken");
                boolean hasIdToken = accountToken != null && !isBlank(accountToken.optString("idToken"));
                JSONObject secMap = loginResp.optJSONObject("secondaryTokenMap");
                boolean hasSecMap = false;
                if (secMap != null) {
                    java.util.Iterator<String> keys = secMap.keys();
                    while (keys.hasNext()) {
                        if (!isBlank(secMap.optString(keys.next()))) {
                            hasSecMap = true;
                            break;
                        }
                    }
                }
                if (!isBlank(loginResp.optString("ssoid")) && (hasIdToken || hasSecMap)) {
                    completeOppo(loginResp);
                }
                sendJsCallback(isPopup, cb,
                        JsonUtil.obj("code", 0, "msg", "success!", "data", new JSONObject()));
                return true;
            }

            JSONObject result;
            try {
                result = OppoChannelProvider.buildMockMethodResult(m, dev);
            } catch (Throwable t) {
                result = JsonUtil.obj("code", -1, "msg", "unknown method", "data", new JSONObject());
            }
            sendJsCallback(isPopup, cb, result);
            return true;
        }
    }

    private void sendJsCallback(boolean targetPopup, String callbackId, JSONObject payload) {
        if (isBlank(callbackId)) return;
        String cbLiteral = JSONObject.quote(callbackId);
        String payloadLiteral = JSONObject.quote(payload.toString());
        final String script =
                "(function(){try{if(window.HeytapJsApi&&typeof window.HeytapJsApi.callback==='function'){" +
                        "window.HeytapJsApi.callback(" + cbLiteral + "," + payloadLiteral + ");" +
                        "}}catch(e){}})();";
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                WebView target = targetPopup ? popupWebView : webView;
                if (target != null) target.evaluateJavascript(script, null);
            }
        });
    }

    private void openOppoPopupWebView(final String url) {
        closeOppoPopupWebView(false);
        final FrameLayout container = webContainer;
        if (container == null) return;
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setBackgroundColor(Color.WHITE);

        LinearLayout bar = buildHeaderSurface();
        bar.addView(buildBrandBadge(32));

        LinearLayout barCol = UiKit.column(this);
        barCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        barCol.addView(UiKit.text(this, "OPPO 安全校验", 15f, Color.WHITE, true));
        barCol.addView(UiKit.text(this, "完成校验后自动返回登录页", 11.5f, 0xCCFFFFFF, false));
        bar.addView(barCol);

        bar.addView(buildPillButton("返回", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String obsCb = pendingObservedCallbackId;
                pendingObservedCallbackId = null;
                if (obsCb != null) {
                    sendJsCallback(false, obsCb,
                            JsonUtil.obj("code", 0, "msg", "success!", "data", new JSONObject()));
                    closeOppoPopupWebView(false);
                } else {
                    closeOppoPopupWebView(true);
                }
            }
        }));

        WebView child = new WebView(this);
        configureWebView(child, true);
        wrapper.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrapper.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        container.addView(wrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        popupContainer = wrapper;
        popupWebView = child;
        child.loadUrl(url);
    }

    private void closeOppoPopupWebView(boolean triggerRefresh) {
        if (popupWebView != null) {
            popupWebView.destroy();
            popupWebView = null;
        }
        if (popupContainer != null && webContainer != null) {
            webContainer.removeView(popupContainer);
        }
        popupContainer = null;
        if (triggerRefresh && webView != null) {
            webView.evaluateJavascript("if(window.onRefresh){window.onRefresh();}", null);
        }
    }

    private void completeOppo(final JSONObject loginResp) {
        if (!handled.compareAndSet(false, true)) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                closeOppoPopupWebView(false);
                statusView.setText("已捕获 OPPO 授权，正在获取账号角色...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = OppoChannelProvider.completeWebLogin(
                            ChannelWebLoginActivity.this, gameKey, config, loginResp);
                    ProxyLog.add("[OPPO] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[OPPO] 授权失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("OPPO 授权失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "OPPO 授权失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    // ── Huawei / Honor Same-Device QR Web Polling ───────────────────────

    private void startQrWebPolling() {
        pollingActive.set(true);
        if (ENABLE_DEBUG_SETTINGS) {
            ProxyLog.add("[DBG][" + channel.shortName + "] 本机网页开始轮询授权状态 (gameKey=" + gameKey + ")");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (pollingActive.get() && !handled.get() && !isFinishing()) {
                    try {
                        Thread.sleep(600L);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!pollingActive.get() || handled.get() || isFinishing()) break;
                    QrPollResult poll;
                    try {
                        poll = ChannelSessionManager.pollQr(ChannelWebLoginActivity.this, gameKey, config);
                    } catch (final Throwable err) {
                        if (ENABLE_DEBUG_SETTINGS) {
                            ProxyLog.add("[DBG][" + channel.shortName + "] 轮询异常: "
                                    + String.valueOf(err.getMessage()));
                        }
                        poll = null;
                    }
                    if (poll == null) continue;
                    switch (poll.kind) {
                        case SUCCESS:
                            if (ENABLE_DEBUG_SETTINGS) {
                                ProxyLog.add("[DBG][" + channel.shortName + "] 本机网页轮询成功");
                            }
                            if (handled.compareAndSet(false, true)) {
                                pollingActive.set(false);
                                final String nick = poll.message;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        finishWithSuccess(nick);
                                    }
                                });
                            }
                            break;
                        case EXPIRED:
                            if (ENABLE_DEBUG_SETTINGS) {
                                ProxyLog.add("[DBG][" + channel.shortName + "] 轮询过期: " + poll.message);
                            }
                            pollingActive.set(false);
                            final String expiredMsg = poll.message;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText(expiredMsg);
                                }
                            });
                            break;
                        case ERROR:
                            if (ENABLE_DEBUG_SETTINGS) {
                                ProxyLog.add("[DBG][" + channel.shortName + "] 轮询错误: " + poll.message);
                            }
                            pollingActive.set(false);
                            final String errorMsg = poll.message;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText(errorMsg);
                                }
                            });
                            break;
                        case NEED_GRANT:
                            pollingActive.set(false);
                            final String grantMsg = poll.message;
                            final String grantTip = poll.tip;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isFinishing() && !isDestroyed()) {
                                        statusView.setText(grantMsg);
                                        showHonorGrantConfirmDialog(grantMsg, grantTip);
                                    }
                                }
                            });
                            break;
                        case SCANNED:
                            final String scannedMsg = poll.message;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    statusView.setText(scannedMsg);
                                }
                            });
                            break;
                        case PENDING:
                        default:
                            break;
                    }
                }
            }
        }).start();
    }

    private void showHonorGrantConfirmDialog(final String message, final String tip) {
        String body = isBlank(tip) ? message : (message + "\n" + tip);
        new AlertDialog.Builder(this)
                .setTitle("确认授权登录")
                .setMessage(body)
                .setCancelable(false)
                .setNegativeButton("取消", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        ChannelSessionManager.cancelQr(gameKey, channel);
                        finish();
                    }
                })
                .setPositiveButton("确认授权并登录", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        statusView.setText("正在授权并登录…");
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                QrPollResult res;
                                try {
                                    res = ChannelSessionManager.confirmQrGrant(
                                            ChannelWebLoginActivity.this, gameKey, config);
                                } catch (Throwable err) {
                                    res = QrPollResult.error(blankTo(err.getMessage(), "授权异常"));
                                }
                                final QrPollResult finalRes = res;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing() || isDestroyed()) return;
                                        switch (finalRes.kind) {
                                            case SUCCESS:
                                                if (handled.compareAndSet(false, true)) {
                                                    finishWithSuccess(finalRes.message);
                                                }
                                                break;
                                            case EXPIRED:
                                            case ERROR:
                                                statusView.setText(finalRes.message);
                                                Toast.makeText(ChannelWebLoginActivity.this,
                                                        finalRes.message, Toast.LENGTH_LONG).show();
                                                break;
                                            default:
                                                statusView.setText("授权失败，请重试");
                                                break;
                                        }
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    // ── 4399 / VIVO / MyApp QQ URL Navigation Interception ──────────────

    private boolean handleNavigationUrl(String url) {
        switch (channel) {
            case M4399:
                if (url.startsWith(M4399ChannelProvider.CALLBACK_PREFIX)) {
                    complete4399(url);
                    return true;
                }
                break;
            case VIVO:
                if (isVivoCallback(url)) {
                    completeVivo(url);
                    return true;
                }
                break;
            case MYAPP_QQ:
                if (url.contains("tauth.qq.com") && url.contains("code=")) {
                    Map<String, String> query = ChannelHttp.parseQuery(substringAfter(url, '?', ""));
                    String code = orEmpty(query.get("code"));
                    if (!isBlank(code)) {
                        completeMyAppQqCode(code, orEmpty(query.get("pf")), orEmpty(query.get("pfkey")));
                        return true;
                    }
                }
                Uri parsed = Uri.parse(url);
                if ("imgcache.qq.com".equals(parsed.getHost())
                        && "/open/connect/widget/mobile/login/proxy.htm".equals(parsed.getPath())) {
                    Map<String, String> frag = ChannelHttp.parseQuery(orEmpty(parsed.getFragment()));
                    String at = orEmpty(frag.get("access_token"));
                    String openid = orEmpty(frag.get("openid"));
                    if (!isBlank(at) && !isBlank(openid)) {
                        completeMyAppQqImplicit(at, openid, orEmpty(frag.get("pay_token")),
                                toLongOrDefault(frag.get("expires_in"), 7200L));
                        return true;
                    }
                }
                if (url.startsWith("auth://")) {
                    return true;
                }
                break;
            case IOS_QQ:
                Uri iosQqParsed = Uri.parse(url);
                boolean isQqCallback = url.contains("tauth.qq.com")
                        || ("imgcache.qq.com".equals(iosQqParsed.getHost())
                            && "/open/connect/widget/mobile/login/proxy.htm".equals(iosQqParsed.getPath()));
                if (isQqCallback) {
                    String queryPart = substringAfter(url, '?', "");
                    int hashIdx = queryPart.indexOf('#');
                    if (hashIdx >= 0) queryPart = queryPart.substring(0, hashIdx);
                    Map<String, String> queryMap = ChannelHttp.parseQuery(queryPart);
                    Map<String, String> fragMap = ChannelHttp.parseQuery(orEmpty(iosQqParsed.getFragment()));
                    String at = blankTo(orEmpty(fragMap.get("access_token")),
                            orEmpty(queryMap.get("access_token")));
                    String openid = blankTo(orEmpty(fragMap.get("openid")),
                            orEmpty(queryMap.get("openid")));
                    if (!isBlank(at)) {
                        completeIosQqToken(at, openid);
                        return true;
                    }
                }
                if (url.startsWith("auth://")) {
                    return true;
                }
                break;
            default:
                break;
        }
        return false;
    }

    private boolean isVivoCallback(String url) {
        if (!url.startsWith(VivoChannelProvider.CALLBACK_PREFIX)) return false;
        String openid = Uri.parse(url).getQueryParameter("openid");
        return openid != null && !isBlank(openid);
    }

    private void complete4399(final String callbackUrl) {
        if (!handled.compareAndSet(false, true)) return;
        String cookies = CookieManager.getInstance().getCookie(callbackUrl);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusView.setText("已捕获 4399 回调，正在换取凭据...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = M4399ChannelProvider.handleCallback(
                            ChannelWebLoginActivity.this, gameKey, config, callbackUrl, cookies);
                    ProxyLog.add("[4399] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[4399] 回调失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("回调失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "回调失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void completeVivo(final String callbackUrl) {
        if (!handled.compareAndSet(false, true)) return;
        CookieManager.getInstance().flush();
        String cookieTmp = CookieManager.getInstance().getCookie(callbackUrl);
        if (cookieTmp == null) cookieTmp = CookieManager.getInstance().getCookie("https://joint.vivo.com.cn");
        final String cookies = cookieTmp;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusView.setText("已捕获 VIVO 回调，正在拉取小号列表...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = VivoChannelProvider.handleCallback(
                            ChannelWebLoginActivity.this, gameKey, config, callbackUrl, cookies);
                    ProxyLog.add("[VIVO] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[VIVO] 回调失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("拉取失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "拉取失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void completeMyAppQqCode(final String code, final String pf, final String pfKey) {
        if (!handled.compareAndSet(false, true)) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusView.setText("正在交换 QQ 授权码...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = MyAppQqChannelProvider.handleCodeCallback(
                            ChannelWebLoginActivity.this, gameKey, config, code, pf, pfKey);
                    ProxyLog.add("[应用宝QQ] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[应用宝QQ] 交换失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("登录失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "登录失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void completeMyAppQqImplicit(final String accessToken, final String openid,
                                         final String payToken, final long expiresIn) {
        if (!handled.compareAndSet(false, true)) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusView.setText("正在校验 QQ 凭据...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = MyAppQqChannelProvider.handleImplicitCallback(
                            ChannelWebLoginActivity.this, gameKey, config,
                            accessToken, openid, payToken, expiresIn);
                    ProxyLog.add("[应用宝QQ] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[应用宝QQ] 校验失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("登录失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "登录失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void completeIosQqToken(final String accessToken, final String openid) {
        if (!handled.compareAndSet(false, true)) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusView.setText("已捕获 iOS QQ 授权，正在登录网易 iOS 官服...");
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = QQChannelProvider.completeOAuthToken(
                            ChannelWebLoginActivity.this, gameKey, config, accessToken, openid);
                    ProxyLog.add("[iOS QQ] 登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            finishWithSuccess(nick);
                        }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[iOS QQ] 登录失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("登录失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "登录失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    // ── Apple ID (NetEase MPay WebView JSBridge) ────────────────────────

    private static boolean isNetEaseMkeyUrl(String url) {
        if (isBlank(url)) return false;
        try {
            String host = Uri.parse(url).getHost();
            return host != null && host.equalsIgnoreCase("service.mkey.163.com");
        } catch (Throwable t) {
            return false;
        }
    }

    private void maybeInjectAppleMpayBridge(WebView view, String url) {
        if (!isNetEaseMkeyUrl(url)) return;
        view.evaluateJavascript(APPLE_MPAY_JS_BRIDGE_SHIM, null);
    }

    private boolean handleAppleMpayAlertPayload(String raw) {
        JSONObject obj;
        try { obj = new JSONObject(raw); } catch (Throwable t) { return false; }
        String method = obj.optString("method", "");
        final String arg1 = obj.optString("arg1", "");
        if ("onUserLogin".equals(method) || "onVerify".equals(method)) {
            if (!arg1.isEmpty()) completeApple(arg1);
            return true;
        }
        if ("onError".equals(method)) {
            runOnUiThread(new Runnable() {
                @Override public void run() { statusView.setText("Apple 授权异常 (code=" + arg1 + ")"); }
            });
            return true;
        }
        if ("closeWindow".equals(method)) {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (!handled.get()) finish(); }
            });
            return true;
        }
        if ("toast".equals(method) || "alert".equals(method)) {
            if (!arg1.isEmpty()) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(ChannelWebLoginActivity.this, arg1, Toast.LENGTH_SHORT).show();
                    }
                });
            }
            return true;
        }
        return false;
    }

    private final class AppleMpayBridge {
        @JavascriptInterface
        public void onUserLogin(String userJson) {
            if (!isBlank(userJson)) completeApple(userJson);
        }

        @JavascriptInterface
        public void onVerify(String userJson) {
            if (!isBlank(userJson)) completeApple(userJson);
        }

        @JavascriptInterface
        public void onError(String code) {
            final String shown = orEmpty(code);
            runOnUiThread(new Runnable() {
                @Override public void run() { statusView.setText("Apple 授权异常 (code=" + shown + ")"); }
            });
        }

        @JavascriptInterface
        public void onToast(String msg) {
            if (isBlank(msg)) return;
            final String shown = msg;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(ChannelWebLoginActivity.this, shown, Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void closeWindow() {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (!handled.get()) finish(); }
            });
        }
    }

    private void completeApple(final String rawUserJson) {
        final AppleChannelProvider.AppleDeviceState dev = appleDevState;
        if (dev == null || !handled.compareAndSet(false, true)) return;
        runOnUiThread(new Runnable() {
            @Override public void run() { statusView.setText("已捕获 Apple ID 授权，正在保存账号..."); }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String nick = AppleChannelProvider.completeWebLogin(
                            ChannelWebLoginActivity.this, gameKey, appleGameId, appleJfGameId,
                            dev, rawUserJson);
                    ProxyLog.add("[Apple] 网页登录成功: " + nick);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { finishWithSuccess(nick); }
                    });
                } catch (final Throwable err) {
                    handled.set(false);
                    ProxyLog.add("[Apple] 解析授权结果失败: " + String.valueOf(err.getMessage()));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText("Apple 授权失败: " + String.valueOf(err.getMessage()));
                            Toast.makeText(ChannelWebLoginActivity.this,
                                    blankTo(err.getMessage(), "Apple 授权失败"), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void finishWithSuccess(String nick) {
        Toast.makeText(this, channel.displayName + " 登录成功：" + nick, Toast.LENGTH_SHORT).show();
        Intent result = new Intent();
        result.putExtra(EXTRA_CHANNEL_ID, channel.id);
        result.putExtra(EXTRA_NICK, nick);
        setResult(RESULT_OK, result);
        finish();
    }

    @Override
    protected void onDestroy() {
        pollingActive.set(false);
        if (!isBlank(qrWebUrl) && !handled.get() && isFinishing()) {
            ChannelSessionManager.cancelQr(gameKey, channel);
        }
        closeOppoPopupWebView(false);
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    public static Intent createIntent(Context context, ChannelType channel, String packageName,
                                      String detectedGameId, String qrWebUrl) {
        return createIntent(context, channel, packageName, detectedGameId, qrWebUrl, true);
    }

    public static Intent createIntent(Context context, ChannelType channel, String packageName,
                                      String detectedGameId, String qrWebUrl, boolean freshSession) {
        Intent intent = new Intent(context, ChannelWebLoginActivity.class);
        intent.putExtra(EXTRA_CHANNEL_ID, channel.id);
        intent.putExtra(EXTRA_PACKAGE_NAME, packageName);
        if (!isBlank(detectedGameId)) intent.putExtra(EXTRA_GAME_ID, detectedGameId);
        if (!isBlank(qrWebUrl)) intent.putExtra(EXTRA_QR_WEB_URL, qrWebUrl);
        intent.putExtra(EXTRA_FRESH_SESSION, freshSession);
        return intent;
    }

    /** 对应 Kotlin 工厂参数 qrWebUrl 的默认值 null。 */
    public static Intent createIntent(Context context, ChannelType channel, String packageName,
                                      String detectedGameId) {
        return createIntent(context, channel, packageName, detectedGameId, null);
    }

    /** 对应上游 APPLE_MPAY_JS_BRIDGE_SHIM：为网易 MPay Apple 授权页补齐 JSBridge。 */
    private static final String APPLE_MPAY_JS_BRIDGE_SHIM = String.join("\n", new String[]{
            "(function(){",
            "  if (window.__neteaseAppleBridgeInjected) return;",
            "  window.__neteaseAppleBridgeInjected = true;",
            "  var toStr = function(v){ return (typeof v === 'string') ? v : JSON.stringify(v); };",
            "  window.NeteaseMpayJSBridge = window.NeteaseMpayJSBridge || {};",
            "  window.NeteaseMpayJSBridge.Common = {",
            "    getConfig: function(cb){",
            "      try { if (cb && cb.success) cb.success('{\"orientation\":0,\"version\":\"5.19.2\",\"debug_mode\":false,\"app_type\":\"ios\"}'); } catch(e){}",
            "    },",
            "    onUserLogin: function(u){ try { window.NeteaseAppleWebBridge.onUserLogin(toStr(u)); } catch(e){} },",
            "    onVerify: function(u){ try { window.NeteaseAppleWebBridge.onVerify(toStr(u)); } catch(e){} },",
            "    onError: function(c){ try { window.NeteaseAppleWebBridge.onError(String(c)); } catch(e){} },",
            "    closeWindow: function(){ try { window.NeteaseAppleWebBridge.closeWindow(); } catch(e){} },",
            "    toast: function(m){ try { window.NeteaseAppleWebBridge.onToast(String(m)); } catch(e){} },",
            "    alert: function(m){ try { window.NeteaseAppleWebBridge.onToast(String(m)); } catch(e){} },",
            "    changeNavigationTitle: function(){},",
            "    setBackButton: function(){},",
            "    onReady: function(){}",
            "  };",
            "  try {",
            "    var ev = document.createEvent('Events');",
            "    ev.initEvent('NeteaseMpayJSBridgeReady', true, true);",
            "    document.dispatchEvent(ev);",
            "  } catch(e){}",
            "})();"
    });

    // ── 辅助方法（对应 Kotlin 的 orEmpty / isBlank / substringAfter / toLongOrNull） ──

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String blankTo(String value, String fallback) {
        return isBlank(value) ? fallback : value;
    }

    private static String substringAfter(String value, char delimiter, String defaultValue) {
        if (value == null) return defaultValue;
        int idx = value.indexOf(delimiter);
        return idx < 0 ? defaultValue : value.substring(idx + 1);
    }

    private static long toLongOrDefault(String value, long fallback) {
        if (value == null) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }
}
