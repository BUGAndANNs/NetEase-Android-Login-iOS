package cn.ratwl.androidloginios.core;

/**
 * 多开 / 虚拟空间宿主白名单。
 * 沙盒把游戏跑在自己的进程里，模块拿到的包名是宿主（如 com.xunijun.app.gp）而不是游戏包名，
 * 只认游戏包名会把整个沙盒挡掉。这里只放已知会把游戏装进自己进程的宿主，
 * 命中后还会再探一次本进程有没有加载网易 UniSDK，避免污染宿主自己的界面进程。
 */
public final class CloneHosts {

    private static final String[] HOSTS = {
            "com.xunijun.app.gp",          // Dual Space: Multi App Clone
            "top.bienvenido.saas.i18n",    // 元萝卜（Katana 框架版）
            "com.senserobot.all",          // 元萝卜虚拟助手（新版）
            "com.qihoo.magic",             // 双开大师
            "com.lbe.dual.space",
            "com.lbe.parallel.intl",
            "com.parallel.space.lite",
            "com.excelliance.dualaid",
            "com.excelliance.multiaccount",
            "io.va.exposed",
    };

    private CloneHosts() {
    }

    /** 是否为已知的多开 / 虚拟空间宿主。 */
    public static boolean isHost(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        for (String host : HOSTS) {
            if (host.equals(packageName)) {
                return true;
            }
        }
        return false;
    }
}
