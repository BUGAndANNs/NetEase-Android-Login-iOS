package cn.ratwl.androidloginios.channel;

import android.content.Context;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelVerifyResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.provider.AppleChannelProvider;
import cn.ratwl.androidloginios.channel.provider.BilibiliChannelProvider;
import cn.ratwl.androidloginios.channel.provider.HonorChannelProvider;
import cn.ratwl.androidloginios.channel.provider.HuaweiChannelProvider;
import cn.ratwl.androidloginios.channel.provider.M4399ChannelProvider;
import cn.ratwl.androidloginios.channel.provider.MyAppQqChannelProvider;
import cn.ratwl.androidloginios.channel.provider.MyAppWeChatChannelProvider;
import cn.ratwl.androidloginios.channel.provider.OppoChannelProvider;
import cn.ratwl.androidloginios.channel.provider.QQChannelProvider;
import cn.ratwl.androidloginios.channel.provider.UcChannelProvider;
import cn.ratwl.androidloginios.channel.provider.VivoChannelProvider;

/** 渠道会话分发（对齐上游 v2.2.4 ChannelSessionManager.kt）。 */
public final class ChannelSessionManager {

    private ChannelSessionManager() {}

    private interface SessionCall {
        ChannelSession run() throws Exception;
    }

    private static ChannelSession safe(SessionCall call) {
        try { return call.run(); } catch (Throwable t) { return null; }
    }

    public static ChannelSession prepareSession(Context context, String gameKey, final ChannelConfig config) {
        return prepareSession(context, gameKey, config, false);
    }

