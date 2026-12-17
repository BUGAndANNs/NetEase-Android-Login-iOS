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
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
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
    private WindowManager.LayoutParams layoutParams;

    private boolean expanded;
    private boolean snappedRight = true;
    private float yRatio = 0.28f;
    private ProxyTargetMode currentMode = ProxyTargetMode.OFFICIAL_ANDROID;
    private List<ChannelType> loggedInChannels = new ArrayList<>();

    public ProxyFloatingOverlay(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
    }

    public void showOrUpdate(ProxyTargetMode mode, List<ChannelType> channels) {
        runOnMain(() -> {
            currentMode = mode == null ? ProxyTargetMode.OFFICIAL_ANDROID : mode;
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
        layoutParams = null;
        expanded = false;
        if (view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Throwable ignored) {
            }
        }
    }

    private void setExpandedInternal(boolean expand) {
        expanded = expand;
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
                    chip.setOnClickListener(v -> {
                        callback.onSwitchMode(new ProxyTargetMode.Channel(ch));
                        setExpandedInternal(false);
                    });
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
