package cn.ratwl.androidloginios.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.Map;

/**
 * 模块开关的键名和写入入口。
 * 同模块 App 一起打包，所以这里只能放常量和普通 SharedPreferences 访问，
 * 不能引用 Xposed 框架的类，否则不装框架直接打开 App 会崩。宿主进程那边的读取在 HookConfig。
 *
 * Android 12+ 不同 app 的 prefs 文件带不同 SELinux category，光 setReadable 没用。
 * 模块声明 xposedminversion=93 后，LSPosed 会把 MODE_WORLD_READABLE 打开的 prefs
 * 放到跨进程可读目录，所以这里必须用 MODE_WORLD_READABLE，没有框架时再回退 MODE_PRIVATE。
 */
public final class ModuleConfig {
    public static final String MODULE_PACKAGE = "cn.ratwl.androidloginios";
    public static final String PREFS_FILE = "module";

    /** MuMu 渠道：渠道固定为 netease.mumu2_free_dev。 */
    public static final String KEY_CHANNEL = "hook_channel";
    /** MuMu 设备标识：SystemProperties.get(ro.build.id) → V417IR。 */
    public static final String KEY_SYSPROP = "hook_sysprop";
    /** 第五人格极简兼容模式：只 hook getPlatform → pc，绕开重 Hook 链路。 */
    public static final String KEY_DWRG_LITE = "hook_dwrg_lite";
    /** 上游方案：开启用 netease-mumu 三 Hook，关闭用旧版极简 Hook（默认）。 */
    public static final String KEY_USE_UPSTREAM = "use_upstream";
    /** 可读性哨兵：App 打开时写入 true，宿主读到它才证明 prefs 文件真的可读。 */
    public static final String KEY_READABLE_PROBE = "readable_probe";

    private ModuleConfig() {
    }

    /** 模块进程内的配置读写句柄（LSPosed 新版 XSharedPreferences 通道）。 */
    public static SharedPreferences editable(Context context) {
        try {
            return context.getSharedPreferences(PREFS_FILE, Context.MODE_WORLD_READABLE);
        } catch (Throwable t) {
            // 没有 LSPosed / 模块未启用时，MODE_WORLD_READABLE 会被系统拒绝
            return context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
        }
    }

    /** 老版本（xposedminversion=82 时代）写配置的位置，仅用于一次性迁移。 */
    private static SharedPreferences legacy(Context context) {
        try {
            return context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 写开关并保证宿主进程能读到。用 commit() 同步落盘，apply() 是异步的，
     * 游戏秒开时可能读到旧值。
     */
    public static void saveBoolean(Context context, String key, boolean value) {
        try {
            editable(context).edit().putBoolean(key, value).commit();
        } catch (Throwable t) {
            try {
                editable(context).edit().putBoolean(key, value).apply();
            } catch (Throwable ignored) {
            }
        }
        // 写完立刻放哨兵 + 兜底放权，确保游戏进程能读到
        ensureReadable(context);
    }

    /**
     * 打开 App 时调用一次：把旧配置迁到跨进程可读目录、写可读性哨兵，
     * 并给老框架留一个 setReadable 兜底。反复调用无副作用。
     */
    public static void ensureReadable(Context context) {
        try {
            SharedPreferences target = editable(context);
            SharedPreferences old = legacy(context);

            // 新版 XSharedPreferences 下，WORLD_READABLE 与 PRIVATE 指向不同文件。
            // 用户此前勾选过的开关在旧文件里，只搬尚不存在的键，避免覆盖新配置。
            if (old != null && target != old) {
                SharedPreferences.Editor editor = target.edit();
                boolean changed = false;
                for (Map.Entry<String, ?> entry : old.getAll().entrySet()) {
                    String key = entry.getKey();
                    if (target.contains(key)) {
                        continue;
                    }
                    Object value = entry.getValue();
                    if (value instanceof Boolean) {
                        editor.putBoolean(key, (Boolean) value);
                    } else if (value instanceof String) {
                        editor.putString(key, (String) value);
                    } else if (value instanceof Integer) {
                        editor.putInt(key, (Integer) value);
                    } else if (value instanceof Long) {
                        editor.putLong(key, (Long) value);
                    } else if (value instanceof Float) {
                        editor.putFloat(key, (Float) value);
                    } else {
                        continue;
                    }
                    changed = true;
                }
                if (changed) {
                    editor.commit();
                }
            }

            // 宿主读到哨兵为 true，才证明这份 prefs 真能被跨进程读到
            target.edit().putBoolean(KEY_READABLE_PROBE, true).commit();

            // 老框架（未启用新版 XSharedPreferences）兜底
            File dir = new File(context.getApplicationInfo().dataDir, "shared_prefs");
            File file = new File(dir, PREFS_FILE + ".xml");
            if (dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.setReadable(true, false);
            }
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.setReadable(true, false);
            }
        } catch (Throwable ignored) {
        }
    }
}