    public static ChannelSession prepareSession(Context context, String gameKey,
                                                final ChannelConfig config, final boolean forceRefresh) {
        switch (config.channel) {
            case M4399: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return M4399ChannelProvider.prepareSession(context, gameKey, config); }
            });
            case BILIBILI: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return BilibiliChannelProvider.prepareSession(context, gameKey, config); }
            });
            case HUAWEI: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return HuaweiChannelProvider.prepareSession(context, gameKey, config, forceRefresh); }
            });
            case HONOR: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return HonorChannelProvider.prepareSession(context, gameKey, config); }
            });
            case VIVO: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return VivoChannelProvider.prepareSession(context, gameKey, config, forceRefresh); }
            });
            case OPPO: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return OppoChannelProvider.prepareSession(context, gameKey, config); }
            });
            case MYAPP: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return MyAppWeChatChannelProvider.prepareSession(context, gameKey, config, forceRefresh); }
            });
            case MYAPP_QQ: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return MyAppQqChannelProvider.prepareSession(context, gameKey, config); }
            });
            case UC: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return UcChannelProvider.prepareSession(context, gameKey, config, forceRefresh); }
            });
            case APPLE: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return AppleChannelProvider.prepareSession(context, gameKey, config); }
            });
            case IOS_QQ: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return QQChannelProvider.prepareSession(context, gameKey, config); }
            });
            default: return null;
        }
    }

    private interface QrPollCall {
        QrPollResult run() throws Exception;
    }

    private static QrPollResult safePoll(QrPollCall call) {
        try { return call.run(); } catch (Throwable t) {
            return QrPollResult.error(t.getMessage() != null ? t.getMessage() : "轮询失败");
        }
    }

    public static QrStartResult startQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        switch (config.channel) {
            case IOS_QQ: return QQChannelProvider.startQr(gameKey, config);
            case BILIBILI: return BilibiliChannelProvider.startQr(gameKey, config);
            case HUAWEI: return HuaweiChannelProvider.startQr(context, gameKey);
            case HONOR: return HonorChannelProvider.startQr(context, gameKey);
            case VIVO: return VivoChannelProvider.startQr(gameKey, config);
            case OPPO: return OppoChannelProvider.startQr(context, gameKey, config);
            case MYAPP: return MyAppWeChatChannelProvider.startQr(gameKey, config);
            case MYAPP_QQ: return MyAppQqChannelProvider.startQr(gameKey, config);
            default: throw new IllegalStateException("渠道 " + config.channel.displayName + " 不支持二维码登录");
        }
    }

    public static QrPollResult pollQr(final Context context, final String gameKey, final ChannelConfig config) {
        switch (config.channel) {
            case IOS_QQ: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return QQChannelProvider.pollQr(context, gameKey, config); }
            });
            case BILIBILI: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return BilibiliChannelProvider.pollQr(context, gameKey, config); }
            });
            case HUAWEI: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return HuaweiChannelProvider.pollQr(context, gameKey); }
            });
            case HONOR: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return HonorChannelProvider.pollQr(context, gameKey, config); }
            });
            case VIVO: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return VivoChannelProvider.pollQr(context, gameKey, config); }
            });
            case OPPO: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception {
                    return OppoChannelProvider.pollQr(context, gameKey, config, "", "", "");
                }
            });
            case MYAPP: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return MyAppWeChatChannelProvider.pollQr(context, gameKey, config); }
            });
            case MYAPP_QQ: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return MyAppQqChannelProvider.pollQr(context, gameKey, config); }
            });
            default: return QrPollResult.error("渠道 " + config.channel.displayName + " 不支持二维码轮询");
        }
    }

    public static QrPollResult submitOppoQrStep(final Context context, final String gameKey,
                                                final ChannelConfig config, final String captchaCode,
                                                final String verifyTicket, final String verifyProcessToken) {
        return safePoll(new QrPollCall() {
            @Override public QrPollResult run() throws Exception {
                return OppoChannelProvider.pollQr(context, gameKey, config,
                        captchaCode == null ? "" : captchaCode,
                        verifyTicket == null ? "" : verifyTicket,
                        verifyProcessToken == null ? "" : verifyProcessToken);
            }
        });
    }

    public static QrPollResult confirmQrGrant(Context context, String gameKey, ChannelConfig config) {
        if (config.channel == ChannelType.HONOR) {
            return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return HonorChannelProvider.confirmGrant(context, gameKey, config); }
            });
        }
        return QrPollResult.error("渠道 " + config.channel.displayName + " 不支持二次授权确认");
    }

    public static void cancelQr(String gameKey, ChannelType channel) {
        switch (channel) {
            case IOS_QQ: QQChannelProvider.cancelQr(gameKey); break;
            case BILIBILI: BilibiliChannelProvider.cancelQr(gameKey); break;
            case HUAWEI: HuaweiChannelProvider.cancelQr(gameKey); break;
            case HONOR: HonorChannelProvider.cancelQr(gameKey); break;
            case VIVO: VivoChannelProvider.cancelQr(gameKey); break;
            case OPPO: OppoChannelProvider.cancelQr(gameKey); break;
            case MYAPP: MyAppWeChatChannelProvider.cancelQr(gameKey); break;
            case MYAPP_QQ: MyAppQqChannelProvider.cancelQr(gameKey); break;
            default: break;
        }
    }

    /** 实网刷新并检测当前渠道凭证，对齐上游 v2.2.2 verifySession。 */
    public static ChannelVerifyResult verifySession(Context context, String gameKey, final ChannelConfig config) {
        if (config.channel == ChannelType.MYAPP_QQ) {
            return MyAppQqChannelProvider.verifySession(context, gameKey, config);
        }
        return ChannelHttp.withIoRecorder(new ChannelHttp.IoCall<ChannelVerifyResult>() {
            @Override public ChannelVerifyResult run() {
                ChannelSession session = prepareSession(context, gameKey, config, true);
                boolean liveVerified = session != null && isLiveRefreshDiag(config.channel, session.diag);
                if (liveVerified) return ChannelVerifyResult.valid(session.nick);
                // 计数从 ChannelHttp.withIoRecorder 的 ThreadLocal 中读取
                ChannelHttp.IoRecorder io = ChannelHttp.currentIoRecorder();
                if (io != null && io.httpResponses == 0 && io.ioErrors > 0) {
                    return ChannelVerifyResult.networkError("网络连接异常，请检查网络后重试");
                }
                return ChannelVerifyResult.expired("凭证已过期或失效，请重新登录");
            }
        });
    }

    private static boolean isLiveRefreshDiag(ChannelType channel, String diag) {
        if (channel == ChannelType.OPPO) return true;
        return diag != null && !diag.trim().isEmpty()
                && !diag.equals("cached") && !diag.endsWith("_cached");
    }
}
