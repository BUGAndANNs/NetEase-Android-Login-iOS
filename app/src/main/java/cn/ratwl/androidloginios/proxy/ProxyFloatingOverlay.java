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
import java.util.List;

import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountEntry;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;
import cn.ratwl.androidloginios.ui.UiKit;

/**
 * 代理运行期间的悬浮胶囊（上游 v2.0.4 ProxyFloatingOverlay.kt 的 Java 移植）。
 *
 * <p>以 SYSTEM_ALERT_WINDOW 显示在屏幕边缘：折叠态显示当前模式；点击展开后可快捷切换
 * 安卓 / iOS 官服、已登录渠道服、打开主界面或停止代理。同时让代理进程保持前台可见状态，
 * 降低切回游戏时被国产 ROM 后台冻结的概率。</p>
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
    private LinearLayout accountPickerSection;
    private LinearLayout accountPickerList;
    private ScrollView accountPickerScroll;
    private TextView accountPickerTitle;
    private WindowManager.LayoutParams layoutParams;

    private boolean expanded;
    private boolean accountPickerOpen;
    private boolean snappedRight = true;
    private float yRatio = 0.28f;
    private ProxyTargetMode currentMode = ProxyTargetMode.OFFICIAL_ANDROID;
    private String currentGameKey = "";
    private List<ChannelType> loggedInChannels = new ArrayList<>();

    public ProxyFloatingOverlay(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
    }

    public void showOrUpdate(ProxyTargetMode mode, String gameKey, List<ChannelType> channels) {
        runOnMain(() -> {
            currentMode = mode == null ? ProxyTargetMode.OFFICIAL_ANDROID : mode;
            currentGameKey = gameKey == null ? "" : gameKey;
            loggedInChannels = channels == null ? new ArrayList<>() : new ArrayList<>(channels);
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
        accountPickerSection = null;
        accountPickerList = null;
        accountPickerScroll = null;
        accountPickerTitle = null;
        layoutParams = null;
        expanded = false;
        accountPickerOpen = false;
        if (view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Throwable ignored) {
            }
        }
    }

    private void setExpandedInternal(boolean expand) {
        expanded = expand;
        if (!expand) {
            // 收起时回到主面板，避免下次展开仍停留在账号列表
            accountPickerOpen = false;
            if (accountPickerSection != null) accountPickerSection.setVisibility(View.GONE);
            if (channelSection != null) channelSection.setVisibility(View.VISIBLE);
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
    }

    private void applyModeIcon(ImageView icon, ProxyTargetMode mode) {
        if (icon == null) {
            return;
        }
        if (mode == ProxyTargetMode.OFFICIAL_ANDROID) {
            icon.setImageResource(R.drawable.ic_brand_android);
            icon.setColorFilter(Color.parseColor("#4ADE80"));
        } else if (mode == ProxyTargetMode.OFFICIAL_IOS) {
            icon.setImageResource(R.drawable.ic_brand_apple);
            icon.setColorFilter(Color.WHITE);
        } else {
            ChannelType ch = ((ProxyTargetMode.Channel) mode).channelType;
            int res;
            switch (ch) {
                case M4399: res = R.drawable.ic_brand_4399; break;
                case BILIBILI: res = R.drawable.ic_brand_bilibili; break;
                case HUAWEI: res = R.drawable.ic_brand_huawei; break;
                case HONOR: res = R.drawable.ic_brand_honor; break;
                case VIVO: res = R.drawable.ic_brand_vivo; break;
                case OPPO: res = R.drawable.ic_brand_oppo; break;
                case MYAPP: res = R.drawable.ic_brand_wechat; break;
                case MYAPP_QQ: res = R.drawable.ic_brand_qq; break;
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
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            if (i > 0) {
                LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) row.getLayoutParams();
                rowLp.topMargin = dp(6);
            }
            for (int c = 0; c < cols; c++) {
                final ChannelType ch = i + c < loggedInChannels.size()
                        ? loggedInChannels.get(i + c) : null;
                if (ch != null) {
                    TextView chip = buildActionTextView(ch.shortName);
                    chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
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

    /** 点击已登录渠道：多账号时展开账号选择列表，单账号时直接切换。 */
    private void onChannelChosen(final ChannelType channel) {
        ChannelAccountSummary summary = ChannelStore.summarizeAccount(context, currentGameKey, channel);
        List<ChannelAccountEntry> accounts = summary == null ? null : summary.accounts;
        if (accounts == null || accounts.size() <= 1) {
            callback.onSwitchMode(new ProxyTargetMode.Channel(channel));
            setExpandedInternal(false);
            return;
        }
        showAccountPicker(channel, accounts, summary.activeKey);
    }

    /** 在面板内切换到「选择账号」视图，列出该渠道已保存的所有账号。 */
    private void showAccountPicker(final ChannelType channel, List<ChannelAccountEntry> accounts,
                                   String activeKey) {
        accountPickerOpen = true;
        if (channelSection != null) channelSection.setVisibility(View.GONE);
        if (accountPickerSection != null) accountPickerSection.setVisibility(View.VISIBLE);
        if (accountPickerTitle != null) {
            accountPickerTitle.setText(channel.displayName + " · " + accounts.size() + " 个账号");
        }
        if (accountPickerList != null) {
            accountPickerList.removeAllViews();
            final TextView[] activeRowRef = new TextView[1];
            for (int idx = 0; idx < accounts.size(); idx++) {
                final ChannelAccountEntry entry = accounts.get(idx);
                boolean active = entry.key != null && entry.key.equals(activeKey);
                String label = (entry.nick == null || entry.nick.trim().isEmpty())
                        ? "账号 " + maskId(entry.uid) : entry.nick.trim();
                if (entry.uid != null && !entry.uid.trim().isEmpty()
                        && !label.equals(entry.uid.trim())) {
                    label = label + " · " + maskId(entry.uid);
                }
                if (active) label = label + "  ✓";
                TextView row = buildActionTextView(label);
                row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                row.setSingleLine(true);
                row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.setPadding(dp(12), dp(7), dp(12), dp(7));
                row.setMinHeight(dp(36));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (idx > 0) rowLp.topMargin = dp(5);
                row.setLayoutParams(rowLp);
                styleModeChip(row, active);
                row.setOnClickListener(v -> {
                    callback.onSwitchChannelAccount(channel, entry.key);
                    setExpandedInternal(false);
                });
                accountPickerList.addView(row);
                if (active) activeRowRef[0] = row;
            }
            // 账号多时限制列表高度，避免悬浮窗超出屏幕；常显滚动条提示还能继续滑
            if (accountPickerScroll != null) {
                int[] size = screenSize();
                int maxH = Math.max(dp(160), (int) (size[1] * 0.5f));
                if (accounts.size() > 6) {
                    accountPickerScroll.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, maxH));
                } else {
                    accountPickerScroll.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                }
                accountPickerScroll.post(() -> {
                    if (accountPickerScroll == null) return;
                    if (activeRowRef[0] != null) {
                        accountPickerScroll.scrollTo(0, Math.max(0, activeRowRef[0].getTop() - dp(3)));
                    } else {
                        accountPickerScroll.scrollTo(0, 0);
                    }
                });
            }
        }
        if (rootView != null) rootView.post(() -> clampToScreen(false));
    }

    /** 从「选择账号」视图返回主面板。 */
    private void closeAccountPicker() {
        accountPickerOpen = false;
        if (accountPickerSection != null) accountPickerSection.setVisibility(View.GONE);
        if (channelSection != null) channelSection.setVisibility(View.VISIBLE);
        rebuildChannelChipsInternal();
        if (rootView != null) rootView.post(() -> clampToScreen(false));
    }

    private static String maskId(String id) {
        if (id == null || id.trim().isEmpty()) return "";
        String v = id.trim();
        if (v.length() <= 6) return v;
        return v.substring(0, 3) + "***" + v.substring(v.length() - 3);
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
        // 固定上限宽度：账号昵称很长时省略号截断，不会把悬浮面板撑变形
        int[] screen = screenSize();
        int panelWidth = Math.min(dp(300), Math.max(dp(220), screen[0] - dp(24)));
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

        TextView collapse = UiKit.text(context, "收起", 11.5f, COLOR_MUTED_TEXT, true);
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

        // 账号选择视图：点击多渠道的渠道服时替换「已登录渠道」区域
        accountPickerSection = new LinearLayout(context);
        accountPickerSection.setOrientation(LinearLayout.VERTICAL);
        accountPickerSection.setVisibility(View.GONE);
        accountPickerSection.setLayoutParams(rowParams(8));
        LinearLayout pickerHeader = new LinearLayout(context);
        pickerHeader.setOrientation(LinearLayout.HORIZONTAL);
        pickerHeader.setGravity(Gravity.CENTER_VERTICAL);
        pickerHeader.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView back = UiKit.text(context, "‹ 返回", 11f, COLOR_MUTED_TEXT, true);
        back.setPadding(dp(2), dp(2), dp(8), dp(2));
        back.setOnClickListener(v -> closeAccountPicker());
        pickerHeader.addView(back, UiKit.wrapWrap());
        accountPickerTitle = UiKit.text(context, "选择账号", 10.5f, COLOR_MUTED_TEXT, false);
        LinearLayout.LayoutParams pickerTitleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        accountPickerTitle.setLayoutParams(pickerTitleLp);
        pickerHeader.addView(accountPickerTitle);
        accountPickerSection.addView(pickerHeader);

        ScrollView pickerScroll = new ScrollView(context);
        accountPickerScroll = pickerScroll;
        pickerScroll.setVerticalScrollBarEnabled(true);
        pickerScroll.setScrollbarFadingEnabled(false);
        pickerScroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        pickerScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        accountPickerList = new LinearLayout(context);
        accountPickerList.setOrientation(LinearLayout.VERTICAL);
        accountPickerList.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        pickerScroll.addView(accountPickerList);
        accountPickerSection.addView(pickerScroll);
        panel.addView(accountPickerSection);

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
