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
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import cn.ratwl.androidloginios.ModuleInfo;
import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.bridge.BridgePrefs;
import cn.ratwl.androidloginios.bridge.DirectoryAccessRequired;
import cn.ratwl.androidloginios.bridge.GameSpec;
import cn.ratwl.androidloginios.bridge.GameTarget;
import cn.ratwl.androidloginios.bridge.InstalledApp;
import cn.ratwl.androidloginios.bridge.MpayBridgeSession;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.bridge.SeedStorage;
import cn.ratwl.androidloginios.bridge.SeedTransportMode;
import cn.ratwl.androidloginios.core.DeviceEnv;
import cn.ratwl.androidloginios.core.FileLog;
import cn.ratwl.androidloginios.proxy.ProxyLog;
import cn.ratwl.androidloginios.core.GameProfile;
import cn.ratwl.androidloginios.core.ModuleConfig;
import cn.ratwl.androidloginios.proxy.ClassicPrepareOverlay;
import cn.ratwl.androidloginios.proxy.MpayProxyService;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyRuntimeState;

/**
 * 主界面：iOS 登录、渠道服 / 代理、模块 / 版本三个 Tab。
 * 纯平台 View 写界面，不依赖 AppCompat / Material，装进游戏进程也不会有库撞名问题。
 */
public class MainActivity extends Activity {

    private static final int REQ_DIRECTORY = 0x51;
    private static final int REQ_LEGACY_STORAGE = 0x52;
    private static final String QQ_GROUP_URL = "https://qm.qq.com/q/BQLKJtgX7M";
    private static final String QQ_CHANNEL_URL = "https://pd.qq.com/s/fz4iw2o5c";
    /** 记住上次停留在哪个 Tab（首次安装无记录时默认「渠道服 / 代理」）。 */
    private static final String PREFS_UI = "ui_prefs";
    private static final String PREF_LAST_TAB = "last_tab";
    private static final int DEFAULT_TAB = 1;

    private final Handler main = new Handler(Looper.getMainLooper());

    private Palette p;
    private LinearLayout contentColumn;
    private LinearLayout leftColumn;
    private LinearLayout rightColumn;
    private MpayBridgeSession session;
    /** 经典模式准备窗口的临时悬浮提示（上游 v2.0.4）。 */
    private ClassicPrepareOverlay classicOverlay;
    private GameSpec directorySpec;
    private boolean resumePrepareAfterGrant;

    // ---- 状态 ----
    private InstalledApp current;
    private boolean busy;
    private String message = "请先选择目标网易游戏。";
    private StatusTone tone = StatusTone.NEUTRAL;
    private SeedTransportMode transportMode = SeedTransportMode.STANDARD;
    private boolean nonEmptyToken;
    private boolean rememberAccount;
    private boolean safAuthorized;
    private boolean submittedCurrent;
    private boolean unconfirmedCurrent;
    private String detectedGameId;

    private List<InstalledApp> installedApps = new ArrayList<>();
    private boolean loadingApps;

    // ---- 视图 ----
    private TextView segmentIos;
    private TextView segmentProxy;
    private TextView segmentModule;
    private LinearLayout panelIos;
    private FrameLayout panelProxy;
    private LinearLayout panelModule;
    private ScrollView mainScroll;
    private ProxyFragment proxyFragment;
    private int currentTab = 1; // 0=iOS 登录, 1=渠道服/代理, 2=模块/版本；启动默认显示渠道服/代理
    private LinearLayout gameCard;
    private LinearLayout banner;
    private View statusToast;
    private LinearLayout statusToastBox;
    private ProgressBar statusToastProgress;
    private TextView statusToastIcon;
    private TextView statusToastText;
    private long statusNonce;
    private final Runnable statusToastHide = new Runnable() {
        @Override
        public void run() {
            hideStatusToastNow();
        }
    };
    private LinearLayout optionStandard;
    private LinearLayout optionSaf;
    private LinearLayout safRow;
    private TextView safLabel;
    private TextView safActionButton;
    private LinearLayout tokenRow;
    private ToggleView tokenToggle;
    private LinearLayout rememberRow;
    private ToggleView rememberToggle;
    private LinearLayout overlayRow;
    private ToggleView overlayToggle;
    private boolean pendingEnableOverlayAfterPermission;
    private TextView prepareButton;
    private LinearLayout scopeBox;
    private LinearLayout versionBox;
    private TextView checkUpdateButton;
    private boolean checkingUpdate;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        p = Palette.of(this);

        // 打开 App 即放开配置读取权限，避免开关写入后游戏进程读不到（无需手动拨开关）
        ModuleConfig.ensureReadable(this);

