package cn.ratwl.androidloginios.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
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
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONObject;

import cn.ratwl.androidloginios.ModuleInfo;
import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.bridge.GameSpec;
import cn.ratwl.androidloginios.bridge.GameTarget;
import cn.ratwl.androidloginios.bridge.InstalledApp;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountEntry;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAuthKind;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelVerifyResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount;
import cn.ratwl.androidloginios.channel.ChannelSessionManager;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.channel.net.QrBitmapGenerator;
import cn.ratwl.androidloginios.channel.ui.ChannelWebLoginActivity;
import cn.ratwl.androidloginios.channel.provider.OppoChannelProvider;
import cn.ratwl.androidloginios.channel.provider.UcChannelProvider;
import cn.ratwl.androidloginios.channel.provider.VivoChannelProvider;
import cn.ratwl.androidloginios.proxy.AppManifestInspector;
import cn.ratwl.androidloginios.proxy.AppManifestInspector.GameProxyInspection;
import cn.ratwl.androidloginios.proxy.DeepLinkLauncher;
import cn.ratwl.androidloginios.proxy.GameProcessProbe;
import cn.ratwl.androidloginios.proxy.MpayProxyService;
import cn.ratwl.androidloginios.proxy.ProxyLog;
import cn.ratwl.androidloginios.proxy.ProxyModes;
import cn.ratwl.androidloginios.proxy.ProxyModes.ActiveProxyTarget;
import cn.ratwl.androidloginios.proxy.SavedQrRenewal;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyRuntimeState;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;

/**
 * 渠道服 / 本地代理面板，纯平台 View，功能对齐上游 ProxyPage。
 * 三种目标：安卓官服、iOS 官服、第三方渠道服。
 * 渠道登录支持内置网页、扫码（QR_TEXT / QR_WEB / QR_IMAGE）和短信验证码。
 */
public class ProxyFragment extends android.app.Fragment {

    public static final int REQ_WEB_LOGIN = 0x71;
    public static final int REQ_POST_NOTIFICATIONS = 0x72;
    private static final String PREFS = "proxy_prefs";
    private static final String PREFIX_MODE = "proxy_mode_";
    /** 「记住账号」：扫码兑换 token 时保留官服账号（上游 v2.0.2 proxyQrPersist）。 */
    private static final String PREF_QR_PERSIST = "proxy_qr_persist";

    private final Handler main = new Handler(Looper.getMainLooper());

    private Palette p;
    private SharedPreferences prefs;

    // ---- 状态（游戏由宿主主界面统一选择，这里只保留引用） ----
    private InstalledApp current;

    private boolean viewReady;

    private ProxyTargetMode proxyMode = ProxyTargetMode.OFFICIAL_ANDROID;
    private GameProxyInspection inspection;
    private String currentGameKey = "";
    private final Set<ChannelType> supportedChannels = new LinkedHashSet<>();
    private final Map<ChannelType, ChannelAccountSummary> accounts = new HashMap<>();
    private boolean inspecting;
    /** 扫码登录时保留官服账号（全局开关，默认关闭）。 */
    private boolean proxyQrPersist;
    /** 渠道网格当前聚焦的卡片（不一定是当前启用模式，用于展示下方详情/操作条）。 */
    private ChannelType focusedChannel;
    /** 详情条内多账号列表是否展开（默认收起，当前生效账号常显）。 */
    private ChannelType expandedAccountsChannel;
    /** 详情条内小号列表是否展开（默认收起，对齐上游 v2.2.3）。 */
    private ChannelType expandedSubAccountsChannel;
    /** 凭证实网检测中的渠道（对齐上游 v2.2.2）。 */
    private ChannelType verifyingChannel;

    /** 扫码缓存（上游 v2.2.5）：单游戏多号列表、展开态与检测中的记录 id。 */
    private final List<SavedQrChannelAccount> savedQrAccounts = new ArrayList<>();
    private boolean savedQrExpanded;
    private String verifyingSavedQrId;
    /** 检测为已过期的渠道集合（对齐上游 v2.2.2）。 */
    private final java.util.Set<ChannelType> expiredChannels = new java.util.HashSet<>();

    private String message = "请先选择目标网易游戏。";
    private StatusTone tone = StatusTone.NEUTRAL;

    // ---- 视图 ----
    private LinearLayout banner;
    private LinearLayout officialBox;
    private LinearLayout channelBox;
    private LinearLayout savedQrBox;
    private LinearLayout rememberRow;
    private ToggleView proxyPersistToggle;
    private LinearLayout overlayRow;
    private ToggleView overlayToggle;
    private boolean pendingEnableOverlayAfterPermission;
    private TextView runtimePill;
    private TextView currentModeView;
    private TextView mainAction;
    private TextView forceStopAction;
    private TextView stopAction;
    private TextView proxyPortView;
    private TextView proxyModeView;
    private TextView logView;
    private ScrollView logScroll;

    // ---- 二维码 / 网页登录 ----
    private Dialog qrDialog;
    private Dialog smsDialog;
    private volatile boolean qrPolling;
    private int qrSeq = 0;
    private boolean qrCancelOnDismiss = true;
    private String qrGameKey = "";
    private ChannelType qrChannel;
    private ChannelType webLoginChannel;
    private String webLoginGameKey = "";

    /** 扫码登录弹窗的一组视图/状态（对齐上游 QrChannelLoginDialog）。 */
    private static final class QrDialogUi {
        Dialog dialog;
        ProgressBar progress;
        ImageView image;
        TextView empty;
        TextView tip;
        TextView status;
        TextView webButton;
        TextView appButton;
        LinearLayout actionBox;
        FrameLayout qrHolder;
        LinearLayout oppoSlot;
        WebView oppoCaptchaView;
        Dialog oppoVerifyDialog;
        boolean oppoStepBusy;
        String webUrl;
        String appAuthUrl;
        String appAuthLabel;
        int seq;
    }

    // ==================================================================
    // 生命周期
    // ==================================================================

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        p = Palette.of(getActivity());
        prefs = getActivity().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        proxyQrPersist = prefs.getBoolean(PREF_QR_PERSIST, false);

        ProxyLog.setListener(entries -> main.post(this::renderLogs));

