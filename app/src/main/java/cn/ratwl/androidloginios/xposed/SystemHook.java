package cn.ratwl.androidloginios.xposed;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * MuMu 设备标识：拦截 {@code SystemProperties.get(String, String)} 对 {@code ro.build.id}
 * 的读取，返回 {@code V417IR}。
 *
 * <p><b>v5.32 完全对齐 netease-mumu 的 SystemHook：</b>只 hook 两参数重载，
 * 不再 hook 单参数 {@code get(String)}，<b>也不再反射改写 {@code Build.ID} 静态字段</b>
 * ——后者在 KernelSU + 老 LSPosed + 加固游戏上属于高危点，是启动闪退的可能来源之一。</p>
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