        // Android 8/9 写公共下载目录需要存储权限；Android 10+ 走 MediaStore 无需权限
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_LEGACY_STORAGE);
        }

        MpayBridgeSession.cleanup(this);
        if (savedInstanceState == null) {
            // 冷启动时清掉上次运行遗留的「已发送 / 待核对 / 失败」状态，避免没启动游戏就显示上次结果
            clearStaleBridgeState();
        }
        restoreSelectedGame();
        restoreDirectoryState(savedInstanceState);
        currentTab = restoreLastTab();
        buildUi();
        if (directorySpec != null) {
            showMessage("目录授权流程已中断，请重新点击「授权」。", StatusTone.WARNING);
        }
        refreshState(true);
        renderAll();
        loadInstalledApps();
        ProxyLog.add("[界面] 主界面已创建：标签页=" + tabLabel(currentTab)
                + "，目标游戏=" + (current == null ? "未选择"
                : current.label() + " (" + current.packageName() + ")"));
        // 受控热更新：后台静默同步渠道配置（只读我们自己的仓库，失败静默回退内置）
        new Thread(() -> GameChannelCatalog.syncFromCloud(getApplicationContext()),
                "catalog-hot-update").start();
        checkForAppUpdate(false);
    }

    /** 冷启动清理上次会话遗留的准备结果状态（保留已选游戏、各游戏开关等配置）。 */
    private void clearStaleBridgeState() {
        SharedPreferences prefs = BridgePrefs.get(this);
        String state = prefs.getString(BridgePrefs.KEY_STATE, "");
        if (state == null || state.isEmpty()) {
            return;
        }
        ProxyLog.add("[启动] 清理上次运行遗留的准备状态: state=" + state);
        prefs.edit()
                .remove(BridgePrefs.KEY_STATE)
                .remove(BridgePrefs.KEY_STATE_PACKAGE)
                .remove(BridgePrefs.KEY_LAST_ERROR)
                .remove(BridgePrefs.KEY_OPERATION)
                .remove(BridgePrefs.KEY_COMPLETED_OPERATION)
                .apply();
    }

    private void restoreDirectoryState(Bundle savedInstanceState) {
        if (savedInstanceState == null) {
            return;
        }
        String pkg = savedInstanceState.getString("directory_package");
        if (pkg == null || pkg.isEmpty()) {
            return;
        }
        String name = savedInstanceState.getString("directory_name", pkg);
        directorySpec = new GameSpec(pkg, name, null);
        resumePrepareAfterGrant = savedInstanceState.getBoolean("directory_resume_prepare", false);
        busy = false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (session == null && !busy) {
            MpayBridgeSession.cleanup(this);
        }
        if (current != null) {
            current = GameTarget.inspect(this, current.spec);
        }

        // 悬浮窗权限页返回后自动开启开关；经典/代理两种模式共用同一偏好
        boolean overlayGrantedNow = false;
        if (pendingEnableOverlayAfterPermission) {
            pendingEnableOverlayAfterPermission = false;
            if (MpayProxyService.hasOverlayPermission(this)) {
                MpayProxyService.setOverlayEnabled(this, true);
                MpayProxyService.syncOverlayIfRunning(this);
                overlayGrantedNow = true;
                ProxyLog.add("[悬浮窗] 权限页返回：已授权，自动开启悬浮窗防冻结");
            } else {
                ProxyLog.add("[悬浮窗] 权限页返回：仍未授权");
            }
        } else if (overlayEffectiveEnabled()) {
            MpayProxyService.syncOverlayIfRunning(this);
        }

        refreshState(!busy && !overlayGrantedNow);
        renderAll();
        if (overlayGrantedNow) {
            showMessage("已开启悬浮窗防冻结，准备期间将显示悬浮胶囊。", StatusTone.SUCCESS);
        }
        if (proxyFragment != null) {
            proxyFragment.syncSharedGame();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (classicOverlay != null) {
            classicOverlay.onScreenMetricsChanged(newConfig);
        }
        // 旋转 / 折叠屏展开 / 分屏调整：按新宽高切换单栏双栏与紧凑间距
        applyResponsiveLayout();
    }

    @Override
    protected void onDestroy() {
        if (classicOverlay != null) {
            classicOverlay.hide();
            classicOverlay = null;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // 代理页（通知权限）结果转发给内嵌 Fragment
        if (proxyFragment != null
                && requestCode == ProxyFragment.REQ_POST_NOTIFICATIONS) {
            proxyFragment.handlePermissionResult(requestCode, permissions, grantResults);
            return;
        }
        if (requestCode == REQ_LEGACY_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (FileLog.switchToPublicStorageIfPossible(getApplicationContext())) {
                    ProxyLog.add("[日志] 已切换日志到公共下载目录: " + FileLog.path());
                }
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (directorySpec != null) {
            outState.putString("directory_package", directorySpec.packageName);
            outState.putString("directory_name", directorySpec.displayName);
            outState.putBoolean("directory_resume_prepare", resumePrepareAfterGrant);
            outState.putBoolean("directory_busy", busy);
        }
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
        mainScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        // 居中容器：限制最大内容宽度（手机满宽 / 中宽 760dp / 宽屏 1040dp）
        FrameLayout contentWrap = new FrameLayout(this);
        contentColumn = UiKit.column(this);
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        contentWrap.addView(contentColumn, contentLp);

        // 左列：头部 + 游戏卡 + 三段切换；右列：当前 Tab 面板。窄屏上下堆叠，宽屏左右双栏
        leftColumn = UiKit.column(this);
        leftColumn.addView(buildHeader(), UiKit.matchWrap());
        leftColumn.addView(UiKit.spacer(this, 14));
        leftColumn.addView(buildSegment(), UiKit.matchWrap());

        rightColumn = UiKit.column(this);
        panelIos = buildIosPanel();
        panelIos.setVisibility(currentTab == 0 ? View.VISIBLE : View.GONE);
        rightColumn.addView(panelIos, UiKit.matchWrap());

        // 代理面板与 iOS 面板同处一个滚动容器、共用顶部游戏卡与三段切换（不再整屏覆盖）
        panelProxy = new FrameLayout(this);
        panelProxy.setId(View.generateViewId());
        panelProxy.setVisibility(currentTab == 1 ? View.VISIBLE : View.GONE);
        rightColumn.addView(panelProxy, UiKit.matchWrap());

        panelModule = buildModulePanel();
        panelModule.setVisibility(currentTab == 2 ? View.VISIBLE : View.GONE);
        rightColumn.addView(panelModule, UiKit.matchWrap());

        contentColumn.addView(leftColumn, UiKit.matchWrap());
        contentColumn.addView(rightColumn, UiKit.matchWrap());

        scroll.addView(contentWrap, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 底部悬浮提示条（上游 v2.2.5 FloatingStatusToast）
        statusToast = buildStatusToast();
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toastLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        toastLp.leftMargin = UiKit.dp(this, 20);
        toastLp.rightMargin = UiKit.dp(this, 20);
        toastLp.bottomMargin = UiKit.dp(this, 14);
        root.addView(statusToast, toastLp);
        UiKit.setupEdgeToEdge(this, p.dark, root, 0, 0, 0);

        proxyFragment = new ProxyFragment();
        getFragmentManager().beginTransaction()
                .add(panelProxy.getId(), proxyFragment, "proxy")
                .commit();

        applyResponsiveLayout();
        setContentView(root);
        if (!BridgePrefs.isSecurityNoticeAccepted(this)) {
            SecurityNoticeDialog.show(this, p, new Runnable() {
                @Override public void run() {
                    BridgePrefs.markSecurityNoticeAccepted(MainActivity.this);
                }
            });
        }
    }

    /** 按当前屏幕尺寸应用单栏 / 宽屏双栏、最大内容宽度、短横屏紧凑间距。 */
    private void applyResponsiveLayout() {
        if (contentColumn == null || leftColumn == null || rightColumn == null) {
            return;
        }
        int widthDp = UiKit.screenWidthDp(this);
        boolean wide = widthDp >= 700;
        boolean compact = UiKit.isCompactHeight(this);
        UiKit.setVerticalScale(compact ? 0.6f : 1f);

        int padH = UiKit.dp(this, compact ? 10 : 15);
        int padTop = UiKit.dp(this, compact ? 8 : 16);
        int padBottom = UiKit.dp(this, compact ? 14 : 30);
        contentColumn.setPadding(padH, padTop, padH, padBottom);

        int maxContentDp = widthDp >= 840 ? 1040 : (widthDp >= 600 ? 760 : -1);
        ViewGroup.LayoutParams raw = contentColumn.getLayoutParams();
        if (raw instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
            int screenW = getResources().getDisplayMetrics().widthPixels;
            lp.width = maxContentDp > 0
                    ? Math.min(UiKit.dp(this, maxContentDp), screenW)
                    : ViewGroup.LayoutParams.MATCH_PARENT;
            contentColumn.setLayoutParams(lp);
        }

        contentColumn.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                wide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                wide ? 0.9f : 0f);
        leftColumn.setLayoutParams(leftLp);

        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                wide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                wide ? 1.1f : 0f);
        if (wide) {
            rightLp.leftMargin = UiKit.dp(this, 16);
        } else {
            rightLp.topMargin = UiKit.dp(this, compact ? 10 : 14);
        }
        rightColumn.setLayoutParams(rightLp);
        contentColumn.requestLayout();
    }

    /** 供内嵌代理面板读取宿主当前选中的游戏（经典模式与代理模式共用一张游戏卡）。 */
    public InstalledApp currentGame() {
        return current;
    }

    /** 供内嵌代理面板在未选游戏时拉起同一套游戏选择器。 */
    public void openGamePicker() {
        openPicker();
    }

    /** 供内嵌代理面板在深链检测/代理状态变化后刷新共用游戏卡胶囊。 */
    public void refreshGameCard() {
        renderGameCard();
    }

    /**
     * 头部链接 chip：GitHub 用主题色、BiliBili 用粉色，样式对齐上游 HeaderLinkChip。
     * 没有浏览器时退回复制链接，至少让用户能拿到地址。
     */
    private View headerLinkChip(String label, int iconRes, int accent, String url) {
        LinearLayout chip = UiKit.row(this, Gravity.CENTER_VERTICAL);
        chip.setBackground(UiKit.stroked(this,
                withAlpha(accent, p.dark ? 0.14f : 0.09f),
                withAlpha(accent, p.dark ? 0.35f : 0.25f), 12f, 1f));
        chip.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7),
                UiKit.dp(this, 10), UiKit.dp(this, 7));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(accent, PorterDuff.Mode.SRC_IN);
        chip.addView(icon, new LinearLayout.LayoutParams(
                UiKit.dp(this, 15), UiKit.dp(this, 15)));

        TextView name = UiKit.text(this, label, 12f, p.text, true);
        name.setSingleLine(true);
        name.setPadding(UiKit.dp(this, 6), 0, 0, 0);
        chip.addView(name, UiKit.weightedWrap(1f));

        ImageView external = new ImageView(this);
        external.setImageResource(R.drawable.ic_open_external);
        external.setColorFilter(withAlpha(accent, 0.8f), PorterDuff.Mode.SRC_IN);
        chip.addView(external, new LinearLayout.LayoutParams(
                UiKit.dp(this, 12), UiKit.dp(this, 12)));

        chip.setOnClickListener(v -> openLink(url, label));
        return chip;
    }

    /** 按给定透明度复制颜色，用于 chip 的浅色底与描边。 */
    private static int withAlpha(int color, float ratio) {
        return Color.argb((int) (255 * ratio),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    /** 打开外链；没有浏览器时退回剪贴板。 */
    private void openLink(String url, String label) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(label, url));
                toast("没有可用浏览器，已复制" + label + "地址");
            } else {
                toast("没有可用浏览器");
            }
        }
    }

    private View buildHeader() {
        LinearLayout card = UiKit.card(this, p, 24f);
        int pad = UiKit.dp(this, 17);
        card.setPadding(pad, pad, pad, UiKit.dp(this, 15));
        card.setBackground(UiKit.verticalGradient(this,
                p.dark ? 0xFF19284A : 0xFFFFFFFF,
                p.dark ? 0xFF121C31 : 0xFFF5F8FF, 24f));

        LinearLayout titleRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_header_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        titleRow.addView(logo, new LinearLayout.LayoutParams(
                UiKit.dp(this, 46), UiKit.dp(this, 46)));

        LinearLayout titleBox = UiKit.column(this);
        titleBox.setPadding(UiKit.dp(this, 12), 0, 0, 0);
        titleBox.addView(UiKit.text(this, "网易游戏 iOS / 渠道服登录", 19f, p.text, true));
        titleBox.addView(UiKit.text(this, "在官服登录 iOS 与安卓渠道服角色", 11.5f,
                p.textDim, false));
        titleRow.addView(titleBox, UiKit.weightedWrap(1f));
        card.addView(titleRow, UiKit.matchWrap());

        // 与上方标题/副标题拉开一点距离
        card.addView(UiKit.spacer(this, 10));

        // 头部双入口：GitHub 开源仓库 + BiliBili 空间（对齐上游 HeaderLinkChip）
        LinearLayout linkRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        linkRow.addView(headerLinkChip("GitHub", R.drawable.ic_github, p.primary,
                ModuleInfo.GITHUB_URL), UiKit.weightedWrap(1f));
        linkRow.addView(UiKit.horizontalSpacer(this, 8));
        linkRow.addView(headerLinkChip("BiliBili", R.drawable.ic_bilibili,
                p.dark ? 0xFFFF85AD : 0xFFE0487B, ModuleInfo.BILIBILI_URL),
                UiKit.weightedWrap(1f));
        card.addView(linkRow, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 18));

        gameCard = UiKit.column(this);
        card.addView(gameCard, UiKit.matchWrap());
        return card;
    }

    private View buildSegment() {
        LinearLayout bar = UiKit.row(this, Gravity.CENTER_VERTICAL);
        bar.setBackground(UiKit.solid(this, p.dark ? 0xFF16223A : 0xFFEDF2FC, 14f));
        int pad = UiKit.dp(this, 4);
        bar.setPadding(pad, pad, pad, pad);

        segmentIos = segmentTab("iOS 登录", currentTab == 0);
        segmentProxy = segmentTab("渠道服 / 代理", currentTab == 1);
        segmentModule = segmentTab("模块 / 版本", currentTab == 2);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, UiKit.dp(this, 36), 1f);
        bar.addView(segmentIos, params);
        bar.addView(segmentProxy, new LinearLayout.LayoutParams(
                0, UiKit.dp(this, 36), 1f));
        bar.addView(segmentModule, new LinearLayout.LayoutParams(
                0, UiKit.dp(this, 36), 1f));

        segmentIos.setOnClickListener(v -> switchTab(0));
        segmentProxy.setOnClickListener(v -> switchTab(1));
        segmentModule.setOnClickListener(v -> switchTab(2));
        return bar;
    }

    private TextView segmentTab(String label, boolean active) {
        TextView tab = UiKit.text(this, label, 12.5f, p.text, active);
        tab.setGravity(Gravity.CENTER);
        tab.setBackground(UiKit.solid(this,
                active ? (p.dark ? 0xFF25334F : 0xFFFFFFFF) : Color.TRANSPARENT, 11f));
        return tab;
    }

    /** 读取上次停留的 Tab；首次安装或数据异常时回落到「渠道服 / 代理」。 */
    private int restoreLastTab() {
        int saved = getSharedPreferences(PREFS_UI, MODE_PRIVATE).getInt(PREF_LAST_TAB, DEFAULT_TAB);
        return (saved >= 0 && saved <= 2) ? saved : DEFAULT_TAB;
    }

    private void persistTab(int tab) {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putInt(PREF_LAST_TAB, tab).apply();
    }

    /** 三态切换：0=iOS 登录, 1=渠道服/代理, 2=模块/版本。代理页为同页面内嵌面板。 */
    private void switchTab(int tab) {
        boolean changed = currentTab != tab;
        currentTab = tab;
        persistTab(tab);
        if (changed) {
            ProxyLog.add("[界面] 切换标签页 -> " + tabLabel(tab));
        }
        boolean showIos = tab == 0;
        boolean showProxy = tab == 1;
        boolean showModule = tab == 2;
        panelIos.setVisibility(showIos ? View.VISIBLE : View.GONE);
        panelProxy.setVisibility(showProxy ? View.VISIBLE : View.GONE);
        panelModule.setVisibility(showModule ? View.VISIBLE : View.GONE);
        styleTab(segmentIos, showIos);
        styleTab(segmentProxy, showProxy);
        styleTab(segmentModule, showModule);
        if (showProxy && proxyFragment != null) {
            proxyFragment.onShown();
        }
        if (showModule) {
            renderVersionPanel();
        }
        // 回到经典模式时同步悬浮窗开关（代理页可能刚修改过同一个偏好）
        if (showIos) {
            renderTransport();
        }
        // 共用游戏卡第二枚胶囊随 Tab 切换：经典模式看准备状态，代理模式看深链/运行状态
        renderGameCard();
    }

    /** 供代理页返回按钮调用，切回 iOS 登录页。 */
    public void showIosTab() {
        switchTab(0);
    }

    private static String tabLabel(int tab) {
        return tab == 0 ? "iOS 登录" : tab == 1 ? "渠道服 / 代理" : "模块 / 版本";
    }

    private void styleTab(TextView tab, boolean active) {
        tab.setTextColor(active ? p.text : p.textDim);
        tab.setTypeface(active
                ? android.graphics.Typeface.DEFAULT_BOLD
                : android.graphics.Typeface.DEFAULT);
        tab.setBackground(UiKit.solid(this,
                active ? (p.dark ? 0xFF25334F : 0xFFFFFFFF) : Color.TRANSPARENT, 11f));
    }

    private LinearLayout buildIosPanel() {
        LinearLayout panel = UiKit.column(this);

        // 状态反馈改用底部悬浮提示条，顶部横幅不再占位（上游 v2.2.5）
        banner = UiKit.column(this);

        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);

        card.addView(UiKit.text(this, "准备 iOS 登录", 16f, p.text, true));
        card.addView(UiKit.text(this,
                "先在游戏主页登好账号 → 点下方准备 → 回游戏「切换账号」重登", 11.5f,
                p.textDim, false));
        card.addView(UiKit.spacer(this, 12));

        optionStandard = transportRow("标准缓存（默认）", "适用于光·遇等大多数官服游戏",
                SeedTransportMode.STANDARD);
        optionSaf = transportRow("共享目录（SAF · 阴阳师适用）",
                "授权 Android/media 写入，适配无缓存接口游戏", SeedTransportMode.SAF_MEDIA);
        card.addView(optionStandard, UiKit.matchWrap());
        card.addView(UiKit.spacer(this, 8));
        card.addView(optionSaf, UiKit.matchWrap());

        safRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        safRow.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 13f, 1f));
        safLabel = UiKit.text(this, "待授权 Android/media", 11.5f, p.textDim, false);
        LinearLayout.LayoutParams safEdit = UiKit.weightedWrap(1f);
        safRow.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 4),
                UiKit.dp(this, 6), UiKit.dp(this, 4));
        safRow.addView(safLabel, safEdit);
        TextView safAction = UiKit.text(this, "授权", 12.5f, p.primary, true);
        safActionButton = safAction;
        safAction.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6),
                UiKit.dp(this, 8), UiKit.dp(this, 6));
        safAction.setOnClickListener(v -> authorizeDirectory());
        safRow.addView(safAction);
        safRow.setVisibility(View.GONE);
        card.addView(UiKit.spacer(this, 8));
        card.addView(safRow, UiKit.matchWrap());

        // 兼容开关：默认关闭，按游戏独立记忆（对齐上游 v1.3.1 / v1.3.3）
        tokenRow = compatibilityRow("非空占位凭证（新版阴阳师适用）",
                "默认关闭；重登仍是安卓号时再开启");
        tokenRow.setOnClickListener(v -> toggleNonEmptyToken(!nonEmptyToken));
        tokenToggle = (ToggleView) tokenRow.getTag();
        card.addView(UiKit.spacer(this, 8));
        card.addView(tokenRow, UiKit.matchWrap());

        rememberRow = compatibilityRow("旧版组件记住标记（决战平安京适用）",
                "默认关闭；其他游戏开启会导致切号列表隐藏记录需重登");
        rememberRow.setOnClickListener(v -> toggleRememberAccount(!rememberAccount));
        rememberToggle = (ToggleView) rememberRow.getTag();
        card.addView(UiKit.spacer(this, 8));
        card.addView(rememberRow, UiKit.matchWrap());

        // 与代理模式共用同一个「悬浮窗防冻结」开关：经典模式准备期间显示临时胶囊
        overlayRow = compatibilityRow("悬浮窗防冻结", overlayDescription());
        overlayRow.setOnClickListener(v -> toggleOverlayEnabled(!overlayEffectiveEnabled()));
        overlayToggle = (ToggleView) overlayRow.getTag();
        card.addView(UiKit.spacer(this, 8));
        card.addView(overlayRow, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 14));

        prepareButton = UiKit.text(this, "一键准备 iOS 登录", 15f, p.onPrimary, true);
        prepareButton.setGravity(Gravity.CENTER);
        prepareButton.setBackground(UiKit.solid(this, p.primary, 15f));
        prepareButton.setPadding(0, UiKit.dp(this, 14), 0, UiKit.dp(this, 14));
        prepareButton.setOnClickListener(v -> {
            if (current == null) {
                openPicker();
            } else {
                beginPrepare();
            }
        });
        card.addView(prepareButton, UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 12));
        card.addView(warnBox("若准备前已点开登录弹窗，回游戏必须先点右上角「×」关闭再重开，"
                + "直接点旧列表会一直转圈或触发 1311 登录失效。"), UiKit.matchWrap());

        card.addView(UiKit.spacer(this, 8));
        LinearLayout tips = UiKit.column(this);
        tips.setBackground(UiKit.solid(this, p.dark ? 0xFF16223A : 0xFFF3F6FC, 13f));
        tips.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10),
                UiKit.dp(this, 12), UiKit.dp(this, 10));
        tips.addView(UiKit.text(this,
                "• 切号后若变回安卓号：在「切换账号」里再点登一次即恢复 iOS。", 11.5f,
                p.textDim, false));
        tips.addView(UiKit.text(this,
                "• 想切回安卓角色：在「切换账号」列表删掉该账号记录后重登。", 11.5f,
                p.textDim, false));
        card.addView(tips, UiKit.matchWrap());

        panel.addView(card, UiKit.matchWrap());
        return panel;
    }

    private LinearLayout transportRow(final String title, String desc, final SeedTransportMode value) {
        LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
        row.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 14f, 1f));
        row.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10),
                UiKit.dp(this, 12), UiKit.dp(this, 10));

        LinearLayout textBox = UiKit.column(this);
        textBox.addView(UiKit.text(this, title, 13.5f, p.text, true));
        textBox.addView(UiKit.text(this, desc, 11f, p.textDim, false));
        row.addView(textBox, UiKit.weightedWrap(1f));

        TextView indicator = UiKit.text(this, "○", 15f, p.textDim, true);
        indicator.setTag("indicator");
        row.addView(indicator);

        row.setOnClickListener(v -> selectTransportMode(value));
        return row;
    }

    /** 兼容性开关行：返回的行以 tag 持有开关视图，点击整行即切换。 */
    private LinearLayout compatibilityRow(String title, String desc) {
        LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
        row.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 13f, 1f));
        row.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 8),
                UiKit.dp(this, 11), UiKit.dp(this, 8));
        LinearLayout textBox = UiKit.column(this);
        textBox.addView(UiKit.text(this, title, 12.5f, p.text, true));
        TextView descView = UiKit.text(this, desc, 10.5f, p.textDim, false);
        descView.setTag("desc");
        textBox.addView(descView);
        row.addView(textBox, UiKit.weightedWrap(1f));
        ToggleView toggle = new ToggleView(this, p, false);
        toggle.setTapEnabled(false); // 点击由整行统一处理，避免开关与行双触发抵消
        row.setTag(toggle);
        row.addView(toggle);
        return row;
    }

    private View warnBox(String text) {
        LinearLayout box = UiKit.row(this, Gravity.TOP);
        box.setBackground(UiKit.stroked(this, p.warnBg, withAlpha(p.warn, 0x50), 13f, 1f));
        box.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 9),
                UiKit.dp(this, 11), UiKit.dp(this, 9));
        TextView icon = UiKit.text(this, "!", 13f, p.warn, true);
        icon.setPadding(0, 0, UiKit.dp(this, 8), 0);
        box.addView(icon);
        box.addView(UiKit.text(this, text, 11.5f, p.warn, true), UiKit.weightedWrap(1f));
        return box;
    }

    private LinearLayout buildModulePanel() {
        LinearLayout panel = UiKit.column(this);

        // ---- 适配范围：第一位，各适配游戏 + 本机版本 ----
        scopeBox = UiKit.column(this);
        panel.addView(scopeBox, UiKit.matchWrap());
        panel.addView(UiKit.spacer(this, 12));

        // ---- 功能开关 ----
        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, UiKit.dp(this, 10));
        card.addView(UiKit.text(this, "模块功能", 16f, p.text, true));
        card.addView(UiKit.text(this,
                "默认使用南一框架逻辑：全版本适用，兼容真机 KernelSU / 老 LSPosed。",
                11.5f, p.textDim, false));
        card.addView(UiKit.spacer(this, 6));

        card.addView(switchRow("上游方案(理论全适配)",
                "开启：上游；关闭：南一框架逻辑（默认）",
                ModuleConfig.KEY_USE_UPSTREAM, false), UiKit.matchWrap());
        card.addView(UiKit.spacer(this, 6));

        card.addView(UiKit.text(this, "开启后使用上游方案：", 11.5f, p.textDim, false));
        card.addView(UiKit.text(this, "· MuMu 渠道：让游戏识别为 MuMu 渠道",
                12f, p.text, false), UiKit.matchWrap());
        card.addView(UiKit.text(this, "· MuMu 设备标识：让游戏识别为 MuMu 设备",
                12f, p.text, false), UiKit.matchWrap());
        card.addView(UiKit.text(this, "· 三端字段：让游戏显示 iOS / Android / 模拟器选择",
                12f, p.text, false), UiKit.matchWrap());
        card.addView(UiKit.spacer(this, 4));
        card.addView(UiKit.text(this,
                "开关写入模块配置，重启游戏后生效。",
                11.5f, p.textDim, false));

        panel.addView(card, UiKit.matchWrap());
        panel.addView(UiKit.spacer(this, 12));

        // ---- 版本 ----
        versionBox = UiKit.column(this);
        panel.addView(versionBox, UiKit.matchWrap());
        return panel;
    }

    /**
     * 适配范围卡片。第一行显示运行环境：真机/模拟器、有没有面具、对应的运行模式。
     * 面具直连时按网易包名全量放行；框架模式只认下面列出来的游戏。
     */
    private void renderScopeCard() {
        if (scopeBox == null) {
            return;
        }
        scopeBox.removeAllViews();
        DeviceEnv.Mode mode = DeviceEnv.mode(this);
        boolean wide = mode == DeviceEnv.Mode.ROOT;

        LinearLayout card = UiKit.card(this, p, 22f);
        int pad = UiKit.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        card.addView(UiKit.text(this, "适配范围", 16f, p.text, true));
        card.addView(UiKit.text(this,
                "注入范围由本机环境自动决定（见下）", 11f, p.textDim, false));
        card.addView(UiKit.spacer(this, 10));

        LinearLayout env = UiKit.row(this, Gravity.CENTER_VERTICAL);
        env.setBackground(UiKit.solid(this, p.dark ? 0xFF16223A : 0xFFF4F7FD, 13f));
        env.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 9),
                UiKit.dp(this, 12), UiKit.dp(this, 9));
        LinearLayout envText = UiKit.column(this);
        envText.addView(UiKit.text(this, DeviceEnv.describe(this), 12.5f, p.text, true));
        envText.addView(UiKit.text(this, mode.label + " · " + DeviceEnv.explain(this), 10.5f,
                p.textDim, false));
        env.addView(envText, UiKit.weightedWrap(1f));
        env.addView(UiKit.statusPill(this, wide ? "全量" : "限定",
                p.primary, p.primaryContainer));
        card.addView(env, UiKit.matchWrap());
        card.addView(UiKit.spacer(this, 10));

        card.addView(warnBox(wide
                ? "面具直连：所有网易游戏都会注入（通用 MuMu 伪装）；三端选择仅《光·遇》《第五人格》已验证"
                : "仅《光·遇》《第五人格》《猫和老鼠》《明日之后》会注入模块，请勿在其它应用上启用本模块"));
        card.addView(UiKit.spacer(this, 8));
        card.addView(UiKit.text(this,
                "「一键准备 iOS 登录」不受这里限制：任意开放网页桥接口的网易官服游戏都能在本页直接准备。",
                11f, p.textDim, false));
        card.addView(UiKit.spacer(this, 10));
        for (GameProfile profile : GameProfile.all()) {
            card.addView(adaptRow(profile, true), UiKit.matchWrap());
            card.addView(UiKit.spacer(this, 8));
        }
        card.addView(UiKit.text(this, "模块版本：" + ModuleInfo.versionLabel(this), 11f,
                p.textDim, false));
        scopeBox.addView(card, UiKit.matchWrap());
    }

    /** 一行适配游戏：名称 + 勾选标记 + 包名与本机版本。 */
    private View adaptRow(GameProfile profile, boolean fitted) {
        LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
        row.setBackground(UiKit.solid(this, p.dark ? 0xFF16223A : 0xFFF4F7FD, 13f));
        row.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8),
                UiKit.dp(this, 12), UiKit.dp(this, 8));

        LinearLayout box = UiKit.column(this);
        LinearLayout titleRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, profile.label, 13f, p.text, true),
                UiKit.weightedWrap(1f));
        if (fitted) {
            TextView tag = UiKit.text(this, "已适配", 9.5f, p.primary, true);
            tag.setBackground(UiKit.solid(this, p.primaryContainer, 8f));
            tag.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 2),
                    UiKit.dp(this, 6), UiKit.dp(this, 2));
            titleRow.addView(tag);
        }
        box.addView(titleRow, UiKit.matchWrap());
        box.addView(UiKit.text(this, profile.packageName + " · 本机 "
                        + installedVersion(profile.packageName), 10.5f, p.textDim, false));
        row.addView(box, UiKit.weightedWrap(1f));
        return row;
    }

    private View switchRow(final String title, String desc, final String key, boolean fallback) {
        LinearLayout row = UiKit.row(this, Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));

        LinearLayout textBox = UiKit.column(this);
        textBox.addView(UiKit.text(this, title, 13.5f, p.text, true));
        textBox.addView(UiKit.text(this, desc, 10.5f, p.textDim, false));
        row.addView(textBox, UiKit.weightedWrap(1f));

        ToggleView toggle = new ToggleView(this, p,
                ModuleConfig.editable(this).getBoolean(key, fallback));
        toggle.setOnCheckedChange(new ToggleView.OnCheckedChange() {
            @Override
            public void onCheckedChanged(boolean checked) {
                ModuleConfig.saveBoolean(MainActivity.this, key, checked);
            }
        });
        row.addView(toggle);
        return row;
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    private void renderAll() {
        renderGameCard();
        renderBanner();
        renderTransport();
        renderScopeCard();
        if (panelModule != null && panelModule.getVisibility() == View.VISIBLE) {
            renderVersionPanel();
        }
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
            if (drawable != null) {
                icon.setImageDrawable(drawable);
            } else {
                icon.setImageDrawable(UiKit.solid(this, p.primaryContainer, 10f));
            }
            selector.addView(icon, new LinearLayout.LayoutParams(
                    UiKit.dp(this, 40), UiKit.dp(this, 40)));

            LinearLayout box = UiKit.column(this);
            box.setPadding(UiKit.dp(this, 10), 0, 0, 0);

            LinearLayout nameRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
            TextView name = UiKit.text(this, current.label(), 14.5f, p.text, true);
            name.setSingleLine(true);
            nameRow.addView(name);
            String gameId = detectedGameId;
            if (gameId != null && !gameId.isEmpty()) {
                TextView chip = UiKit.chip(this, gameId, p.onPrimaryContainer, p.primaryContainer);
                LinearLayout.LayoutParams chipParams = UiKit.wrapWrap();
                chipParams.leftMargin = UiKit.dp(this, 6);
                nameRow.addView(chip, chipParams);
            }
            box.addView(nameRow, UiKit.matchWrap());
            String sub = current.packageName()
                    + (current.versionName.isEmpty() ? "" : " · v" + current.versionName);
            TextView subView = UiKit.text(this, sub, 11f, p.textDim, false);
            subView.setSingleLine(true);
            box.addView(subView, UiKit.matchWrap());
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

        TextView action = UiKit.text(this, has ? "更换 ▾" : "选择 ▾", 12f, p.primary, true);
        selector.addView(action);
        gameCard.addView(selector, UiKit.matchWrap());

        if (!has) {
            return;
        }

        LinearLayout pills = UiKit.row(this, Gravity.CENTER_VERTICAL);
        pills.setPadding(0, UiKit.dp(this, 10), 0, 0);

        boolean installed = current.installed;
        pills.addView(UiKit.statusPill(this, installed ? "已安装" : "已卸载",
                        installed ? p.success : p.error,
                        installed ? p.successBg : p.errorBg),
                UiKit.weightedWrap(1f));

        String modeLabel;
        int modeFg;
        int modeBg;
        if (currentTab == 1) {
            // 对齐上游：代理模式看运行状态 / 深链就绪 / 待配深链
            ProxyRuntimeState runtime = MpayProxyService.getRuntimeState();
            if (runtime != null && runtime.running) {
                modeLabel = "代理运行中 :" + runtime.port;
                modeFg = p.success;
                modeBg = p.successBg;
            } else if (proxyFragment != null && proxyFragment.hasDeepLinkReady()) {
                modeLabel = "深链已就绪";
                modeFg = p.success;
                modeBg = p.successBg;
            } else if (proxyFragment != null && proxyFragment.isInspecting()) {
                modeLabel = "检测深链中…";
                modeFg = p.textDim;
                modeBg = p.cardAlt;
            } else {
                modeLabel = "待配深链";
                modeFg = p.warn;
                modeBg = p.warnBg;
            }
        } else if (submittedCurrent) {
            modeLabel = "已准备就绪";
            modeFg = p.success;
            modeBg = p.successBg;
        } else if (unconfirmedCurrent) {
            modeLabel = "已发送 · 待核对";
            modeFg = p.warn;
            modeBg = p.warnBg;
        } else if (transportMode == SeedTransportMode.SAF_MEDIA) {
            modeLabel = safAuthorized ? "目录已授权" : "目录待授权";
            modeFg = safAuthorized ? p.success : p.warn;
            modeBg = safAuthorized ? p.successBg : p.warnBg;
        } else {
            modeLabel = "标准缓存";
            modeFg = p.textDim;
            modeBg = p.cardAlt;
        }
        LinearLayout.LayoutParams pillParams = UiKit.weightedWrap(1f);
        pillParams.leftMargin = UiKit.dp(this, 8);
        pills.addView(UiKit.statusPill(this, modeLabel, modeFg, modeBg), pillParams);

        TextView open = UiKit.text(this, "打开游戏", 12f, p.primary, true);
        open.setGravity(Gravity.CENTER);
        open.setBackground(UiKit.solid(this, p.primaryContainer, 11f));
        int padH = UiKit.dp(this, 10);
        open.setPadding(padH, UiKit.dp(this, 8), padH, UiKit.dp(this, 8));
        open.setOnClickListener(v -> openGame());
        LinearLayout.LayoutParams openParams = UiKit.wrapWrap();
        openParams.leftMargin = UiKit.dp(this, 8);
        pills.addView(open, openParams);

        gameCard.addView(pills, UiKit.matchWrap());
    }

    /** 底部悬浮提示条：深色圆角浮条，点击可关闭，busy 时常显。 */
    private View buildStatusToast() {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setVisibility(View.GONE);
        wrap.setClickable(true);
        wrap.setOnClickListener(v -> {
            if (!busy) {
                main.removeCallbacks(statusToastHide);
                hideStatusToastNow();
            }
        });

        statusToastBox = new LinearLayout(this);
        statusToastBox.setOrientation(LinearLayout.HORIZONTAL);
        statusToastBox.setGravity(Gravity.CENTER_VERTICAL);
        statusToastBox.setPadding(UiKit.dp(this, 15), UiKit.dp(this, 11),
                UiKit.dp(this, 15), UiKit.dp(this, 11));
        statusToastBox.setElevation(UiKit.dp(this, 8));
        wrap.addView(statusToastBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusToastProgress = new ProgressBar(this);
        statusToastProgress.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            statusToastProgress.setIndeterminateTintList(
                    android.content.res.ColorStateList.valueOf(0xFF93C5FD));
        }
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                UiKit.dp(this, 16), UiKit.dp(this, 16));
        progLp.rightMargin = UiKit.dp(this, 10);
        statusToastProgress.setVisibility(View.GONE);
        statusToastBox.addView(statusToastProgress, progLp);

        statusToastIcon = UiKit.text(this, "ⓘ", 13.5f, 0xFFCBD5E1, true);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iconLp.rightMargin = UiKit.dp(this, 10);
        statusToastBox.addView(statusToastIcon, iconLp);

        statusToastText = UiKit.text(this, "", 12.5f, Color.WHITE, true);
        statusToastText.setMaxLines(3);
        statusToastText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusToastBox.addView(statusToastText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** 按 busy / tone / nonce 刷新底部悬浮提示条（对齐上游 FloatingStatusToast）。 */
    private void renderStatusToast(boolean autoHide) {
        if (statusToast == null || statusToastBox == null) {
            return;
        }
        main.removeCallbacks(statusToastHide);
        if (message == null || message.trim().isEmpty()) {
            statusToast.setVisibility(View.GONE);
            return;
        }
        boolean show = busy || (statusNonce > 0L);
        if (!show) {
            statusToast.setVisibility(View.GONE);
            return;
        }
        int accent;
        if (busy) {
            accent = 0xFF93C5FD;
        } else if (tone == StatusTone.SUCCESS) {
            accent = p.success;
        } else if (tone == StatusTone.WARNING) {
            accent = p.warn;
        } else if (tone == StatusTone.ERROR) {
            accent = p.error;
        } else {
            accent = 0xFFCBD5E1;
        }
        int container = p.dark ? 0xF2243046 : 0xEB151D2E;
        statusToastBox.setBackground(UiKit.stroked(this, container,
                withAlpha(accent, 0x59), 20f, 1f));
        statusToastText.setText(message);
        statusToastProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        statusToastIcon.setVisibility(busy ? View.GONE : View.VISIBLE);
        if (!busy) {
            if (tone == StatusTone.SUCCESS) {
                statusToastIcon.setText("✓");
            } else if (tone == StatusTone.WARNING || tone == StatusTone.ERROR) {
                statusToastIcon.setText("!");
            } else {
                statusToastIcon.setText("ⓘ");
            }
            statusToastIcon.setTextColor(accent);
        }
        if (statusToast.getVisibility() != View.VISIBLE) {
            statusToast.setAlpha(0f);
            statusToast.setTranslationY(UiKit.dp(this, 12));
            statusToast.setVisibility(View.VISIBLE);
            statusToast.animate().alpha(1f).translationY(0f).setDuration(180).start();
        }
        if (!busy && autoHide) {
            long duration = message.length() > 26 ? 3400L : 2400L;
            main.postDelayed(statusToastHide, duration);
        }
    }

    private void hideStatusToastNow() {
        if (statusToast == null || busy) {
            return;
        }
        statusToast.animate().alpha(0f).translationY(UiKit.dp(this, 10))
                .setDuration(160)
                .withEndAction(() -> {
                    if (!busy && statusToast != null) {
                        statusToast.setVisibility(View.GONE);
                    }
                }).start();
    }

    /** 供内嵌代理面板调用：展示一条底部悬浮提示（上游 v2.2.5）。 */
    public void showStatusToast(String text, StatusTone resultTone) {
        message = text;
        tone = resultTone;
        statusNonce++;
        renderBanner();
        renderStatusToast(true);
    }

    private void renderBanner() {
        if (banner == null || banner.getParent() == null) {
            return;
        }
        banner.removeAllViews();
        int fg = busy ? p.onPrimaryContainer : p.toneFg(tone);
        int bg = busy ? p.primaryContainer : p.toneBg(tone);
        banner.setBackground(UiKit.stroked(this, bg, withAlpha(fg, 0x2E), 18f, 1f));

        int padH = UiKit.dp(this, 14);
        int padV = UiKit.dp(this, 12);
        banner.setPadding(padH, padV, padH, padV);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);

        TextView dot = UiKit.text(this, busy ? "…" : "ⓘ", busy ? 13f : 15f, fg, true);
        dot.setPadding(0, 0, UiKit.dp(this, 10), 0);
        banner.addView(dot);
        TextView text = UiKit.text(this, message, 12.5f, fg, true);
        banner.addView(text, UiKit.weightedWrap(1f));
    }

    private void renderTransport() {
        styleOption(optionStandard, transportMode == SeedTransportMode.STANDARD);
        styleOption(optionSaf, transportMode == SeedTransportMode.SAF_MEDIA);
        if (tokenToggle != null) {
            tokenToggle.setChecked(nonEmptyToken);
            tokenRow.setAlpha(busy ? 0.55f : 1f);
        }
        if (rememberToggle != null) {
            rememberToggle.setChecked(rememberAccount);
            rememberRow.setAlpha(busy ? 0.55f : 1f);
        }
        refreshOverlayRow();
        if (safRow != null) {
            safRow.setVisibility(transportMode == SeedTransportMode.SAF_MEDIA
                    ? View.VISIBLE : View.GONE);
            if (safLabel != null) {
                safLabel.setText(safAuthorized
                        ? "已授权 Android/media" : "待授权 Android/media");
                safLabel.setTextColor(safAuthorized ? p.success : p.textDim);
            }
            if (safActionButton != null) {
                safActionButton.setText(safAuthorized ? "更换" : "授权");
            }
        }
        if (prepareButton != null) {
            boolean enabled = !busy;
            prepareButton.setAlpha(enabled ? 1f : 0.55f);
            prepareButton.setEnabled(enabled);
            prepareButton.setText(busy ? "准备中…"
                    : (current == null ? "先选择目标游戏" : "一键准备 iOS 登录"));
        }
    }

    private void styleOption(LinearLayout row, boolean selected) {
        if (row == null) {
            return;
        }
        row.setBackground(UiKit.stroked(this,
                selected ? withAlpha(p.primary, p.dark ? 0x33 : 0x1F) : p.cardAlt,
                selected ? p.primary : p.outline, 14f, selected ? 1.4f : 1f));
        View indicator = row.findViewWithTag("indicator");
        if (indicator instanceof TextView) {
            ((TextView) indicator).setText(selected ? "●" : "○");
            ((TextView) indicator).setTextColor(selected ? p.primary : p.textDim);
        }
    }

    // ==================================================================
    // 版本 / 模块面板
    // ==================================================================

    private void renderVersionPanel() {
        if (versionBox == null) {
            return;
        }
        versionBox.removeAllViews();
        int pad = UiKit.dp(this, 16);

        // 版本与更新
        LinearLayout updateCard = UiKit.card(this, p, 22f);
        updateCard.setPadding(pad, pad, pad, pad);
        LinearLayout updateHead = UiKit.row(this, Gravity.CENTER_VERTICAL);
        updateHead.addView(UiKit.text(this, "版本与更新", 15f, p.text, true),
                UiKit.weightedWrap(1f));
        updateHead.addView(UiKit.chip(this,
                "当前 " + ModuleInfo.versionLabel(this),
                p.primary, p.primaryContainer));
        updateCard.addView(updateHead, UiKit.matchWrap());
        updateCard.addView(UiKit.spacer(this, 4));
        updateCard.addView(UiKit.text(this,
                "启动时自动检测，也可手动从 GitHub Release 检查新版本与更新记录。",
                11.5f, p.textDim, false), UiKit.matchWrap());
        updateCard.addView(UiKit.spacer(this, 10));
        checkUpdateButton = UiKit.text(this, "检查更新", 12.5f, p.onPrimaryContainer, true);
        checkUpdateButton.setGravity(Gravity.CENTER);
        checkUpdateButton.setBackground(UiKit.solid(this, p.primaryContainer, 12f));
        checkUpdateButton.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 10),
                UiKit.dp(this, 10), UiKit.dp(this, 10));
        checkUpdateButton.setOnClickListener(v -> checkForAppUpdate(true));
        updateCard.addView(checkUpdateButton, UiKit.matchWrap());
        applyCheckUpdateButtonState();
        versionBox.addView(updateCard, UiKit.matchWrap());
        versionBox.addView(UiKit.spacer(this, 12));

        // 使用说明
        DeviceEnv.Mode mode = DeviceEnv.mode(this);
        LinearLayout help = UiKit.card(this, p, 22f);
        help.setPadding(pad, pad, pad, pad);
        help.addView(UiKit.text(this, "使用说明", 15f, p.text, true));
        help.addView(UiKit.spacer(this, 8));
        help.addView(UiKit.text(this,
                "当前运行模式：" + mode.label + "（" + DeviceEnv.describe(this) + "）\n\n"
                        + "① 面具 + LSPosed（最彻底的一条）：启用模块 → 勾选要用的游戏 → "
                        + "强制停止再启动。只要有面具就全量生效，真机、模拟器都一样，不需要额外容器。\n\n"
                        + "② 免 ROOT · 推荐 Dual Space：把模块和游戏都装进空间 → 长按游戏 → "
                        + "「管理插件」→ 启用本模块 → 作用域选「当前应用」→ 启动游戏。"
                        + "已在 Dual Space 1.94 + Android 16/17 实测可用。\n\n"
                        + "③ 免 ROOT · 元萝卜：能力受限——它内置的引擎在 Android 16/17 上不生效，"
                        + "只在它官方支持的 Android 12～15 上有机会，所以排在最后，不作为推荐路径。\n\n"
                        + "模块做的事：把游戏伪装成 MuMu 模拟器（渠道 + 设备标识），"
                        + "让游戏放出平台选择 / 扫码入口。\n\n"
                        + (mode == DeviceEnv.Mode.ROOT
                        ? "面具直连模式：所有网易游戏都会被注入，改的是「MuMu 伪装」这一层"
                        + "（渠道 + 设备标识），任何网易游戏都吃得到；而「三端自选」属于逐游戏字段，"
                        + "只有《光·遇》《第五人格》实测确认过。非游戏类网易应用已在排除表里，不会被注入。\n\n"
                        : "框架限定模式：只有《光·遇》《第五人格》《猫和老鼠》《明日之后》会注入，"
                        + "其它网易应用一律不动。猫和老鼠 v5.21 在 Dual Space 实测可用。\n\n")
                        + "多开 / 虚拟空间（Dual Space、元萝卜）：游戏跑在宿主进程里，"
                        + "类由沙盒自己的 ClassLoader 加载，模块会在沙盒创建游戏时再注入一次；"
                        + "前提是模块也被装进了沙盒（并勾选宿主作用域）。克隆空间建议先清一次游戏数据，"
                        + "避免旧的渠道值被缓存。\n\n"
                        + "iOS 登录不需要框架配合，任何情况下都可以直接在本页准备 iOS 登录。",
                12f, p.textDim, false));
        help.addView(UiKit.spacer(this, 10));
        TextView account = UiKit.text(this, "微信公众号：" + ModuleInfo.WECHAT_PUBLIC_ACCOUNT,
                12.5f, p.primary, true);
        account.setOnClickListener(v -> {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("微信公众号",
                        ModuleInfo.WECHAT_PUBLIC_ACCOUNT));
                toast("已复制公众号：" + ModuleInfo.WECHAT_PUBLIC_ACCOUNT);
            }
        });
        help.addView(account);
        versionBox.addView(help, UiKit.matchWrap());
    }

    private void applyCheckUpdateButtonState() {
        if (checkUpdateButton == null) {
            return;
        }
        checkUpdateButton.setText(checkingUpdate ? "正在检查更新…" : "检查更新");
        checkUpdateButton.setEnabled(!checkingUpdate);
        checkUpdateButton.setAlpha(checkingUpdate ? 0.6f : 1f);
    }

    /** 启动时静默检测更新；手动检测时给出「已是最新 / 网络异常」反馈。 */
    private void checkForAppUpdate(final boolean manual) {
        if (checkingUpdate) {
            if (manual) {
                toast("正在检查更新…");
            }
            return;
        }
        checkingUpdate = true;
        applyCheckUpdateButtonState();
        ProxyLog.add("[更新] 发起" + (manual ? "手动" : "启动时自动") + "检查更新");
        if (manual) {
            toast("正在检查更新…");
        }
        new Thread(() -> {
            final GameChannelCatalog.AppUpdateCheck result;
            try {
                result = GameChannelCatalog.checkAppUpdateDetailed(
                        getApplicationContext(),
                        GameChannelCatalog.currentMeta(getApplicationContext()));
            } catch (Throwable t) {
                ProxyLog.add("[更新] 检查更新异常: " + t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : ": " + t.getMessage()));
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    applyCheckUpdateButtonState();
                    if (manual) {
                        toast("网络异常，暂时无法检查更新，请检查网络后重试。");
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                checkingUpdate = false;
                applyCheckUpdateButtonState();
                if (result.offer != null) {
                    ProxyLog.add("[更新] 发现新版本: " + result.offer.currentVersion
                            + " -> " + result.offer.latestVersion);
                } else if (result.remoteReached) {
                    ProxyLog.add("[更新] 已是最新版本（GitHub 线路可用）");
                } else {
                    ProxyLog.add("[更新] 检测失败：所有 GitHub 线路均不可达");
                }
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (result.offer != null) {
                    showUpdateDialog(result.offer);
                } else if (manual) {
                    if (result.remoteReached) {
                        toast("当前已是最新版本（"
                                + ModuleInfo.versionLabel(this)
                                + "）。");
                    } else {
                        toast("网络异常，暂时无法检查更新，请检查网络后重试。");
                    }
                }
            });
        }, "app-update-check").start();
    }

    private void showUpdateDialog(final GameChannelCatalog.AppUpdateOffer offer) {
        if (offer == null || isFinishing() || isDestroyed()) {
            return;
        }
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = UiKit.column(this);
        root.setBackground(UiKit.stroked(this, p.card, p.outline, 22f, 1f));
        int pad = UiKit.dp(this, 18);
        root.setPadding(pad, pad, pad, UiKit.dp(this, 14));

        LinearLayout titleRow = UiKit.row(this, Gravity.CENTER_VERTICAL);
        titleRow.addView(UiKit.text(this, "发现新版本", 17f, p.text, true),
                UiKit.weightedWrap(1f));
        titleRow.addView(UiKit.chip(this,
                "最新 " + GameChannelCatalog.formatVersionLabel(offer.latestVersion),
                p.primary, p.primaryContainer));
        root.addView(titleRow, UiKit.matchWrap());

        root.addView(UiKit.spacer(this, 6));
        root.addView(UiKit.text(this,
                "当前版本 " + GameChannelCatalog.formatVersionLabel(offer.currentVersion)
                        + "  →  最新版本 "
                        + GameChannelCatalog.formatVersionLabel(offer.latestVersion),
                12f, p.textDim, false), UiKit.matchWrap());

        String changelog = offer.changelog == null ? "" : offer.changelog.trim();
        if (!changelog.isEmpty()) {
            root.addView(UiKit.spacer(this, 10));
            ScrollView changelogScroll = new ScrollView(this);
            changelogScroll.setVerticalScrollBarEnabled(false);
            changelogScroll.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 14f, 1f));
            TextView body = UiKit.text(this, changelog, 12f, p.text, false);
            int bodyPad = UiKit.dp(this, 12);
            body.setPadding(bodyPad, bodyPad, bodyPad, bodyPad);
            body.setLineSpacing(UiKit.dp(this, 2), 1f);
            changelogScroll.addView(body, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            changelogScroll.post(() -> changelogScroll.scrollTo(0, 0));
            int approxLines = 0;
            for (String line : changelog.split("\n", -1)) {
                approxLines += Math.max(1, (int) Math.ceil(line.length() / 22.0));
            }
            // 日志区高度：按内容估算，但不超过「弹窗可用高度 - 标题/按钮等固定区域」
            int availDp = Math.round(UiKit.dialogMaxHeightPx(this)
                    / getResources().getDisplayMetrics().density);
            int maxLogDp = Math.max(72, Math.min(210, availDp - 230));
            int heightDp = Math.min(maxLogDp, Math.max(56, approxLines * 18 + 26));
            root.addView(changelogScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, heightDp)));
        }

        root.addView(UiKit.spacer(this, 14));

        LinearLayout actions = UiKit.row(this, Gravity.CENTER_VERTICAL);
        TextView later = UiKit.text(this, "稍后再说", 13f, p.textDim, true);
        later.setGravity(Gravity.CENTER);
        later.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 10),
                UiKit.dp(this, 10), UiKit.dp(this, 10));
        later.setBackground(UiKit.stroked(this, p.cardAlt, p.outline, 12f, 1f));
        later.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams laterLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        laterLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(later, laterLp);

        TextView go = UiKit.text(this, "前往 GitHub", 13f, p.onPrimary, true);
        go.setGravity(Gravity.CENTER);
        go.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 10),
                UiKit.dp(this, 10), UiKit.dp(this, 10));
        go.setBackground(UiKit.solid(this, p.primary, 12f));
        go.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(offer.releaseUrl);
        });
        actions.addView(go, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(actions, UiKit.matchWrap());

        // 网络不佳时的备用入口：跳转 QQ 群 / QQ 频道下载
        root.addView(UiKit.spacer(this, 10));
        LinearLayout fallbackRow = UiKit.row(this, Gravity.CENTER);
        fallbackRow.setGravity(Gravity.CENTER);
        fallbackRow.addView(UiKit.text(this, "网络不佳？", 11f, p.textDim, false));
        TextView qqGroup = UiKit.text(this, "跳转QQ群下载", 11.5f, p.primary, true);
        qqGroup.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 4),
                UiKit.dp(this, 6), UiKit.dp(this, 4));
        qqGroup.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(QQ_GROUP_URL);
        });
        fallbackRow.addView(qqGroup);
        fallbackRow.addView(UiKit.text(this, "·", 11.5f, p.textDim, false));
        TextView qqChannel = UiKit.text(this, "跳转QQ频道下载", 11.5f, p.primary, true);
        qqChannel.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 4),
                UiKit.dp(this, 6), UiKit.dp(this, 4));
        qqChannel.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(QQ_CHANNEL_URL);
        });
        fallbackRow.addView(qqChannel);
        root.addView(fallbackRow, UiKit.matchWrap());

        UiKit.setDialogContent(dialog, root);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0x00000000));
            window.setGravity(Gravity.CENTER);
            window.setDimAmount(0.45f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        UiKit.showDialogAdaptive(dialog);
    }

    private void openExternalUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            toast("无法打开链接，请手动访问：" + url);
        }
    }

    private void renderVersionPanelQuiet() {
        if (panelModule != null && panelModule.getVisibility() == View.VISIBLE) {
            renderVersionPanel();
        }
    }

    /** 本机安装版本；未安装时给出明确文案。 */
    private String installedVersion(String packageName) {
        try {
            String version = GameTarget.getPackageInfo(getPackageManager(), packageName).versionName;
            return (version == null || version.isEmpty()) ? "--" : version;
        } catch (Throwable t) {
            return "未安装";
        }
    }


    // ==================================================================
    // 交互
    // ==================================================================

    private void openPicker() {
        if (busy) {
            return;
        }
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

    private AppPickerDialog pickerDialog;

    private void loadInstalledApps() {
        if (loadingApps) {
            return;
        }
        loadingApps = true;
        if (pickerDialog != null) {
            pickerDialog.setApps(installedApps, true);
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                final List<InstalledApp> apps = GameTarget.listLauncherApps(MainActivity.this);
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
        }, "InstalledApps");
        thread.setDaemon(true);
        thread.start();
    }

    private void selectGame(InstalledApp app) {
        if (busy) {
            return;
        }
        current = GameTarget.inspect(this, app.spec);
        ProxyLog.add("[界面] 选择目标游戏: " + current.label() + " (" + current.packageName() + ")");
        BridgePrefs.get(this).edit()
                .putString(BridgePrefs.KEY_SELECTED_PACKAGE, current.spec.packageName)
                .putString(BridgePrefs.KEY_SELECTED_NAME, current.spec.displayName)
                .apply();
        refreshState(true);
        renderAll();
        // 游戏为经典模式与代理模式共用：选择变化后同步代理面板
        if (proxyFragment != null) {
            proxyFragment.syncSharedGame();
        }
    }

    private void openGame() {
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        try {
            if (!GameTarget.open(this, current.packageName())) {
                ProxyLog.add("[界面] 打开游戏失败: " + current.label());
                showMessage("无法打开「" + current.label() + "」。", StatusTone.ERROR);
            } else {
                ProxyLog.add("[界面] 打开游戏: " + current.label() + " (" + current.packageName() + ")");
            }
        } catch (Throwable t) {
            ProxyLog.add("[界面] 打开游戏异常: " + current.label() + " / " + t);
            showMessage("无法打开「" + current.label() + "」，请手动启动。", StatusTone.WARNING);
        }
    }

    private void selectTransportMode(SeedTransportMode value) {
        if (busy) {
            return;
        }
        transportMode = value;
        ProxyLog.add("[准备] 写入方式切换为: " + value);
        if (current != null) {
            SeedStorage.setTransportMode(this, current.packageName(), value);
            safAuthorized = SeedStorage.hasValidDirectoryGrant(this, current.packageName());
        }
        renderTransport();
        renderGameCard();
    }

    private void toggleNonEmptyToken(boolean enabled) {
        if (busy) {
            return;
        }
        nonEmptyToken = enabled;
        ProxyLog.add("[准备] 非空占位凭证 -> " + (enabled ? "开" : "关"));
        if (current != null) {
            SeedStorage.setNonEmptyTokenEnabled(this, current.packageName(), enabled);
        }
        renderTransport();
    }

    private void toggleRememberAccount(boolean enabled) {
        if (busy) {
            return;
        }
        rememberAccount = enabled;
        ProxyLog.add("[准备] 记住账号（is_remember） -> " + (enabled ? "开" : "关"));
        if (current != null) {
            SeedStorage.setRememberAccountEnabled(this, current.packageName(), enabled);
        }
        renderTransport();
    }

    /** 悬浮窗开关的实际生效状态：开关与系统权限都满足时才算开启。 */
    private boolean overlayEffectiveEnabled() {
        return MpayProxyService.isOverlayEnabled(this)
                && MpayProxyService.hasOverlayPermission(this);
    }

    private String overlayDescription() {
        boolean saved = MpayProxyService.isOverlayEnabled(this);
        boolean granted = MpayProxyService.hasOverlayPermission(this);
        if (saved && granted) {
            return "准备期间显示悬浮胶囊，完成后自动消失";
        }
        if (saved && !granted) {
            return "尚未授予悬浮窗权限，开启将前往授权";
        }
        return "减少拉起游戏网页时本地服务被系统后台冻结";
    }

    /** 经典模式与代理模式共用同一个悬浮窗偏好，任一侧修改后两侧显示同步。 */
    private void refreshOverlayRow() {
        if (overlayRow == null || overlayToggle == null) {
            return;
        }
        overlayToggle.setChecked(overlayEffectiveEnabled());
        overlayRow.setAlpha(busy ? 0.55f : 1f);
        View desc = overlayRow.findViewWithTag("desc");
        if (desc instanceof TextView) {
            ((TextView) desc).setText(overlayDescription());
        }
    }

    /** 对齐上游 toggleProxyOverlay：未授权时先跳系统设置，返回后自动打开。 */
    private void toggleOverlayEnabled(boolean enabled) {
        if (busy) {
            return;
        }
        if (enabled && !MpayProxyService.hasOverlayPermission(this)) {
            pendingEnableOverlayAfterPermission = true;
            ProxyLog.add("[悬浮窗] 开启「悬浮窗防冻结」需要系统权限，跳转授权页");
            showMessage("请授予「显示在其他应用上层」悬浮窗权限，返回后将自动开启。",
                    StatusTone.WARNING);
            MpayProxyService.openOverlayPermissionSettings(this);
            refreshOverlayRow();
            return;
        }
        pendingEnableOverlayAfterPermission = false;
        ProxyLog.add("[悬浮窗] 「悬浮窗防冻结」开关 -> " + (enabled ? "开" : "关"));
        MpayProxyService.setOverlayEnabled(this, enabled);
        MpayProxyService.syncOverlayIfRunning(this);
        if (!enabled && classicOverlay != null) {
            classicOverlay.hide();
            classicOverlay = null;
        }
        refreshOverlayRow();
        showMessage(enabled ? "已开启悬浮窗防冻结，代理运行期间将显示悬浮球。"
                : "已关闭悬浮窗防冻结。",
                enabled ? StatusTone.SUCCESS : StatusTone.NEUTRAL);
    }

    /** 代理页关闭悬浮窗时也收起经典模式的临时胶囊。 */
    public void hideClassicOverlay() {
        if (classicOverlay != null) {
            classicOverlay.hide();
            classicOverlay = null;
        }
    }

    private void authorizeDirectory() {
        if (busy) {
            return;
        }
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        launchDirectoryPicker(current.spec, false);
    }

    private void launchDirectoryPicker(GameSpec spec, boolean resumePrepare) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        directorySpec = spec;
        resumePrepareAfterGrant = resumePrepare;
        setBusy(true);
        ProxyLog.add("[准备] 请求 Android/media 目录授权（游戏 " + spec.packageName + "）");
        showMessage("请选择内部存储 Android/media（或 " + spec.packageName + "）目录。",
                StatusTone.WARNING);
        try {
            startActivityForResult(SeedStorage.directoryIntent(), REQ_DIRECTORY);
        } catch (Throwable t) {
            directorySpec = null;
            resumePrepareAfterGrant = false;
            setBusy(false);
            showMessage("系统目录选择器不可用。", StatusTone.ERROR);
        }
    }

    private void beginPrepare() {
        if (busy) {
            return;
        }
        if (current == null) {
            showMessage("请先选择目标游戏。", StatusTone.WARNING);
            return;
        }
        final GameSpec spec = current.spec;
        final SeedTransportMode selectedMode = transportMode;
        final boolean selectedNonEmptyToken = nonEmptyToken;
        final boolean selectedRememberAccount = rememberAccount;
        setBusy(true);
        ProxyLog.add("[准备] 开始准备: 游戏=" + spec.displayName + " (" + spec.packageName
                + ")，写入方式=" + selectedMode + "，非空 Token=" + selectedNonEmptyToken
                + "，记住账号=" + selectedRememberAccount
                + "，悬浮窗=" + (MpayProxyService.isOverlayEnabled(this)
                && MpayProxyService.hasOverlayPermission(this)));
        showMessage("正在连接「" + spec.displayName + "」准备 iOS 登录…", StatusTone.NEUTRAL);

        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final GameTarget target = GameTarget.verify(MainActivity.this, spec);
                    final MpayBridgeSession next = new MpayBridgeSession(MainActivity.this,
                            target, selectedMode, selectedNonEmptyToken, selectedRememberAccount,
                            new MpayBridgeSession.Listener() {
                        @Override
                        public void onSubmitted(String gameId, boolean confirmed, boolean usedSaf) {
                            ProxyLog.add("[准备] 游戏已提交: gameId=" + gameId + "，独立回调=" + confirmed
                                    + "，写入方式=" + (usedSaf ? "SAF" : "直写"));
                            String text = confirmed
                                    ? "准备完成，回「" + target.appLabel + "」点「切换账号」重登即可。"
                                    : "请求已发送（无独立回调），回「" + target.appLabel
                                    + "」点「切换账号」重登核对即可。";
                            complete(text, confirmed ? StatusTone.SUCCESS : StatusTone.WARNING);
                        }

                        @Override
                        public void onFailed(String errorMessage) {
                            ProxyLog.add("[准备] 失败: " + errorMessage);
                            complete(errorMessage, StatusTone.ERROR);
                        }
                    });
                    ProxyLog.add("[准备] 本地桥接会话已就绪，拉起游戏网页容器…");
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                next.close();
                                return;
                            }
                            if (session != null) {
                                session.close();
                            }
                            session = next;
                            refreshState(false);
                            renderAll();
                            if (MpayProxyService.isOverlayEnabled(MainActivity.this)
                                    && MpayProxyService.hasOverlayPermission(MainActivity.this)) {
                                if (classicOverlay == null) {
                                    classicOverlay = new ClassicPrepareOverlay(MainActivity.this,
                                            () -> complete("已取消本次 iOS 登录准备。", StatusTone.NEUTRAL));
                                }
                                classicOverlay.show("准备 iOS 中…");
                            }
                            next.start();
                        }
                    });
                } catch (final DirectoryAccessRequired e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            launchDirectoryPicker(spec, true);
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            String text = e.getMessage();
                            if (text == null || text.isEmpty()) {
                                text = "准备失败，请检查目录授权或剩余空间后重试。";
                            }
                            complete(text, StatusTone.ERROR);
                        }
                    });
                }
            }
        }, "NeteaseBridgeSetup");
        thread.setDaemon(true);
        thread.start();
    }

    private void complete(String text, StatusTone resultTone) {
        ProxyLog.add("[准备] 结束: " + text);
        if (classicOverlay != null) {
            classicOverlay.hide();
            classicOverlay = null;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        setBusy(false);
        refreshState(false);
        showMessage(text, resultTone);
        renderAll();
    }

    private void setBusy(boolean value) {
        busy = value;
        renderTransport();
        renderGameCard();
        renderStatusToast(!value);
    }

    private void showMessage(String text, StatusTone resultTone) {
        message = text;
        tone = resultTone;
        statusNonce++;
        renderBanner();
        renderStatusToast(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 代理页（渠道网页登录）结果转发给内嵌 Fragment
        if (proxyFragment != null
                && requestCode == ProxyFragment.REQ_WEB_LOGIN) {
            proxyFragment.handleActivityResult(requestCode, resultCode, data);
            return;
        }
        if (requestCode != REQ_DIRECTORY) {
            return;
        }
        final GameSpec spec = directorySpec;
        final boolean resume = resumePrepareAfterGrant;
        directorySpec = null;
        resumePrepareAfterGrant = false;

        Uri uri = data == null ? null : data.getData();
        if (spec == null || resultCode != RESULT_OK || uri == null) {
            setBusy(false);
            showMessage(resume ? "未授权目录，本次准备已取消。" : "已取消目录授权。",
                    resume ? StatusTone.WARNING : StatusTone.NEUTRAL);
            return;
        }

        final Uri treeUri = uri;
        final int flags = data.getFlags();
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    SeedStorage.saveDirectoryGrant(MainActivity.this, spec.packageName, treeUri, flags);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            refreshState(false);
                            renderAll();
                            if (resume) {
                                if (current != null
                                        && current.packageName().equals(spec.packageName)) {
                                    beginPrepare();
                                } else {
                                    showMessage("已保存目录授权，请重新选择目标游戏。",
                                            StatusTone.WARNING);
                                }
                            } else {
                                showMessage("已保存「" + spec.displayName + "」目录授权。",
                                        StatusTone.SUCCESS);
                            }
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            String text = e.getMessage();
                            showMessage(text == null || text.isEmpty() ? "目录授权失败，请重试。" : text,
                                    StatusTone.WARNING);
                        }
                    });
                }
            }
        }, "DirectoryGrant");
        thread.setDaemon(true);
        thread.start();
    }

    // ==================================================================
    // 状态同步
    // ==================================================================

    private void restoreSelectedGame() {
        SharedPreferences prefs = BridgePrefs.get(this);
        String pkg = prefs.getString(BridgePrefs.KEY_SELECTED_PACKAGE, null);
        if (pkg == null || pkg.isEmpty()) {
            return;
        }
        String name = prefs.getString(BridgePrefs.KEY_SELECTED_NAME, pkg);
        current = GameTarget.inspect(this, new GameSpec(pkg, name, null));
    }

    private void refreshState(boolean updateMessage) {
        boolean prevSubmitted = submittedCurrent;
        boolean prevUnconfirmed = unconfirmedCurrent;
        String prevMessage = message;
        if (current == null) {
            detectedGameId = null;
            submittedCurrent = false;
            unconfirmedCurrent = false;
            safAuthorized = false;
            if (updateMessage && !busy) {
                message = "请先选择目标网易游戏。";
                tone = StatusTone.NEUTRAL;
                renderBanner();
            }
            return;
        }

        String pkg = current.packageName();
        SharedPreferences prefs = BridgePrefs.get(this);
        detectedGameId = prefs.getString(BridgePrefs.lastGameIdKey(pkg), null);

        boolean samePackage = pkg.equals(prefs.getString(BridgePrefs.KEY_STATE_PACKAGE, null));
        String state = samePackage ? prefs.getString(BridgePrefs.KEY_STATE, "") : "";
        if (state == null) {
            state = "";
        }
        boolean operationMatches = String.valueOf(prefs.getString(BridgePrefs.KEY_OPERATION, "new"))
                .equals(String.valueOf(prefs.getString(BridgePrefs.KEY_COMPLETED_OPERATION, "old")));
        submittedCurrent = "submitted".equals(state) && operationMatches;
        unconfirmedCurrent = "unconfirmed".equals(state) && operationMatches;

        transportMode = SeedStorage.getTransportMode(this, pkg);
        nonEmptyToken = SeedStorage.isNonEmptyTokenEnabled(this, pkg);
        rememberAccount = SeedStorage.isRememberAccountEnabled(this, pkg);
        safAuthorized = SeedStorage.hasValidDirectoryGrant(this, pkg);

        if (!updateMessage || busy) {
            return;
        }
        String gameName = current.label();
        String newText;
        StatusTone newTone;
        if (submittedCurrent) {
            newText = "准备完成，回「" + gameName + "」点「切换账号」重登即可。";
            newTone = StatusTone.SUCCESS;
        } else if (unconfirmedCurrent) {
            newText = "请求已发送（无独立回调），回「" + gameName + "」点「切换账号」重登核对即可。";
            newTone = StatusTone.WARNING;
        } else if ("failed".equals(state)) {
            String lastError = prefs.getString(BridgePrefs.KEY_LAST_ERROR,
                    "操作未完成，请重试。");
            newText = lastError;
            newTone = StatusTone.ERROR;
        } else if ("preparing".equals(state)) {
            newText = "操作未完成；若已离开网页，请关闭网页后重试。";
            newTone = StatusTone.WARNING;
        } else {
            newText = "先在「" + gameName + "」登录账号，再点下方按钮一键准备。";
            newTone = StatusTone.NEUTRAL;
        }
        if (newText == null) {
            newText = "";
        }
        boolean changed = !newText.equals(prevMessage) || newTone != tone;
        boolean classicTransition = changed && ((submittedCurrent && !prevSubmitted)
                || (unconfirmedCurrent && !prevUnconfirmed) || newTone == StatusTone.ERROR);
        if (changed) {
            message = newText;
            tone = newTone;
            if (classicTransition) {
                statusNonce++;
            }
            renderBanner();
            if (classicTransition) {
                renderStatusToast(true);
            }
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
