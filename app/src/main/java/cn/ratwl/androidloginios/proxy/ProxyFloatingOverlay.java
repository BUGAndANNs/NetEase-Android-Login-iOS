package cn.ratwl.androidloginios.proxy;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountEntry;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;
import cn.ratwl.androidloginios.ui.UiKit;

/**
 * 代理运行时的悬浮胶囊（移植自上游 v2.0.5 的 ProxyFloatingOverlay.kt）。
 * 用 SYSTEM_ALERT_WINDOW 挂在屏幕边缘：折叠时显示当前模式，展开后可切安卓/iOS 官服、
 * 已登录渠道服和该渠道的生效账号，也能打开主界面或停止代理。
 * 顺带让代理进程保持前台可见，减少切回游戏后被国产 ROM 冻结的概率。
 * 多账号交互跟上游一致：点已登录渠道先切过去并展开账号列表，触发条常驻，当前账号打勾高亮。
 */
public final class ProxyFloatingOverlay {

    /** 悬浮窗操作回调。 */
    public interface Callback {
        void onSwitchMode(ProxyTargetMode mode);
        /** 切换渠道服下当前生效的账号（多账号模式），随后仍走正常的模式切换流程。 */
        void onSwitchChannelAccount(ChannelType channel, String accountKey);
        void onOpenMainApp();
        void onStopProxy();
    }

    static final int COLOR_SURFACE_PILL = Color.parseColor("#D6141B2D");
    private static final int COLOR_SURFACE_PANEL = Color.parseColor("#EB141B2D");
    static final int COLOR_BORDER = Color.parseColor("#38FFFFFF");
    private static final int COLOR_ACCENT = Color.parseColor("#2563EB");
    static final int COLOR_CHIP_IDLE = Color.parseColor("#24FFFFFF");
    static final int COLOR_MUTED_TEXT = Color.parseColor("#CBD5E1");
    private static final int COLOR_DANGER = Color.parseColor("#DC2626");

    private final Context context;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager windowManager;

    private View rootView;
    private LinearLayout pillContainer;
    private LinearLayout panelContainer;
    private ImageView pillIcon;
    private TextView pillLabel;
    private ImageView panelIcon;
    private TextView panelTitle;
    private TextView androidChip;
    private TextView iosChip;
    private LinearLayout channelSection;
    private LinearLayout channelGrid;
    private LinearLayout savedQrSection;
    private LinearLayout savedQrList;
    private LinearLayout accountSection;
    private TextView accountHeaderLabel;
    private TextView accountChevron;
    private MaxHeightScrollView accountScroll;
    private LinearLayout accountList;
    private WindowManager.LayoutParams layoutParams;

    private boolean expanded;
    private boolean accountsExpanded;
    private boolean snappedRight = true;
    private float yRatio = 0.28f;
    private ProxyTargetMode currentMode = ProxyTargetMode.OFFICIAL_ANDROID;
    private String currentGameKey = "";
    private List<ChannelType> loggedInChannels = new ArrayList<>();
    private List<SavedQrChannelAccount> savedQrAccounts = new ArrayList<>();

    public ProxyFloatingOverlay(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
    }

    public void showOrUpdate(ProxyTargetMode mode, String gameKey, List<ChannelType> channels,
                             List<SavedQrChannelAccount> savedQr) {
        runOnMain(() -> {
            ProxyTargetMode next = mode == null ? ProxyTargetMode.OFFICIAL_ANDROID : mode;
            if (!next.id().equals(currentMode.id())) {
                accountsExpanded = false;
            }
            currentMode = next;
            currentGameKey = gameKey == null ? "" : gameKey;
            loggedInChannels = channels == null ? new ArrayList<>() : new ArrayList<>(channels);
            savedQrAccounts = savedQr == null ? new ArrayList<>() : new ArrayList<>(savedQr);
            if (!Settings.canDrawOverlays(context)) {
                hideInternal();
                return;
            }
            if (rootView == null) {
                attachInternal();
            }
            refreshContentInternal();
        });
    }

    public void hide() {
        runOnMain(this::hideInternal);
    }

