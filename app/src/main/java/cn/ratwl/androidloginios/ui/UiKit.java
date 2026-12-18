package cn.ratwl.androidloginios.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 纯平台 View 的样式工具（不依赖 Material Components / AppCompat）。 */
public final class UiKit {

    /** 短横屏等紧凑场景下的纵向间距缩放系数，由页面构建时设置。 */
    private static float verticalScale = 1f;

    private UiKit() {
    }

    public static void setVerticalScale(float scale) {
        verticalScale = scale <= 0f ? 1f : scale;
    }

    public static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    /** 当前可用于布局的屏幕宽度（dp，不含系统栏）。 */
    public static int screenWidthDp(Context context) {
        return context.getResources().getConfiguration().screenWidthDp;
    }

    /** 当前可用于布局的屏幕高度（dp，不含系统栏）。 */
    public static int screenHeightDp(Context context) {
        return context.getResources().getConfiguration().screenHeightDp;
    }

    /** 短横屏：高度不足 500dp 时压缩纵向间距，避免按钮被挤出屏幕。 */
    public static boolean isCompactHeight(Context context) {
        return screenHeightDp(context) < 500;
    }

    /** 状态栏高度（px）。主题把状态栏设为透明并允许内容绘制到其后，需要手动为内容预留这段空间。 */
    public static int statusBarHeight(Context context) {
        int id = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            try {
                return context.getResources().getDimensionPixelSize(id);
            } catch (Throwable ignored) {
            }
        }
        return dp(context, 24);
    }

    /**
     * 统一开启沉浸式全面屏并处理安全区：
     * 内容绘制到状态栏/导航栏/挖孔后面，再按系统栏（含输入法）实际 Insets 给根布局留白。
     *
     * <p>API 30+ 使用 setDecorFitsSystemWindows(false) + WindowInsets.Type；
     * API 26-29 使用 LAYOUT_FULLSCREEN / LAYOUT_HIDE_NAVIGATION + 旧版 systemWindowInset。
     * 根布局原有 padding 由 basePad* 传入，最终 padding = 安全区 + base。</p>
     */
    public static void setupEdgeToEdge(final Activity activity, boolean dark, final View root,
                                       final int basePadH, final int basePadTop,
                                       final int basePadBottom) {
        Window window = activity.getWindow();
        if (window == null || root == null) {
            return;
        }
        final View decor = window.getDecorView();
        int lightFlags = dark ? 0
                : (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            int flags = decor.getSystemUiVisibility();
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            flags |= lightFlags;
            decor.setSystemUiVisibility(flags);

            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                int left = bars.left;
                int top = bars.top;
                int right = bars.right;
                int bottom = Math.max(bars.bottom, ime.bottom);
                v.setPadding(left + basePadH, top + basePadTop,
                        right + basePadH, bottom + basePadBottom);
                return insets;
            });
        } else {
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            int flags = decor.getSystemUiVisibility();
            flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            flags |= lightFlags;
            decor.setSystemUiVisibility(flags);

            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int left = insets.getSystemWindowInsetLeft();
                int top = insets.getSystemWindowInsetTop();
                int right = insets.getSystemWindowInsetRight();
                int bottom = insets.getSystemWindowInsetBottom();
                v.setPadding(left + basePadH, top + basePadTop,
                        right + basePadH, bottom + basePadBottom);
                return insets;
            });
        }
        root.requestApplyInsets();
    }

    /** 弹窗宽度：90% 屏宽，竖屏最多 420dp，宽屏（≥600dp）最多 520dp。 */
    public static int dialogWidthPx(Context context) {
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int capDp = screenWidthDp(context) >= 600 ? 520 : 420;
        return Math.min((int) (screenW * 0.9f), dp(context, capDp));
    }

    /** 弹窗可用最大高度（px）：整屏高度 - 上下各 24dp 余量，至少 220dp。 */
    public static int dialogMaxHeightPx(Context context) {
        int screenH;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                android.graphics.Rect bounds = wm.getCurrentWindowMetrics().getBounds();
                screenH = bounds.height();
            } catch (Throwable t) {
                screenH = context.getResources().getDisplayMetrics().heightPixels;
            }
        } else {
            screenH = context.getResources().getDisplayMetrics().heightPixels;
        }
        return Math.max(dp(context, 220), screenH - dp(context, 48));
    }

    /**
     * 把弹窗内容包进一层 ScrollView，短屏 / 横屏 / 软键盘弹出时可整体滚动，
     * 内容不会被窗口裁掉。之后用 {@link #showDialogAdaptive(Dialog)} 显示。
     */
    public static void setDialogContent(Dialog dialog, View content) {
        Context ctx = dialog.getContext();
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(scroll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 自适应显示弹窗：宽度受 {@link #dialogWidthPx} 限制，内容超过可用高度时限制窗口高度并滚动。 */
    public static void showDialogAdaptive(Dialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        final Context ctx = dialog.getContext();
        final int width = dialogWidthPx(ctx);
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        final Window fw = window;
        final View decor = window.getDecorView();
        decor.post(() -> {
            View content = decor.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) {
                return;
            }
            ViewGroup group = (ViewGroup) content;
            if (group.getChildCount() == 0) {
                return;
            }
            View first = group.getChildAt(0);
            int contentH;
            if (first instanceof ScrollView && ((ScrollView) first).getChildCount() > 0) {
                contentH = ((ScrollView) first).getChildAt(0).getHeight();
            } else {
                contentH = first.getHeight();
            }
            int maxH = dialogMaxHeightPx(ctx);
            if (contentH > maxH) {
                fw.setLayout(width, maxH);
            }
        });
    }

    public static TextView text(Context context, CharSequence content, float sp, int color,
                                boolean bold) {
        TextView view = new TextView(context);
        view.setText(content);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        view.setLineSpacing(dp(context, 2), 1f);
        return view;
    }

    public static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    public static LinearLayout row(Context context, int verticalGravity) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(verticalGravity);
        return layout;
    }

    public static View spacer(Context context, int heightDp) {
        View view = new View(context);
        int px = dp(context, heightDp);
        if (verticalScale != 1f && px > 0) {
            px = Math.max(1, Math.round(px * verticalScale));
        }
        view.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px));
        return view;
    }

    public static View horizontalSpacer(Context context, int widthDp) {
        View view = new View(context);
        view.setLayoutParams(new LinearLayout.LayoutParams(
                dp(context, widthDp), ViewGroup.LayoutParams.MATCH_PARENT));
        return view;
    }

    public static GradientDrawable solid(Context context, int color, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    public static GradientDrawable stroked(Context context, int fill, int strokeColor,
                                           float radiusDp, float strokeDp) {
        GradientDrawable drawable = solid(context, fill, radiusDp);
        drawable.setStroke(Math.max(1, dp(context, strokeDp)), strokeColor);
        return drawable;
    }

    public static GradientDrawable verticalGradient(Context context, int topColor, int bottomColor,
                                                    float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    public static GradientDrawable pill(Context context, int fill, int strokeColor, float radiusDp) {
        return stroked(context, fill, strokeColor, radiusDp, 1f);
    }

    /** 圆角卡片容器。 */
    public static LinearLayout card(Context context, Palette palette, float radiusDp) {
        LinearLayout layout = column(context);
        layout.setBackground(stroked(context, palette.card, palette.outline, radiusDp, 1f));
        return layout;
    }

    public static TextView chip(Context context, String label, int fg, int bg) {
        TextView view = text(context, label, 11f, fg, true);
        view.setBackground(solid(context, bg, 6f));
        view.setPadding(dp(context, 6), dp(context, 2), dp(context, 6), dp(context, 2));
        return view;
    }

    /** 带圆点的状态胶囊。 */
    public static TextView statusPill(Context context, String label, int fg, int bg) {
        TextView view = text(context, "● " + label, 11.5f, fg, true);
        view.setBackground(solid(context, bg, 11f));
        view.setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6));
        view.setSingleLine(true);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static LinearLayout.LayoutParams weightedWrap(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    public static void setMargins(View view, int left, int top, int right, int bottom) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) params).setMargins(left, top, right, bottom);
            view.setLayoutParams(params);
        }
    }
}
