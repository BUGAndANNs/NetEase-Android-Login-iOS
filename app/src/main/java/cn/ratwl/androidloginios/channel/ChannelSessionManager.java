package cn.ratwl.androidloginios.channel;

import android.content.Context;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.provider.AppleChannelProvider;
import cn.ratwl.androidloginios.channel.provider.BilibiliChannelProvider;
import cn.ratwl.androidloginios.channel.provider.HonorChannelProvider;
import cn.ratwl.androidloginios.channel.provider.HuaweiChannelProvider;
import cn.ratwl.androidloginios.channel.provider.M4399ChannelProvider;
import cn.ratwl.androidloginios.channel.provider.MyAppQqChannelProvider;
import cn.ratwl.androidloginios.channel.provider.MyAppWeChatChannelProvider;
import cn.ratwl.androidloginios.channel.provider.OppoChannelProvider;
import cn.ratwl.androidloginios.channel.provider.UcChannelProvider;
import cn.ratwl.androidloginios.channel.provider.VivoChannelProvider;

/** 渠道会话分发（上游 Kotlin ChannelSessionManager.kt 的 Java 移植）。 */
public final class ChannelSessionManager {

    private ChannelSessionManager() {}

    /** 接口式调用，屏蔽各 Provider 的受检异常，对齐 Kotlin 无受检异常语义。 */
    private interface SessionCall {
        ChannelSession run() throws Exception;
    }

    private static ChannelSession safe(SessionCall call) {
        try { return call.run(); } catch (Throwable t) { return null; }
    }

    public static ChannelSession prepareSession(Context context, String gameKey, final ChannelConfig config) {
        switch (config.channel) {
            case M4399: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return M4399ChannelProvider.prepareSession(context, gameKey, config); }
            });
            case BILIBILI: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return BilibiliChannelProvider.prepareSession(context, gameKey, config); }
            });
            case HUAWEI: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return HuaweiChannelProvider.prepareSession(context, gameKey, config); }
            });
            case HONOR: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return HonorChannelProvider.prepareSession(context, gameKey, config); }
            });
            case VIVO: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return VivoChannelProvider.prepareSession(context, gameKey, config); }
            });
            case OPPO: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return OppoChannelProvider.prepareSession(context, gameKey, config); }
            });
            case MYAPP: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return MyAppWeChatChannelProvider.prepareSession(context, gameKey, config); }
            });
            case MYAPP_QQ: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return MyAppQqChannelProvider.prepareSession(context, gameKey, config); }
            });
            case UC: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return UcChannelProvider.prepareSession(context, gameKey, config); }
            });
            case APPLE: return safe(new SessionCall() {
                @Override public ChannelSession run() throws Exception { return AppleChannelProvider.prepareSession(context, gameKey, config); }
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
            case BILIBILI: return BilibiliChannelProvider.startQr(gameKey, config);
            case HUAWEI: return HuaweiChannelProvider.startQr(context, gameKey);
            case HONOR: return HonorChannelProvider.startQr(context, gameKey);
            case MYAPP: return MyAppWeChatChannelProvider.startQr(gameKey, config);
            default: throw new IllegalStateException("渠道 " + config.channel.displayName + " 不支持二维码登录");
        }
    }

    public static QrPollResult pollQr(final Context context, final String gameKey, final ChannelConfig config) {
        switch (config.channel) {
            case BILIBILI: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return BilibiliChannelProvider.pollQr(context, gameKey, config); }
            });
            case HUAWEI: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return HuaweiChannelProvider.pollQr(context, gameKey); }
            });
            case HONOR: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return HonorChannelProvider.pollQr(context, gameKey, config); }
            });
            case MYAPP: return safePoll(new QrPollCall() {
                @Override public QrPollResult run() throws Exception { return MyAppWeChatChannelProvider.pollQr(context, gameKey, config); }
            });
            default: return QrPollResult.error("渠道 " + config.channel.displayName + " 不支持二维码轮询");
        }
    }

    public static void cancelQr(String gameKey, ChannelType channel) {
        switch (channel) {
            case BILIBILI: BilibiliChannelProvider.cancelQr(gameKey); break;
            case HUAWEI: HuaweiChannelProvider.cancelQr(gameKey); break;
            case HONOR: HonorChannelProvider.cancelQr(gameKey); break;
            case MYAPP: MyAppWeChatChannelProvider.cancelQr(gameKey); break;
            default: break;
        }
    }
}
