package cn.ratwl.androidloginios.core;

import de.robv.android.xposed.XSharedPreferences;

/**
 * 宿主（游戏）进程读取模块开关。
 *
 * <p>只有被注入的进程才会加载本类；读取失败时一律回落到「功能全开」，
 * 保持与旧版模块一致的默认行为。</p>
 */
public final class HookConfig {

    private static final Object LOCK = new Object();
    private static XSharedPreferences sPrefs;
    private static boolean sLoaded;

    private HookConfig() {
    }

    private static XSharedPreferences reader() {
        synchronized (LOCK) {
            if (!sLoaded) {
                sLoaded = true;
                try {
                    sPrefs = new XSharedPreferences(ModuleConfig.MODULE_PACKAGE,
                            ModuleConfig.PREFS_FILE);
                } catch (Throwable t) {
                    Xlog.e("无法定位模块配置，使用默认值", t);
                    sPrefs = null;
                }
            }
            if (sPrefs != null) {
                try {
                    sPrefs.reload();
                } catch (Throwable ignored) {
                    // 配置暂不可读时沿用上次内存值
                }
            }
            return sPrefs;
        }
    }

    private static volatile String lastRead = "未读取";

    private static boolean flag(String key, boolean fallback) {
        XSharedPreferences p = reader();
        if (p == null) {
            lastRead = "不可读→默认值 " + fallback;
            return fallback;
        }
        try {
            // 先 reload 再看文件是否可读：新版 XSharedPreferences 的文件在
            // LSPosed 分配的随机目录里，getFile().canRead() 才是跨进程可读的硬证据。
            p.reload();
            boolean fileReadable = p.getFile() != null && p.getFile().canRead();
            // 哨兵为 true 才证明这份 prefs 真被读到；否则 getBoolean 只是返回默认值
            boolean probe = p.getBoolean(ModuleConfig.KEY_READABLE_PROBE, false);
            boolean readable = fileReadable && probe;
            boolean value = p.getBoolean(key, fallback);
            lastRead = (readable ? "可读 " : "不可读→默认值 ")
                    + key + "=" + value + (fileReadable ? "" : "（文件不可读）");
            return readable ? value : fallback;
        } catch (Throwable t) {
            lastRead = "读取异常→默认值 " + fallback + " (" + t.getClass().getSimpleName() + ")";
            return fallback;
        }
    }

    /** 供入口打日志：本次开关到底读没读到、走的哪条链路。 */
    public static String prefStatus() {
        return lastRead;
    }

    /** 是否伪装 MuMu 渠道。 */
    public static boolean enableChannel() {
        return flag(ModuleConfig.KEY_CHANNEL, true);
    }

    /** 是否伪装 ro.build.id。 */
    public static boolean enableSysProp() {
        return flag(ModuleConfig.KEY_SYSPROP, true);
    }

    /** 第五人格是否走极简兼容模式（默认开，老设备可关回原链路）。 */
    public static boolean enableDwrgLite() {
        return flag(ModuleConfig.KEY_DWRG_LITE, true);
    }

    /** 是否使用上游 netease-mumu 三 Hook（默认关，即默认走旧版极简逻辑）。 */
    public static boolean useUpstream() {
        return flag(ModuleConfig.KEY_USE_UPSTREAM, false);
    }

}