    public void onScreenMetricsChanged() {
        runOnMain(() -> {
            View view = rootView;
            WindowManager.LayoutParams lp = layoutParams;
            if (view == null || lp == null) {
                return;
            }
            int[] size = screenSize();
            int marginX = dp(10);
            lp.y = clamp((int) (size[1] * yRatio), dp(24), Math.max(dp(24), size[1] - dp(64)));
            if (expanded) {
                lp.x = clamp(lp.x, marginX, Math.max(marginX, size[0] - view.getWidth() - marginX));
            } else {
                lp.x = snappedRight ? Math.max(marginX, size[0] - view.getWidth() - marginX) : marginX;
            }
            if (accountScroll != null) {
                accountScroll.requestLayout();
            }
            updateLayoutSafely(view, lp);
            view.post(() -> clampToScreen(!expanded));
        });
    }

    private void runOnMain(Runnable block) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block.run();
        } else {
            main.post(block);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attachInternal() {
        if (windowManager == null || !Settings.canDrawOverlays(context)) {
            return;
        }
        int[] size = screenSize();
        FrameLayout root = new FrameLayout(context);
        LinearLayout pill = buildCollapsedPill();
        LinearLayout panel = buildExpandedPanel();
        panel.setVisibility(View.GONE);
        root.addView(pill);
        root.addView(panel);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Math.max(dp(10), size[0] - dp(92));
        params.y = clamp((int) (size[1] * yRatio), dp(36), Math.max(dp(36), size[1] - dp(80)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        final int[] downRaw = new int[2];
        final int[] start = new int[2];
        final boolean[] dragging = {false};
        pill.setOnTouchListener((v, event) -> {
            WindowManager.LayoutParams lp = layoutParams;
            if (lp == null) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRaw[0] = (int) event.getRawX();
                    downRaw[1] = (int) event.getRawY();
                    start[0] = lp.x;
                    start[1] = lp.y;
                    dragging[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) event.getRawX() - downRaw[0];
                    int dy = (int) event.getRawY() - downRaw[1];
                    if (!dragging[0] && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                        dragging[0] = true;
                    }
                    if (dragging[0]) {
                        int[] screen = screenSize();
                        int vw = root.getWidth() > 0 ? root.getWidth() : dp(78);
                        int vh = root.getHeight() > 0 ? root.getHeight() : dp(34);
                        lp.x = clamp(start[0] + dx, dp(6), Math.max(dp(6), screen[0] - vw - dp(6)));
                        lp.y = clamp(start[1] + dy, dp(20), Math.max(dp(20), screen[1] - vh - dp(20)));
                        updateLayoutSafely(root, lp);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (dragging[0]) {
                        int[] screen = screenSize();
                        int vw = root.getWidth() > 0 ? root.getWidth() : dp(78);
                        snappedRight = (lp.x + vw / 2) >= screen[0] / 2;
                        yRatio = clamp(lp.y / (float) Math.max(1, screen[1]), 0.05f, 0.90f);
                        clampToScreen(true);
                    } else {
                        setExpandedInternal(true);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (dragging[0]) {
                        clampToScreen(true);
                    }
                    return true;
                default:
                    return false;
            }
        });

        boolean added;
        try {
            windowManager.addView(root, params);
            added = true;
        } catch (Throwable err) {
            ProxyLog.add("悬浮窗显示失败: " + err.getMessage());
            added = false;
        }
        if (added) {
            rootView = root;
            pillContainer = pill;
            panelContainer = panel;
            layoutParams = params;
            expanded = false;
            ProxyLog.add("[悬浮窗] 悬浮胶囊已显示");
            root.post(() -> clampToScreen(true));
        }
    }

    private void hideInternal() {
        View view = rootView;
        rootView = null;
        pillContainer = null;
        panelContainer = null;
        pillIcon = null;
        pillLabel = null;
        panelIcon = null;
        panelTitle = null;
        androidChip = null;
        iosChip = null;
        channelSection = null;
        channelGrid = null;
        savedQrSection = null;
        savedQrList = null;
        accountSection = null;
        accountHeaderLabel = null;
        accountChevron = null;
        accountScroll = null;
        accountList = null;
        layoutParams = null;
        expanded = false;
        accountsExpanded = false;
        if (view != null && windowManager != null) {
            ProxyLog.add("[悬浮窗] 悬浮界面已隐藏");
            try {
                windowManager.removeView(view);
            } catch (Throwable ignored) {
            }
        }
    }

    private void setExpandedInternal(boolean expand) {
        if (expanded != expand) {
            ProxyLog.add(expand ? "[悬浮窗] 展开面板" : "[悬浮窗] 收起面板");
        }
        expanded = expand;
        if (!expand) {
            accountsExpanded = false;
        }
        if (pillContainer != null) pillContainer.setVisibility(expand ? View.GONE : View.VISIBLE);
        if (panelContainer != null) panelContainer.setVisibility(expand ? View.VISIBLE : View.GONE);
        refreshContentInternal();
        if (rootView != null) rootView.post(() -> clampToScreen(!expand));
    }

    private void refreshContentInternal() {
        String shortLabel;
        if (currentMode == ProxyTargetMode.OFFICIAL_ANDROID) {
            shortLabel = "安卓";
        } else if (currentMode == ProxyTargetMode.OFFICIAL_IOS) {
            shortLabel = "iOS";
        } else if (currentMode instanceof ProxyTargetMode.SavedQr) {
            shortLabel = ChannelStore.qrChannelDisplayName(
                    ((ProxyTargetMode.SavedQr) currentMode).loginChannel);
        } else {
            shortLabel = ((ProxyTargetMode.Channel) currentMode).channelType.shortName;
        }
        applyModeIcon(pillIcon, currentMode);
        applyModeIcon(panelIcon, currentMode);
        if (pillLabel != null) pillLabel.setText(shortLabel);
        if (panelTitle != null) panelTitle.setText(currentMode.displayName());
        styleModeChip(androidChip, currentMode == ProxyTargetMode.OFFICIAL_ANDROID);
        styleModeChip(iosChip, currentMode == ProxyTargetMode.OFFICIAL_IOS);
        rebuildChannelChipsInternal();
        rebuildSavedQrChipsInternal();
        rebuildAccountSelectorInternal();
    }

    /** 扫码缓存模式按 loginChannel 反查品牌图标。 */
    private static ChannelType channelTypeForQr(String loginChannel) {
        if (loginChannel == null) {
            return null;
        }
        for (ChannelType t : ChannelType.values()) {
            if (loginChannel.equals(t.loginChannel)) {
                return t;
            }
        }
        return null;
    }

    /** 悬浮面板「扫码缓存」区：最多展示 4 个，点选即切换到该缓存账号模式。 */
    private void rebuildSavedQrChipsInternal() {
        if (savedQrSection == null || savedQrList == null) {
            return;
        }
        savedQrList.removeAllViews();
        if (savedQrAccounts.isEmpty()) {
            savedQrSection.setVisibility(View.GONE);
            return;
        }
        savedQrSection.setVisibility(View.VISIBLE);
        String activeQrId = currentMode instanceof ProxyTargetMode.SavedQr
                ? ((ProxyTargetMode.SavedQr) currentMode).recordId : null;
        int limit = Math.min(4, savedQrAccounts.size());
        for (int idx = 0; idx < limit; idx++) {
            final SavedQrChannelAccount acct = savedQrAccounts.get(idx);
            final boolean selected = acct.id != null && acct.id.equals(activeQrId);
            TextView chip = UiKit.text(context,
                    (selected ? "✓ " : "") + acct.displayLabel,
                    11.5f, COLOR_MUTED_TEXT, selected);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(dp(9), dp(6), dp(9), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (idx > 0) {
                lp.topMargin = dp(4);
            }
            chip.setLayoutParams(lp);
            styleModeChip(chip, selected);
            chip.setOnClickListener(v -> {
                callback.onSwitchMode(new ProxyTargetMode.SavedQr(
                        acct.id, acct.loginChannel, acct.displayLabel));
                setExpandedInternal(false);
            });
            savedQrList.addView(chip);
        }
    }

    private void applyModeIcon(ImageView icon, ProxyTargetMode mode) {
        if (icon == null) {
            return;
        }
        String shortLabel = null;
        if (mode == ProxyTargetMode.OFFICIAL_ANDROID) {
            icon.setImageResource(R.drawable.ic_brand_android);
            icon.setColorFilter(Color.parseColor("#4ADE80"));
        } else if (mode == ProxyTargetMode.OFFICIAL_IOS) {
            icon.setImageResource(R.drawable.ic_brand_apple);
            icon.setColorFilter(Color.WHITE);
        } else {
            ChannelType ch;
            if (mode instanceof ProxyTargetMode.SavedQr) {
                ch = channelTypeForQr(((ProxyTargetMode.SavedQr) mode).loginChannel);
            } else {
                ch = ((ProxyTargetMode.Channel) mode).channelType;
            }
            if (ch == null) {
                icon.setImageResource(R.drawable.ic_brand_android);
                icon.setColorFilter(Color.parseColor("#4ADE80"));
                return;
            }
            int res;
            switch (ch) {
                case APPLE: res = R.drawable.ic_brand_apple; break;
                case M4399: res = R.drawable.ic_brand_4399; break;
                case BILIBILI: res = R.drawable.ic_brand_bilibili; break;
                case HUAWEI: res = R.drawable.ic_brand_huawei; break;
                case HONOR: res = R.drawable.ic_brand_honor; break;
                case VIVO: res = R.drawable.ic_brand_vivo; break;
                case OPPO: res = R.drawable.ic_brand_oppo; break;
                case MYAPP: res = R.drawable.ic_brand_wechat; break;
                case MYAPP_QQ: res = R.drawable.ic_brand_qq; break;
                case IOS_QQ: res = R.drawable.ic_brand_qq; break;
                case UC: res = R.drawable.ic_brand_uc; break;
                default: res = R.drawable.ic_brand_android; break;
            }
            icon.setImageResource(res);
            if (ch == ChannelType.M4399 || ch == ChannelType.UC) {
                icon.clearColorFilter();
            } else {
                int tint;
                switch (ch) {
                    case BILIBILI: tint = Color.parseColor("#FF85AD"); break;
                    case HUAWEI: tint = Color.parseColor("#F87171"); break;
                    case HONOR: tint = Color.parseColor("#60A5FA"); break;
                    case VIVO: tint = Color.parseColor("#818CF8"); break;
                    case OPPO: tint = Color.parseColor("#34D399"); break;
                    case MYAPP: tint = Color.parseColor("#4ADE80"); break;
                    case MYAPP_QQ: tint = Color.parseColor("#38BDF8"); break;
                    case IOS_QQ: tint = Color.parseColor("#38BDF8"); break;
                    default: tint = Color.WHITE; break;
                }
                icon.setColorFilter(tint);
            }
        }
    }

    private void rebuildChannelChipsInternal() {
        if (channelSection == null || channelGrid == null) {
            return;
        }
        channelGrid.removeAllViews();
        if (loggedInChannels.isEmpty()) {
            channelSection.setVisibility(View.GONE);
            return;
        }
        channelSection.setVisibility(View.VISIBLE);
        ChannelType active = currentMode instanceof ProxyTargetMode.Channel
                ? ((ProxyTargetMode.Channel) currentMode).channelType : null;
        int cols = loggedInChannels.size() <= 2 ? loggedInChannels.size() : 3;
        for (int i = 0; i < loggedInChannels.size(); i += cols) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowLp.topMargin = dp(6);
            }
            row.setLayoutParams(rowLp);
            for (int c = 0; c < cols; c++) {
                final ChannelType ch = i + c < loggedInChannels.size()
                        ? loggedInChannels.get(i + c) : null;
                if (ch != null) {
                    // 与上游一致：渠道胶囊内边距 8/6、单行居中、加粗 11.5sp
                    TextView chip = UiKit.text(context, ch.shortName, 11.5f, COLOR_MUTED_TEXT, true);
                    chip.setGravity(Gravity.CENTER);
                    chip.setPadding(dp(8), dp(6), dp(8), dp(6));
                    chip.setMaxLines(1);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    if (c < cols - 1) lp.rightMargin = dp(6);
                    chip.setLayoutParams(lp);
                    styleModeChip(chip, ch == active);
                    chip.setOnClickListener(v -> onChannelChosen(ch));
                    row.addView(chip);
                } else {
                    View spacer = new View(context);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                    if (c < cols - 1) lp.rightMargin = dp(6);
                    spacer.setLayoutParams(lp);
                    row.addView(spacer);
                }
            }
            channelGrid.addView(row);
        }
    }

    /**
     * 点已登录渠道：单账号直接切换并收起；多账号先切到该渠道，再展开内联账号列表，
     * 选完自动收起。
     */
    private void onChannelChosen(final ChannelType channel) {
        ChannelAccountSummary summary = ChannelStore.summarizeAccount(context, currentGameKey, channel);
        List<ChannelAccountEntry> accounts = summary == null ? null : summary.accounts;
        ProxyLog.add("[悬浮窗] 点击渠道: " + channel.shortName + "（账号数="
                + (accounts == null ? 0 : accounts.size()) + "）");
        if (accounts == null || accounts.size() <= 1) {
            callback.onSwitchMode(new ProxyTargetMode.Channel(channel));
            setExpandedInternal(false);
            return;
        }
        callback.onSwitchMode(new ProxyTargetMode.Channel(channel));
        accountsExpanded = true;
        ProxyLog.add("[悬浮窗] 自动展开 " + channel.shortName + " 的账号列表");
        refreshContentInternal();
        if (rootView != null) {
            rootView.post(() -> clampToScreen(false));
        }
    }

    /**
     * 内联账号选择区：当前模式是已登录渠道且账号数大于 1 时，显示「账号：昵称 N ▾」触发条；
     * 展开后列出该渠道所有账号，当前账号打勾并按品牌蓝高亮，点其它账号即切换并收起。
     */
    private void rebuildAccountSelectorInternal() {
        if (accountSection == null || accountHeaderLabel == null || accountChevron == null
                || accountScroll == null || accountList == null) {
            return;
        }
        ChannelType activeChannel = currentMode instanceof ProxyTargetMode.Channel
                ? ((ProxyTargetMode.Channel) currentMode).channelType : null;
        ChannelAccountSummary summary = activeChannel == null
                ? null : ChannelStore.summarizeAccount(context, currentGameKey, activeChannel);
        List<ChannelAccountEntry> accounts = summary == null || summary.accounts == null
                ? new ArrayList<ChannelAccountEntry>() : summary.accounts;

        if (activeChannel == null || accounts.size() <= 1) {
            accountSection.setVisibility(View.GONE);
            accountsExpanded = false;
            accountScroll.setVisibility(View.GONE);
            accountList.removeAllViews();
            return;
        }
        accountSection.setVisibility(View.VISIBLE);

        ChannelAccountEntry activeEntry = null;
        for (ChannelAccountEntry entry : accounts) {
            if (entry.key != null && entry.key.equals(summary.activeKey)) {
                activeEntry = entry;
                break;
            }
        }
        if (activeEntry == null) {
            activeEntry = accounts.get(0);
        }
        accountHeaderLabel.setText("账号：" + accountDisplayName(activeEntry));
        accountChevron.setText(accounts.size() + (accountsExpanded ? " ▴" : " ▾"));

        if (!accountsExpanded) {
            accountScroll.setVisibility(View.GONE);
            accountList.removeAllViews();
            return;
        }
        accountScroll.setVisibility(View.VISIBLE);
        accountList.removeAllViews();

        // 重名账号追加尾标区分（与上游一致：取 uid / key 末 4 位）
        final Map<String, Integer> nickCounts = new HashMap<>();
        for (ChannelAccountEntry entry : accounts) {
            String name = accountDisplayName(entry);
            Integer count = nickCounts.get(name);
            nickCounts.put(name, count == null ? 1 : count + 1);
        }
        final ChannelAccountEntry activeFinal = activeEntry;
        final ChannelType channelFinal = activeChannel;
        for (int idx = 0; idx < accounts.size(); idx++) {
            final ChannelAccountEntry entry = accounts.get(idx);
            final boolean current = entry == activeFinal
                    || (entry.key != null && entry.key.equals(activeFinal.key));
            String name = accountDisplayName(entry);
            String tail = "";
            Integer count = nickCounts.get(name);
            if (count != null && count > 1) {
                String t = tailOf(entry);
                if (!t.isEmpty()) {
                    tail = " (…" + t + ")";
                }
            }
            String label = (current ? "✓ " : "") + name + tail;
            TextView item = UiKit.text(context, label, 11.5f, COLOR_MUTED_TEXT, current);
            item.setSingleLine(true);
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setPadding(dp(9), dp(6), dp(9), dp(6));
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (idx > 0) {
                itemLp.topMargin = dp(4);
            }
            item.setLayoutParams(itemLp);
            styleModeChip(item, current);
            item.setOnClickListener(v -> {
                ProxyLog.add("[悬浮窗] 选择 " + channelFinal.shortName + " 账号: " + name
                        + (current ? "（当前已是该账号）" : ""));
                if (!current) {
                    callback.onSwitchChannelAccount(channelFinal, entry.key);
                }
                setExpandedInternal(false);
            });
            accountList.addView(item);
        }
        accountScroll.scrollTo(0, 0);
        accountScroll.requestLayout();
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
        return uid.isEmpty() ? "已登录" : maskId(uid);
    }

    /** 重名账号尾标：优先 uid，其次账号 key，取末 4 位。 */
    private static String tailOf(ChannelAccountEntry entry) {
        if (entry == null) {
            return "";
        }
        String base = entry.uid == null ? "" : entry.uid.trim();
        if (base.isEmpty()) {
            base = entry.key == null ? "" : entry.key.trim();
        }
        if (base.isEmpty()) {
            return "";
        }
        return base.length() <= 4 ? base : base.substring(base.length() - 4);
    }

    /** 账号列表限高：竖屏最多 220dp、横屏最多 128dp，并按屏幕剩余高度收紧（对齐上游）。 */
    private int computeAccountListMaxHeight() {
        int[] size = screenSize();
        boolean landscape = size[0] > size[1];
        int channelRows = 0;
        if (!loggedInChannels.isEmpty()) {
            int cols = loggedInChannels.size() <= 2 ? loggedInChannels.size() : 3;
            channelRows = (loggedInChannels.size() + cols - 1) / cols;
        }
        int reserved = dp(200) + channelRows * dp(36);
        int available = Math.max(dp(72), size[1] - reserved);
        int cap = landscape ? dp(128) : dp(220);
        return Math.min(available, cap);
    }

    private static String maskId(String id) {
        if (id == null || id.trim().isEmpty()) return "";
        String v = id.trim();
        if (v.length() <= 6) return v;
        return v.substring(0, 3) + "***" + v.substring(v.length() - 3);
    }

    /** 按内容自适应高度、但不超过最大值的滚动容器（上游 MaxHeightScrollView 移植）。 */
    private final class MaxHeightScrollView extends ScrollView {
        MaxHeightScrollView(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxPx = Math.max(1, computeAccountListMaxHeight());
            int clampedSpec = MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, clampedSpec);
        }
    }

    private void clampToScreen(boolean snapEdge) {
        View view = rootView;
        WindowManager.LayoutParams lp = layoutParams;
        if (view == null || lp == null) {
            return;
        }
        int[] screen = screenSize();
        int vw = view.getWidth() > 0 ? view.getWidth() : dp(78);
        int vh = view.getHeight() > 0 ? view.getHeight() : dp(34);
        int marginX = dp(10);
        int marginY = dp(24);
        int maxX = Math.max(marginX, screen[0] - vw - marginX);
        int maxY = Math.max(marginY, screen[1] - vh - marginY);
        lp.x = snapEdge ? (snappedRight ? maxX : marginX) : clamp(lp.x, marginX, maxX);
        lp.y = clamp(lp.y, marginY, maxY);
        updateLayoutSafely(view, lp);
    }

    private void updateLayoutSafely(View view, WindowManager.LayoutParams params) {
        if (windowManager == null) {
            return;
        }
        try {
            windowManager.updateViewLayout(view, params);
        } catch (Throwable ignored) {
        }
    }

    private LinearLayout buildCollapsedPill() {
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(7), dp(12), dp(7));
        pill.setAlpha(0.88f);
        pill.setElevation(dp(4));
        pill.setBackground(roundedBg(COLOR_SURFACE_PILL, dp(18), COLOR_BORDER));

        pillIcon = new ImageView(context);
        pillIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        iconLp.rightMargin = dp(6);
        pill.addView(pillIcon, iconLp);

        pillLabel = UiKit.text(context, "", 12f, Color.WHITE, true);
        pillLabel.setIncludeFontPadding(false);
        pillLabel.setMaxLines(1);
        pill.addView(pillLabel, UiKit.wrapWrap());
        return pill;
    }

    private LinearLayout buildExpandedPanel() {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));
        panel.setElevation(dp(6));
        panel.setBackground(roundedBg(COLOR_SURFACE_PANEL, dp(16), COLOR_BORDER));
        // 与上游一致保持窄面板：最长 240dp，超长账号昵称省略号截断，不会把悬浮面板撑变形
        int[] screen = screenSize();
        int panelWidth = Math.min(dp(240), Math.max(dp(200), screen[0] - dp(24)));
        panel.setLayoutParams(new FrameLayout.LayoutParams(
                panelWidth, FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        panelIcon = new ImageView(context);
        panelIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        iconLp.rightMargin = dp(6);
        header.addView(panelIcon, iconLp);

        panelTitle = UiKit.text(context, "", 12.5f, Color.WHITE, true);
        panelTitle.setMaxLines(1);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(10);
        header.addView(panelTitle, titleLp);

        TextView collapse = UiKit.text(context, "收起", 11.5f, COLOR_MUTED_TEXT, false);
        collapse.setPadding(dp(8), dp(4), dp(8), dp(4));
        collapse.setBackground(roundedBg(COLOR_CHIP_IDLE, dp(8), null));
        collapse.setOnClickListener(v -> setExpandedInternal(false));
        header.addView(collapse, UiKit.wrapWrap());
        panel.addView(header);

        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setLayoutParams(rowParams(10));
        androidChip = buildActionTextView("安卓官服");
        LinearLayout.LayoutParams androidLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        androidLp.rightMargin = dp(6);
        androidChip.setLayoutParams(androidLp);
        androidChip.setOnClickListener(v -> switchMode(ProxyTargetMode.OFFICIAL_ANDROID));
        iosChip = buildActionTextView("iOS 官服");
        iosChip.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        iosChip.setOnClickListener(v -> switchMode(ProxyTargetMode.OFFICIAL_IOS));
        modeRow.addView(androidChip);
        modeRow.addView(iosChip);
        panel.addView(modeRow);

        channelSection = new LinearLayout(context);
        channelSection.setOrientation(LinearLayout.VERTICAL);
        channelSection.setVisibility(View.GONE);
        channelSection.setLayoutParams(rowParams(8));
        TextView channelHeader = UiKit.text(context, "已登录渠道", 10.5f, COLOR_MUTED_TEXT, false);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(5);
        channelSection.addView(channelHeader, headerLp);
        channelGrid = new LinearLayout(context);
        channelGrid.setOrientation(LinearLayout.VERTICAL);
        channelGrid.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        channelSection.addView(channelGrid);
        panel.addView(channelSection);

        // 扫码缓存快捷切换区（v2.2.5）：有缓存账号时才显示，最多列 4 个
        savedQrSection = new LinearLayout(context);
        savedQrSection.setOrientation(LinearLayout.VERTICAL);
        savedQrSection.setVisibility(View.GONE);
        savedQrSection.setLayoutParams(rowParams(8));
        TextView savedQrHeader = UiKit.text(context, "扫码缓存", 10.5f, COLOR_MUTED_TEXT, false);
        LinearLayout.LayoutParams savedHeaderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        savedHeaderLp.bottomMargin = dp(5);
        savedQrSection.addView(savedQrHeader, savedHeaderLp);
        savedQrList = new LinearLayout(context);
        savedQrList.setOrientation(LinearLayout.VERTICAL);
        savedQrList.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        savedQrSection.addView(savedQrList);
        panel.addView(savedQrSection);

        // 内联账号选择区（上游 v2.0.5 样式）：触发条 + 可展开账号列表
        accountSection = new LinearLayout(context);
        accountSection.setOrientation(LinearLayout.VERTICAL);
        accountSection.setVisibility(View.GONE);
        accountSection.setLayoutParams(rowParams(8));

        LinearLayout accountTrigger = new LinearLayout(context);
        accountTrigger.setOrientation(LinearLayout.HORIZONTAL);
        accountTrigger.setGravity(Gravity.CENTER_VERTICAL);
        accountTrigger.setPadding(dp(9), dp(6), dp(9), dp(6));
        accountTrigger.setBackground(roundedBg(COLOR_CHIP_IDLE, dp(10), COLOR_BORDER));
        accountTrigger.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        accountTrigger.setOnClickListener(v -> {
            accountsExpanded = !accountsExpanded;
            ProxyLog.add(accountsExpanded ? "[悬浮窗] 展开账号列表" : "[悬浮窗] 收起账号列表");
            rebuildAccountSelectorInternal();
            if (rootView != null) {
                rootView.post(() -> clampToScreen(false));
            }
        });

        accountHeaderLabel = UiKit.text(context, "", 11.5f, Color.WHITE, true);
        accountHeaderLabel.setSingleLine(true);
        accountHeaderLabel.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.rightMargin = dp(6);
        accountTrigger.addView(accountHeaderLabel, labelLp);

        accountChevron = UiKit.text(context, "", 11f, COLOR_MUTED_TEXT, false);
        accountChevron.setSingleLine(true);
        accountTrigger.addView(accountChevron, UiKit.wrapWrap());

        accountScroll = new MaxHeightScrollView(context);
        accountScroll.setVisibility(View.GONE);
        accountScroll.setVerticalScrollBarEnabled(true);
        accountScroll.setScrollbarFadingEnabled(false);
        accountScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = dp(5);
        accountScroll.setLayoutParams(scrollLp);

        accountList = new LinearLayout(context);
        accountList.setOrientation(LinearLayout.VERTICAL);
        accountList.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        accountScroll.addView(accountList);

        accountSection.addView(accountTrigger);
        accountSection.addView(accountScroll);
        panel.addView(accountSection);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setLayoutParams(rowParams(8));
        TextView openMain = buildActionTextView("主界面");
        openMain.setTextColor(Color.WHITE);
        openMain.setBackground(roundedBg(COLOR_CHIP_IDLE, dp(10), COLOR_BORDER));
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        openLp.rightMargin = dp(6);
        openMain.setLayoutParams(openLp);
        openMain.setOnClickListener(v -> {
            setExpandedInternal(false);
            callback.onOpenMainApp();
        });
        TextView stop = buildActionTextView("停止代理");
        stop.setTextColor(Color.WHITE);
        stop.setBackground(roundedBg(COLOR_DANGER, dp(10), null));
        stop.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        stop.setOnClickListener(v -> callback.onStopProxy());
        actionRow.addView(openMain);
        actionRow.addView(stop);
        panel.addView(actionRow);
        return panel;
    }

    private void switchMode(ProxyTargetMode mode) {
        ProxyLog.add("[悬浮窗] 切换模式按钮: " + mode.displayName());
        callback.onSwitchMode(mode);
        setExpandedInternal(false);
    }

    private LinearLayout.LayoutParams rowParams(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        return lp;
    }

    private TextView buildActionTextView(String label) {
        TextView view = UiKit.text(context, label, 12f, COLOR_MUTED_TEXT, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), dp(7), dp(12), dp(7));
        view.setMinWidth(dp(82));
        view.setMaxLines(1);
        return view;
    }

    private void styleModeChip(TextView view, boolean selected) {
        if (view == null) {
            return;
        }
        view.setTextColor(selected ? Color.WHITE : COLOR_MUTED_TEXT);
        view.setBackground(roundedBg(selected ? COLOR_ACCENT : COLOR_CHIP_IDLE, dp(10),
                selected ? null : COLOR_BORDER));
    }

    static GradientDrawable roundedBg(int fill, int radius, Integer stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radius);
        drawable.setColor(fill);
        if (stroke != null) {
            drawable.setStroke(1, stroke);
        }
        return drawable;
    }

    private int[] screenSize() {
        if (windowManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            return new int[]{bounds.width(), bounds.height()};
        }
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private int dp(float value) {
        return UiKit.dp(context, value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
