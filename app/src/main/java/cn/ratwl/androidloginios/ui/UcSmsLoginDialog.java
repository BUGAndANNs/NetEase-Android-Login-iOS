package cn.ratwl.androidloginios.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.UcAccountChoice;
import cn.ratwl.androidloginios.channel.ChannelModels.UcLoginResult;
import cn.ratwl.androidloginios.channel.provider.UcChannelProvider;

/**
 * 九游 / UC 短信验证码登录对话框（纯平台 View，对齐上游 UcSmsLoginDialog）。
 *
 * <p>区号 + 手机号、短信验证码 + 发验证码（60 秒倒计时）、登录九游账号、
 * 多账号选择，以及关闭按钮。</p>
 */
public final class UcSmsLoginDialog {

    public interface Listener {
        void onSuccess(String nick);
    }

    private UcSmsLoginDialog() {
    }

    private static final class Field {
        LinearLayout box;
        TextView label;
        EditText edit;
        String labelText;
    }

    public static Dialog show(Activity activity, Palette p, String gameKey,
                              ChannelConfig config, Listener listener) {
        DialogUi ui = new DialogUi(activity, p, gameKey, config, listener);
        ui.build();
        return ui.dialog;
    }

    private static final class DialogUi {
        final Activity activity;
        final Context appCtx;
        final Palette p;
        final String gameKey;
        final ChannelConfig config;
        final Listener listener;
        final Handler handler = new Handler(Looper.getMainLooper());

        Dialog dialog;
        Field country;
        Field phone;
        Field sms;
        TextView sendBtn;
        TextView loginBtn;
        TextView statusView;
        LinearLayout form;
        LinearLayout accountBox;
        LinearLayout accountsList;
        ScrollView accountsScroll;
        LinearLayout.LayoutParams scrollLp;

        boolean busy;
        int countdown;
        Runnable ticker;
        String pendingTicket = "";
        String pendingMobile = "";

        DialogUi(Activity activity, Palette p, String gameKey, ChannelConfig config, Listener listener) {
            this.activity = activity;
            this.appCtx = activity.getApplicationContext();
            this.p = p;
            this.gameKey = gameKey;
            this.config = config;
            this.listener = listener;
        }

        void build() {
            int pad = UiKit.dp(activity, 20);
            LinearLayout root = UiKit.column(activity);
            root.setBackground(UiKit.stroked(activity, p.card, p.outline, 24f, 1f));
            root.setPadding(pad, pad, pad, UiKit.dp(activity, 12));

            TextView title = UiKit.text(activity, "九游 / UC 短信验证码登录", 16f, p.text, true);
            root.addView(title, UiKit.matchWrap());
            root.addView(UiKit.spacer(activity, 12));

            // ---- 表单：区号 + 手机号 / 验证码 + 发验证码 / 登录 ----
            form = UiKit.column(activity);
            root.addView(form, UiKit.matchWrap());

            LinearLayout row1 = UiKit.row(activity, Gravity.CENTER_VERTICAL);
            country = createField("区号", InputType.TYPE_CLASS_NUMBER, 4);
            phone = createField("手机号", InputType.TYPE_CLASS_PHONE, 20);
            LinearLayout.LayoutParams countryLp = new LinearLayout.LayoutParams(
                    UiKit.dp(activity, 84), ViewGroup.LayoutParams.WRAP_CONTENT);
            row1.addView(country.box, countryLp);
            LinearLayout.LayoutParams phoneLp = UiKit.weightedWrap(1f);
            phoneLp.leftMargin = UiKit.dp(activity, 8);
            row1.addView(phone.box, phoneLp);
            form.addView(row1, UiKit.matchWrap());

            form.addView(UiKit.spacer(activity, 12));

            LinearLayout row2 = UiKit.row(activity, Gravity.CENTER_VERTICAL);
            sms = createField("短信验证码", InputType.TYPE_CLASS_NUMBER, 8);
            row2.addView(sms.box, UiKit.weightedWrap(1f));

            sendBtn = UiKit.text(activity, "发验证码", 13f, p.text, true);
            sendBtn.setGravity(Gravity.CENTER);
            sendBtn.setBackground(UiKit.solid(activity, p.primaryContainer, 12f));
            sendBtn.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 16),
                    UiKit.dp(activity, 12), UiKit.dp(activity, 16));
            sendBtn.setOnClickListener(v -> onSendSms());
            LinearLayout.LayoutParams sendLp = UiKit.wrapWrap();
            sendLp.leftMargin = UiKit.dp(activity, 8);
            row2.addView(sendBtn, sendLp);
            form.addView(row2, UiKit.matchWrap());

