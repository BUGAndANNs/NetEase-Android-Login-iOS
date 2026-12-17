package cn.ratwl.androidloginios.proxy;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import cn.ratwl.androidloginios.R;
import cn.ratwl.androidloginios.ui.UiKit;

/**
 * 经典 iOS 登录准备期间的临时悬浮提示（上游 v2.0.4 ClassicPrepareOverlay.kt 的 Java 移植）。
 *
 * <p>仅在单次准备窗口内显示「准备 iOS 中…」与「取消」，准备完成 / 失败 / 用户取消后自动消失。
 * 与代理悬浮窗共用悬浮窗权限，但不会长期驻留。</p>
 */
public final class ClassicPrepareOverlay {

    private final Context appContext;
    private final Runnable onCancel;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager windowManager;

    private LinearLayout rootView;
    private TextView labelView;
    private WindowManager.LayoutParams layoutParams;
    private boolean snappedRight = true;
    private float yRatio = 0.18f;

    public ClassicPrepareOverlay(Context context, Runnable onCancel) {
        this.appContext = context.getApplicationContext();
        this.onCancel = onCancel;
        this.windowManager = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
    }

    public void show(String label) {
        runOnMain(() -> {
            if (!Settings.canDrawOverlays(appContext)) {
                hideInternal();
                return;
            }
            if (rootView == null) {
                attachInternal(label == null || label.isEmpty() ? "准备 iOS 中…" : label);
            } else if (labelView != null) {
                labelView.setText(label);
            }
        });
    }

    public void hide() {
        runOnMain(this::hideInternal);
    }

    public void onScreenMetricsChanged(Configuration newConfig) {
        runOnMain(() -> {
            View view = rootView;
            WindowManager.LayoutParams lp = layoutParams;
            if (view == null || lp == null) {
                return;
            }
            int[] size = screenSize();
            lp.y = clamp((int) (size[1] * yRatio), dp(24), Math.max(dp(24), size[1] - dp(64)));
            clampToScreen(view, lp);
            view.post(() -> clampToScreen(view, lp));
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
    private void attachInternal(String label) {
        if (windowManager == null) {
            return;
        }
        int[] size = screenSize();
        LinearLayout pill = new LinearLayout(appContext);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), dp(7), dp(8), dp(7));
        pill.setAlpha(0.90f);
        pill.setElevation(dp(4));
        pill.setBackground(ProxyFloatingOverlay.roundedBg(ProxyFloatingOverlay.COLOR_SURFACE_PILL, dp(18),
                ProxyFloatingOverlay.COLOR_BORDER));

        ImageView icon = new ImageView(appContext);
        icon.setImageResource(R.drawable.ic_brand_apple);
        icon.setColorFilter(Color.WHITE);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        iconLp.rightMargin = dp(6);
        pill.addView(icon, iconLp);

        labelView = UiKit.text(appContext, label, 12f, Color.WHITE, true);
        labelView.setIncludeFontPadding(false);
        labelView.setMaxLines(1);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.rightMargin = dp(8);
        pill.addView(labelView, labelLp);

        TextView cancel = UiKit.text(appContext, "取消", 11f,
                ProxyFloatingOverlay.COLOR_MUTED_TEXT, true);
        cancel.setPadding(dp(7), dp(3), dp(7), dp(3));
        cancel.setBackground(ProxyFloatingOverlay.roundedBg(ProxyFloatingOverlay.COLOR_CHIP_IDLE, dp(10), null));
        cancel.setOnClickListener(v -> {
            hideInternal();
            onCancel.run();
        });
        pill.addView(cancel, UiKit.wrapWrap());

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Math.max(dp(10), size[0] - dp(150));
        params.y = clamp((int) (size[1] * yRatio), dp(28), Math.max(dp(28), size[1] - dp(72)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        final int touchSlop = ViewConfiguration.get(appContext).getScaledTouchSlop();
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
                        int vw = pill.getWidth() > 0 ? pill.getWidth() : dp(140);
                        int vh = pill.getHeight() > 0 ? pill.getHeight() : dp(34);
                        lp.x = clamp(start[0] + dx, dp(6), Math.max(dp(6), screen[0] - vw - dp(6)));
                        lp.y = clamp(start[1] + dy, dp(20), Math.max(dp(20), screen[1] - vh - dp(20)));
                        try {
                            windowManager.updateViewLayout(pill, lp);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging[0]) {
                        int[] screen = screenSize();
                        int vw = pill.getWidth() > 0 ? pill.getWidth() : dp(140);
                        snappedRight = (lp.x + vw / 2) >= screen[0] / 2;
                        yRatio = clamp(lp.y / (float) Math.max(1, screen[1]), 0.05f, 0.90f);
                        clampToScreen(pill, lp);
                    }
                    return true;
                default:
                    return false;
            }
        });

        try {
            windowManager.addView(pill, params);
            rootView = pill;
            layoutParams = params;
            pill.post(() -> clampToScreen(pill, params));
        } catch (Throwable t) {
            ProxyLog.add("准备提示悬浮窗显示失败: " + t.getMessage());
        }
    }

    private void clampToScreen(View view, WindowManager.LayoutParams lp) {
        int[] screen = screenSize();
        int vw = view.getWidth() > 0 ? view.getWidth() : dp(140);
        int vh = view.getHeight() > 0 ? view.getHeight() : dp(34);
        int marginX = dp(10);
        int marginY = dp(24);
        lp.x = snappedRight ? Math.max(marginX, screen[0] - vw - marginX) : marginX;
        lp.y = clamp(lp.y, marginY, Math.max(marginY, screen[1] - vh - marginY));
        if (windowManager != null) {
            try {
                windowManager.updateViewLayout(view, lp);
            } catch (Throwable ignored) {
            }
        }
    }

    private void hideInternal() {
        View view = rootView;
        rootView = null;
        labelView = null;
        layoutParams = null;
        if (view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Throwable ignored) {
            }
        }
    }

    private int[] screenSize() {
        if (windowManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            return new int[]{bounds.width(), bounds.height()};
        }
        DisplayMetrics dm = appContext.getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private int dp(float value) {
        return UiKit.dp(appContext, value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
