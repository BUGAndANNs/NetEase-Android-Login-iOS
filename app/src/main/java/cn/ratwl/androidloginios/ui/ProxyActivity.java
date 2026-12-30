package cn.ratwl.androidloginios.ui;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.ratwl.androidloginios.ModuleInfo;
import cn.ratwl.androidloginios.bridge.BridgePrefs;
import cn.ratwl.androidloginios.bridge.GameSpec;
import cn.ratwl.androidloginios.bridge.GameTarget;
import cn.ratwl.androidloginios.bridge.InstalledApp;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAuthKind;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelSessionManager;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.channel.net.QrBitmapGenerator;
import cn.ratwl.androidloginios.channel.ui.ChannelWebLoginActivity;
import cn.ratwl.androidloginios.proxy.AppManifestInspector;
import cn.ratwl.androidloginios.proxy.AppManifestInspector.GameProxyInspection;
import cn.ratwl.androidloginios.proxy.DeepLinkLauncher;
import cn.ratwl.androidloginios.proxy.GameProcessProbe;
import cn.ratwl.androidloginios.proxy.MpayProxyService;
import cn.ratwl.androidloginios.proxy.ProxyLog;
import cn.ratwl.androidloginios.proxy.ProxyModes;
import cn.ratwl.androidloginios.proxy.ProxyModes.ActiveProxyTarget;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyRuntimeState;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;

/**
 * 独立的渠道服 / 代理界面（纯平台 View，功能对齐上游 ProxyPage）。
 * 现在主界面内嵌的是 ProxyFragment，这个 Activity 保留为直接启动入口。
 */
public class ProxyActivity extends Activity {

    private static final int REQ_WEB_LOGIN = 0x71;
    private static final int REQ_POST_NOTIFICATIONS = 0x72;
    private static final String PREFS = "proxy_prefs";
    private static final String PREFIX_MODE = "proxy_mode_";

    private final Handler main = new Handler(Looper.getMainLooper());

    private Palette p;
    private SharedPreferences prefs;

    // ---- 状态 ----
    private InstalledApp current;
    private List<InstalledApp> installedApps = new ArrayList<>();
    private boolean loadingApps;
    private AppPickerDialog pickerDialog;

    private ProxyTargetMode proxyMode = ProxyTargetMode.OFFICIAL_ANDROID;
    private GameProxyInspection inspection;
    private String currentGameKey = "";
    private final Set<ChannelType> supportedChannels = new LinkedHashSet<>();
    private final Map<ChannelType, ChannelAccountSummary> accounts = new HashMap<>();
    private boolean inspecting;

    private String message = "请先选择目标游戏。";
    private StatusTone tone = StatusTone.NEUTRAL;

    // ---- 视图 ----
    private LinearLayout banner;
    private LinearLayout gameCard;
    private LinearLayout officialBox;
    private LinearLayout channelBox;
    private TextView mainAction;
    private TextView stopAction;
    private TextView proxyPortView;
    private TextView proxyModeView;
    private TextView logView;
    private ScrollView logScroll;

    // ---- 二维码 / 网页登录 ----
    private Dialog qrDialog;
    private volatile boolean qrPolling;
    private boolean qrCancelOnDismiss = true;
    private String qrGameKey = "";
    private ChannelType qrChannel;
    private ChannelType webLoginChannel;
    private String webLoginGameKey = "";

    // ==================================================================
    // 生命周期
    // ==================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = Palette.of(this);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        ProxyLog.setListener(entries -> main.post(this::renderLogs));

        restoreSelectedGame();
        if (current != null) {
            restoreRememberedMode();
        }
        buildUi();
        renderAll();
        loadInstalledApps();
        if (current != null) {
            loadInspection();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        reconcileProxyWithRunningGame();
        refreshAccountStatus();
        renderModes();
        renderStatus();
        renderLogs();
    }

    /** 回到本页时核对目标游戏是否仍在运行；确认已退出则自动停止代理，避免状态残留「运行中」。 */
    private void reconcileProxyWithRunningGame() {
        ProxyRuntimeState state = MpayProxyService.getRuntimeState();
        if (state == null || !state.running) {
            return;
        }
        ActiveProxyTarget target = state.target;
        String pkg = target != null && target.packageName != null && !target.packageName.isEmpty()
                ? target.packageName : (current != null ? current.packageName() : null);
        if (pkg == null || pkg.isEmpty()) {
            return;
        }
        GameProcessProbe.Result result = GameProcessProbe.probe(this, pkg);
        ProxyLog.add("目标游戏存活检测(" + pkg + "): " + result);
        if (result == GameProcessProbe.Result.NOT_RUNNING) {
            MpayProxyService.stopProxy(this);
            renderStatus();
            showMessage("检测到目标游戏已退出，已自动停止本地代理。", StatusTone.NEUTRAL);
        }
    }

    @Override
    protected void onDestroy() {
        if (qrDialog != null) {
            closeQrDialog(qrDialog, true);
        }
        ProxyLog.setListener(null);
        super.onDestroy();
    }

    // ==================================================================
    // 布局
    // ==================================================================