            form.addView(UiKit.spacer(activity, 12));

            loginBtn = UiKit.text(activity, "登录九游账号", 14f, p.onPrimary, true);
            loginBtn.setGravity(Gravity.CENTER);
            loginBtn.setBackground(UiKit.solid(activity, p.primary, 13f));
            loginBtn.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 12),
                    UiKit.dp(activity, 12), UiKit.dp(activity, 12));
            loginBtn.setOnClickListener(v -> onLogin());
            form.addView(loginBtn, UiKit.matchWrap());

            // ---- 多账号选择（登录返回 214 时显示） ----
            accountBox = UiKit.column(activity);
            accountBox.setVisibility(View.GONE);
            accountBox.addView(UiKit.text(activity, "请选择要绑定的九游子账号：",
                    12f, p.textDim, false), UiKit.matchWrap());
            accountsList = UiKit.column(activity);
            accountsScroll = new ScrollView(activity);
            accountsScroll.setVerticalScrollBarEnabled(false);
            accountsScroll.addView(accountsList, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scrollLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(activity, 60));
            scrollLp.topMargin = UiKit.dp(activity, 8);
            accountBox.addView(accountsScroll, scrollLp);
            root.addView(accountBox, UiKit.matchWrap());

            statusView = UiKit.text(activity, "", 12f, p.textDim, false);
            statusView.setVisibility(View.GONE);
            LinearLayout.LayoutParams statusLp = UiKit.matchWrap();
            statusLp.topMargin = UiKit.dp(activity, 10);
            root.addView(statusView, statusLp);

            LinearLayout bottomRow = UiKit.row(activity, Gravity.CENTER_VERTICAL | Gravity.END);
            TextView close = UiKit.text(activity, "关闭", 13.5f, p.primary, true);
            close.setGravity(Gravity.CENTER);
            close.setPadding(UiKit.dp(activity, 14), UiKit.dp(activity, 9),
                    UiKit.dp(activity, 6), UiKit.dp(activity, 9));
            close.setOnClickListener(v -> dismiss());
            bottomRow.addView(close);
            LinearLayout.LayoutParams bottomLp = UiKit.matchWrap();
            bottomLp.topMargin = UiKit.dp(activity, 4);
            root.addView(bottomRow, bottomLp);

            country.edit.setText("86");
            country.edit.setSelection(country.edit.getText().length());

            dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(root);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT);
                window.setGravity(Gravity.CENTER);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            dialog.setOnDismissListener(d -> {
                handler.removeCallbacksAndMessages(null);
                ticker = null;
                busy = false;
            });
            dialog.show();
            Window shown = dialog.getWindow();
            if (shown != null) {
                int width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.9f);
                shown.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            }
            updateButtons();
        }

        private Field createField(String labelText, int inputType, int maxLength) {
            Field f = new Field();
            f.labelText = labelText;
            f.box = UiKit.column(activity);
            f.box.setBackground(UiKit.stroked(activity, p.cardAlt, p.outline, 12f, 1f));
            f.box.setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 5),
                    UiKit.dp(activity, 12), UiKit.dp(activity, 4));
            f.box.setMinimumHeight(UiKit.dp(activity, 54));

            f.label = UiKit.text(activity, labelText, 10.5f, p.textDim, false);
            f.label.setVisibility(View.INVISIBLE);
            f.box.addView(f.label, UiKit.matchWrap());

            f.edit = new EditText(activity);
            f.edit.setBackground(null);
            f.edit.setPadding(0, 0, 0, 0);
            f.edit.setSingleLine(true);
            f.edit.setTextSize(14.5f);
            f.edit.setTextColor(p.text);
            f.edit.setHintTextColor(p.textDim);
            f.edit.setHint(labelText);
            f.edit.setInputType(inputType);
            f.edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
            f.box.addView(f.edit, UiKit.matchWrap());

            f.edit.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    syncField(f);
                    updateButtons();
                }
            });
            f.edit.setOnFocusChangeListener((v, hasFocus) -> syncField(f));
            return f;
        }

        private void syncField(Field f) {
            boolean floating = f.edit.hasFocus() || f.edit.getText().length() > 0;
            if (floating) {
                if (f.label.getVisibility() != View.VISIBLE) {
                    f.label.setVisibility(View.VISIBLE);
                    f.edit.setHint("");
                }
            } else {
                if (f.label.getVisibility() != View.INVISIBLE) {
                    f.label.setVisibility(View.INVISIBLE);
                    f.edit.setHint(f.labelText);
                }
            }
        }

        private boolean alive() {
            return dialog != null && dialog.isShowing()
                    && !activity.isFinishing() && !activity.isDestroyed();
        }

        private void dismiss() {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        }

        private void setStatus(String text, boolean error) {
            if (text == null || text.trim().isEmpty()) {
                statusView.setVisibility(View.GONE);
                return;
            }
            statusView.setVisibility(View.VISIBLE);
            statusView.setText(text);
            statusView.setTextColor(error ? p.error : p.textDim);
        }

        private void updateButtons() {
            if (sendBtn == null || loginBtn == null) {
                return;
            }
            boolean canSend = !busy && countdown == 0;
            sendBtn.setEnabled(canSend);
            sendBtn.setAlpha(canSend ? 1f : 0.5f);
            sendBtn.setText(countdown > 0 ? countdown + "s" : "发验证码");

            boolean canLogin = !busy && form.getVisibility() == View.VISIBLE
                    && phone.edit.getText().length() > 0
                    && sms.edit.getText().length() > 0;
            loginBtn.setEnabled(canLogin);
            loginBtn.setBackground(UiKit.solid(activity, canLogin ? p.primary : p.cardAlt, 13f));
            loginBtn.setTextColor(canLogin ? p.onPrimary : p.textDim);
        }

        private void startCountdown() {
            countdown = 60;
            updateButtons();
            if (ticker != null) {
                handler.removeCallbacks(ticker);
            }
            ticker = new Runnable() {
                @Override
                public void run() {
                    if (!alive() || countdown <= 0) {
                        return;
                    }
                    countdown--;
                    updateButtons();
                    if (countdown > 0) {
                        handler.postDelayed(this, 1000L);
                    }
                }
            };
            handler.postDelayed(ticker, 1000L);
        }

        private void onSendSms() {
            if (busy || countdown > 0) {
                return;
            }
            final String mobile = phone.edit.getText().toString().trim();
            final String cc = country.edit.getText().toString().trim();
            busy = true;
            updateButtons();
            setStatus("正在发送验证码…", false);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        UcChannelProvider.sendSms(appCtx, gameKey, config, mobile,
                                cc.isEmpty() ? "86" : cc);
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!alive()) {
                                    return;
                                }
                                busy = false;
                                setStatus("验证码已发送，请查收短信", false);
                                startCountdown();
                            }
                        });
                    } catch (final Throwable t) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!alive()) {
                                    return;
                                }
                                busy = false;
                                updateButtons();
                                setStatus(textOf(t), true);
                            }
                        });
                    }
                }
            }, "UcSendSms").start();
        }

        private void onLogin() {
            if (busy) {
                return;
            }
            final String mobile = phone.edit.getText().toString().trim();
            final String code = sms.edit.getText().toString().trim();
            final String cc = country.edit.getText().toString().trim();
            if (mobile.isEmpty() || code.isEmpty()) {
                return;
            }
            busy = true;
            updateButtons();
            setStatus("正在登录…", false);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final UcLoginResult res = UcChannelProvider.loginBySms(
                            appCtx, gameKey, config, mobile, code, cc);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleResult(res);
                        }
                    });
                }
            }, "UcSmsLogin").start();
        }

        private void handleResult(UcLoginResult res) {
            if (!alive()) {
                return;
            }
            busy = false;
            updateButtons();
            if (res == null) {
                setStatus("登录失败", true);
                return;
            }
            if (res.kind == UcLoginResult.Kind.SUCCESS) {
                String nick = res.nick == null ? "" : res.nick;
                setStatus("登录成功：" + nick, false);
                if (listener != null) {
                    listener.onSuccess(nick);
                }
                dismiss();
                return;
            }
            if (res.kind == UcLoginResult.Kind.NEED_SELECT_ACCOUNT) {
                pendingTicket = res.serviceTicket == null ? "" : res.serviceTicket;
                pendingMobile = res.mobile != null && !res.mobile.trim().isEmpty()
                        ? res.mobile : phone.edit.getText().toString().trim();
                showAccountSelection(res.accounts);
                setStatus("该手机号下有多个九游账号，请选择一个", false);
                return;
            }
            String msg = res.message == null || res.message.trim().isEmpty()
                    ? "登录失败" : res.message;
            setStatus(msg, true);
        }

        private void showAccountSelection(List<UcAccountChoice> accounts) {
            form.setVisibility(View.GONE);
            accountBox.setVisibility(View.VISIBLE);
            accountsList.removeAllViews();
            List<UcAccountChoice> list = accounts == null
                    ? new ArrayList<UcAccountChoice>() : accounts;
            for (final UcAccountChoice acct : list) {
                TextView item = UiKit.text(activity, acct.label, 14f, p.text, true);
                item.setBackground(UiKit.stroked(activity,
                        colorWithAlpha(p.cardAlt, 0xD9), p.outline, 12f, 1f));
                item.setPadding(UiKit.dp(activity, 14), UiKit.dp(activity, 12),
                        UiKit.dp(activity, 14), UiKit.dp(activity, 12));
                item.setOnClickListener(v -> onSelectAccount(acct));
                LinearLayout.LayoutParams lp = UiKit.matchWrap();
                lp.bottomMargin = UiKit.dp(activity, 8);
                accountsList.addView(item, lp);
            }
            int rows = Math.max(1, list.size());
            scrollLp.height = Math.min(UiKit.dp(activity, 260),
                    rows * UiKit.dp(activity, 56));
            accountsScroll.setLayoutParams(scrollLp);
            updateButtons();
        }

        private void onSelectAccount(final UcAccountChoice acct) {
            if (busy) {
                return;
            }
            busy = true;
            accountsList.setAlpha(0.5f);
            setStatus("正在登录 " + acct.label + "…", false);
            final String code = sms.edit.getText().toString().trim();
            final String cc = country.edit.getText().toString().trim();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final UcLoginResult res = UcChannelProvider.loginBySms(
                            appCtx, gameKey, config, pendingMobile, code, cc,
                            pendingTicket, acct.accountId);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive()) {
                                return;
                            }
                            busy = false;
                            accountsList.setAlpha(1f);
                            if (res == null) {
                                setStatus("登录失败", true);
                                return;
                            }
                            if (res.kind == UcLoginResult.Kind.SUCCESS) {
                                String nick = res.nick == null ? "" : res.nick;
                                setStatus("登录成功：" + nick, false);
                                if (listener != null) {
                                    listener.onSuccess(nick);
                                }
                                dismiss();
                            } else if (res.kind == UcLoginResult.Kind.NEED_SELECT_ACCOUNT) {
                                setStatus("该手机号下有多个九游账号，请选择一个", false);
                            } else {
                                String msg = res.message == null || res.message.trim().isEmpty()
                                        ? "登录失败" : res.message;
                                setStatus(msg, true);
                            }
                        }
                    });
                }
            }, "UcSmsAccountLogin").start();
        }

        private static int colorWithAlpha(int color, int alpha) {
            return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
        }

        private static String textOf(Throwable t) {
            if (t == null) {
                return "未知错误";
            }
            String msg = t.getMessage();
            return msg == null || msg.trim().isEmpty() ? t.getClass().getSimpleName() : msg;
        }
    }
}
