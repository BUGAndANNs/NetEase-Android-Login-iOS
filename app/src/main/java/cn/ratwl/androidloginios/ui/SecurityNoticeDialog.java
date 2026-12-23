package cn.ratwl.androidloginios.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 首次启动防盗号安全提醒（上游 SecurityNoticeDialog 的纯 View 实现）。 */
public final class SecurityNoticeDialog {

    private SecurityNoticeDialog() {}

    public static Dialog show(Activity activity, Palette p, Runnable onAcknowledge) {
        int pad = UiKit.dp(activity, 20);
        LinearLayout root = UiKit.column(activity);
        root.setBackground(UiKit.stroked(activity, p.card, p.outline, 24f, 1f));
        root.setPadding(pad, pad, pad, UiKit.dp(activity, 14));

        TextView title = UiKit.text(activity, "防盗号安全提醒", 17f, p.error, true);
        root.addView(title, UiKit.matchWrap());
        root.addView(UiKit.spacer(activity, 12));

        LinearLayout block = UiKit.column(activity);
        block.setBackground(UiKit.stroked(activity, p.errorBg, p.error, 12f, 1f));
        block.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 10),
                UiKit.dp(activity, 12), UiKit.dp(activity, 10));
        block.addView(UiKit.text(activity,
                "本工具基于原作者二改，免费开源；切勿使用贴吧、闲鱼、QQ 群、网盘或第三方网站二次分发的安装包，谨防被植入恶意代码导致盗号！",
                12.5f, p.text, true), UiKit.matchWrap());
        root.addView(block, UiKit.matchWrap());
        root.addView(UiKit.spacer(activity, 10));

        LinearLayout details = UiKit.column(activity);
        details.addView(line(activity, p,
                "• 发布地址：\n  本项目 Github：github.com/BUGAndANNs/NetEase-Android-Login-iOS\n  上游项目 Github：github.com/Naptila/netease-ios"));
        details.addView(line(activity, p,
                "• 若您是付费购买或从陌生渠道获取的安装包，请立即卸载并前往上述项目地址重新下载，切勿在来路不明的版本中登录账号或输入短信验证码。"));
        details.addView(line(activity, p,
                "• 本工具仅在本地完成登录流程，不会收集或上传您的账号凭据；也请勿将本应用的本地数据或凭证分享给他人。"));
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(details, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int maxHeight = Math.max(UiKit.dp(activity, 180),
                Math.min(UiKit.dp(activity, 320), Math.round(UiKit.screenHeightDp(activity) * 0.42f)));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxHeight);
        root.addView(scroll, scrollLp);
        root.addView(UiKit.spacer(activity, 14));

        final Dialog[] holder = new Dialog[1];
        LinearLayout buttons = UiKit.row(activity, Gravity.CENTER_VERTICAL | Gravity.END);
        TextView ack = UiKit.text(activity, "我已知晓", 13.5f, p.onPrimary, true);
        ack.setGravity(Gravity.CENTER);
        ack.setBackground(UiKit.solid(activity, p.primary, 12f));
        ack.setPadding(UiKit.dp(activity, 18), UiKit.dp(activity, 10),
                UiKit.dp(activity, 18), UiKit.dp(activity, 10));
        ack.setOnClickListener(v -> {
            if (onAcknowledge != null) onAcknowledge.run();
            if (holder[0] != null) holder[0].dismiss();
        });
        buttons.addView(ack, UiKit.wrapWrap());
        root.addView(buttons, UiKit.matchWrap());

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        UiKit.setDialogContent(dialog, root);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
            window.setDimAmount(0.55f);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        holder[0] = dialog;
        UiKit.showDialogAdaptive(dialog);
        return dialog;
    }

    private static TextView line(Activity activity, Palette p, String text) {
        TextView view = UiKit.text(activity, text, 12.5f, p.textDim, false);
        LinearLayout.LayoutParams lp = UiKit.matchWrap();
        lp.bottomMargin = UiKit.dp(activity, 10);
        view.setLayoutParams(lp);
        return view;
    }
}