    private void buildUi() {
        boolean compact = UiKit.isCompactHeight(this);
        UiKit.setVerticalScale(compact ? 0.6f : 1f);
        FrameLayout root = new FrameLayout(this);
        root.setBackground(UiKit.verticalGradient(this,
                p.dark ? 0xFF16233C : 0xFFE7F0FF, p.bg, 0f));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout wrap = new FrameLayout(this);
        LinearLayout content = UiKit.column(this);
        int padH = UiKit.dp(this, compact ? 10 : 15);
        content.setPadding(padH, UiKit.dp(this, compact ? 8 : 16),
                padH, UiKit.dp(this, compact ? 14 : 30));
        int widthDp = UiKit.screenWidthDp(this);
        int maxContentDp = widthDp >= 840 ? 1040 : (widthDp >= 600 ? 760 : -1);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                maxContentDp > 0 ? Math.min(UiKit.dp(this, maxContentDp), screenW)
                        : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        wrap.addView(content, contentLp);

        content.addView(buildHeaderCard(), UiKit.matchWrap());
        content.addView(UiKit.spacer(this, 12));
        content.addView(buildGameCardHolder(), UiKit.matchWrap());
        content.addView(UiKit.spacer(this, 12));
        content.addView(buildModeCard(), UiKit.matchWrap());
        content.addView(UiKit.spacer(this, 12));
        content.addView(buildActionsCard(), UiKit.matchWrap());
        content.addView(UiKit.spacer(this, 12));
        content.addView(buildStatusCard(), UiKit.matchWrap());

        scroll.addView(wrap, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        UiKit.setupEdgeToEdge(this, p.dark, root, 0, 0, 0);
        setContentView(root);
    }

    private View buildHeaderCard() {
        LinearLayout card = UiKit.card(this, p, 24f);
        int pad = UiKit.dp(this, 17);
        card.setPadding(pad, pad, pad, UiKit.dp(this, 15));
        card.setBackground(UiKit.verticalGradient(this,
                p.dark ? 0xFF19284A : 0xFFFFFFFF,
                p.dark ? 0xFF121C31 : 0xFFF5F8FF, 24f));

        LinearLayout titleRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        TextView logo = UiKit.text(this, "代理", 13f, p.onPrimary, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(UiKit.solid(this, p.primary, 14f));
        titleRow.addView(logo, new LinearLayout.LayoutParams(
                UiKit.dp(this, 48), UiKit.dp(this, 48)));

        LinearLayout titleBox = UiKit.column(this);
        titleBox.setPadding(UiKit.dp(this, 12), 0, 0, 0);
        titleBox.addView(UiKit.text(this, "本地代理 / 渠道服", 18f, p.text, true));
        titleBox.addView(UiKit.text(this, "官服跨端 + 第三方渠道服扫码秒登",
                11.5f, p.textDim, false));
        titleRow.addView(titleBox, UiKit.weightedWrap(1f));

        TextView back = UiKit.text(this, "返回", 12.5f, p.onPrimaryContainer, true);
        back.setGravity(Gravity.CENTER);
        back.setBackground(UiKit.solid(this, p.primaryContainer, 11f));
        back.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 7),
                UiKit.dp(this, 11), UiKit.dp(this, 7));
        back.setOnClickListener(v -> finish());
        titleRow.addView(back);
        card.addView(titleRow, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 12));
        banner = UiKit.column(this);
        card.addView(banner, UiKit.matchWrap());
        return card;
    }

    private View buildGameCardHolder() {
        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        card.addView(UiKit.text(this, "目标游戏", 15f, p.text, true));
        card.addView(UiKit.text(this, "选择要代理 / 登录的网易游戏",
                11f, p.textDim, false));
        card.addView(UiKit.spacer(this, 10));
        gameCard = UiKit.column(this);
        card.addView(gameCard, UiKit.matchWrap());
        return card;
    }

    private View buildModeCard() {
        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        card.addView(UiKit.text(this, "登录模式", 15f, p.text, true));
        card.addView(UiKit.text(this, "官服可跨端；渠道服需先完成一次授权登录",
                11f, p.textDim, false));

        card.addView(UiKit.spacer(this, 12));
        card.addView(UiKit.text(this, "官服模式", 12.5f, p.primary, true));
        card.addView(UiKit.spacer(this, 8));
        officialBox = UiKit.column(this);
        card.addView(officialBox, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 14));
        card.addView(UiKit.text(this, "渠道服", 12.5f, p.primary, true));
        card.addView(UiKit.spacer(this, 8));
        channelBox = UiKit.column(this);
        card.addView(channelBox, UiKit.matchWrap());
        return card;
    }

    private View buildActionsCard() {
        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);

        mainAction = UiKit.text(this, "启动代理并冷启游戏", 15f, p.onPrimary, true);
        mainAction.setGravity(Gravity.CENTER);
        mainAction.setBackground(UiKit.solid(this, p.primary, 15f));
        mainAction.setPadding(0, UiKit.dp(this, 14), 0, UiKit.dp(this, 14));
        mainAction.setOnClickListener(v -> startProxyAndLaunchWithPermissionCheck());
        card.addView(mainAction, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 9));

        LinearLayout buttonRow = UiKit.row(this, Gravity.CENTER_VERTICAL);

        stopAction = UiKit.text(this, "停止代理", 13f, p.error, true);
        stopAction.setGravity(Gravity.CENTER);
        stopAction.setBackground(UiKit.solid(this, p.errorBg, 12f));
        stopAction.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10),
                UiKit.dp(this, 12), UiKit.dp(this, 10));
        stopAction.setOnClickListener(v -> {
            try {
                MpayProxyService.stopProxy(this);
                renderStatus();
                showMessage("代理已停止。", StatusTone.NEUTRAL);
            } catch (Throwable t) {
                showMessage("停止代理失败：" + textOf(t), StatusTone.ERROR);
            }
        });
        buttonRow.addView(stopAction, UiKit.weightedWrap(1f));

        TextView forceStop = UiKit.text(this, "先强停游戏", 13f, p.text, true);
        forceStop.setGravity(Gravity.CENTER);
        forceStop.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 12f, 1f));
        forceStop.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10),
                UiKit.dp(this, 12), UiKit.dp(this, 10));
        forceStop.setOnClickListener(v -> forceStopGame());
        LinearLayout.LayoutParams fp = UiKit.weightedWrap(1f);
        fp.leftMargin = UiKit.dp(this, 9);
        buttonRow.addView(forceStop, fp);
        card.addView(buttonRow, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 12));
        LinearLayout tip = UiKit.row(this, Gravity.TOP);
        tip.setBackground(UiKit.stroked(this, p.warnBg, colorWithAlpha(p.warn, 0x50), 13f, 1f));
        tip.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 9),
                UiKit.dp(this, 11), UiKit.dp(this, 9));
        tip.addView(UiKit.text(this, "!", 13f, p.warn, true),
                new LinearLayout.LayoutParams(UiKit.dp(this, 14), ViewGroup.LayoutParams.WRAP_CONTENT));
        tip.addView(UiKit.text(this,
                "首次启动前请先点「先强停游戏」彻底结束后台，再点「启动代理并冷启游戏」。"
                        + "为避免切回游戏时代理被冻结，请在系统设置中将本应用设为允许后台运行/不限制电池优化。",
                11.5f, p.warn, false), UiKit.weightedWrap(1f));
        card.addView(tip, UiKit.matchWrap());
        return card;
    }

    private View buildStatusCard() {
        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        card.addView(UiKit.text(this, "代理状态", 15f, p.text, true));

        LinearLayout stateRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        stateRow.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        stateRow.addView(UiKit.text(this, "端口", 12f, p.textDim, false));
        proxyPortView = UiKit.text(this, "未启动", 13f, p.text, true);
        proxyPortView.setPadding(UiKit.dp(this, 8), 0, 0, 0);
        stateRow.addView(proxyPortView);
        stateRow.addView(UiKit.text(this, "模式", 12f, p.textDim, false), UiKit.weightedWrap(1f));
        proxyModeView = UiKit.text(this, proxyMode.displayName(), 12.5f, p.primary, true);
        stateRow.addView(proxyModeView);
        card.addView(stateRow, UiKit.matchWrap());

        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(p.cardAlt);
        logScroll.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8),
                UiKit.dp(this, 10), UiKit.dp(this, 8));
        logView = UiKit.text(this, "", 11f, p.text, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(logView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(logScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 150)));

        LinearLayout logActions = UiKit.row(this, Gravity.CENTER_VERTICAL);
        logActions.setPadding(0, UiKit.dp(this, 10), 0, 0);
        TextView copy = UiKit.text(this, "复制日志", 12f, p.primary, true);
        copy.setGravity(Gravity.CENTER);
        copy.setBackground(UiKit.solid(this, p.primaryContainer, 11f));
        copy.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7),
                UiKit.dp(this, 10), UiKit.dp(this, 7));
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("代理日志", logView.getText()));
                toast("已复制代理日志");
            }
        });
        logActions.addView(copy, UiKit.weightedWrap(1f));

        TextView clear = UiKit.text(this, "清空日志", 12f, p.textDim, true);
        clear.setGravity(Gravity.CENTER);
        clear.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 11f, 1f));
        clear.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7),
                UiKit.dp(this, 10), UiKit.dp(this, 7));
        clear.setOnClickListener(v -> {
            ProxyLog.clear();
            renderLogs();
            toast("日志已清空");
        });
        LinearLayout.LayoutParams cp = UiKit.weightedWrap(1f);
        cp.leftMargin = UiKit.dp(this, 8);
        logActions.addView(clear, cp);
        card.addView(logActions, UiKit.matchWrap());
        return card;
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    private void renderAll() {
        renderBanner();
        renderGameCard();
        renderModes();
        renderStatus();
        renderLogs();
    }

    private void renderBanner() {
        if (banner == null) {
            return;
        }
        banner.removeAllViews();
        int fg = p.toneFg(tone);
        int bg = p.toneBg(tone);
        banner.setBackground(UiKit.stroked(this, bg, colorWithAlpha(fg, 0x2E), 18f, 1f));
        int padH = UiKit.dp(this, 14);
        int padV = UiKit.dp(this, 12);
        banner.setPadding(padH, padV, padH, padV);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.addView(UiKit.text(this, "●", 13f, fg, true),
                new LinearLayout.LayoutParams(UiKit.dp(this, 20), ViewGroup.LayoutParams.WRAP_CONTENT));
        banner.addView(UiKit.text(this, message, 12.5f, fg, true), UiKit.weightedWrap(1f));
    }

    private void renderGameCard() {
        if (gameCard == null) {
            return;
        }
        gameCard.removeAllViews();
        LinearLayout selector = UiKit.row(this, Gravity.CENTER_VERTICAL);
        boolean has = current != null;
        selector.setBackground(UiKit.stroked(this, p.cardAlt,
                has ? p.primary : p.outline, 16f, has ? 1.3f : 1f));
        selector.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 9),
                UiKit.dp(this, 11), UiKit.dp(this, 9));
        selector.setOnClickListener(v -> openPicker());

        if (has) {
            ImageView icon = new ImageView(this);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Drawable drawable = GameTarget.loadIcon(this, current.packageName());
            icon.setImageDrawable(drawable != null
                    ? drawable : UiKit.solid(this, p.primaryContainer, 10f));
            selector.addView(icon, new LinearLayout.LayoutParams(
                    UiKit.dp(this, 40), UiKit.dp(this, 40)));

            LinearLayout box = UiKit.column(this);
            box.setPadding(UiKit.dp(this, 10), 0, 0, 0);
            LinearLayout nameRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
            TextView name = UiKit.text(this, current.label(), 14.5f, p.text, true);
            name.setSingleLine(true);
            nameRow.addView(name);
            if (inspection != null && inspection.detectedGameId != null
                    && !inspection.detectedGameId.isEmpty()) {
                TextView chip = UiKit.chip(this, inspection.detectedGameId,
                        p.onPrimaryContainer, p.primaryContainer);
                LinearLayout.LayoutParams cp = UiKit.wrapWrap();
                cp.leftMargin = UiKit.dp(this, 6);
                nameRow.addView(chip, cp);
            }
            box.addView(nameRow, UiKit.matchWrap());
            TextView sub = UiKit.text(this, current.packageName()
                    + (current.versionName.isEmpty() ? "" : " · v" + current.versionName),
                    11f, p.textDim, false);
            sub.setSingleLine(true);
            box.addView(sub, UiKit.matchWrap());
            selector.addView(box, UiKit.weightedWrap(1f));
        } else {
            TextView placeholder = UiKit.text(this, "＋", 17f, p.primary, true);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setBackground(UiKit.solid(this, p.primaryContainer, 10f));
            selector.addView(placeholder, new LinearLayout.LayoutParams(
                    UiKit.dp(this, 40), UiKit.dp(this, 40)));
            LinearLayout box = UiKit.column(this);
            box.setPadding(UiKit.dp(this, 10), 0, 0, 0);
            box.addView(UiKit.text(this, "点击选择目标游戏", 14f, p.primary, true));
            box.addView(UiKit.text(this, "从本机已安装应用中选择", 11f, p.textDim, false));
            selector.addView(box, UiKit.weightedWrap(1f));
        }
        selector.addView(UiKit.text(this, has ? "更换 ▾" : "选择 ▾", 12f, p.primary, true));
        gameCard.addView(selector, UiKit.matchWrap());

        if (has) {
            LinearLayout pills = UiKit.row(this, Gravity.CENTER_VERTICAL);
            pills.setPadding(0, UiKit.dp(this, 10), 0, 0);
            boolean installed = current.installed;
            pills.addView(UiKit.statusPill(this, installed ? "已安装" : "已卸载",
                            installed ? p.success : p.error,
                            installed ? p.successBg : p.errorBg),
                    UiKit.weightedWrap(1f));
            boolean proxyable = inspection != null
                    && inspection.primaryDeepLinkUri() != null
                    && !inspection.primaryDeepLinkUri().trim().isEmpty();
            LinearLayout.LayoutParams pp = UiKit.weightedWrap(1f);
            pp.leftMargin = UiKit.dp(this, 8);
            pills.addView(UiKit.statusPill(this,
                            inspecting ? "检测中…" : (proxyable ? "深链可用" : "深链未知"),
                            inspecting ? p.warn : (proxyable ? p.success : p.textDim),
                            inspecting ? p.warnBg : (proxyable ? p.successBg : p.cardAlt)),
                    pp);
            gameCard.addView(pills, UiKit.matchWrap());
        }
    }

    private void renderModes() {
        if (officialBox == null || channelBox == null) {
            return;
        }

        officialBox.removeAllViews();
        officialBox.addView(modeRow("安卓官服", "官方安卓服务端 · 可跨端登录 iOS 角色",
                ProxyTargetMode.OFFICIAL_ANDROID,
                proxyMode == ProxyTargetMode.OFFICIAL_ANDROID), UiKit.matchWrap());
        officialBox.addView(UiKit.spacer(this, 8));
        officialBox.addView(modeRow("iOS 官服", "官方 iOS 服务端",
                ProxyTargetMode.OFFICIAL_IOS,
                proxyMode == ProxyTargetMode.OFFICIAL_IOS), UiKit.matchWrap());

        channelBox.removeAllViews();
        if (current == null) {
            channelBox.addView(UiKit.text(this, "选择游戏后可查看支持的渠道服",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }
        if (inspection == null) {
            channelBox.addView(UiKit.text(this, inspecting ? "正在检测支持的渠道服…"
                            : "游戏信息检测失败，请重新选择游戏。",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }
        if (supportedChannels.isEmpty()) {
            channelBox.addView(UiKit.text(this, "当前游戏暂无已配置的渠道服",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }
        for (final ChannelType ch : supportedChannels) {
            ChannelAccountSummary summary = accounts.get(ch);
            boolean logged = summary != null && summary.loggedIn;
            boolean active = proxyMode.isChannel()
                    && ((ProxyTargetMode.Channel) proxyMode).channelType == ch;

            LinearLayout item = UiKit.column(this);
            LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
            row.setBackground(UiKit.stroked(this,
                    active ? p.primaryContainer : p.cardAlt,
                    active ? p.primary : p.outline, 13f, active ? 1.4f : 1f));
            row.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 9),
                    UiKit.dp(this, 11), UiKit.dp(this, 9));

            LinearLayout box = UiKit.column(this);
            LinearLayout titleRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
            TextView title = UiKit.text(this, ch.shortName + " · " + ch.displayName,
                    13.5f, active ? p.onPrimaryContainer : p.text, true);
            title.setSingleLine(true);
            titleRow.addView(title, UiKit.weightedWrap(1f));
            String status = logged
                    ? "已登录 " + (summary.nick == null ? "" : summary.nick) : "未登录";
            titleRow.addView(UiKit.statusPill(this, status,
                    logged ? p.success : p.textDim,
                    logged ? p.successBg : p.cardAlt));
            box.addView(titleRow, UiKit.matchWrap());
            TextView desc = UiKit.text(this, ch.description, 10.5f, p.textDim, false);
            box.addView(desc, UiKit.matchWrap());
            row.addView(box, UiKit.weightedWrap(1f));
            row.setOnClickListener(v -> startChannelLogin(ch));
            item.addView(row, UiKit.matchWrap());

            if (logged) {
                TextView relogin = UiKit.text(this, "切换账号/重新登录", 11.5f, p.primary, true);
                relogin.setGravity(Gravity.END);
                relogin.setPadding(0, UiKit.dp(this, 6), UiKit.dp(this, 2), 0);
                relogin.setOnClickListener(v -> startChannelLogin(ch));
                item.addView(relogin, UiKit.matchWrap());
            }
            channelBox.addView(item, UiKit.matchWrap());
            channelBox.addView(UiKit.spacer(this, 8));
        }
    }

    private View modeRow(String title, String desc, final ProxyTargetMode mode, boolean active) {
        LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
        row.setBackground(UiKit.stroked(this,
                active ? p.primaryContainer : p.cardAlt,
                active ? p.primary : p.outline, 13f, active ? 1.4f : 1f));
        row.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 9),
                UiKit.dp(this, 11), UiKit.dp(this, 9));
        LinearLayout box = UiKit.column(this);
        box.addView(UiKit.text(this, title, 13.5f,
                active ? p.onPrimaryContainer : p.text, true));
        box.addView(UiKit.text(this, desc, 10.5f, p.textDim, false));
        row.addView(box, UiKit.weightedWrap(1f));
        row.addView(UiKit.text(this, active ? "●" : "○", 15f,
                active ? p.primary : p.textDim, true));
        row.setOnClickListener(v -> selectProxyMode(mode));
        return row;
    }

    private void renderStatus() {
        ProxyRuntimeState state = MpayProxyService.getRuntimeState();
        boolean running = state != null && state.running;
        if (proxyPortView != null) {
            proxyPortView.setText(running ? ":" + state.port : "未启动");
            proxyPortView.setTextColor(running ? p.success : p.text);
        }
        if (proxyModeView != null) {
            proxyModeView.setText(proxyMode.displayName());
        }
        if (stopAction != null) {
            stopAction.setVisibility(running ? View.VISIBLE : View.GONE);
        }
    }

    private void renderLogs() {
        if (logView == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : ProxyLog.entries()) {
            sb.append(line).append('\n');
        }
        logView.setText(sb.toString());
        logScroll.post(() -> logScroll.scrollTo(0, logView.getMeasuredHeight()));
    }

    private void showMessage(String text, StatusTone resultTone) {
        message = text;
        tone = resultTone;
        renderBanner();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    // ==================================================================
    // 游戏 / 应用列表
    // ==================================================================

    private void restoreSelectedGame() {
        SharedPreferences prefsBridge = BridgePrefs.get(this);
        String pkg = prefsBridge.getString(BridgePrefs.KEY_SELECTED_PACKAGE, null);
        if (pkg == null || pkg.isEmpty()) {
            return;
        }
        String name = prefsBridge.getString(BridgePrefs.KEY_SELECTED_NAME, pkg);
        current = GameTarget.inspect(this, new GameSpec(pkg, name, null));
    }

    private void restoreRememberedMode() {
        if (current == null) {
            return;
        }
        String id = prefs.getString(PREFIX_MODE + current.packageName(), null);
        proxyMode = ProxyTargetMode.fromId(id);
    }

    private void openPicker() {
        AppPickerDialog dialog = new AppPickerDialog(this, p,
                current == null ? null : current.packageName(),
                new AppPickerDialog.Listener() {
                    @Override
                    public void onSelect(InstalledApp app) {
                        selectGame(app);
                    }

                    @Override
                    public void onRefresh() {
                        loadInstalledApps();
                    }
                });
        pickerDialog = dialog;
        dialog.setApps(installedApps, loadingApps);
        dialog.show();
        if (installedApps.isEmpty() && !loadingApps) {
            loadInstalledApps();
        }
    }

    private void loadInstalledApps() {
        if (loadingApps) {
            return;
        }
        loadingApps = true;
        if (pickerDialog != null) {
            pickerDialog.setApps(installedApps, true);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<InstalledApp> apps = GameTarget.listLauncherApps(ProxyActivity.this);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        installedApps = new ArrayList<>(apps);
                        loadingApps = false;
                        if (pickerDialog != null) {
                            pickerDialog.setApps(installedApps, false);
                        }
                    }
                });
            }
        }, "ProxyInstalledApps").start();
    }

    private void selectGame(InstalledApp app) {
        current = GameTarget.inspect(this, app.spec);
        BridgePrefs.get(this).edit()
                .putString(BridgePrefs.KEY_SELECTED_PACKAGE, current.spec.packageName)
                .putString(BridgePrefs.KEY_SELECTED_NAME, current.spec.displayName)
                .apply();
        inspection = null;
        currentGameKey = current.packageName();
        supportedChannels.clear();
        accounts.clear();
        restoreRememberedMode();
        renderAll();
        loadInspection();
    }

    /** 后台检测深链 / gameId，并同步渠道支持列表与登录状态。 */
    private void loadInspection() {
        if (current == null) {
            return;
        }
        final String pkg = current.packageName();
        final Context appCtx = getApplicationContext();
        inspecting = true;
        ProxyLog.add("[检测] 开始检测「" + current.label() + "」(" + pkg + ")");
        showMessage("正在检测「" + current.label() + "」的深链与渠道…", StatusTone.NEUTRAL);
        renderGameCard();
        renderModes();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final GameProxyInspection result = AppManifestInspector.inspect(appCtx, pkg);
                final String detected = result != null ? result.detectedGameId : null;
                final String gameKey = GameChannelCatalog.resolveGameIdForPackage(appCtx, pkg, detected);
                final Set<ChannelType> channels =
                        GameChannelCatalog.supportedChannelsFor(appCtx, pkg, detected);
                final Map<ChannelType, ChannelAccountSummary> summaries = new HashMap<>();
                for (ChannelType ch : channels) {
                    summaries.put(ch, ChannelStore.summarizeAccount(appCtx, gameKey, ch));
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (current == null || !pkg.equals(current.packageName())) {
                            return;
                        }
                        inspection = result;
                        currentGameKey = gameKey;
                        supportedChannels.clear();
                        supportedChannels.addAll(channels);
                        accounts.clear();
                        accounts.putAll(summaries);
                        inspecting = false;
                        renderAll();
                        String uri = result != null ? result.primaryDeepLinkUri() : null;
                        String pkgVersion = ModuleInfo.versionLabelForPackage(appCtx, pkg);
                        boolean installed = pkgVersion != null && !"--".equals(pkgVersion);
                        ProxyLog.add("[检测] 完成: " + current.label() + " (" + pkg + ")，本机安装="
                                + (installed ? "是，游戏版本=" + pkgVersion : "否（未安装或当前用户不可见）"));
                        ProxyLog.add("[检测]   游戏映射: 包内gameId=" + (detected == null ? "null" : detected)
                                + "，gameKey=" + gameKey);
                        ProxyLog.add("[检测]   支持渠道(" + channels.size() + "): " + channels);
                        String activity = (result != null && result.deepLinkActivityName != null
                                && !result.deepLinkActivityName.trim().isEmpty())
                                ? result.deepLinkActivityName : "无";
                        List<String> uris = result != null ? result.detectedDeepLinkUris : null;
                        ProxyLog.add("[检测]   深链组件: " + activity + "；候选深链 "
                                + (uris == null ? 0 : uris.size()) + " 条");
                        if (uris != null && !uris.isEmpty()) {
                            ProxyLog.add("[检测]   候选深链: " + android.text.TextUtils.join(" | ", uris));
                        }
                        ProxyLog.add("[检测]   判定: " + (uri != null && !uri.trim().isEmpty()
                                ? "支持代理启动，首选深链=" + uri
                                : "无可用深链，不支持代理启动（可改用经典模式）"));
                    }
                });
            }
        }, "ProxyInspect").start();
    }

    private void refreshAccountStatus() {
        if (current == null || inspection == null) {
            return;
        }
        String gameKey = GameChannelCatalog.resolveGameIdForPackage(
                this, current.packageName(), inspection.detectedGameId);
        currentGameKey = gameKey;
        for (ChannelType ch : supportedChannels) {
            accounts.put(ch, ChannelStore.summarizeAccount(this, gameKey, ch));
        }
    }

    // ==================================================================
    // 模式 / 渠道登录
    // ==================================================================

    private void selectProxyMode(ProxyTargetMode mode) {
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        if (mode.isChannel()) {
            ChannelType ch = ((ProxyTargetMode.Channel) mode).channelType;
            ChannelAccountSummary summary = accounts.get(ch);
            if (summary == null || !summary.loggedIn) {
                startChannelLogin(ch);
                return;
            }
        }
        proxyMode = mode;
        prefs.edit().putString(PREFIX_MODE + current.packageName(), mode.id()).apply();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(this, target);
        }
        showMessage("已切换为「" + mode.displayName() + "」模式；强停目标游戏后冷启即可生效。",
                StatusTone.SUCCESS);
    }

    private void startChannelLogin(ChannelType channel) {
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        String pkg = current.packageName();
        String detected = inspection == null ? null : inspection.detectedGameId;
        ChannelConfig config = GameChannelCatalog.resolveConfig(this, pkg, detected, channel);
        if (config == null || !config.isConfigured()) {
            showMessage("当前游戏暂不支持『" + channel.displayName + "』。", StatusTone.WARNING);
            return;
        }
        switch (channel.authKind) {
            case WEBVIEW:
                webLoginChannel = channel;
                webLoginGameKey = currentGameKey;
                try {
                    startActivityForResult(
                            ChannelWebLoginActivity.createIntent(this, channel, pkg, detected),
                            REQ_WEB_LOGIN);
                } catch (Throwable t) {
                    showMessage("打开登录页失败：" + textOf(t), StatusTone.ERROR);
                }
                break;
            case QR_TEXT:
            case QR_WEB:
            case QR_IMAGE:
                showQrLoginDialog(channel, config);
                break;
            case SMS:
                showSmsLoginDialog(channel);
                break;
            default:
                showMessage("当前游戏暂不支持『" + channel.displayName + "』。", StatusTone.WARNING);
                break;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_WEB_LOGIN) {
            return;
        }
        ChannelType attempted = webLoginChannel;
        String attemptedKey = webLoginGameKey;
        webLoginChannel = null;
        webLoginGameKey = "";
        if (resultCode != RESULT_OK || data == null) {
            if (attempted != null && attempted.authKind != ChannelAuthKind.WEBVIEW
                    && attemptedKey != null && !attemptedKey.isEmpty()) {
                ChannelSessionManager.cancelQr(attemptedKey, attempted);
            }
            showMessage("已取消渠道登录。", StatusTone.NEUTRAL);
            return;
        }
        String channelId = data.getStringExtra(ChannelWebLoginActivity.EXTRA_CHANNEL_ID);
        String nick = data.getStringExtra(ChannelWebLoginActivity.EXTRA_NICK);
        ChannelType channel = ChannelType.fromId(channelId);
        if (channel == null) {
            showMessage("渠道登录结果无效。", StatusTone.ERROR);
            return;
        }
        onChannelLoginSucceeded(channel, nick == null ? "" : nick);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            performStartProxyAndLaunch();
        }
    }

    private void onChannelLoginSucceeded(ChannelType channel, String nick) {
        if (current == null) {
            return;
        }
        proxyMode = new ProxyTargetMode.Channel(channel);
        prefs.edit().putString(PREFIX_MODE + current.packageName(), channel.id).apply();
        refreshAccountStatus();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(this, target);
        }
        showMessage("『" + channel.displayName + "』登录成功，已设为当前模式；"
                + "强停目标游戏后冷启即可自动登录。", StatusTone.SUCCESS);
    }

    // ==================================================================
    // 代理启动
    // ==================================================================

    private ActiveProxyTarget buildActiveProxyTarget() {
        if (current == null || inspection == null || proxyMode == null) {
            return null;
        }
        String base = inspection.primaryDeepLinkUri();
        if (base == null || base.trim().isEmpty()) {
            return null;
        }
        return new ActiveProxyTarget(current.packageName(), currentGameKey,
                inspection.detectedGameId, proxyMode);
    }

    private void startProxyAndLaunchWithPermissionCheck() {
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            openPicker();
            return;
        }
        if (inspection == null) {
            showMessage("仍在检测游戏信息，请稍候重试。", StatusTone.WARNING);
            return;
        }
        if (proxyMode.isChannel()) {
            ChannelType ch = ((ProxyTargetMode.Channel) proxyMode).channelType;
            ChannelAccountSummary summary = accounts.get(ch);
            if (summary == null || !summary.loggedIn) {
                startChannelLogin(ch);
                return;
            }
        }
        String base = inspection.primaryDeepLinkUri();
        if (base == null || base.trim().isEmpty()) {
            showMessage("『" + current.label() + "』暂不支持代理模式。", StatusTone.WARNING);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_POST_NOTIFICATIONS);
            return;
        }
        performStartProxyAndLaunch();
    }

    private void performStartProxyAndLaunch() {
        final ActiveProxyTarget target = buildActiveProxyTarget();
        if (target == null) {
            showMessage("『" + (current == null ? "目标游戏" : current.label())
                    + "』暂不支持代理模式。", StatusTone.WARNING);
            return;
        }
        final Context appCtx = getApplicationContext();
        final GameProxyInspection snapshot = inspection;
        final ProxyTargetMode mode = proxyMode;
        ProxyLog.add("[启动] ===== 启动代理并拉起游戏 =====");
        ProxyLog.add("[启动] 目标: " + current.label() + " (" + target.packageName + ")，模式="
                + mode.displayName() + "，首选深链=" + snapshot.primaryDeepLinkUri()
                + "，候选深链=" + snapshot.detectedDeepLinkUris.size() + " 条");
        showMessage("正在启动本地代理…", StatusTone.NEUTRAL);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String step = "步骤1/2 启动本地代理";
                try {
                    int port = MpayProxyService.ensureStarted(appCtx, target);
                    ProxyLog.add("[启动] 步骤1/2 启动本地代理: 成功，端口=" + port);
                    step = "步骤2/2 拉起游戏";
                    final DeepLinkLauncher.LaunchOutcome outcome = DeepLinkLauncher.launchColdStart(
                            appCtx, target.packageName, snapshot.deepLinkActivityName,
                            snapshot.detectedDeepLinkUris, port, mode);
                    if (outcome.viaDeepLink) {
                        ProxyLog.add("[启动] 步骤2/2 拉起游戏: 成功（走深链）");
                        ProxyLog.add("[启动] 完成: 等待游戏请求本地代理；若一直无请求，请回看上方诊断");
                    } else {
                        ProxyLog.add("[启动] 步骤2/2 拉起游戏: 降级（仅用启动器打开，未走深链）");
                        ProxyLog.add("[启动] 完成: 本地代理可能不生效，原因见上方 [深链] 段落");
                    }
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            renderStatus();
                            if (outcome.viaDeepLink) {
                                showMessage("已启动代理并拉起游戏，回游戏即可登录/切换账号。",
                                        StatusTone.SUCCESS);
                            } else {
                                showMessage("游戏已打开，但未通过深链拉起，本地代理可能不生效；请查看日志「可能原因」，确认深链组件已启用或把游戏更新到最新版本。",
                                        StatusTone.WARNING);
                            }
                        }
                    });
                } catch (Throwable t) {
                    final String error = textOf(t);
                    ProxyLog.add("[启动] 失败于 " + step + ": " + error);
                    ProxyLog.add("[启动] 结束: 游戏未拉起，请查看上方 [深链] 段落诊断与「可能原因」");
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            renderStatus();
                            showMessage("代理启动失败：" + error, StatusTone.ERROR);
                        }
                    });
                }
            }
        }, "ProxyStart").start();
    }

    private void forceStopGame() {
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        try {
            DeepLinkLauncher.openAppDetailsSettings(this, current.packageName());
            showMessage("已打开「" + current.label() + "」应用详情页，请点「强行停止」。",
                    StatusTone.NEUTRAL);
        } catch (Throwable t) {
            showMessage("无法打开应用详情页：" + textOf(t), StatusTone.ERROR);
        }
    }

    // ==================================================================
    // 二维码登录对话框
    // ==================================================================

    private void showQrLoginDialog(final ChannelType channel, final ChannelConfig config) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (qrDialog != null) {
            closeQrDialog(qrDialog, true);
        }
        final String gameKey = currentGameKey;
        final String detected = inspection == null ? null : inspection.detectedGameId;
        final String pkg = current == null ? "" : current.packageName();

        LinearLayout root = UiKit.column(this);
        root.setBackground(UiKit.stroked(this, p.card, p.outline, 20f, 1f));
        int pad = UiKit.dp(this, 18);
        root.setPadding(pad, pad, pad, UiKit.dp(this, 14));
        root.addView(UiKit.text(this, channel.displayName + " · 扫码登录",
                16f, p.text, true));

        final TextView tip = UiKit.text(this, "正在生成二维码…", 12f, p.textDim, false);
        tip.setPadding(0, UiKit.dp(this, 7), 0, 0);
        root.addView(tip, UiKit.matchWrap());

        final FrameLayout qrHolder = new FrameLayout(this);
        qrHolder.setBackground(UiKit.solid(this, p.cardAlt, 12f));
        qrHolder.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 8),
                UiKit.dp(this, 8), UiKit.dp(this, 8));
        root.addView(qrHolder, UiKit.matchWrap());

        final LinearLayout webBox = UiKit.column(this);
        webBox.setVisibility(View.GONE);
        root.addView(webBox, UiKit.matchWrap());

        final LinearLayout actionBox = UiKit.column(this);
        actionBox.setVisibility(View.GONE);
        root.addView(actionBox, UiKit.matchWrap());

        TextView close = UiKit.text(this, "关闭", 13f, p.primary, true);
        close.setGravity(Gravity.END);
        close.setPadding(0, UiKit.dp(this, 10), 0, 0);
        close.setOnClickListener(v -> dismissQrDialog(true));
        root.addView(close, UiKit.matchWrap());

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        UiKit.setDialogContent(dialog, root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
        }
        qrDialog = dialog;
        qrCancelOnDismiss = true;
        qrGameKey = gameKey;
        qrChannel = channel;
        dialog.setOnDismissListener(d -> {
            qrPolling = false;
            if (qrCancelOnDismiss && qrChannel != null && qrGameKey != null
                    && !qrGameKey.isEmpty()) {
                ChannelSessionManager.cancelQr(qrGameKey, qrChannel);
            }
            if (qrDialog == d) {
                qrDialog = null;
            }
        });
        UiKit.showDialogAdaptive(dialog);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final QrStartResult start =
                            ChannelSessionManager.startQr(getApplicationContext(), gameKey, config);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (qrDialog != dialog || isFinishing() || isDestroyed()) {
                                return;
                            }
                            Bitmap bitmap = null;
                            if (start.qrText != null && !start.qrText.trim().isEmpty()) {
                                bitmap = QrBitmapGenerator.encodeToBitmap(start.qrText, 640);
                            }
                            if (bitmap == null && start.qrImageBase64 != null
                                    && !start.qrImageBase64.trim().isEmpty()) {
                                bitmap = QrBitmapGenerator.decodeBase64Image(start.qrImageBase64);
                            }
                            qrHolder.removeAllViews();
                            if (bitmap != null) {
                                ImageView image = new ImageView(ProxyActivity.this);
                                image.setAdjustViewBounds(true);
                                image.setImageBitmap(bitmap);
                                qrHolder.addView(image, new FrameLayout.LayoutParams(
                                        UiKit.dp(ProxyActivity.this, 236),
                                        UiKit.dp(ProxyActivity.this, 236)));
                            } else {
                                qrHolder.addView(UiKit.text(ProxyActivity.this,
                                        "二维码生成失败，请关闭后重试", 12f, p.error, false));
                            }
                            if (start.tip != null && !start.tip.trim().isEmpty()) {
                                tip.setText(start.tip);
                            }
                            if (start.appAuthUrl != null && !start.appAuthUrl.trim().isEmpty()) {
                                final String appAuthUrl = start.appAuthUrl.trim();
                                String label = start.appAuthLabel == null || start.appAuthLabel.trim().isEmpty()
                                        ? "拉起 QQ 一键授权" : start.appAuthLabel.trim();
                                actionBox.setVisibility(View.VISIBLE);
                                TextView appButton = UiKit.text(ProxyActivity.this, label, 13f, p.onPrimary, true);
                                appButton.setGravity(Gravity.CENTER);
                                appButton.setBackground(UiKit.solid(ProxyActivity.this,
                                        0xFF12B7F5, 11f));
                                appButton.setPadding(UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 9),
                                        UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 9));
                                appButton.setOnClickListener(v -> {
                                    boolean launched = false;
                                    try {
                                        Intent launch = new Intent(Intent.ACTION_VIEW, Uri.parse(appAuthUrl));
                                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                        startActivity(launch);
                                        launched = true;
                                    } catch (Throwable ignored) {}
                                    if (launched) {
                                        tip.setText("已拉起 QQ，请在 QQ 内确认登录后切回本页…");
                                    } else {
                                        tip.setText("未检测到手机 QQ，请扫码或点下方「网页登录」");
                                        Toast.makeText(ProxyActivity.this, "未检测到手机 QQ",
                                                Toast.LENGTH_SHORT).show();
                                    }
                                });
                                actionBox.addView(appButton, UiKit.matchWrap());
                            }
                            if (start.webUrl != null && !start.webUrl.trim().isEmpty()) {
                                final String webUrl = start.webUrl.trim();
                                webBox.setVisibility(View.VISIBLE);
                                TextView webButton = UiKit.text(ProxyActivity.this,
                                        "网页登录", 13f, p.onPrimary, true);
                                webButton.setGravity(Gravity.CENTER);
                                webButton.setBackground(UiKit.solid(ProxyActivity.this, p.primary, 11f));
                                webButton.setPadding(UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 8),
                                        UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 8));
                                webButton.setOnClickListener(v -> {
                                    webLoginChannel = channel;
                                    webLoginGameKey = gameKey;
                                    // 仅华为/荣耀需要把二维码网页交给内置网页页轮询；
                                    // 其他渠道走各自独立登录回调，避免正版渠道包被带回扫码页（上游 v2.2.2）。
                                    String handoffUrl = (channel == ChannelType.HUAWEI
                                            || channel == ChannelType.HONOR) ? webUrl : null;
                                    dismissQrDialog(false);
                                    try {
                                        startActivityForResult(ChannelWebLoginActivity.createIntent(
                                                ProxyActivity.this, channel, pkg, detected,
                                                handoffUrl), REQ_WEB_LOGIN);
                                    } catch (Throwable t) {
                                        showMessage("打开登录页失败：" + textOf(t), StatusTone.ERROR);
                                    }
                                });
                                webBox.addView(webButton, UiKit.matchWrap());
                            }
                            startQrPolling(dialog, channel, config, gameKey, tip, actionBox);
                        }
                    });
                } catch (Throwable t) {
                    final String error = textOf(t);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (qrDialog == dialog) {
                                tip.setText("二维码获取失败：" + error);
                            }
                        }
                    });
                }
            }
        }, "QrStart").start();
    }

    private void startQrPolling(final Dialog dialog, final ChannelType channel,
                                final ChannelConfig config, final String gameKey,
                                final TextView tip, final LinearLayout actionBox) {
        qrPolling = true;
        final long pollIntervalMs = (channel == ChannelType.MYAPP
                || channel == ChannelType.MYAPP_QQ || channel == ChannelType.IOS_QQ) ? 1200L : 1800L;
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (qrPolling && qrDialog == dialog && !isFinishing() && !isDestroyed()) {
                    try {
                        Thread.sleep(pollIntervalMs);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!qrPolling || qrDialog != dialog) {
                        break;
                    }
                    QrPollResult poll = ChannelSessionManager.pollQr(
                            getApplicationContext(), gameKey, config);
                    if (poll == null) {
                        continue;
                    }
                    final QrPollResult.Kind kind = poll.kind;
                    final String text = poll.message == null ? "" : poll.message;
                    if (kind == QrPollResult.Kind.SUCCESS) {
                        qrPolling = false;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                onChannelLoginSucceeded(channel, text);
                                dismissQrDialog(true);
                            }
                        });
                        break;
                    }
                    if (kind == QrPollResult.Kind.EXPIRED || kind == QrPollResult.Kind.ERROR
                            || kind == QrPollResult.Kind.NEED_GRANT) {
                        qrPolling = false;
                    }
                    final String grantTip = poll.tip == null ? "" : poll.tip;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (qrDialog != dialog) return;
                            tip.setText(grantTip.isEmpty() ? text : (text + "\n" + grantTip));
                            if (kind == QrPollResult.Kind.NEED_GRANT) {
                                actionBox.removeAllViews();
                                actionBox.setVisibility(View.VISIBLE);
                                TextView grantButton = UiKit.text(ProxyActivity.this,
                                        "确认授权并登录", 13f, p.onPrimary, true);
                                grantButton.setGravity(Gravity.CENTER);
                                grantButton.setBackground(UiKit.solid(ProxyActivity.this, p.primary, 11f));
                                grantButton.setPadding(UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 9),
                                        UiKit.dp(ProxyActivity.this, 10),
                                        UiKit.dp(ProxyActivity.this, 9));
                                grantButton.setOnClickListener(v -> {
                                    grantButton.setText("正在授权并登录…");
                                    grantButton.setEnabled(false);
                                    new Thread(new Runnable() {
                                        @Override
                                        public void run() {
                                            QrPollResult res;
                                            try {
                                                res = ChannelSessionManager.confirmQrGrant(
                                                        getApplicationContext(), gameKey, config);
                                            } catch (Throwable err) {
                                                res = QrPollResult.error(textOf(err));
                                            }
                                            final QrPollResult finalRes = res;
                                            main.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    if (isFinishing() || isDestroyed()) return;
                                                    if (finalRes.kind == QrPollResult.Kind.SUCCESS) {
                                                        onChannelLoginSucceeded(channel, finalRes.message);
                                                        dismissQrDialog(false);
                                                    } else {
                                                        grantButton.setEnabled(true);
                                                        grantButton.setText("确认授权并登录");
                                                        tip.setText(finalRes.message);
                                                    }
                                                }
                                            });
                                        }
                                    }, "QrGrant").start();
                                });
                                actionBox.addView(grantButton, UiKit.matchWrap());
                            }
                        }
                    });
                    if (kind == QrPollResult.Kind.EXPIRED || kind == QrPollResult.Kind.ERROR
                            || kind == QrPollResult.Kind.NEED_GRANT) {
                        break;
                    }
                }
            }
        }, "QrPoll").start();
    }

    private void dismissQrDialog(boolean cancel) {
        Dialog dialog = qrDialog;
        if (dialog == null) {
            return;
        }
        qrCancelOnDismiss = cancel;
        if (dialog.isShowing()) {
            dialog.dismiss();
        } else {
            qrPolling = false;
            if (cancel && qrChannel != null && !qrGameKey.isEmpty()) {
                ChannelSessionManager.cancelQr(qrGameKey, qrChannel);
            }
            qrDialog = null;
        }
    }

    private void closeQrDialog(Dialog dialog, boolean cancel) {
        if (qrDialog == dialog) {
            dismissQrDialog(cancel);
        }
    }

    // ==================================================================
    // 短信（UC / 九游）提示对话框
    // ==================================================================

    private void showSmsLoginDialog(final ChannelType channel) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        LinearLayout root = UiKit.column(this);
        root.setBackground(UiKit.stroked(this, p.card, p.outline, 20f, 1f));
        int pad = UiKit.dp(this, 18);
        root.setPadding(pad, pad, pad, UiKit.dp(this, 14));
        root.addView(UiKit.text(this, channel.displayName + " · 短信登录",
                16f, p.text, true));
        root.addView(UiKit.text(this,
                "九游/UC 渠道需短信验证码登录，请在渠道服卡片中查看。"
                        + "\n请先在渠道服页面用手机号 + 短信验证码完成授权，"
                        + "完成后回到本页点该渠道的「切换账号/重新登录」刷新状态。",
                12f, p.textDim, false));

        final EditText phone = new EditText(this);
        phone.setHint("手机号（可选，仅作备注）");
        phone.setSingleLine(true);
        phone.setTextSize(13.5f);
        phone.setTextColor(p.text);
        phone.setHintTextColor(p.textDim);
        phone.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 12f, 1f));
        phone.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 9),
                UiKit.dp(this, 12), UiKit.dp(this, 9));
        phone.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        root.addView(phone, UiKit.matchWrap());

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        UiKit.setDialogContent(dialog, root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
        }
        TextView ok = UiKit.text(this, "知道了", 13f, p.onPrimary, true);
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(UiKit.solid(this, p.primary, 12f));
        ok.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 9),
                UiKit.dp(this, 12), UiKit.dp(this, 9));
        ok.setOnClickListener(v -> dialog.dismiss());
        root.addView(ok, UiKit.matchWrap());
        UiKit.showDialogAdaptive(dialog);
    }

    // ==================================================================
    // 工具
    // ==================================================================

    private static String textOf(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String msg = t.getMessage();
        return msg == null || msg.trim().isEmpty() ? t.getClass().getSimpleName() : msg;
    }

    private static int colorWithAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
