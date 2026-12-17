package cn.ratwl.androidloginios.proxy;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;

/** 代理目标模式与运行时状态（上游 Kotlin MpayProxyConfig.kt 的 Java 移植）。 */
public final class ProxyModes {

    private ProxyModes() {}

    /** 代理目标模式：官服 iOS / 官服安卓 / 第三方渠道。 */
    public static abstract class ProxyTargetMode {
        public abstract String id();
        public abstract String displayName();

        public static final ProxyTargetMode OFFICIAL_IOS = new ProxyTargetMode() {
            @Override public String id() { return "ios"; }
            @Override public String displayName() { return "iOS 官服"; }
        };

        public static final ProxyTargetMode OFFICIAL_ANDROID = new ProxyTargetMode() {
            @Override public String id() { return "official"; }
            @Override public String displayName() { return "安卓官服"; }
        };

        public static final class Channel extends ProxyTargetMode {
            public final ChannelType channelType;
            public Channel(ChannelType channelType) { this.channelType = channelType; }
            @Override public String id() { return channelType.id; }
            @Override public String displayName() { return channelType.displayName; }
        }

        public static ProxyTargetMode fromId(String id) {
            if (id == null || id.isEmpty() || "official".equals(id)) return OFFICIAL_ANDROID;
            if ("ios".equals(id)) return OFFICIAL_IOS;
            ChannelType c = ChannelType.fromId(id);
            return c != null ? new Channel(c) : OFFICIAL_ANDROID;
        }

        public boolean isChannel() { return this instanceof Channel; }
    }

    public static final class ActiveProxyTarget {
        public final String packageName;
        public final String gameKey;
        public final String detectedGameId;
        public final ProxyTargetMode mode;
        /** 扫码兑换 token（exchange_token）时是否保留官服账号（对齐上游 v2.0.2）。 */
        public final boolean persistQrLogin;

        public ActiveProxyTarget(String packageName, String gameKey, String detectedGameId,
                                 ProxyTargetMode mode) {
            this(packageName, gameKey, detectedGameId, mode, false);
        }

        public ActiveProxyTarget(String packageName, String gameKey, String detectedGameId,
                                 ProxyTargetMode mode, boolean persistQrLogin) {
            this.packageName = packageName;
            this.gameKey = gameKey;
            this.detectedGameId = detectedGameId;
            this.mode = mode;
            this.persistQrLogin = persistQrLogin;
        }

        /** 悬浮窗快速切换模式时保留游戏 / 账号配置，仅替换代理模式（对齐上游 v2.0.4）。 */
        public ActiveProxyTarget withMode(ProxyTargetMode newMode) {
            return new ActiveProxyTarget(packageName, gameKey, detectedGameId,
                    newMode, persistQrLogin);
        }
    }

    public static final class ProxyRuntimeState {
        public final boolean running;
        public final int port;
        public final ActiveProxyTarget target;

        public ProxyRuntimeState() { this(false, -1, null); }

        public ProxyRuntimeState(boolean running, int port, ActiveProxyTarget target) {
            this.running = running;
            this.port = port;
            this.target = target;
        }
    }
}
