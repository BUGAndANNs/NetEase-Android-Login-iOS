package cn.ratwl.androidloginios.xposed;

import java.io.File;
import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * 伪装 MuMu 渠道：hook Class.getDeclaredMethod / getMethod，SDK 反射找渠道方法时
 * 直接把返回值换成模块里的静态代理方法（就是普通 Java 方法，不做就地 patch，
 * 不产生跨 ClassLoader 对象，不过滤包名前缀）。
 * 渠道按包名分流：光遇/猫和老鼠/其他 → netease.mumu2_free_dev，
 * 第五人格/明日之后 → netease.wyzymnqsd_cps_dev，阴阳师 → netease.mumumnqmacos_cps_dev。
 */
public final class ChannelHook {

    private static final String DEFAULT_CHANNEL = "netease.mumu2_free_dev";
    private static final String CPS_CHANNEL = "netease.wyzymnqsd_cps_dev";
    private static final String ONMYOJI_CHANNEL = "netease.mumumnqmacos_cps_dev";

    private static final String APK_CHANNELING_CLASS =
            "com.netease.ntunisdk.base.utils.cps.ApkChanneling";
    private static final String SDK_CLASS_PREFIX = "com.netease.ntunisdk.Sdk";

    private static volatile String channel = DEFAULT_CHANNEL;
    private static boolean installed;

    private ChannelHook() {
    }

    public static void install(ClassLoader classLoader, String packageName) {
        if (installed) {
            return;
        }
        channel = selectChannel(packageName);
        try {
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Method getMethod = Class.class.getDeclaredMethod(
                    "getMethod", String.class, Class[].class);

            final Method apkProxy = ChannelHook.class.getDeclaredMethod("getChannel", File.class);
            final Method sdkProxy = ChannelHook.class.getDeclaredMethod(
                    "getCustomCpsChannel", Object[].class);
            apkProxy.setAccessible(true);
            sdkProxy.setAccessible(true);

            XC_MethodHook callback = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2) {
                        return;
                    }
                    String requestedName = String.valueOf(param.args[0]);
                    if (!"getChannel".equals(requestedName)
                            && !"getCustomCpsChannel".equals(requestedName)) {
                        return;
                    }
                    if (!(param.thisObject instanceof Class)) {
                        return;
                    }
                    String ownerName = ((Class<?>) param.thisObject).getName();
                    Object[] parameterTypes = (Object[]) param.args[1];
                    if (parameterTypes == null || parameterTypes.length != 1) {
                        return;
                    }

                    if ("getChannel".equals(requestedName)
                            && APK_CHANNELING_CLASS.equals(ownerName)
                            && parameterTypes[0] == File.class) {
                        param.setResult(apkProxy);
                        Diag.hit("channel");
                    } else if ("getCustomCpsChannel".equals(requestedName)
                            && ownerName.startsWith(SDK_CLASS_PREFIX)
                            && parameterTypes[0] == Object[].class) {
                        param.setResult(sdkProxy);
                        Diag.hit("channel");
                    }
                }
            };

            XposedBridge.hookMethod(getDeclaredMethod, callback);
            XposedBridge.hookMethod(getMethod, callback);

            installed = true;
            HookLogger.mark(HookLogger.KEY_CHANNEL, true, null);
            HookLogger.log("ChannelHook 已安装（channel=" + channel + "）");
        } catch (Throwable t) {
            HookLogger.mark(HookLogger.KEY_CHANNEL, false, String.valueOf(t));
            HookLogger.log("ChannelHook 安装失败: " + t);
        }
    }

    private static String selectChannel(String packageName) {
        if (packageName == null) {
            return DEFAULT_CHANNEL;
        }
        if (packageName.startsWith("com.netease.onmyoji")) {
            return ONMYOJI_CHANNEL;
        }
        if (packageName.equals("com.netease.dwrg") || packageName.startsWith("com.netease.dwrg.")
                || packageName.equals("com.netease.mrzh") || packageName.startsWith("com.netease.mrzh.")) {
            return CPS_CHANNEL;
        }
        return DEFAULT_CHANNEL;
    }

    /** SDK 反射拿到这个代理方法后 invoke 的正是它。 */
    public static String getChannel(File apk) {
        Diag.hit("chan");
        return channel;
    }

    /** SDK 反射拿到这个代理方法后 invoke 的正是它。 */
    public static String getCustomCpsChannel(Object[] arguments) {
        Diag.hit("chan");
        return channel;
    }
}
