package cn.ratwl.androidloginios.xposed;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 伪装 MuMu 设备标识：SystemProperties.get("ro.build.id", def) 返回 V417IR。
 * 只 hook 两参数重载；单参数 get 和 Build.ID 静态字段都不动——
 * 反射改静态字段在 KernelSU + 老 LSPosed + 加固包上容易导致启动闪退。
 */
public final class SystemHook {

    private static final String BUILD_ID = "V417IR";
    private static final String KEY = "ro.build.id";

    private static boolean installed;

    private SystemHook() {
    }

    public static void install(ClassLoader classLoader) {
        if (installed) {
            return;
        }
        try {
            Class<?> cls = XposedHelpers.findClass("android.os.SystemProperties", classLoader);
            XposedHelpers.findAndHookMethod(cls, "get", String.class, String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1
                                    || param.args[0] == null) {
                                return;
                            }
                            if (KEY.equals(String.valueOf(param.args[0]))) {
                                param.setResult(BUILD_ID);
                                Diag.hit("system");
                            }
                        }
                    });
            installed = true;
            HookLogger.mark(HookLogger.KEY_SYSTEM, true, null);
            HookLogger.log("SystemHook 已安装（仅两参数 get，不改 Build.ID）");
        } catch (Throwable t) {
            HookLogger.mark(HookLogger.KEY_SYSTEM, false, String.valueOf(t));
            HookLogger.log("SystemHook 安装失败: " + t);
        }
    }

    /** 供 UI 展示：当前伪装值。 */
    public static String spoofedBuildId() {
        return BUILD_ID;
    }
}