        View rootView = buildUi();
        viewReady = true;
        syncSharedGame();
        return rootView;
    }

    @Override
    public void onResume() {
        super.onResume();
        handleOverlayPermissionReturn();
        onShown();
    }

    /** 宿主切到代理 Tab 时调用，刷新账号/模式/状态/日志。 */
    public void onShown() {
        if (p == null || !viewReady) {
            return;
        }
        syncSharedGame();
        syncModeFromRuntimeIfNeeded();
        refreshAccountStatus();
        refreshOverlayRow();
        renderModes();
        renderStatus();
        renderLogs();
    }

    /** 悬浮窗内切换过模式后，回到 App 时与运行中的代理目标保持一致（对齐上游 v2.0.4）。 */
    private void syncModeFromRuntimeIfNeeded() {
        if (current == null) {
            return;
        }
        ProxyRuntimeState state = MpayProxyService.getRuntimeState();
        if (state != null && state.running && state.target != null
                && current.packageName().equals(state.target.packageName)) {
            if (proxyMode != state.target.mode) {
                proxyMode = state.target.mode;
                focusedChannel = selectedChannel();
                prefs.edit().putString(PREFIX_MODE + current.packageName(), proxyMode.id()).apply();
            }
            return;
        }
        // 悬浮窗切换过模式且代理已停止时，仍与持久化选择保持一致
        ProxyTargetMode remembered = ProxyTargetMode.fromId(
                prefs.getString(PREFIX_MODE + current.packageName(), null), savedQrAccounts);
        if (!proxyMode.id().equals(remembered.id())) {
            proxyMode = remembered;
            focusedChannel = selectedChannel();
        }
    }

    /**
     * 同步宿主主界面选中的游戏（经典模式与代理模式共用一张游戏卡）。
     * 游戏变化时重新检测深链 / 渠道支持，并恢复该游戏记住的代理模式。
     */
    public void syncSharedGame() {
        if (p == null || getActivity() == null) {
            return;
        }
        reconcileProxyWithRunningGame();
        InstalledApp app = (getActivity() instanceof MainActivity)
                ? ((MainActivity) getActivity()).currentGame() : null;
        String newPkg = app == null ? null : app.packageName();
        String oldPkg = current == null ? null : current.packageName();
        if (newPkg == null ? oldPkg == null : newPkg.equals(oldPkg)) {
            current = app;
            if (viewReady) {
                renderAll();
            }
            return;
        }
        current = app;
        inspection = null;
        inspecting = false;
        currentGameKey = "";
        supportedChannels.clear();
        accounts.clear();
        expiredChannels.clear();
        verifyingChannel = null;
        expandedAccountsChannel = null;
        expandedSubAccountsChannel = null;
        restoreRememberedMode();
        if (viewReady) {
            renderAll();
        }
        if (current != null && viewReady) {
            loadInspection();
        }
    }

    /** 供宿主共用游戏卡判断：当前游戏是否正在检测深链 / 渠道。 */
    public boolean isInspecting() {
        return inspecting && viewReady;
    }

    /**
     * 回到本工具时检查目标游戏是否还在跑，确认退出就停掉本地代理并复位成未启动，
     * 免得划掉游戏后界面还停在「冷启并进入游戏 / 停止」。
     * 拿不到进程列表时保持原状，不误停。
     */
    private void reconcileProxyWithRunningGame() {
        if (p == null || getActivity() == null) {
            return;
        }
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
        GameProcessProbe.Result result = GameProcessProbe.probe(getActivity(), pkg);
        ProxyLog.add("目标游戏存活检测(" + pkg + "): " + result);
        if (result == GameProcessProbe.Result.NOT_RUNNING) {
            MpayProxyService.stopProxy(getActivity());
            renderStatus();
            showMessage("检测到目标游戏已退出，已自动停止本地代理。", StatusTone.NEUTRAL);
        }
    }

    /** 供宿主共用游戏卡判断：当前游戏是否已检测到可用深链。 */
    public boolean hasDeepLinkReady() {
        return inspection != null && inspection.primaryDeepLinkUri() != null
                && !inspection.primaryDeepLinkUri().trim().isEmpty();
    }

    /** 检测 / 代理状态变化后，通知宿主刷新共用游戏卡上的状态胶囊。 */
    private void notifyHostGameCard() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).refreshGameCard();
        }
    }

    @Override
    public void onDestroy() {
        if (qrDialog != null) {
            closeQrDialog(qrDialog, true);
        }
        if (smsDialog != null && smsDialog.isShowing()) {
            smsDialog.dismiss();
        }
        smsDialog = null;
        ProxyLog.setListener(null);
        super.onDestroy();
    }

    private void applyWindowChrome() {
        Window window = getActivity().getWindow();
        // 透明状态栏：让渐变背景延伸到状态栏后面，内容由根布局 padding 下移避开
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(p.bg);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (p.dark) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    // ==================================================================
    // 布局
    // ==================================================================

    private View buildUi() {
        // 随宿主主界面的 ScrollView 滚动：这里只输出代理面板内容（顶部游戏卡与三段切换由 MainActivity 提供）
        LinearLayout content = UiKit.column(getActivity());

        // 状态反馈改用宿主底部悬浮提示条（上游 v2.2.5），顶部横幅不再占位
        banner = UiKit.column(getActivity());
        content.addView(buildModeCard(), UiKit.matchWrap());
        content.addView(UiKit.spacer(getActivity(), 12));
        content.addView(buildChannelCard(), UiKit.matchWrap());
        content.addView(UiKit.spacer(getActivity(), 12));
        content.addView(buildStatusCard(), UiKit.matchWrap());
        return content;
    }

    private View buildModeCard() {
        final Context ctx = getActivity();
        LinearLayout card = UiKit.card(ctx, p, 22f);
        int pad = UiKit.dp(ctx, 16);
        card.setPadding(pad, pad, pad, pad);

        // 标题 + 运行状态胶囊（未启动 / :端口）
        LinearLayout header = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        LinearLayout titleBox = UiKit.column(ctx);
        titleBox.addView(UiKit.text(ctx, "代理与登录", 15f, p.text, true));
        titleBox.addView(UiKit.text(ctx, "官服 / 渠道服一键切换", 11f, p.textDim, false));
        header.addView(titleBox, UiKit.weightedWrap(1f));
        runtimePill = UiKit.text(ctx, "● 未启动", 11f, p.textDim, true);
        runtimePill.setGravity(Gravity.CENTER);
        runtimePill.setPadding(UiKit.dp(ctx, 9), UiKit.dp(ctx, 5), UiKit.dp(ctx, 9), UiKit.dp(ctx, 5));
        runtimePill.setBackground(UiKit.solid(ctx, p.cardAlt, 10f));
        header.addView(runtimePill, UiKit.wrapWrap());
        card.addView(header, UiKit.matchWrap());

        // 官服模式：安卓官服 / iOS 官服并排选择卡
        card.addView(UiKit.spacer(ctx, 12));
        card.addView(UiKit.text(ctx, "官服模式", 12f, p.textDim, true));
        card.addView(UiKit.spacer(ctx, 8));
        officialBox = UiKit.row(ctx, Gravity.TOP);
        card.addView(officialBox, UiKit.matchWrap());

        // 记住账号（仅未选渠道服时显示）
        card.addView(UiKit.spacer(ctx, 12));
        rememberRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        rememberRow.setBackground(UiKit.stroked(ctx, p.cardAlt, p.outline, 13f, 1f));
        rememberRow.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8),
                UiKit.dp(ctx, 8), UiKit.dp(ctx, 8));
        LinearLayout rememberInfo = UiKit.column(ctx);
        rememberInfo.addView(UiKit.text(ctx, "记住账号", 13f, p.text, true));
        rememberInfo.addView(UiKit.text(ctx, "扫码登录时保留官服及渠道服账号", 10.5f, p.textDim, false));
        rememberRow.addView(rememberInfo, UiKit.weightedWrap(1f));
        proxyPersistToggle = new ToggleView(ctx, p, proxyQrPersist);
        proxyPersistToggle.setOnCheckedChange(new ToggleView.OnCheckedChange() {
            @Override public void onCheckedChanged(boolean checked) {
                applyProxyQrPersist(checked);
            }
        });
        rememberRow.addView(proxyPersistToggle, UiKit.wrapWrap());
        rememberRow.setOnClickListener(v -> applyProxyQrPersist(!proxyQrPersist));
        card.addView(rememberRow, UiKit.matchWrap());

        // 悬浮窗防冻结（上游 v2.0.4）
        card.addView(UiKit.spacer(ctx, 8));
        overlayRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        overlayRow.setBackground(UiKit.stroked(ctx, p.cardAlt, p.outline, 13f, 1f));
        overlayRow.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8),
                UiKit.dp(ctx, 8), UiKit.dp(ctx, 8));
        LinearLayout overlayInfo = UiKit.column(ctx);
        overlayInfo.addView(UiKit.text(ctx, "悬浮窗防冻结", 13f, p.text, true));
        overlayInfo.addView(UiKit.text(ctx,
                "代理运行时显示悬浮球，可快捷切平台或停止", 10.5f, p.textDim, false));
        overlayRow.addView(overlayInfo, UiKit.weightedWrap(1f));
        overlayToggle = new ToggleView(ctx, p, MpayProxyService.isOverlayEnabled(ctx));
        overlayToggle.setOnCheckedChange(checked -> applyOverlayEnabled(checked));
        overlayRow.addView(overlayToggle, UiKit.wrapWrap());
        overlayRow.setOnClickListener(v -> applyOverlayEnabled(!MpayProxyService.isOverlayEnabled(ctx)));
        card.addView(overlayRow, UiKit.matchWrap());

        // 当前模式提示条
        card.addView(UiKit.spacer(ctx, 10));
        currentModeView = UiKit.text(ctx, "", 11.5f, p.textDim, false);
        currentModeView.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(currentModeView, UiKit.matchWrap());

        // 主按钮 + 运行中「停止」
        card.addView(UiKit.spacer(ctx, 12));
        LinearLayout actionRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        mainAction = UiKit.text(ctx, "启动代理并冷启游戏", 14.5f, p.onPrimary, true);
        mainAction.setGravity(Gravity.CENTER);
        mainAction.setBackground(UiKit.solid(ctx, p.primary, 15f));
        mainAction.setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 14),
                UiKit.dp(ctx, 16), UiKit.dp(ctx, 14));
        mainAction.setOnClickListener(v -> startProxyAndLaunchWithPermissionCheck());
        actionRow.addView(mainAction, UiKit.weightedWrap(1f));

        stopAction = UiKit.text(ctx, "停止", 13f, p.error, true);
        stopAction.setGravity(Gravity.CENTER);
        stopAction.setBackground(UiKit.solid(ctx, p.errorBg, 15f));
        stopAction.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 14),
                UiKit.dp(ctx, 14), UiKit.dp(ctx, 14));
        stopAction.setVisibility(View.GONE);
        stopAction.setOnClickListener(v -> {
            try {
                ProxyLog.add("[代理] 用户点击「停止」");
                MpayProxyService.stopProxy(ctx);
                renderStatus();
                showMessage("代理已停止。", StatusTone.NEUTRAL);
            } catch (Throwable t) {
                ProxyLog.add("[代理] 停止失败: " + textOf(t));
                showMessage("停止代理失败：" + textOf(t), StatusTone.ERROR);
            }
        });
        LinearLayout.LayoutParams stopLp = UiKit.wrapWrap();
        stopLp.leftMargin = UiKit.dp(ctx, 8);
        actionRow.addView(stopAction, stopLp);
        card.addView(actionRow, UiKit.matchWrap());

        // 先强停游戏（整行描边按钮，未选游戏时禁用置灰，对齐上游）
        card.addView(UiKit.spacer(ctx, 9));
        forceStopAction = UiKit.text(ctx, "先强停游戏", 12.5f, p.text, true);
        forceStopAction.setGravity(Gravity.CENTER);
        forceStopAction.setBackground(UiKit.stroked(ctx, p.card, p.outline, 13f, 1f));
        forceStopAction.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 10),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 10));
        forceStopAction.setOnClickListener(v -> forceStopGame());
        card.addView(forceStopAction, UiKit.matchWrap());

        // 冷启与防冻结提醒
        card.addView(UiKit.spacer(ctx, 12));
        LinearLayout tip = UiKit.row(ctx, Gravity.TOP);
        tip.setBackground(UiKit.stroked(ctx, p.warnBg, colorWithAlpha(p.warn, 0x50), 13f, 1f));
        tip.setPadding(UiKit.dp(ctx, 11), UiKit.dp(ctx, 9),
                UiKit.dp(ctx, 11), UiKit.dp(ctx, 9));
        tip.addView(UiKit.text(ctx, "!", 13f, p.warn, true),
                new LinearLayout.LayoutParams(UiKit.dp(ctx, 14), ViewGroup.LayoutParams.WRAP_CONTENT));
        tip.addView(UiKit.text(ctx,
                "首次启动前请先点「先强停游戏」彻底结束后台，再点「启动代理并冷启游戏」。"
                        + "若切回游戏时代理被冻结，建议开启上方「悬浮窗防冻结」，并允许本应用后台运行/不限制电池优化。",
                11.5f, p.warn, false), UiKit.weightedWrap(1f));
        card.addView(tip, UiKit.matchWrap());
        return card;
    }

    private View buildChannelCard() {
        Context ctx = getActivity();
        LinearLayout card = UiKit.card(ctx, p, 22f);
        int pad = UiKit.dp(ctx, 16);
        card.setPadding(pad, pad, pad, pad);
        channelBox = UiKit.column(ctx);
        card.addView(channelBox, UiKit.matchWrap());
        savedQrBox = UiKit.column(ctx);
        savedQrBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams savedLp = UiKit.matchWrap();
        savedLp.topMargin = UiKit.dp(ctx, 14);
        card.addView(savedQrBox, savedLp);
        return card;
    }

    /** 「记住账号」开关：全局持久化，并同步给运行中的代理（扫码兑换 token 时决定是否保留账号）。 */
    private void applyProxyQrPersist(boolean enabled) {
        proxyQrPersist = enabled;
        prefs.edit().putBoolean(PREF_QR_PERSIST, enabled).apply();
        ProxyLog.add("[开关] 记住账号 -> " + (enabled ? "开" : "关"));
        if (proxyPersistToggle != null) {
            proxyPersistToggle.setChecked(enabled);
        }
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
        }
    }

    /** 「悬浮窗防冻结」开关：需要 SYSTEM_ALERT_WINDOW，授权返回后自动开启（对齐上游 v2.0.4）。 */
    private void applyOverlayEnabled(boolean enabled) {
        Context ctx = getActivity();
        if (ctx == null) {
            return;
        }
        if (enabled && !MpayProxyService.hasOverlayPermission(ctx)) {
            pendingEnableOverlayAfterPermission = true;
            ProxyLog.add("[悬浮窗] 开启「悬浮窗防冻结」需要系统权限，跳转授权页");
            if (overlayToggle != null) overlayToggle.setChecked(false);
            showMessage("请授予「显示在其他应用上层」权限，返回后将自动开启悬浮窗防冻结。",
                    StatusTone.WARNING);
            MpayProxyService.openOverlayPermissionSettings(ctx);
            refreshOverlayRow();
            return;
        }
        pendingEnableOverlayAfterPermission = false;
        ProxyLog.add("[悬浮窗] 「悬浮窗防冻结」开关 -> " + (enabled ? "开" : "关"));
        MpayProxyService.setOverlayEnabled(ctx, enabled);
        if (!enabled && ctx instanceof MainActivity) {
            ((MainActivity) ctx).hideClassicOverlay();
        }
        if (overlayToggle != null) overlayToggle.setChecked(enabled);
        MpayProxyService.syncOverlayIfRunning(ctx);
        refreshOverlayRow();
        showMessage(enabled ? "已开启悬浮窗防冻结，代理运行期间将显示悬浮球。"
                : "已关闭悬浮窗防冻结。", StatusTone.NEUTRAL);
    }

    /** 从系统悬浮窗权限页返回时，自动打开之前请求的开关。 */
    private void handleOverlayPermissionReturn() {
        Context ctx = getActivity();
        if (ctx == null || !pendingEnableOverlayAfterPermission) {
            return;
        }
        pendingEnableOverlayAfterPermission = false;
        if (MpayProxyService.hasOverlayPermission(ctx)) {
            MpayProxyService.setOverlayEnabled(ctx, true);
            ProxyLog.add("[悬浮窗] 已授予系统权限，自动开启悬浮窗防冻结");
            if (overlayToggle != null) overlayToggle.setChecked(true);
            MpayProxyService.syncOverlayIfRunning(ctx);
            showMessage("已授予悬浮窗权限，悬浮窗防冻结已开启。", StatusTone.SUCCESS);
        } else {
            ProxyLog.add("[悬浮窗] 未授予系统权限，悬浮窗防冻结保持关闭");
            showMessage("未授予悬浮窗权限，悬浮窗防冻结保持关闭。", StatusTone.WARNING);
        }
        refreshOverlayRow();
    }

    /** 根据权限与开关状态刷新悬浮窗开关副标题。 */
    private void refreshOverlayRow() {
        Context ctx = getActivity();
        if (ctx == null || overlayToggle == null) {
            return;
        }
        boolean enabled = MpayProxyService.isOverlayEnabled(ctx);
        boolean granted = MpayProxyService.hasOverlayPermission(ctx);
        overlayToggle.setChecked(enabled && granted);
        if (overlayRow != null && overlayRow.getChildCount() > 0) {
            View info = overlayRow.getChildAt(0);
            if (info instanceof LinearLayout && ((LinearLayout) info).getChildCount() > 1) {
                TextView desc = (TextView) ((LinearLayout) info).getChildAt(1);
                desc.setText(enabled && granted ? "代理运行时显示悬浮球，可快捷切平台或停止"
                        : enabled && !granted ? "尚未授予悬浮窗权限，点击开启将前往授权"
                        : "减少切回游戏时代理被系统后台冻结");
            }
        }
    }

    private View buildStatusCard() {
        LinearLayout card = UiKit.card(getActivity(), p, 22f);
        int pad = UiKit.dp(getActivity(), 16);
        card.setPadding(pad, pad, pad, pad);
        card.addView(UiKit.text(getActivity(), "代理状态", 15f, p.text, true));

        LinearLayout stateRow = UiKit.row(getActivity(), Gravity.CENTER_VERTICAL);
        stateRow.setPadding(0, UiKit.dp(getActivity(), 8), 0, UiKit.dp(getActivity(), 4));
        stateRow.addView(UiKit.text(getActivity(), "端口", 12f, p.textDim, false), UiKit.weightedWrap(1f));
        proxyPortView = UiKit.text(getActivity(), "未启动", 13f, p.text, true);
        stateRow.addView(proxyPortView, UiKit.wrapWrap());
        card.addView(stateRow, UiKit.matchWrap());

        LinearLayout modeRow = UiKit.row(getActivity(), Gravity.CENTER_VERTICAL);
        modeRow.setPadding(0, UiKit.dp(getActivity(), 4), 0, UiKit.dp(getActivity(), 8));
        modeRow.addView(UiKit.text(getActivity(), "模式", 12f, p.textDim, false), UiKit.weightedWrap(1f));
        proxyModeView = UiKit.text(getActivity(), proxyMode.displayName(), 12.5f, p.primary, true);
        modeRow.addView(proxyModeView, UiKit.wrapWrap());
        card.addView(modeRow, UiKit.matchWrap());

        logScroll = new ScrollView(getActivity()) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                // 内层日志滚动区嵌在宿主 ScrollView 中：拦截前置，避免外层抢走上下拖动
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        logScroll.setBackgroundColor(p.cardAlt);
        logScroll.setPadding(UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 8),
                UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 8));
        logView = UiKit.text(getActivity(), "", 11f, p.text, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(logView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(logScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(getActivity(), 150)));

        LinearLayout logActions = UiKit.row(getActivity(), Gravity.CENTER_VERTICAL);
        logActions.setPadding(0, UiKit.dp(getActivity(), 10), 0, 0);
        TextView copy = UiKit.text(getActivity(), "复制日志", 12f, p.primary, true);
        copy.setGravity(Gravity.CENTER);
        copy.setBackground(UiKit.solid(getActivity(), p.primaryContainer, 11f));
        copy.setPadding(UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 7),
                UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 7));
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getActivity().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("代理日志", logView.getText()));
                toast("已复制代理日志");
            }
        });
        logActions.addView(copy, UiKit.weightedWrap(1f));

        TextView clear = UiKit.text(getActivity(), "清空日志", 12f, p.textDim, true);
        clear.setGravity(Gravity.CENTER);
        clear.setBackground(UiKit.stroked(getActivity(), p.cardAlt, p.outline, 11f, 1f));
        clear.setPadding(UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 7),
                UiKit.dp(getActivity(), 10), UiKit.dp(getActivity(), 7));
        clear.setOnClickListener(v -> {
            ProxyLog.clear();
            renderLogs();
            toast("日志已清空");
        });
        LinearLayout.LayoutParams cp = UiKit.weightedWrap(1f);
        cp.leftMargin = UiKit.dp(getActivity(), 8);
        logActions.addView(clear, cp);
        card.addView(logActions, UiKit.matchWrap());
        return card;
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    private void renderAll() {
        renderBanner();
        renderModes();
        renderStatus();
        renderLogs();
    }

    private void renderBanner() {
        if (banner == null || banner.getParent() == null) {
            return;
        }
        banner.removeAllViews();
        int fg = p.toneFg(tone);
        int bg = p.toneBg(tone);
        banner.setBackground(UiKit.stroked(getActivity(), bg, colorWithAlpha(fg, 0x2E), 18f, 1f));
        int padH = UiKit.dp(getActivity(), 14);
        int padV = UiKit.dp(getActivity(), 12);
        banner.setPadding(padH, padV, padH, padV);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.addView(UiKit.text(getActivity(), "ⓘ", 15f, fg, true),
                new LinearLayout.LayoutParams(UiKit.dp(getActivity(), 22), ViewGroup.LayoutParams.WRAP_CONTENT));
        banner.addView(UiKit.text(getActivity(), message, 12.5f, fg, true), UiKit.weightedWrap(1f));
    }

    private void renderModes() {
        if (officialBox == null || channelBox == null) {
            return;
        }

        officialBox.removeAllViews();
        LinearLayout.LayoutParams androidLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        officialBox.addView(buildOfficialTile("安卓官服", "安", true,
                ProxyTargetMode.OFFICIAL_ANDROID,
                proxyMode == ProxyTargetMode.OFFICIAL_ANDROID), androidLp);
        LinearLayout.LayoutParams iosLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        iosLp.leftMargin = UiKit.dp(getActivity(), 10);
        officialBox.addView(buildOfficialTile("iOS 官服", "iOS", false,
                ProxyTargetMode.OFFICIAL_IOS,
                proxyMode == ProxyTargetMode.OFFICIAL_IOS), iosLp);

        renderRememberAndModeHint();
        renderSavedQrSection();

        channelBox.removeAllViews();
        if (current == null) {
            channelBox.addView(channelHeader(0), UiKit.matchWrap());
            channelBox.addView(UiKit.text(getActivity(), "选择目标游戏后，将自动显示该游戏支持的第三方渠道。",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }
        if (inspection == null) {
            channelBox.addView(channelHeader(0), UiKit.matchWrap());
            channelBox.addView(UiKit.text(getActivity(), inspecting ? "正在检测支持的渠道服…"
                            : "游戏信息检测失败，请重新选择游戏。",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }
        if (supportedChannels.isEmpty()) {
            channelBox.addView(channelHeader(0), UiKit.matchWrap());
            channelBox.addView(UiKit.text(getActivity(), "当前游戏暂未适配第三方渠道，可使用上方官服模式。",
                    11.5f, p.textDim, false), UiKit.matchWrap());
            return;
        }

        int loggedCount = 0;
        for (ChannelType ch : supportedChannels) {
            ChannelAccountSummary s = accounts.get(ch);
            if (s != null && s.loggedIn) loggedCount++;
        }
        channelBox.addView(channelHeader(loggedCount), UiKit.matchWrap());
        channelBox.addView(UiKit.spacer(getActivity(), 10));

        // 3 列渠道卡片网格（对齐上游 ChannelGridTile）
        Context ctx = getActivity();
        List<ChannelType> channelList = new ArrayList<>(supportedChannels);
        ChannelType activeChannel = selectedChannel();
        for (int i = 0; i < channelList.size(); i += 3) {
            if (i > 0) {
                channelBox.addView(UiKit.spacer(ctx, 8));
            }
            LinearLayout gridRow = UiKit.row(ctx, Gravity.TOP);
            for (int c = 0; c < 3; c++) {
                View cell;
                if (i + c < channelList.size()) {
                    ChannelType ch = channelList.get(i + c);
                    ChannelAccountSummary summary = accounts.get(ch);
                    boolean logged = summary != null && summary.loggedIn;
                    boolean active = activeChannel == ch;
                    boolean focused = focusedChannel == ch;
                    cell = buildChannelTile(ch, summary, logged, active, focused);
                } else {
                    cell = new View(ctx);
                }
                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) cellLp.leftMargin = UiKit.dp(ctx, 8);
                gridRow.addView(cell, cellLp);
            }
            channelBox.addView(gridRow, UiKit.matchWrap());
        }

        // 详情 / 操作条：聚焦优先，其次当前启用模式
        ChannelType detail = focusedChannel != null && supportedChannels.contains(focusedChannel)
                ? focusedChannel : activeChannel;
        if (detail != null && supportedChannels.contains(detail)) {
            channelBox.addView(UiKit.spacer(ctx, 10));
            ChannelAccountSummary summary = accounts.get(detail);
            channelBox.addView(buildChannelDetailBar(detail,
                    summary != null ? summary : new ChannelAccountSummary(detail, false)),
                    UiKit.matchWrap());
        }
    }

    /** 扫码缓存区（上游 v2.2.5 SavedQrAccountsSection）：默认收起，激活或展开后列出全部缓存账号。 */
    private void renderSavedQrSection() {
        if (savedQrBox == null) {
            return;
        }
        savedQrBox.removeAllViews();
        if (savedQrAccounts.isEmpty()) {
            savedQrBox.setVisibility(View.GONE);
            return;
        }
        savedQrBox.setVisibility(View.VISIBLE);
        final Context ctx = getActivity();
        final String activeId = proxyMode instanceof ProxyTargetMode.SavedQr
                ? ((ProxyTargetMode.SavedQr) proxyMode).recordId : null;
        if (activeId != null) {
            savedQrExpanded = true;
        }
        SavedQrChannelAccount activeAcct = null;
        for (SavedQrChannelAccount a : savedQrAccounts) {
            if (activeId != null && activeId.equals(a.id)) {
                activeAcct = a;
                break;
            }
        }

        LinearLayout panel = UiKit.column(ctx);
        panel.setBackground(UiKit.stroked(ctx, colorWithAlpha(p.cardAlt, p.dark ? 0x6B : 0x80),
                activeAcct != null ? p.primary : p.outline, 16f, 1f));

        LinearLayout header = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        header.setPadding(UiKit.dp(ctx, 13), UiKit.dp(ctx, 10), UiKit.dp(ctx, 13), UiKit.dp(ctx, 10));
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(R.drawable.ic_qr_code);
        icon.setColorFilter(activeAcct != null ? p.primary : p.textDim);
        header.addView(icon, new LinearLayout.LayoutParams(UiKit.dp(ctx, 16), UiKit.dp(ctx, 16)));
        TextView title = UiKit.text(ctx,
                activeAcct != null ? "扫码缓存 · " + activeAcct.displayLabel : "扫码缓存",
                13f, activeAcct != null ? p.primary : p.text, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = UiKit.weightedWrap(1f);
        titleLp.leftMargin = UiKit.dp(ctx, 8);
        header.addView(title, titleLp);
        TextView count = UiKit.text(ctx, String.valueOf(savedQrAccounts.size()), 11f, p.textDim, false);
        LinearLayout.LayoutParams countLp = UiKit.wrapWrap();
        countLp.leftMargin = UiKit.dp(ctx, 8);
        countLp.rightMargin = UiKit.dp(ctx, 6);
        header.addView(count, countLp);
        ImageView chevron = new ImageView(ctx);
        chevron.setImageResource(R.drawable.ic_chevron_down);
        chevron.setColorFilter(p.textDim);
        chevron.setRotation(savedQrExpanded ? 180f : 0f);
        header.addView(chevron, new LinearLayout.LayoutParams(UiKit.dp(ctx, 16), UiKit.dp(ctx, 16)));
        header.setOnClickListener(v -> {
            savedQrExpanded = !savedQrExpanded;
            renderSavedQrSection();
        });
        panel.addView(header, UiKit.matchWrap());

        if (savedQrExpanded) {
            View divider = new View(ctx);
            divider.setBackgroundColor(colorWithAlpha(p.outline, 0x99));
            panel.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(ctx, 1))));
            final long nowMs = System.currentTimeMillis();
            final boolean verifyBusy = verifyingChannel != null || verifyingSavedQrId != null;
            for (final SavedQrChannelAccount acct : savedQrAccounts) {
                panel.addView(buildSavedQrRow(acct, activeId, verifyBusy, nowMs), UiKit.matchWrap());
            }
        }
        savedQrBox.addView(panel, UiKit.matchWrap());
    }

    private View buildSavedQrRow(final SavedQrChannelAccount acct, String activeId,
                                 boolean verifyBusy, long nowMs) {
        final Context ctx = getActivity();
        final boolean isCurrent = acct.id != null && acct.id.equals(activeId);
        final boolean isVerifying = acct.id != null && acct.id.equals(verifyingSavedQrId);
        String[] badge = savedQrStatusBadge(acct, nowMs);
        String statusBadge = badge[0];
        boolean expiredBadge = "1".equals(badge[1]);

        LinearLayout row = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(isCurrent
                ? colorWithAlpha(p.primary, p.dark ? 0x29 : 0x17) : Color.TRANSPARENT);
        row.setPadding(UiKit.dp(ctx, 13), UiKit.dp(ctx, 7), UiKit.dp(ctx, 6), UiKit.dp(ctx, 7));
        row.setOnClickListener(v -> {
            String label = acct.displayLabel == null ? "" : acct.displayLabel;
            selectProxyMode(new ProxyTargetMode.SavedQr(acct.id, acct.loginChannel, label));
        });

        TextView check = UiKit.text(ctx, isCurrent ? "✓" : "", 12f, p.primary, true);
        check.setGravity(Gravity.CENTER);
        row.addView(check, new LinearLayout.LayoutParams(UiKit.dp(ctx, 16),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView labelView = UiKit.text(ctx, acct.displayLabel == null ? "" : acct.displayLabel,
                13.5f, isCurrent ? p.primary : p.text, isCurrent);
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(labelView, UiKit.weightedWrap(1f));

        if (!statusBadge.isEmpty()) {
            TextView badgeView = UiKit.text(ctx, statusBadge, 11f,
                    expiredBadge ? p.warn : p.textDim, false);
            LinearLayout.LayoutParams badgeLp = UiKit.wrapWrap();
            badgeLp.leftMargin = UiKit.dp(ctx, 8);
            row.addView(badgeView, badgeLp);
        }

        // 检测并续期
        TextView verify = UiKit.text(ctx, isVerifying ? "…" : "↻", 15f,
                expiredBadge ? p.warn : colorWithAlpha(p.textDim, 0xC7), true);
        verify.setGravity(Gravity.CENTER);
        verify.setContentDescription("检测并续期");
        verify.setAlpha(verifyBusy ? 0.45f : 1f);
        LinearLayout.LayoutParams verifyLp = new LinearLayout.LayoutParams(
                UiKit.dp(ctx, 30), UiKit.dp(ctx, 30));
        verifyLp.leftMargin = UiKit.dp(ctx, 6);
        verify.setOnClickListener(v -> {
            if (verifyingChannel != null || verifyingSavedQrId != null) {
                return;
            }
            verifySavedQrAccount(acct.id);
        });
        row.addView(verify, verifyLp);

        // 移除
        ImageView remove = new ImageView(ctx);
        remove.setImageResource(R.drawable.ic_delete);
        remove.setColorFilter(colorWithAlpha(p.textDim, 0xC7));
        remove.setContentDescription("移除扫码缓存");
        remove.setOnClickListener(v -> confirmRemoveSavedQr(acct));
        row.addView(remove, new LinearLayout.LayoutParams(UiKit.dp(ctx, 28), UiKit.dp(ctx, 28)));
        return row;
    }

    private static String[] savedQrStatusBadge(SavedQrChannelAccount acct, long nowMs) {
        long effectiveExp = Math.max(acct.expiresAt,
                acct.hasRefreshToken ? acct.refreshExpiresAt : 0L);
        if (acct.invalidated) {
            return new String[]{"已失效", "1"};
        }
        if (effectiveExp > 0L) {
            long remainingMs = effectiveExp - nowMs;
            if (remainingMs <= 0L) {
                return new String[]{"已过期", "1"};
            }
            if (remainingMs < 3_600_000L) {
                long mins = Math.max(1L, (remainingMs + 59_999L) / 60_000L);
                return new String[]{"剩" + mins + "分", "0"};
            }
            if (remainingMs < 86_400_000L) {
                return new String[]{"剩" + (remainingMs / 3_600_000L) + "小时", "0"};
            }
            long days = remainingMs / 86_400_000L;
            long hours = (remainingMs % 86_400_000L) / 3_600_000L;
            String text;
            if (days >= 4L) {
                text = "剩" + days + "天";
            } else if (hours > 0L) {
                text = "剩" + days + "天" + hours + "时";
            } else {
                text = "剩" + days + "天";
            }
            return new String[]{text, "0"};
        }
        long ageHours = acct.savedAt > 0L
                ? Math.max(0L, nowMs - acct.savedAt) / 3_600_000L : 0L;
        boolean likelyExpired = acct.savedAt > 0L && ageHours >= 72L;
        String label;
        if (acct.savedAt <= 0L) {
            label = "";
        } else if (likelyExpired) {
            label = "可能已过期";
        } else if (ageHours < 1L) {
            label = "刚刚";
        } else if (ageHours < 24L) {
            label = ageHours + "小时前";
        } else {
            label = (ageHours / 24L) + "天前";
        }
        return new String[]{label, likelyExpired ? "1" : "0"};
    }

    /** 渠道服区块标题行：标题 + 副标题 + 已登数量。 */
    private View channelHeader(int loggedCount) {
        Context ctx = getActivity();
        LinearLayout row = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        LinearLayout left = UiKit.column(ctx);
        left.addView(UiKit.text(ctx, "第三方渠道", 13.5f, p.text, true));
        left.addView(UiKit.text(ctx, "点选渠道卡片登录或切换，启用后扫码自动秒登",
                10.5f, p.textDim, false));
        row.addView(left, UiKit.weightedWrap(1f));
        if (loggedCount > 0) {
            TextView pill = UiKit.chip(ctx, "已登 " + loggedCount, p.success, p.successBg);
            LinearLayout.LayoutParams lp = UiKit.wrapWrap();
            lp.leftMargin = UiKit.dp(ctx, 8);
            row.addView(pill, lp);
        }
        return row;
    }

    /** 渠道卡片品牌强调色（对齐上游 channelVisual）。 */
    private int brandAccent(ChannelType ch) {
        int light;
        int dark;
        switch (ch) {
            case APPLE: light = 0xFF1E293B; dark = 0xFFFFFFFF; break;
            case M4399: light = 0xFF16A34A; dark = 0xFF4ADE80; break;
            case BILIBILI: light = 0xFFFB7299; dark = 0xFFFF85AD; break;
            case HUAWEI: light = 0xFFCF0A2C; dark = 0xFFF87171; break;
            case HONOR: light = 0xFF2563EB; dark = 0xFF60A5FA; break;
            case VIVO: light = 0xFF415FFF; dark = 0xFF818CF8; break;
            case OPPO: light = 0xFF059669; dark = 0xFF34D399; break;
            case MYAPP: light = 0xFF07C160; dark = 0xFF4ADE80; break;
            case MYAPP_QQ: light = 0xFF0EA5E9; dark = 0xFF38BDF8; break;
            case IOS_QQ: light = 0xFF12B7F5; dark = 0xFF38BDF8; break;
            case UC: light = 0xFFEA580C; dark = 0xFFFB923C; break;
            default: light = p.primary; dark = p.primary; break;
        }
        return p.dark ? dark : light;
    }

    /** 渠道品牌标识：4399 / UC 使用整色位图，其余使用着色矢量图标（对齐上游 channelVisual）。 */
    private View brandBadge(Context ctx, ChannelType ch, int sizeDp) {
        int accent = brandAccent(ch);
        boolean fullColor = ch == ChannelType.M4399 || ch == ChannelType.UC;
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(UiKit.solid(ctx,
                fullColor ? p.cardAlt : colorWithAlpha(accent, p.dark ? 0x38 : 0x21), 12f));
        box.setClipToOutline(true);
        ImageView icon = new ImageView(ctx);
        int res = brandDrawable(ch);
        if (res != 0) {
            icon.setImageResource(res);
            if (!fullColor) {
                icon.setColorFilter(accent);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            } else {
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            }
        }
        if (fullColor) {
            box.addView(icon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            int pad = (ch == ChannelType.HONOR || ch == ChannelType.VIVO
                    || ch == ChannelType.OPPO) ? 4 : 7;
            int px = UiKit.dp(ctx, pad);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(px, px, px, px);
            box.addView(icon, lp);
        }
        box.setLayoutParams(new LinearLayout.LayoutParams(
                UiKit.dp(ctx, sizeDp), UiKit.dp(ctx, sizeDp)));
        return box;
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

    /** 3 列网格里的单张渠道卡片。 */
    private View buildChannelTile(final ChannelType ch, ChannelAccountSummary summary,
                                  boolean logged, boolean active, boolean focused) {
        final Context ctx = getActivity();
        int accent = brandAccent(ch);
        int bg = active ? colorWithAlpha(accent, p.dark ? 0x38 : 0x1F)
                : focused ? colorWithAlpha(p.primaryContainer, 0x73)
                : p.cardAlt;
        int border = active ? accent
                : focused ? colorWithAlpha(p.primary, 0xB3)
                : p.outline;
        float stroke = (active || focused) ? 1.5f : 1f;

        FrameLayout tile = new FrameLayout(ctx);
        tile.setBackground(UiKit.stroked(ctx, bg, border, 16f, stroke));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(v -> onChannelTileClick(ch));

        LinearLayout col = UiKit.column(ctx);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 10), UiKit.dp(ctx, 6), UiKit.dp(ctx, 10));
        col.addView(brandBadge(ctx, ch, 40));
        col.addView(UiKit.spacer(ctx, 6));

        TextView name = UiKit.text(ctx, ch.shortName, 12.5f, active ? accent : p.text, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name, UiKit.matchWrap());
        col.addView(UiKit.spacer(ctx, 2));

        String nick = summary == null || summary.nick == null ? "" : summary.nick.trim();
        int accountCount = summary == null || summary.accounts == null ? 0 : summary.accounts.size();
        String statusText = logged
                ? (accountCount > 1 ? accountCount + " 个账号" : (nick.isEmpty() ? "已登录" : nick))
                : "未登录";
        TextView status = UiKit.text(ctx, statusText, 10.5f, logged ? p.success : p.textDim, false);
        status.setGravity(Gravity.CENTER);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(status, UiKit.matchWrap());

        tile.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 右上角状态图标：对齐上游 v2.0.4，已登录统一使用勾选图标
        if (logged) {
            ImageView check = new ImageView(ctx);
            check.setImageResource(R.drawable.ic_check_circle);
            check.setColorFilter(active ? accent : p.success);
            check.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    UiKit.dp(ctx, 16), UiKit.dp(ctx, 16));
            lp.gravity = Gravity.TOP | Gravity.END;
            int m = UiKit.dp(ctx, 4);
            lp.setMargins(0, m, m, 0);
            tile.addView(check, lp);
        }
        return tile;
    }

    /**
     * 对齐上游交互：点一下 → 聚焦该渠道卡片并显示详情条；
     * 再点一下已聚焦的未登录卡片 → 进入该渠道登录；已登录则直接设为当前模式。
     */
    private void onChannelTileClick(ChannelType ch) {
        if (current == null) {
            return;
        }
        boolean alreadyFocused = focusedChannel == ch;
        ChannelAccountSummary summary0 = accounts.get(ch);
        ProxyLog.add("[模式] 点击渠道卡片: " + ch.shortName + "（已聚焦=" + alreadyFocused
                + "，已登录=" + (summary0 != null && summary0.loggedIn) + "）");
        if (!alreadyFocused) {
            expandedAccountsChannel = null;
            expandedSubAccountsChannel = null;
        }
        focusedChannel = ch;
        ChannelAccountSummary summary = accounts.get(ch);
        boolean logged = summary != null && summary.loggedIn;
        if (logged) {
            selectProxyMode(new ProxyTargetMode.Channel(ch));
        } else if (alreadyFocused) {
            startChannelLogin(ch);
        } else {
            renderModes();
        }
    }

    /** 聚焦渠道下方的详情与操作条（对齐上游 ChannelDetailBar）。 */
    private View buildChannelDetailBar(final ChannelType ch, ChannelAccountSummary summary) {
        final Context ctx = getActivity();
        final boolean logged = summary != null && summary.loggedIn;
        final boolean active = proxyMode.isChannel()
                && ((ProxyTargetMode.Channel) proxyMode).channelType == ch;
        final int accent = brandAccent(ch);

        LinearLayout bar = UiKit.column(ctx);
        bar.setBackground(UiKit.stroked(ctx, p.cardAlt,
                active ? colorWithAlpha(accent, 0x8C) : p.outline, 16f, 1f));
        bar.setPadding(UiKit.dp(ctx, 13), UiKit.dp(ctx, 11), UiKit.dp(ctx, 13), UiKit.dp(ctx, 11));

        LinearLayout header = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        header.addView(brandBadge(ctx, ch, 36));
        LinearLayout info = UiKit.column(ctx);
        LinearLayout.LayoutParams infoLp = UiKit.weightedWrap(1f);
        infoLp.leftMargin = UiKit.dp(ctx, 10);

        LinearLayout titleRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(ctx, ch.displayName, 13.5f, p.text, true));
        if (expiredChannels.contains(ch)) {
            TextView expiredPill = UiKit.text(ctx, "已过期", 10f, p.warn, true);
            expiredPill.setBackground(UiKit.solid(ctx, p.warnBg, 8f));
            expiredPill.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 2),
                    UiKit.dp(ctx, 6), UiKit.dp(ctx, 2));
            LinearLayout.LayoutParams epLp = UiKit.wrapWrap();
            epLp.leftMargin = UiKit.dp(ctx, 6);
            titleRow.addView(expiredPill, epLp);
        }
        info.addView(titleRow, UiKit.matchWrap());

        TextView descView = UiKit.text(ctx, ch.description, 11f, p.textDim, false);
        descView.setMaxLines(2);
        descView.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(descView, UiKit.matchWrap());
        header.addView(info, infoLp);
        // 对齐上游 ChannelDetailBar：已登录时标题栏右侧为「启用」（未启用时）+「＋ 添加」紧凑按钮
        if (logged) {
            LinearLayout headerActions = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
            if (!active) {
                TextView enable = UiKit.text(ctx, "启用", 11.5f, p.onPrimary, true);
                enable.setGravity(Gravity.CENTER);
                enable.setSingleLine(true);
                enable.setBackground(UiKit.solid(ctx, p.primary, 10f));
                enable.setPadding(UiKit.dp(ctx, 11), UiKit.dp(ctx, 6),
                        UiKit.dp(ctx, 11), UiKit.dp(ctx, 6));
                enable.setOnClickListener(v -> selectProxyMode(new ProxyTargetMode.Channel(ch)));
                headerActions.addView(enable);
            }
            TextView verify = UiKit.text(ctx, verifyingChannel == ch ? "检测中…" : "刷新凭证",
                    11.5f, p.onPrimaryContainer, true);
            verify.setGravity(Gravity.CENTER);
            verify.setSingleLine(true);
            verify.setEnabled(verifyingChannel == null);
            verify.setBackground(UiKit.solid(ctx, p.primaryContainer, 10f));
            verify.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 6),
                    UiKit.dp(ctx, 10), UiKit.dp(ctx, 6));
            verify.setOnClickListener(v -> verifyChannelSession(ch));
            LinearLayout.LayoutParams verifyLp = UiKit.wrapWrap();
            if (headerActions.getChildCount() > 0) {
                verifyLp.leftMargin = UiKit.dp(ctx, 6);
            }
            headerActions.addView(verify, verifyLp);
            TextView addAccount = UiKit.text(ctx, "＋ 添加", 11.5f, p.onPrimaryContainer, true);
            addAccount.setGravity(Gravity.CENTER);
            addAccount.setSingleLine(true);
            addAccount.setBackground(UiKit.solid(ctx, p.primaryContainer, 10f));
            addAccount.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 6),
                    UiKit.dp(ctx, 10), UiKit.dp(ctx, 6));
            addAccount.setOnClickListener(v -> startChannelLogin(ch));
            LinearLayout.LayoutParams addLp = UiKit.wrapWrap();
            if (headerActions.getChildCount() > 0) {
                addLp.leftMargin = UiKit.dp(ctx, 6);
            }
            headerActions.addView(addAccount, addLp);
            LinearLayout.LayoutParams actLp = UiKit.wrapWrap();
            actLp.leftMargin = UiKit.dp(ctx, 8);
            header.addView(headerActions, actLp);
        }
        bar.addView(header, UiKit.matchWrap());

        // VIVO / OPPO / UC / iOS QQ 多小号切换（默认收起的可展开列表，完整展示长名称；对齐上游 v2.2.3）
        if (logged && summary != null && summary.subAccounts != null && summary.subAccounts.size() > 1) {
            bar.addView(UiKit.spacer(ctx, 9));
            final boolean subsExpanded = expandedSubAccountsChannel == ch;
            LinearLayout subBox = UiKit.column(ctx);
            subBox.setBackground(UiKit.stroked(ctx, p.card,
                    subsExpanded ? colorWithAlpha(accent, 0x8C) : p.outline, 12f, 1f));
            subBox.setClipToOutline(true);

            LinearLayout subToggle = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
            subToggle.setPadding(UiKit.dp(ctx, 11), UiKit.dp(ctx, 8),
                    UiKit.dp(ctx, 11), UiKit.dp(ctx, 8));
            TextView subTitle = UiKit.text(ctx, "小号 (" + summary.subAccounts.size() + ")",
                    12f, p.text, true);
            subToggle.addView(subTitle, UiKit.weightedWrap(1f));
            ImageView subChevron = new ImageView(ctx);
            subChevron.setImageResource(R.drawable.ic_chevron_down);
            subChevron.setColorFilter(p.textDim);
            subChevron.setRotation(subsExpanded ? 180f : 0f);
            subToggle.addView(subChevron, new LinearLayout.LayoutParams(
                    UiKit.dp(ctx, 16), UiKit.dp(ctx, 16)));
            subToggle.setOnClickListener(v -> {
                expandedSubAccountsChannel = subsExpanded ? null : ch;
                renderModes();
            });
            subBox.addView(subToggle, UiKit.matchWrap());

            if (subsExpanded) {
                View subDivider = new View(ctx);
                subDivider.setBackgroundColor(p.outline);
                subBox.addView(subDivider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(ctx, 1))));
                LinearLayout subList = UiKit.column(ctx);
                subList.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 8),
                        UiKit.dp(ctx, 10), UiKit.dp(ctx, 8));
                for (final ChannelSubAccount sub : summary.subAccounts) {
                    boolean currentSub = sub.id != null && sub.id.equals(summary.selectedSubId);
                    TextView subChip = UiKit.text(ctx, sub.label == null ? "" : sub.label,
                            11f, currentSub ? Color.WHITE : p.text, true);
                    subChip.setBackground(currentSub
                            ? UiKit.solid(ctx, accent, 8f)
                            : UiKit.stroked(ctx,
                            colorWithAlpha(p.primary, p.dark ? 0x1F : 0x0F),
                            colorWithAlpha(p.primary, p.dark ? 0x40 : 0x24), 8f, 1f));
                    subChip.setPadding(UiKit.dp(ctx, 9), UiKit.dp(ctx, 7),
                            UiKit.dp(ctx, 9), UiKit.dp(ctx, 7));
                    subChip.setOnClickListener(v -> selectSubAccount(ch, sub.id));
                    LinearLayout.LayoutParams subLp = UiKit.matchWrap();
                    subLp.bottomMargin = UiKit.dp(ctx, 6);
                    subList.addView(subChip, subLp);
                }
                subBox.addView(subList, UiKit.matchWrap());
            }
            bar.addView(subBox, UiKit.matchWrap());
        }

        // 多账号列表：对齐上游的可展开卡片（默认收起），摘要行显示当前账号 + 数量 + 箭头，
        // 展开后每行只保留勾选、昵称与垃圾桶图标，点击行切换账号
        final List<ChannelAccountEntry> savedAccounts = summary == null || summary.accounts == null
                ? new ArrayList<ChannelAccountEntry>() : summary.accounts;
        if (logged && !savedAccounts.isEmpty()) {
            bar.addView(UiKit.spacer(ctx, 9));
            final boolean expanded = expandedAccountsChannel == ch;

            // 当前生效账号（摘要行标题）
            String activeName = "";
            for (ChannelAccountEntry entry : savedAccounts) {
                if (entry.key != null && entry.key.equals(summary.activeKey)) {
                    activeName = accountDisplayName(entry);
                    break;
                }
            }
            if (activeName.isEmpty()) {
                activeName = summary.nick == null ? "" : summary.nick.trim();
            }
            if (activeName.isEmpty()) {
                activeName = summary.uid == null ? "" : summary.uid.trim();
            }
            if (activeName.isEmpty()) {
                activeName = "已登录";
            }

            // 重名账号追加尾号，避免列表里无法区分（对齐上游）
            Map<String, Integer> nameCounts = new HashMap<>();
            for (ChannelAccountEntry entry : savedAccounts) {
                String n = accountDisplayName(entry);
                Integer c = nameCounts.get(n);
                nameCounts.put(n, c == null ? 1 : c + 1);
            }

            LinearLayout selector = UiKit.column(ctx);
            selector.setBackground(UiKit.stroked(ctx, p.card,
                    expanded ? colorWithAlpha(accent, 0x8C) : p.outline, 12f, 1f));
            selector.setClipToOutline(true);

            LinearLayout summaryRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
            summaryRow.setPadding(UiKit.dp(ctx, 11), UiKit.dp(ctx, 9),
                    UiKit.dp(ctx, 11), UiKit.dp(ctx, 9));
            summaryRow.setClickable(true);
            summaryRow.setOnClickListener(v -> {
                expandedAccountsChannel = expanded ? null : ch;
                renderModes();
            });
            ImageView checkCircle = new ImageView(ctx);
            checkCircle.setImageResource(R.drawable.ic_check_circle);
            checkCircle.setColorFilter(accent);
            summaryRow.addView(checkCircle, new LinearLayout.LayoutParams(
                    UiKit.dp(ctx, 16), UiKit.dp(ctx, 16)));
            TextView activeView = UiKit.text(ctx, activeName, 13f, p.text, true);
            activeView.setSingleLine(true);
            activeView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams activeLp = UiKit.weightedWrap(1f);
            activeLp.leftMargin = UiKit.dp(ctx, 8);
            summaryRow.addView(activeView, activeLp);
            if (savedAccounts.size() > 1) {
                TextView countView = UiKit.text(ctx, String.valueOf(savedAccounts.size()),
                        11f, p.textDim, false);
                LinearLayout.LayoutParams countLp = UiKit.wrapWrap();
                countLp.leftMargin = UiKit.dp(ctx, 6);
                summaryRow.addView(countView, countLp);
            }
            ImageView chevron = new ImageView(ctx);
            chevron.setImageResource(R.drawable.ic_chevron_down);
            chevron.setColorFilter(p.textDim);
            chevron.setRotation(expanded ? 180f : 0f);
            LinearLayout.LayoutParams chevronLp = new LinearLayout.LayoutParams(
                    UiKit.dp(ctx, 16), UiKit.dp(ctx, 16));
            chevronLp.leftMargin = UiKit.dp(ctx, 6);
            summaryRow.addView(chevron, chevronLp);
            selector.addView(summaryRow, UiKit.matchWrap());

            if (expanded) {
                View topDivider = new View(ctx);
                topDivider.setBackgroundColor(p.outline);
                selector.addView(topDivider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(ctx, 1))));
                for (int i = 0; i < savedAccounts.size(); i++) {
                    final ChannelAccountEntry entry = savedAccounts.get(i);
                    final boolean current = entry.key != null && entry.key.equals(summary.activeKey);
                    final String rawName = accountDisplayName(entry);
                    String rowName = rawName;
                    Integer dup = nameCounts.get(rawName);
                    if (dup != null && dup > 1) {
                        String tailSource = entry.uid == null || entry.uid.trim().isEmpty()
                                ? entry.key : entry.uid.trim();
                        if (tailSource != null && tailSource.length() >= 4) {
                            rowName = rawName + " (…" + tailSource.substring(tailSource.length() - 4) + ")";
                        }
                    }
                    final String displayName = rawName;

                    LinearLayout accountRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
                    accountRow.setMinimumHeight(UiKit.dp(ctx, 40));
                    accountRow.setPadding(UiKit.dp(ctx, 11), UiKit.dp(ctx, 6),
                            UiKit.dp(ctx, 6), UiKit.dp(ctx, 6));
                    if (current) {
                        accountRow.setBackground(UiKit.solid(ctx,
                                colorWithAlpha(accent, p.dark ? 0x24 : 0x14), 0f));
                    }
                    accountRow.setClickable(true);
                    accountRow.setOnClickListener(v -> {
                        if (current) {
                            expandedAccountsChannel = null;
                            renderModes();
                        } else {
                            switchChannelAccount(ch, entry.key);
                        }
                    });

                    if (current) {
                        ImageView check = new ImageView(ctx);
                        check.setImageResource(R.drawable.ic_check);
                        check.setColorFilter(accent);
                        accountRow.addView(check, new LinearLayout.LayoutParams(
                                UiKit.dp(ctx, 14), UiKit.dp(ctx, 14)));
                    } else {
                        View placeholder = new View(ctx);
                        accountRow.addView(placeholder, new LinearLayout.LayoutParams(
                                UiKit.dp(ctx, 14), UiKit.dp(ctx, 14)));
                    }
                    TextView nameView = UiKit.text(ctx, rowName, 13f,
                            current ? accent : p.text, current);
                    nameView.setSingleLine(true);
                    nameView.setEllipsize(TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams nameLp = UiKit.weightedWrap(1f);
                    nameLp.leftMargin = UiKit.dp(ctx, 8);
                    accountRow.addView(nameView, nameLp);

                    ImageView delete = new ImageView(ctx);
                    delete.setImageResource(R.drawable.ic_delete);
                    delete.setColorFilter(colorWithAlpha(p.textDim, 0xCC));
                    delete.setContentDescription("移除账号");
                    delete.setPadding(UiKit.dp(ctx, 7), UiKit.dp(ctx, 7),
                            UiKit.dp(ctx, 7), UiKit.dp(ctx, 7));
                    delete.setClickable(true);
                    delete.setOnClickListener(v -> removeChannelAccount(ch, entry.key, displayName));
                    accountRow.addView(delete, new LinearLayout.LayoutParams(
                            UiKit.dp(ctx, 30), UiKit.dp(ctx, 30)));

                    selector.addView(accountRow, UiKit.matchWrap());
                    if (i < savedAccounts.size() - 1) {
                        View divider = new View(ctx);
                        divider.setBackgroundColor(p.outline);
                        selector.addView(divider, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.dp(ctx, 1))));
                    }
                }
            }
            bar.addView(selector, UiKit.matchWrap());
        }

        // 未登录时仍在底部提供「立即登录」；已登录的启用 / 添加操作在标题栏右侧
        if (!logged) {
            bar.addView(UiKit.spacer(ctx, 9));
            LinearLayout actions = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
            addActionButton(actions, "立即登录", p.primaryContainer, p.onPrimaryContainer, true,
                    v -> startChannelLogin(ch));
            bar.addView(actions, UiKit.matchWrap());
        }
        return bar;
    }

    private static String accountDisplayName(ChannelAccountEntry entry) {
        if (entry == null) {
            return "已登录";
        }
        String nick = entry.nick == null ? "" : entry.nick.trim();
        if (!nick.isEmpty()) {
            return nick;
        }
        String uid = entry.uid == null ? "" : entry.uid.trim();
        if (!uid.isEmpty()) {
            return uid;
        }
        return "已登录";
    }

    private void addActionButton(LinearLayout parent, String label, int bg, int fg,
                                 boolean filled, View.OnClickListener listener) {
        Context ctx = getActivity();
        TextView button = UiKit.text(ctx, label, 12f, fg, true);
        button.setGravity(Gravity.CENTER);
        if (filled) {
            button.setBackground(UiKit.solid(ctx, bg, 11f));
            button.setPadding(UiKit.dp(ctx, 13), UiKit.dp(ctx, 8),
                    UiKit.dp(ctx, 13), UiKit.dp(ctx, 8));
        } else {
            button.setPadding(UiKit.dp(ctx, 8), UiKit.dp(ctx, 8),
                    UiKit.dp(ctx, 8), UiKit.dp(ctx, 8));
        }
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = UiKit.wrapWrap();
        if (parent.getChildCount() > 0) lp.leftMargin = UiKit.dp(ctx, 8);
        parent.addView(button, lp);
    }

    private String resolveCurrentGameKey() {
        if (current == null) {
            return null;
        }
        String gameKey = currentGameKey;
        if (gameKey == null || gameKey.isEmpty()) {
            gameKey = GameChannelCatalog.resolveGameIdForPackage(getActivity(),
                    current.packageName(), inspection == null ? null : inspection.detectedGameId);
            currentGameKey = gameKey;
        }
        return gameKey;
    }

    /** 实网检测并刷新渠道凭证（上游 v2.2.2 verifyChannelSession）。 */
    private void verifyChannelSession(final ChannelType ch) {
        if (verifyingChannel != null || current == null) return;
        final String pkg = current.packageName();
        final String gameKey = resolveCurrentGameKey();
        final String detected = inspection == null ? null : inspection.detectedGameId;
        final ChannelAccountSummary summary = accounts.get(ch);
        if (gameKey == null || gameKey.isEmpty() || summary == null || !summary.loggedIn) {
            showMessage("「" + ch.shortName + "」尚未登录。", StatusTone.WARNING);
            return;
        }
        final ChannelConfig config = GameChannelCatalog.resolveConfig(
                getActivity(), pkg, detected, ch);
        if (config == null || !config.isConfigured()) {
            showMessage("当前游戏缺少「" + ch.displayName + "」参数配置。", StatusTone.WARNING);
            return;
        }
        verifyingChannel = ch;
        renderModes();
        showMessage("正在检测并刷新「" + ch.shortName + "」凭证...", StatusTone.NEUTRAL);
        final Context appCtx = getActivity().getApplicationContext();
        final String expectedActiveKey = summary.activeKey;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ChannelVerifyResult result =
                        ChannelSessionManager.verifySession(appCtx, gameKey, config);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        verifyingChannel = null;
                        if (current == null || !pkg.equals(current.packageName())) return;
                        refreshAccountStatus();
                        ChannelAccountSummary latest = accounts.get(ch);
                        if (latest == null || !latest.loggedIn
                                || (expectedActiveKey != null
                                    && !expectedActiveKey.equals(latest.activeKey))) {
                            renderModes();
                            return;
                        }
                        switch (result.kind) {
                            case VALID:
                                expiredChannels.remove(ch);
                                renderModes();
                                renderStatus();
                                ActiveProxyTarget target = buildActiveProxyTarget();
                                if (target != null) {
                                    MpayProxyService.updateTargetIfRunning(getActivity(), target);
                                }
                                String label = result.nick == null || result.nick.isEmpty()
                                        ? latest.nick : result.nick;
                                String suffix = label == null || label.isEmpty() ? "" : "（" + label + "）";
                                String msg = latest.subAccounts != null && !latest.subAccounts.isEmpty()
                                        ? "「" + ch.shortName + "」" + suffix + " 凭证有效，已同步 "
                                            + latest.subAccounts.size() + " 个小号。"
                                        : "「" + ch.shortName + "」" + suffix + " 凭证有效，已自动续期。";
                                showMessage(msg, StatusTone.SUCCESS);
                                break;
                            case EXPIRED:
                                expiredChannels.add(ch);
                                renderModes();
                                showMessage("「" + ch.shortName + "」"
                                        + (result.message == null ? "凭证已过期" : result.message)
                                        + "，请重新登录。", StatusTone.WARNING);
                                break;
                            default:
                                renderModes();
                                showMessage("「" + ch.shortName + "」检测失败："
                                        + (result.message == null ? "网络异常" : result.message),
                                        StatusTone.WARNING);
                                break;
                        }
                    }
                });
            }
        }, "VerifyChannel").start();
    }

    /** 多账号模式：切换当前生效账号（点击账号条）。 */
    private void switchChannelAccount(final ChannelType ch, final String accountKey) {
        if (current == null || accountKey == null) {
            return;
        }
        String gameKey = resolveCurrentGameKey();
        if (gameKey == null || gameKey.isEmpty()) {
            return;
        }
        if (!ChannelStore.setActiveAccount(getActivity(), gameKey, ch, accountKey)) {
            ProxyLog.add("[账号] 切换生效账号失败: " + ch.shortName + " -> " + accountKey);
            showMessage("切换账号失败，请重新选择该账号。", StatusTone.WARNING);
            return;
        }
        expandedAccountsChannel = null;
        expiredChannels.remove(ch);
        refreshAccountStatus();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
        }
        ChannelAccountSummary summary = accounts.get(ch);
        String nick = summary == null || summary.nick == null ? "" : summary.nick.trim();
        ProxyLog.add("[账号] 切换生效账号: " + ch.shortName + " -> " + accountKey
                + "（" + (nick.isEmpty() ? "已登录" : nick) + "）");
        showMessage("已切换为 " + ch.shortName + " 账号「" + (nick.isEmpty() ? "已登录" : nick)
                + "」；重进游戏或重新扫码登录后生效。", StatusTone.SUCCESS);
    }

    /** 多账号模式：清除单个账号；若已无剩余账号且当前模式正是该渠道则回退到安卓官服。 */
    private void removeChannelAccount(ChannelType ch, String accountKey, String displayName) {
        if (current == null) {
            return;
        }
        String gameKey = resolveCurrentGameKey();
        if (gameKey == null || gameKey.isEmpty()) {
            return;
        }
        boolean remaining = ChannelStore.removeAccount(getActivity(), gameKey, ch, accountKey);
        ProxyLog.add("[账号] 移除账号: " + ch.shortName + " / " + displayName + "（key=" + accountKey
                + "），剩余=" + (remaining ? "有其他账号" : "无"));
        if (!remaining) {
            expandedAccountsChannel = null;
        }
        if (!remaining && proxyMode.isChannel() && ((ProxyTargetMode.Channel) proxyMode).channelType == ch) {
            proxyMode = ProxyTargetMode.OFFICIAL_ANDROID;
            prefs.edit().putString(PREFIX_MODE + current.packageName(), proxyMode.id()).apply();
        }
        refreshAccountStatus();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
        }
        if (remaining) {
            showMessage("已删除 " + ch.shortName + " 账号「" + displayName + "」，其余账号仍保留。",
                    StatusTone.NEUTRAL);
        } else {
            showMessage("已清除「" + ch.displayName + "」登录凭据。", StatusTone.NEUTRAL);
        }
    }

    /** 切换 VIVO / OPPO 小号（对齐上游）。 */
    private void selectSubAccount(final ChannelType ch, final String subId) {
        if (current == null || subId == null) {
            return;
        }
        final String pkg = current.packageName();
        final String gameKey = currentGameKey;
        final String detected = inspection == null ? null : inspection.detectedGameId;
        final Context appCtx = getActivity().getApplicationContext();
        final ChannelConfig config = (ch == ChannelType.VIVO || ch == ChannelType.UC)
                ? GameChannelCatalog.resolveConfig(appCtx, pkg, detected, ch) : null;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    if (ch == ChannelType.OPPO) {
                        ok = OppoChannelProvider.selectSubAccount(appCtx, gameKey, subId);
                    } else if (ch == ChannelType.VIVO && config != null) {
                        ok = VivoChannelProvider.selectSubAccount(appCtx, gameKey, config, subId);
                    } else if (ch == ChannelType.UC && config != null) {
                        String switchedUid = UcChannelProvider.switchSubAccount(
                                appCtx, gameKey, config, subId);
                        ok = switchedUid != null && !switchedUid.trim().isEmpty();
                    }
                } catch (Throwable ignored) {
                }
                final boolean success = ok;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (current == null || !pkg.equals(current.packageName())) {
                            return;
                        }
                        refreshAccountStatus();
                        renderModes();
                        renderStatus();
                        ActiveProxyTarget target = buildActiveProxyTarget();
                        if (target != null) {
                            MpayProxyService.updateTargetIfRunning(getActivity(), target);
                        }
                        if (success) {
                            ProxyLog.add("[账号] 切换小号成功: " + ch.shortName + " -> " + subId);
                            showMessage("已切换 " + ch.shortName + " 小号，重新冷启或点扫码登录生效。",
                                    StatusTone.SUCCESS);
                        } else {
                            ProxyLog.add("[账号] 切换小号失败: " + ch.shortName + " -> " + subId);
                            showMessage("切换 " + ch.shortName + " 小号失败，请重新登录 " + ch.shortName + " 账号。",
                                    StatusTone.WARNING);
                        }
                    }
                });
            }
        }, "ChannelSubSwitch").start();
    }

    /** 官服模式并排选择卡（安卓官服 / iOS 官服）。 */
    private View buildOfficialTile(String title, String mark, boolean androidStyle,
                                   final ProxyTargetMode mode, boolean active) {
        final Context ctx = getActivity();
        LinearLayout tile = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        tile.setBackground(UiKit.stroked(ctx,
                active ? p.primaryContainer : p.cardAlt,
                active ? p.primary : p.outline, 16f, active ? 1.5f : 1f));
        tile.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        tile.setClickable(true);
        tile.setOnClickListener(v -> selectProxyMode(mode));

        int iconFg;
        int iconBg;
        if (androidStyle) {
            iconFg = p.dark ? 0xFF4ADE80 : 0xFF16A34A;
            iconBg = p.dark ? 0xFF163827 : 0xFFDCFCE7;
        } else {
            iconFg = p.dark ? 0xFFE2E8F0 : 0xFF1E293B;
            iconBg = p.dark ? 0xFF28354D : 0xFFE9EDF4;
        }
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(androidStyle ? R.drawable.ic_brand_android : R.drawable.ic_brand_apple);
        icon.setColorFilter(iconFg);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setBackground(UiKit.solid(ctx, iconBg, 11f));
        int iconPad = UiKit.dp(ctx, 8);
        icon.setPadding(iconPad, iconPad, iconPad, iconPad);
        tile.addView(icon, new LinearLayout.LayoutParams(
                UiKit.dp(ctx, 34), UiKit.dp(ctx, 34)));

        TextView label = UiKit.text(ctx, title, 13f, active ? p.primary : p.text, true);
        label.setSingleLine(true);
        LinearLayout.LayoutParams lp = UiKit.weightedWrap(1f);
        lp.leftMargin = UiKit.dp(ctx, 10);
        tile.addView(label, lp);
        return tile;
    }

    /** 更新「记住账号」显隐与「当前模式」提示条（对齐上游 v2.0.2）。 */
    private void renderRememberAndModeHint() {
        if (currentModeView == null) {
            return;
        }
        Context ctx = getActivity();
        ChannelType selected = selectedChannel();
        if (rememberRow != null) {
            rememberRow.setVisibility(selected == null || selected.isOfficialIosChannel()
                    ? View.VISIBLE : View.GONE);
        }
        if (proxyPersistToggle != null) {
            proxyPersistToggle.setChecked(proxyQrPersist);
        }
        boolean armed = false;
        ProxyTargetMode.SavedQr savedQrMode = proxyMode instanceof ProxyTargetMode.SavedQr
                ? (ProxyTargetMode.SavedQr) proxyMode : null;
        if (selected != null) {
            ChannelAccountSummary summary = accounts.get(selected);
            armed = summary != null && summary.loggedIn;
        } else if (savedQrMode != null) {
            armed = true;
        }
        String text;
        if (selected != null && armed) {
            text = "当前模式：" + selected.displayName + "（游戏内点「扫码登录」自动登录）";
        } else if (selected != null) {
            text = "已选「" + selected.displayName + "」，请先在下方登录账号。";
        } else if (savedQrMode != null) {
            text = savedQrMode.label + "（游戏内点「扫码登录」自动登录）";
        } else if (proxyMode == ProxyTargetMode.OFFICIAL_IOS) {
            text = "当前模式：iOS 官服";
        } else {
            text = "当前模式：安卓官服";
        }
        currentModeView.setText(text);
        int hintFg = armed ? p.success : p.textDim;
        int hintIcon = armed ? p.success : p.primary;
        currentModeView.setTextColor(hintFg);
        currentModeView.setCompoundDrawablePadding(UiKit.dp(ctx, 8));
        currentModeView.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_qr_code, 0, 0, 0);
        currentModeView.setCompoundDrawableTintList(ColorStateList.valueOf(hintIcon));
        currentModeView.setBackground(UiKit.stroked(ctx,
                armed ? p.successBg : p.cardAlt,
                armed ? colorWithAlpha(p.success, 0x59) : p.outline, 13f, 1f));
        currentModeView.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 9),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 9));
    }

    private void renderStatus() {
        ProxyRuntimeState state = MpayProxyService.getRuntimeState();
        boolean running = state != null && state.running;
        if (runtimePill != null) {
            runtimePill.setText(running ? ":" + state.port : "未启动");
            runtimePill.setTextColor(running ? p.success : p.textDim);
            runtimePill.setBackground(UiKit.solid(getActivity(),
                    running ? p.successBg : p.cardAlt, 10f));
            Drawable stateIcon = getActivity().getResources().getDrawable(
                    running ? R.drawable.ic_bolt : R.drawable.ic_stop_circle,
                    getActivity().getTheme());
            if (stateIcon != null) {
                stateIcon.setTint(running ? p.success : p.textDim);
                runtimePill.setCompoundDrawablesWithIntrinsicBounds(stateIcon, null, null, null);
                runtimePill.setCompoundDrawablePadding(UiKit.dp(getActivity(), 4));
            }
        }
        if (mainAction != null) {
            String label;
            if (current == null) {
                label = "先选择目标游戏";
            } else if (running) {
                label = "冷启并进入游戏";
            } else {
                label = "启动代理并冷启游戏";
            }
            mainAction.setText("▶  " + label);
        }
        if (forceStopAction != null) {
            boolean enabled = current != null;
            forceStopAction.setEnabled(enabled);
            forceStopAction.setAlpha(enabled ? 1f : 0.45f);
        }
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
        notifyHostGameCard();
    }

    private void renderLogs() {
        if (logView == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : ProxyLog.entries()) {
            sb.append(line).append('\n');
        }
        if (sb.length() == 0) {
            logView.setText("暂无日志，启动代理并冷启目标游戏后将在此显示请求转发与改写状态。");
            logView.setTextColor(p.textDim);
        } else {
            logView.setText(sb.toString());
            logView.setTextColor(p.text);
        }
        logScroll.post(() -> logScroll.scrollTo(0, logView.getMeasuredHeight()));
    }

    private void showMessage(String text, StatusTone resultTone) {
        message = text;
        tone = resultTone;
        renderBanner();
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).showStatusToast(text, resultTone);
        }
    }

    private void toast(String text) {
        Toast.makeText(getActivity(), text, Toast.LENGTH_SHORT).show();
    }

    // ==================================================================
    // 游戏 / 应用列表
    private void restoreRememberedMode() {
        if (current == null) {
            return;
        }
        savedQrAccounts.clear();
        savedQrAccounts.addAll(ChannelStore.listSavedQrAccounts(getActivity(),
                GameChannelCatalog.resolveGameIdForPackage(getActivity(),
                        current.packageName(), inspection == null ? null : inspection.detectedGameId)));
        String id = prefs.getString(PREFIX_MODE + current.packageName(), null);
        proxyMode = ProxyTargetMode.fromId(id, savedQrAccounts);
        focusedChannel = selectedChannel();
    }

    private ChannelType selectedChannel() {
        if (proxyMode != null && proxyMode.isChannel()) {
            return ((ProxyTargetMode.Channel) proxyMode).channelType;
        }
        return null;
    }

    /** 后台检测深链 / gameId，并同步渠道支持列表与登录状态。 */
    private void loadInspection() {
        if (current == null) {
            return;
        }
        final String pkg = current.packageName();
        final Context appCtx = getActivity().getApplicationContext();
        inspecting = true;
        ProxyLog.add("[检测] 开始检测「" + current.label() + "」(" + pkg + ")");
        showMessage("正在检测「" + current.label() + "」的深链与渠道…", StatusTone.NEUTRAL);
        renderModes();
        notifyHostGameCard();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final GameProxyInspection result = AppManifestInspector.inspect(appCtx, pkg);
                    final String detected = result != null ? result.detectedGameId : null;
                    final String gameKey = GameChannelCatalog.resolveGameIdForPackage(appCtx, pkg, detected);
                    final Set<ChannelType> channels =
                            GameChannelCatalog.supportedChannelsFor(appCtx, pkg, detected);
                    final Map<ChannelType, ChannelAccountSummary> summaries = new HashMap<>();
                    for (ChannelType ch : channels) {
                        summaries.put(ch, ChannelStore.summarizeAccount(appCtx, gameKey, ch));
                    }
                    final List<SavedQrChannelAccount> savedQr =
                            ChannelStore.listSavedQrAccounts(appCtx, gameKey);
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
                            savedQrAccounts.clear();
                            savedQrAccounts.addAll(savedQr);
                            if (proxyMode instanceof ProxyTargetMode.SavedQr) {
                                ProxyTargetMode.SavedQr cur = (ProxyTargetMode.SavedQr) proxyMode;
                                SavedQrChannelAccount match = null;
                                for (SavedQrChannelAccount a : savedQr) {
                                    if (a.id.equals(cur.recordId)) {
                                        match = a;
                                        break;
                                    }
                                }
                                if (match != null) {
                                    proxyMode = new ProxyTargetMode.SavedQr(
                                            match.id, match.loginChannel, match.displayLabel);
                                } else {
                                    proxyMode = ProxyTargetMode.OFFICIAL_ANDROID;
                                    prefs.edit().putString(PREFIX_MODE + pkg,
                                            proxyMode.id()).apply();
                                }
                            }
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
                            int uriCount = uris == null ? 0 : uris.size();
                            ProxyLog.add("[检测]   深链组件: " + activity + "；候选深链 " + uriCount + " 条");
                            if (uris != null && !uris.isEmpty()) {
                                ProxyLog.add("[检测]   候选深链: "
                                        + android.text.TextUtils.join(" | ", uris));
                            }
                            ProxyLog.add("[检测]   判定: " + (uri != null && !uri.trim().isEmpty()
                                    ? "支持代理启动，首选深链=" + uri
                                    : "无可用深链，不支持代理启动（可改用经典模式）"));
                            if (uri != null && !uri.trim().isEmpty()) {
                                showMessage("选择官服或渠道服模式，强停「" + current.label()
                                        + "」后点「启动代理并冷启游戏」。", StatusTone.NEUTRAL);
                            } else {
                                showMessage("未检测到「" + current.label()
                                        + "」的深链，暂不支持代理模式，可改用经典模式。",
                                        StatusTone.WARNING);
                            }
                            notifyHostGameCard();
                        }
                    });
                } catch (final Throwable t) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (current == null || !pkg.equals(current.packageName())) {
                                return;
                            }
                            inspection = new GameProxyInspection(pkg);
                            inspecting = false;
                            renderModes();
                            ProxyLog.add("[检测] 失败: " + current.label() + " / " + textOf(t));
                            showMessage("检测「" + current.label() + "」深链失败：" + textOf(t),
                                    StatusTone.ERROR);
                            notifyHostGameCard();
                        }
                    });
                }
            }
        }, "ProxyInspect").start();
    }

    private void refreshAccountStatus() {
        if (current == null || inspection == null) {
            return;
        }
        String gameKey = GameChannelCatalog.resolveGameIdForPackage(
                getActivity(), current.packageName(), inspection.detectedGameId);
        currentGameKey = gameKey;
        for (ChannelType ch : supportedChannels) {
            accounts.put(ch, ChannelStore.summarizeAccount(getActivity(), gameKey, ch));
        }
        savedQrAccounts.clear();
        savedQrAccounts.addAll(ChannelStore.listSavedQrAccounts(getActivity(), gameKey));
    }

    // ==================================================================
    // 模式 / 渠道登录
    // ==================================================================

    private void selectProxyMode(ProxyTargetMode mode) {
        if (current == null) {
            showMessage("请先选择目标网易游戏。", StatusTone.WARNING);
            return;
        }
        if (mode.isChannel()) {
            ChannelType ch = ((ProxyTargetMode.Channel) mode).channelType;
            focusedChannel = ch;
            ChannelAccountSummary summary = accounts.get(ch);
            if (summary == null || !summary.loggedIn) {
                ProxyLog.add("[模式] 选择渠道 " + ch.shortName + " 尚未登录，进入登录流程");
                startChannelLogin(ch);
                return;
            }
        }
        proxyMode = mode;
        ProxyLog.add("[模式] 切换为「" + mode.displayName() + "」");
        prefs.edit().putString(PREFIX_MODE + current.packageName(), mode.id()).apply();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
        }
        if (mode instanceof ProxyTargetMode.SavedQr) {
            String label = ((ProxyTargetMode.SavedQr) mode).label;
            ProxyRuntimeState state = MpayProxyService.getRuntimeState();
            boolean running = state != null && state.running;
            String hint = running
                    ? "已切换为「" + label + "」：回游戏点「扫码登录」即可免扫码直进（如已过期请切回官服重扫）。"
                    : "已切换为「" + label + "」，冷启游戏后点「扫码登录」即可免扫码直进。";
            showMessage(hint, StatusTone.SUCCESS);
            return;
        }
        showMessage("已切换为「" + mode.displayName() + "」模式；强停目标游戏后冷启即可生效。",
                StatusTone.SUCCESS);
    }

    /** 实网检测并滚动续期扫码缓存账号（上游 v2.2.5 verifySavedQrAccount）。 */
    private void verifySavedQrAccount(final String recordId) {
        if (verifyingChannel != null || verifyingSavedQrId != null) {
            return;
        }
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        final String pkg = current.packageName();
        SavedQrChannelAccount target = null;
        for (SavedQrChannelAccount a : savedQrAccounts) {
            if (a.id.equals(recordId)) {
                target = a;
                break;
            }
        }
        if (target == null) {
            return;
        }
        final String gameKey = resolveCurrentGameKey();
        if (gameKey == null || gameKey.isEmpty()) {
            return;
        }
        final SavedQrChannelAccount targetAcct = target;
        verifyingSavedQrId = recordId;
        renderModes();
        showMessage("正在检测并续期「" + target.displayLabel + "」...", StatusTone.NEUTRAL);
        final Context appCtx = getActivity().getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ChannelVerifyResult result = SavedQrRenewal.verifyAndRefresh(
                        appCtx, pkg, gameKey, recordId);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        verifyingSavedQrId = null;
                        if (current == null || !pkg.equals(current.packageName())) {
                            return;
                        }
                        refreshAccountStatus();
                        renderModes();
                        String label = targetAcct.displayLabel;
                        if (result == null) {
                            showMessage("「" + label + "」检测失败。", StatusTone.WARNING);
                            return;
                        }
                        switch (result.kind) {
                            case VALID:
                                ActiveProxyTarget target = buildActiveProxyTarget();
                                if (target != null) {
                                    MpayProxyService.updateTargetIfRunning(getActivity(), target);
                                }
                                showMessage("「" + label + "」凭证有效，已滚动续期。",
                                        StatusTone.SUCCESS);
                                break;
                            case EXPIRED:
                                showMessage("「" + label + "」"
                                        + (result.message == null ? "凭证已过期" : result.message)
                                        + "。", StatusTone.WARNING);
                                break;
                            default:
                                showMessage("「" + label + "」检测失败："
                                        + (result.message == null ? "网络异常" : result.message)
                                        + "。", StatusTone.WARNING);
                                break;
                        }
                    }
                });
            }
        }, "VerifySavedQr").start();
    }

    /** 移除扫码缓存（上游 v2.2.5 removeSavedQrAccount）。 */
    private void removeSavedQrAccount(final String recordId) {
        if (current == null) {
            return;
        }
        final String gameKey = resolveCurrentGameKey();
        if (gameKey == null || gameKey.isEmpty()) {
            return;
        }
        boolean removed = ChannelStore.removeSavedQrAccount(getActivity(), gameKey, recordId);
        if (!removed) {
            return;
        }
        if (proxyMode instanceof ProxyTargetMode.SavedQr
                && recordId.equals(((ProxyTargetMode.SavedQr) proxyMode).recordId)) {
            proxyMode = ProxyTargetMode.OFFICIAL_ANDROID;
            prefs.edit().putString(PREFIX_MODE + current.packageName(), proxyMode.id()).apply();
        }
        refreshAccountStatus();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
        }
        showMessage("已移除该条扫码缓存。", StatusTone.NEUTRAL);
    }

    private void confirmRemoveSavedQr(final SavedQrChannelAccount acct) {
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || acct == null) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("移除扫码缓存")
                .setMessage("确定移除「" + acct.displayLabel + "」吗？移除后如需登录该渠道需重新扫码。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", (d, w) -> removeSavedQrAccount(acct.id))
                .show();
    }

    private void startChannelLogin(ChannelType channel) {
        if (current == null) {
            showMessage("请先选择目标网易游戏。", StatusTone.WARNING);
            return;
        }
        String pkg = current.packageName();
        String detected = inspection == null ? null : inspection.detectedGameId;
        ChannelConfig config = GameChannelCatalog.resolveConfig(getActivity(), pkg, detected, channel);
        if (config == null || !config.isConfigured()) {
            ProxyLog.add("[登录] " + channel.shortName + " 未配置/不支持，无法开始登录");
            showMessage("当前游戏暂不支持『" + channel.displayName + "』。", StatusTone.WARNING);
            return;
        }
        ProxyLog.add("[登录] 开始渠道登录: " + channel.shortName + "（方式=" + channel.authKind + "）");
        switch (channel.authKind) {
            case WEBVIEW:
                webLoginChannel = channel;
                webLoginGameKey = currentGameKey;
                ProxyLog.add("[登录] 打开内置网页登录页: " + channel.shortName);
                try {
                    getActivity().startActivityForResult(
                            ChannelWebLoginActivity.createIntent(getActivity(), channel, pkg, detected),
                            REQ_WEB_LOGIN);
                } catch (Throwable t) {
                    ProxyLog.add("[登录] 打开登录页失败: " + channel.shortName + " / " + textOf(t));
                    showMessage("打开登录页失败：" + textOf(t), StatusTone.ERROR);
                }
                break;
            case QR_TEXT:
            case QR_WEB:
            case QR_IMAGE:
                ProxyLog.add("[登录] 打开扫码登录弹窗: " + channel.shortName);
                showQrLoginDialog(channel, config);
                break;
            case SMS:
                ProxyLog.add("[登录] 打开短信登录弹窗: " + channel.shortName);
                showSmsLoginDialog(channel, config);
                break;
            default:
                showMessage("当前游戏暂不支持『" + channel.displayName + "』。", StatusTone.WARNING);
                break;
        }
    }

    public void handleActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_WEB_LOGIN) {
            return;
        }
        ChannelType attempted = webLoginChannel;
        String attemptedKey = webLoginGameKey;
        webLoginChannel = null;
        webLoginGameKey = "";
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            ProxyLog.add("[登录] 渠道网页登录已取消/无结果: " + (attempted == null ? "?" : attempted.shortName)
                    + "（resultCode=" + resultCode + "）");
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
            ProxyLog.add("[登录] 渠道登录结果无效: channelId=" + channelId);
            showMessage("渠道登录结果无效。", StatusTone.ERROR);
            return;
        }
        onChannelLoginSucceeded(channel, nick == null ? "" : nick);
    }

    public void handlePermissionResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            performStartProxyAndLaunch();
        }
    }

    private void onChannelLoginSucceeded(ChannelType channel, String nick) {
        if (current == null) {
            return;
        }
        proxyMode = new ProxyTargetMode.Channel(channel);
        focusedChannel = channel;
        expiredChannels.remove(channel);
        prefs.edit().putString(PREFIX_MODE + current.packageName(), channel.id).apply();
        ProxyLog.add("[登录] " + channel.shortName + " 登录成功，昵称=" + nick + "，已设为当前模式");
        refreshAccountStatus();
        renderModes();
        renderStatus();
        ActiveProxyTarget target = buildActiveProxyTarget();
        if (target != null) {
            MpayProxyService.updateTargetIfRunning(getActivity(), target);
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
                inspection.detectedGameId, proxyMode, proxyQrPersist);
    }

    private void startProxyAndLaunchWithPermissionCheck() {
        if (current == null) {
            ProxyLog.add("[代理] 启动请求被拦截：未选择目标游戏");
            showMessage("请先在上方选择目标游戏。", StatusTone.WARNING);
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openGamePicker();
            }
            return;
        }
        if (inspection == null) {
            ProxyLog.add("[代理] 启动请求被拦截：游戏信息仍在检测中");
            showMessage("仍在检测游戏信息，请稍候重试。", StatusTone.WARNING);
            return;
        }
        if (proxyMode.isChannel()) {
            ChannelType ch = ((ProxyTargetMode.Channel) proxyMode).channelType;
            ChannelAccountSummary summary = accounts.get(ch);
            if (summary == null || !summary.loggedIn) {
                ProxyLog.add("[代理] 当前渠道 " + ch.shortName + " 未登录，转去登录流程");
                startChannelLogin(ch);
                return;
            }
        }
        String base = inspection.primaryDeepLinkUri();
        if (base == null || base.trim().isEmpty()) {
            ProxyLog.add("[代理] 启动请求被拦截：「" + current.label() + "」无可用深链");
            showMessage("『" + current.label() + "』暂不支持代理模式。", StatusTone.WARNING);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && getActivity().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ProxyLog.add("[代理] 请求通知权限（Android 13+）");
            getActivity().requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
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
        final Context appCtx = getActivity().getApplicationContext();
        final GameProxyInspection snapshot = inspection;
        final ProxyTargetMode mode = proxyMode;
        ProxyLog.add("[启动] ===== 启动代理并拉起游戏 =====");
        ProxyLog.add("[启动] 目标: " + current.label() + " (" + current.packageName() + ")，模式="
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
            showMessage("请先选择目标网易游戏。", StatusTone.WARNING);
            return;
        }
        try {
            ProxyLog.add("[代理] 打开「" + current.label() + "」应用详情页（强停）");
            DeepLinkLauncher.openAppDetailsSettings(getActivity(), current.packageName());
            showMessage("已打开「" + current.label() + "」应用详情页，请点「强行停止」。",
                    StatusTone.NEUTRAL);
        } catch (Throwable t) {
            ProxyLog.add("[代理] 打开应用详情页失败: " + textOf(t));
            showMessage("无法打开应用详情页：" + textOf(t), StatusTone.ERROR);
        }
    }

    // ==================================================================
    // 二维码登录对话框（对齐上游 QrChannelLoginDialog）
    // ==================================================================

    private void showQrLoginDialog(final ChannelType channel, final ChannelConfig config) {
        if (getActivity().isFinishing() || getActivity().isDestroyed()) {
            return;
        }
        if (qrDialog != null) {
            closeQrDialog(qrDialog, true);
        }
        final String gameKey = currentGameKey;
        final String detected = inspection == null ? null : inspection.detectedGameId;
        final String pkg = current == null ? "" : current.packageName();
        final Context ctx = getActivity();

        final QrDialogUi ui = new QrDialogUi();
        LinearLayout root = UiKit.column(ctx);
        root.setBackground(UiKit.stroked(ctx, p.card, p.outline, 24f, 1f));
        int pad = UiKit.dp(ctx, 20);
        root.setPadding(pad, pad, pad, UiKit.dp(ctx, 16));
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = UiKit.text(ctx, channel.displayName + " · 扫码登录", 16f, p.text, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title, UiKit.matchWrap());

        // 白色二维码容器：228dp 外框，内嵌 204dp 二维码
        FrameLayout holder = new FrameLayout(ctx);
        holder.setBackground(UiKit.stroked(ctx, Color.WHITE, p.outline, 16f, 1f));
        LinearLayout.LayoutParams holderLp = new LinearLayout.LayoutParams(
                UiKit.dp(ctx, 228), UiKit.dp(ctx, 228));
        holderLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(holder, holderLp);
        ui.qrHolder = holder;

        // OPPO 滑块验证容器（上游 v2.2.5）：触发风控时替换二维码区域
        ui.oppoSlot = UiKit.column(ctx);
        ui.oppoSlot.setVisibility(View.GONE);
        LinearLayout.LayoutParams oppoLp = UiKit.matchWrap();
        oppoLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(ui.oppoSlot, oppoLp);

        ui.progress = new ProgressBar(ctx);
        ui.progress.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ui.progress.setIndeterminateTintList(ColorStateList.valueOf(p.primary));
        }
        holder.addView(ui.progress, new FrameLayout.LayoutParams(
                UiKit.dp(ctx, 32), UiKit.dp(ctx, 32), Gravity.CENTER));

        ui.image = new ImageView(ctx);
        ui.image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ui.image.setVisibility(View.GONE);
        holder.addView(ui.image, new FrameLayout.LayoutParams(
                UiKit.dp(ctx, 204), UiKit.dp(ctx, 204), Gravity.CENTER));

        ui.empty = UiKit.text(ctx, "暂无二维码", 12f, 0xFF555555, false);
        ui.empty.setVisibility(View.GONE);
        holder.addView(ui.empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        ui.tip = UiKit.text(ctx, "", 12f, p.textDim, false);
        ui.tip.setGravity(Gravity.CENTER);
        ui.tip.setVisibility(View.GONE);
        LinearLayout.LayoutParams tipLp = UiKit.matchWrap();
        tipLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(ui.tip, tipLp);

        ui.status = UiKit.text(ctx, "正在获取二维码…", 12f, p.textDim, false);
        ui.status.setGravity(Gravity.CENTER);
        ui.status.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ui.status.setBackground(UiKit.solid(ctx, colorWithAlpha(p.cardAlt, 0xA6), 12f));
        ui.status.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 8));
        LinearLayout.LayoutParams statusLp = UiKit.matchWrap();
        statusLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(ui.status, statusLp);

        ui.actionBox = UiKit.column(ctx);
        ui.actionBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams actionLp = UiKit.matchWrap();
        actionLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(ui.actionBox, actionLp);

        ui.appButton = UiKit.text(ctx, "拉起 QQ 一键授权", 13.5f, Color.WHITE, true);
        ui.appButton.setGravity(Gravity.CENTER);
        ui.appButton.setBackground(UiKit.solid(ctx, 0xFF12B7F5, 13f));
        ui.appButton.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        ui.appButton.setVisibility(View.GONE);
        ui.appButton.setOnClickListener(v -> {
            String url = ui.appAuthUrl;
            if (url == null || url.trim().isEmpty()) return;
            boolean launched = false;
            try {
                Intent launch = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
                launched = true;
            } catch (Throwable ignored) {}
            if (launched) {
                setQrStatus(ui, "已拉起 QQ，请在 QQ 内确认登录后切回本页…", false);
            } else {
                setQrStatus(ui, "未检测到手机 QQ，请扫码或点下方「网页登录」", true);
                Toast.makeText(ctx, "未检测到手机 QQ", Toast.LENGTH_SHORT).show();
            }
        });
        ui.actionBox.addView(ui.appButton, UiKit.matchWrap());

        ui.webButton = UiKit.text(ctx, "网页登录", 13.5f, p.onPrimary, true);
        ui.webButton.setGravity(Gravity.CENTER);
        ui.webButton.setBackground(UiKit.solid(ctx, p.primary, 13f));
        ui.webButton.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
        ui.webButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams webLp = UiKit.matchWrap();
        webLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(ui.webButton, webLp);
        ui.webButton.setOnClickListener(v -> {
            String url = ui.webUrl;
            if (url == null || url.trim().isEmpty()) {
                return;
            }
            webLoginChannel = channel;
            webLoginGameKey = gameKey;
            // 仅华为/荣耀需要把二维码网页交给内置网页页轮询；
            // 其他渠道走各自独立登录回调，避免正版渠道包被带回扫码页（上游 v2.2.2）。
            String handoffUrl = (channel == ChannelType.HUAWEI
                    || channel == ChannelType.HONOR) ? url : null;
            dismissQrDialog(false);
            try {
                getActivity().startActivityForResult(ChannelWebLoginActivity.createIntent(
                        getActivity(), channel, pkg, detected, handoffUrl), REQ_WEB_LOGIN);
            } catch (Throwable t) {
                showMessage("打开登录页失败：" + textOf(t), StatusTone.ERROR);
            }
        });

        LinearLayout buttonRow = UiKit.row(ctx, Gravity.CENTER_VERTICAL);
        TextView refresh = UiKit.text(ctx, "刷新二维码", 13f, p.text, true);
        refresh.setGravity(Gravity.CENTER);
        refresh.setBackground(UiKit.stroked(ctx, p.card, p.outline, 12f, 1f));
        refresh.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 11),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 11));
        refresh.setOnClickListener(v -> reloadQrDialog(ui, channel, config, gameKey, pkg, detected));
        buttonRow.addView(refresh, UiKit.weightedWrap(1f));

        TextView close = UiKit.text(ctx, "关闭", 13f, p.text, true);
        close.setGravity(Gravity.CENTER);
        close.setBackground(UiKit.solid(ctx, p.primaryContainer, 12f));
        close.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 11),
                UiKit.dp(ctx, 12), UiKit.dp(ctx, 11));
        close.setOnClickListener(v -> dismissQrDialog(true));
        LinearLayout.LayoutParams closeLp = UiKit.weightedWrap(1f);
        closeLp.leftMargin = UiKit.dp(ctx, 8);
        buttonRow.addView(close, closeLp);
        LinearLayout.LayoutParams rowLp = UiKit.matchWrap();
        rowLp.topMargin = UiKit.dp(ctx, 12);
        root.addView(buttonRow, rowLp);

        final Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        UiKit.setDialogContent(dialog, root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
        }
        ui.dialog = dialog;
        qrDialog = dialog;
        qrCancelOnDismiss = true;
        qrGameKey = gameKey;
        qrChannel = channel;
        dialog.setOnDismissListener(d -> {
            qrPolling = false;
            qrSeq++;
            clearOppoCaptcha(ui);
            dismissOppoVerify(ui);
            if (qrCancelOnDismiss && qrChannel != null && qrGameKey != null
                    && !qrGameKey.isEmpty()) {
                ChannelSessionManager.cancelQr(qrGameKey, qrChannel);
            }
            if (qrDialog == d) {
                qrDialog = null;
            }
        });
        UiKit.showDialogAdaptive(dialog);
        startQrLoad(ui, channel, config, gameKey);
    }

    private void reloadQrDialog(final QrDialogUi ui, final ChannelType channel,
                                final ChannelConfig config, final String gameKey,
                                final String pkg, final String detected) {
        if (ui == null || ui.dialog == null || !ui.dialog.isShowing()
                || getActivity() == null || getActivity().isFinishing()
                || getActivity().isDestroyed()) {
            return;
        }
        startQrLoad(ui, channel, config, gameKey);
    }

    private void startQrLoad(final QrDialogUi ui, final ChannelType channel,
                             final ChannelConfig config, final String gameKey) {
        qrPolling = false;
        final int seq = ++qrSeq;
        ui.seq = seq;
        ui.oppoStepBusy = false;
        clearOppoCaptcha(ui);
        dismissOppoVerify(ui);
        ui.webUrl = null;
        ui.appAuthUrl = null;
        ui.appAuthLabel = null;
        ui.actionBox.removeAllViews();
        ui.actionBox.setVisibility(View.GONE);
        ui.appButton.setVisibility(View.GONE);
        ui.progress.setVisibility(View.VISIBLE);
        ui.image.setVisibility(View.GONE);
        ui.image.setImageDrawable(null);
        ui.empty.setVisibility(View.GONE);
        ui.tip.setVisibility(View.GONE);
        ui.tip.setText("");
        ui.webButton.setVisibility(View.GONE);
        setQrStatus(ui, "正在获取二维码…", false);
        final Context appCtx = getActivity().getApplicationContext();

        new Thread(new Runnable() {
            @Override
            public void run() {
                final QrStartResult start;
                final Bitmap bitmap;
                try {
                    start = ChannelSessionManager.startQr(appCtx, gameKey, config);
                    if (start == null) {
                        throw new IllegalStateException("二维码获取失败");
                    }
                    Bitmap bmp = null;
                    if (start.qrImageBase64 != null && !start.qrImageBase64.trim().isEmpty()) {
                        bmp = QrBitmapGenerator.decodeBase64Image(start.qrImageBase64);
                    }
                    if (bmp == null && start.qrText != null && !start.qrText.trim().isEmpty()) {
                        bmp = QrBitmapGenerator.encodeToBitmap(start.qrText, 640);
                    }
                    bitmap = bmp;
                } catch (Throwable t) {
                    final String msg = t.getMessage() == null || t.getMessage().trim().isEmpty()
                            ? "二维码获取失败" : t.getMessage();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (qrDialog != ui.dialog || ui.seq != seq) {
                                return;
                            }
                            ui.progress.setVisibility(View.GONE);
                            ui.empty.setVisibility(View.VISIBLE);
                            setQrStatus(ui, msg, true);
                        }
                    });
                    return;
                }
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (qrDialog != ui.dialog || ui.seq != seq) {
                            return;
                        }
                        ui.progress.setVisibility(View.GONE);
                        if (bitmap != null) {
                            ui.image.setImageBitmap(bitmap);
                            ui.image.setVisibility(View.VISIBLE);
                            setQrStatus(ui, "等待扫码确认…", false);
                        } else {
                            ui.empty.setVisibility(View.VISIBLE);
                            setQrStatus(ui, "二维码渲染失败，可尝试刷新", false);
                        }
                        if (start.tip != null && !start.tip.trim().isEmpty()) {
                            ui.tip.setText(start.tip);
                            ui.tip.setVisibility(View.VISIBLE);
                        }
                        if (start.appAuthUrl != null && !start.appAuthUrl.trim().isEmpty()) {
                            ui.appAuthUrl = start.appAuthUrl.trim();
                            ui.appAuthLabel = start.appAuthLabel;
                            ui.appButton.setText(start.appAuthLabel == null
                                    || start.appAuthLabel.trim().isEmpty()
                                    ? "拉起 QQ 一键授权" : start.appAuthLabel.trim());
                            // startQrLoad 开头会清空 actionBox，预建按钮需重新挂回容器
                            if (ui.appButton.getParent() == null) {
                                ui.actionBox.addView(ui.appButton, UiKit.matchWrap());
                            }
                            ui.appButton.setVisibility(View.VISIBLE);
                            ui.actionBox.setVisibility(View.VISIBLE);
                        }
                        if (start.webUrl != null && !start.webUrl.trim().isEmpty()) {
                            ui.webUrl = start.webUrl;
                            ui.webButton.setVisibility(View.VISIBLE);
                        }
                        startQrPolling(ui, channel, config, gameKey, seq);
                    }
                });
            }
        }, "QrStart").start();
    }

    private void setQrStatus(QrDialogUi ui, String text, boolean error) {
        if (ui == null || ui.status == null) {
            return;
        }
        ui.status.setText(text == null ? "" : text);
        ui.status.setTextColor(error ? p.error : p.textDim);
    }

    private void startQrPolling(final QrDialogUi ui, final ChannelType channel,
                                final ChannelConfig config, final String gameKey,
                                final int seq) {
        qrPolling = true;
        final long interval = (channel == ChannelType.HUAWEI || channel == ChannelType.HONOR)
                ? 600L
                : ((channel == ChannelType.MYAPP
                        || channel == ChannelType.MYAPP_QQ || channel == ChannelType.IOS_QQ)
                        ? 1200L : 1800L);
        final Context appCtx = getActivity().getApplicationContext();
        final Context ctx = getActivity();
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (qrPolling && qrDialog == ui.dialog && ui.seq == seq
                        && !getActivity().isFinishing() && !getActivity().isDestroyed()) {
                    try {
                        Thread.sleep(interval);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!qrPolling || qrDialog != ui.dialog || ui.seq != seq) {
                        break;
                    }
                    QrPollResult poll;
                    try {
                        poll = ChannelSessionManager.pollQr(appCtx, gameKey, config);
                    } catch (Throwable t) {
                        poll = QrPollResult.error(t.getMessage() != null ? t.getMessage() : "轮询异常");
                    }
                    if (poll == null) {
                        continue;
                    }
                    final QrPollResult fpoll = poll;
                    final QrPollResult.Kind kind = poll.kind;
                    final String text = poll.message == null ? "" : poll.message;
                    if (kind == QrPollResult.Kind.NEED_CAPTCHA) {
                        qrPolling = false;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (qrDialog != ui.dialog || ui.seq != seq
                                        || getActivity() == null
                                        || getActivity().isFinishing()
                                        || getActivity().isDestroyed()) {
                                    return;
                                }
                                showOppoCaptcha(ui, channel, config, gameKey, seq,
                                        fpoll.captchaDomain, fpoll.captchaAppId,
                                        fpoll.message, fpoll.tip);
                            }
                        });
                        break;
                    }
                    if (kind == QrPollResult.Kind.NEED_VERIFY) {
                        qrPolling = false;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (qrDialog != ui.dialog || ui.seq != seq
                                        || getActivity() == null
                                        || getActivity().isFinishing()
                                        || getActivity().isDestroyed()) {
                                    return;
                                }
                                clearOppoCaptcha(ui);
                                showOppoVerifyStep(ui, channel, config, gameKey, seq,
                                        fpoll.verifyUrl, fpoll.verifyOrigin, fpoll.message, fpoll.tip);
                            }
                        });
                        break;
                    }
                    if (kind == QrPollResult.Kind.SUCCESS) {
                        qrPolling = false;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (qrDialog != ui.dialog || ui.seq != seq || getActivity() == null
                                        || getActivity().isFinishing() || getActivity().isDestroyed()) {
                                    return;
                                }
                                setQrStatus(ui, "登录成功：" + text, false);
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
                            if (qrDialog != ui.dialog || ui.seq != seq) {
                                return;
                            }
                            setQrStatus(ui, grantTip.isEmpty() ? text : (text + "\n" + grantTip),
                                    kind == QrPollResult.Kind.EXPIRED
                                            || kind == QrPollResult.Kind.ERROR);
                            if (kind == QrPollResult.Kind.NEED_GRANT) {
                                ui.actionBox.removeAllViews();
                                final TextView grantButton = UiKit.text(ctx, "确认授权并登录",
                                        13.5f, p.onPrimary, true);
                                grantButton.setGravity(Gravity.CENTER);
                                grantButton.setBackground(UiKit.solid(ctx, p.primary, 13f));
                                grantButton.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 12),
                                        UiKit.dp(ctx, 12), UiKit.dp(ctx, 12));
                                grantButton.setOnClickListener(v -> {
                                    grantButton.setText("正在授权并登录…");
                                    grantButton.setEnabled(false);
                                    new Thread(new Runnable() {
                                        @Override
                                        public void run() {
                                            QrPollResult res;
                                            try {
                                                res = ChannelSessionManager.confirmQrGrant(
                                                        appCtx, gameKey, config);
                                            } catch (Throwable err) {
                                                res = QrPollResult.error(textOf(err));
                                            }
                                            final QrPollResult finalRes = res;
                                            main.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    if (qrDialog != ui.dialog || ui.seq != seq
                                                            || getActivity() == null
                                                            || getActivity().isFinishing()
                                                            || getActivity().isDestroyed()) {
                                                        return;
                                                    }
                                                    if (finalRes.kind == QrPollResult.Kind.SUCCESS) {
                                                        onChannelLoginSucceeded(channel, finalRes.message);
                                                        dismissQrDialog(false);
                                                    } else {
                                                        grantButton.setEnabled(true);
                                                        grantButton.setText("确认授权并登录");
                                                        setQrStatus(ui, finalRes.message, true);
                                                    }
                                                }
                                            });
                                        }
                                    }, "QrGrant").start();
                                });
                                ui.actionBox.addView(grantButton, UiKit.matchWrap());
                                ui.actionBox.setVisibility(View.VISIBLE);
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

    // ---- OPPO 扫码风控：滑块与二次安全校验（上游 v2.2.5） ----

    private void clearOppoCaptcha(QrDialogUi ui) {
        if (ui == null) {
            return;
        }
        if (ui.oppoCaptchaView != null) {
            ChannelWebAuthDialog.destroyWebView(ui.oppoCaptchaView);
            ui.oppoCaptchaView = null;
        }
        if (ui.oppoSlot != null) {
            ui.oppoSlot.removeAllViews();
            ui.oppoSlot.setVisibility(View.GONE);
        }
        if (ui.qrHolder != null) {
            ui.qrHolder.setVisibility(View.VISIBLE);
        }
    }

    private void dismissOppoVerify(QrDialogUi ui) {
        if (ui == null) {
            return;
        }
        Dialog d = ui.oppoVerifyDialog;
        ui.oppoVerifyDialog = null;
        if (d != null && d.isShowing()) {
            try {
                d.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    private void showOppoCaptcha(final QrDialogUi ui, final ChannelType channel,
                                 final ChannelConfig config, final String gameKey,
                                 final int seq, String domain, String appId,
                                 String message, String tip) {
        final Context ctx = getActivity();
        if (ctx == null || ui.dialog == null || !ui.dialog.isShowing()) {
            return;
        }
        clearOppoCaptcha(ui);
        if (tip != null && !tip.trim().isEmpty()) {
            ui.tip.setText(tip);
            ui.tip.setVisibility(View.VISIBLE);
        }
        setQrStatus(ui, message == null || message.trim().isEmpty()
                ? "请完成滑块验证" : message, false);
        if (ui.qrHolder != null) {
            ui.qrHolder.setVisibility(View.GONE);
        }
        ui.oppoSlot.setVisibility(View.VISIBLE);
        WebView wv = ChannelWebAuthDialog.buildOppoCaptchaWebView(ctx, domain, appId,
                new ChannelWebAuthDialog.OppoCaptchaCallback() {
                    @Override
                    public void onSuccess(String token) {
                        if (ui.dialog == null || !ui.dialog.isShowing() || ui.seq != seq) {
                            return;
                        }
                        submitOppoStep(ui, channel, config, gameKey, seq,
                                buildOppoCaptchaCode(token), "", "",
                                "滑块已通过，正在完成 OPPO 登录…");
                    }

                    @Override
                    public void onFail() {
                        if (ui.dialog == null || !ui.dialog.isShowing() || ui.seq != seq) {
                            return;
                        }
                        setQrStatus(ui, "滑块验证未通过，请重试", true);
                    }

                    @Override
                    public void onLoadError(String errMsg) {
                        if (ui.dialog == null || !ui.dialog.isShowing() || ui.seq != seq) {
                            return;
                        }
                        clearOppoCaptcha(ui);
                        setQrStatus(ui, errMsg + "，请改用下方「网页登录」", true);
                    }
                });
        ui.oppoCaptchaView = wv;
        ui.oppoSlot.addView(wv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 260)));
    }

    private static String buildOppoCaptchaCode(String token) {
        try {
            JSONObject resultJson = new JSONObject();
            resultJson.put("ret", 0);
            resultJson.put("ticket", token == null ? "" : token);
            JSONObject code = new JSONObject();
            code.put("success", true);
            code.put("provider", "DINGXIANG");
            code.put("result", resultJson.toString());
            return code.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private void showOppoVerifyStep(final QrDialogUi ui, final ChannelType channel,
                                    final ChannelConfig config, final String gameKey,
                                    final int seq, String verifyUrl, String verifyOrigin,
                                    String message, String tip) {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || ui.dialog == null
                || !ui.dialog.isShowing()) {
            return;
        }
        if (tip != null && !tip.trim().isEmpty()) {
            ui.tip.setText(tip);
            ui.tip.setVisibility(View.VISIBLE);
        }
        setQrStatus(ui, message == null || message.trim().isEmpty()
                ? "请完成二次安全校验" : message, false);
        ui.oppoVerifyDialog = ChannelWebAuthDialog.showOppoVerify(activity, p,
                verifyUrl, verifyOrigin, new ChannelWebAuthDialog.OppoVerifyCallback() {
                    @Override
                    public void onSuccess(String ticket, String processToken) {
                        ui.oppoVerifyDialog = null;
                        if (ui.dialog == null || !ui.dialog.isShowing()
                                || ui.seq != seq || getActivity() == null
                                || getActivity().isFinishing() || getActivity().isDestroyed()) {
                            return;
                        }
                        submitOppoStep(ui, channel, config, gameKey, seq, "",
                                ticket, processToken, "二次验证已通过，正在完成 OPPO 登录…");
                    }

                    @Override
                    public void onCancel() {
                        ui.oppoVerifyDialog = null;
                        if (ui.dialog == null || !ui.dialog.isShowing()
                                || ui.seq != seq || getActivity() == null) {
                            return;
                        }
                        setQrStatus(ui, "已取消二次安全校验，可重新扫码或改用「网页登录」", false);
                    }
                });
    }

    private void submitOppoStep(final QrDialogUi ui, final ChannelType channel,
                                final ChannelConfig config, final String gameKey,
                                final int seq, final String captchaCode,
                                final String verifyTicket, final String verifyProcessToken,
                                final String busyMsg) {
        if (channel != ChannelType.OPPO || ui.oppoStepBusy) {
            return;
        }
        ui.oppoStepBusy = true;
        setQrStatus(ui, busyMsg, false);
        final Context appCtx = getActivity().getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                QrPollResult res;
                try {
                    res = ChannelSessionManager.submitOppoQrStep(appCtx, gameKey, config,
                            captchaCode, verifyTicket, verifyProcessToken);
                } catch (Throwable t) {
                    res = QrPollResult.error(t.getMessage() == null
                            ? "提交验证异常" : t.getMessage());
                }
                final QrPollResult finalRes = res == null
                        ? QrPollResult.error("提交验证异常") : res;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (qrDialog != ui.dialog || ui.seq != seq
                                || getActivity() == null || getActivity().isFinishing()
                                || getActivity().isDestroyed()) {
                            return;
                        }
                        ui.oppoStepBusy = false;
                        switch (finalRes.kind) {
                            case SUCCESS:
                                clearOppoCaptcha(ui);
                                dismissOppoVerify(ui);
                                setQrStatus(ui, "登录成功：" + finalRes.message, false);
                                onChannelLoginSucceeded(channel, finalRes.message);
                                dismissQrDialog(true);
                                break;
                            case NEED_CAPTCHA:
                                dismissOppoVerify(ui);
                                showOppoCaptcha(ui, channel, config, gameKey, seq,
                                        finalRes.captchaDomain, finalRes.captchaAppId,
                                        finalRes.message, finalRes.tip);
                                break;
                            case NEED_VERIFY:
                                clearOppoCaptcha(ui);
                                showOppoVerifyStep(ui, channel, config, gameKey, seq,
                                        finalRes.verifyUrl, finalRes.verifyOrigin,
                                        finalRes.message, finalRes.tip);
                                break;
                            case EXPIRED:
                            case ERROR:
                                clearOppoCaptcha(ui);
                                dismissOppoVerify(ui);
                                setQrStatus(ui, finalRes.message == null
                                        ? "" : finalRes.message, true);
                                break;
                            default:
                                clearOppoCaptcha(ui);
                                dismissOppoVerify(ui);
                                setQrStatus(ui, "OPPO 登录失败，请改用「网页登录」", true);
                                break;
                        }
                    }
                });
            }
        }, "OppoQrStep").start();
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
            qrSeq++;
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
    // 短信（UC / 九游）登录对话框（对齐上游 UcSmsLoginDialog）
    // ==================================================================

    private void showSmsLoginDialog(final ChannelType channel, final ChannelConfig config) {
        if (getActivity().isFinishing() || getActivity().isDestroyed()) {
            return;
        }
        if (smsDialog != null && smsDialog.isShowing()) {
            smsDialog.dismiss();
        }
        smsDialog = UcSmsLoginDialog.show(getActivity(), p, currentGameKey, config,
                new UcSmsLoginDialog.Listener() {
                    @Override
                    public void onSuccess(String nick) {
                        onChannelLoginSucceeded(channel, nick == null ? "" : nick);
                    }
                });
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
