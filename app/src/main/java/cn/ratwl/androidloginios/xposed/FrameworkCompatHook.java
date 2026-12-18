package cn.ratwl.androidloginios.xposed;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;

import org.json.JSONArray;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 框架兼容模式（v5.33 起，默认开启）。
 *
 * <p>照搬旧版 {@code XposedHook} 对光遇 / 第五人格的极简 Hook，
 * <b>去掉版本验证、全版本适用</b>：</p>
 * <ul>
 *   <li>光遇（{@code com.netease.sky}）：hook {@code optBoolean("select_platform")} → true、
 *       {@code optJSONArray("select_platforms")} → [1,2,8]、两参数
 *       {@code SystemProperties.get("ro.build.id", …)} → V417IR；
 *       <b>不 hook {@code getPlatform}</b>，让 SDK 自己弹三端选择。</li>
 *   <li>第五人格（{@code com.netease.dwrg}）：{@code Application.attach} /
 *       {@code Activity.onCreate} 里 hook {@code SdkNetease.getPlatform()} → "pc"；
 *       <b>不装三端字段 Hook</b>，避免切账号弹三端。</li>
 *   <li>猫和老鼠（{@code com.netease.tom}，v9.1 新增）：同样挂
 *       {@code Application.attach} / {@code Activity.onCreate}，hook
 *       {@code SdkNetease.getPlatform()} → "ios"；<b>不装三端字段 Hook</b>，固定以 iOS 端进入。</li>
 *   <li>明日之后（{@code com.netease.mrzh} 官方包，v9.2 新增）：与猫和老鼠相同的固定 iOS
 *       （{@code getPlatform() → "ios"}）；只认官方包，不匹配 .vivo/.huawei 等渠道包。</li>
 * </ul>
 *
 * <p>v5.36 容器兼容：Dual Space / 元萝卜里 guest 进程的包名 / 进程名常带容器前缀或进程后缀，
 * 精确匹配会漏掉。现在 pkg / proc 任一带游戏包名即认，并在 {@code Activity.onCreate} 里
 * 用真实 ClassLoader 补挂一次，避免容器的 handleLoadPackage loader 是空壳。</p>
 *
 * <p>刻意<b>不装 {@link ChannelHook}</b> 的 {@code Class.getDeclaredMethod/getMethod} 反射代理，
 * 也不装 {@link JsonHook}（第五人格 / 猫和老鼠）——旧源码在 KSU + 老 LSPosed 真机上能稳定启动，
 * 关键就是没有这些额外 Hook。</p>
 */
public final class FrameworkCompatHook {

    private static final String SKY = "com.netease.sky";
    private static final String DWRG = "com.netease.dwrg";
    private static final String TOM = "com.netease.tom";
    private static final String MRZH = "com.netease.mrzh";
    private static final String SDK_CLASS = "com.netease.ntunisdk.SdkNetease";
    private static final String PLATFORM_PC = "pc";
    private static final String PLATFORM_IOS = "ios";

    private static final Set<Integer> PATCHED =
            Collections.synchronizedSet(new HashSet<Integer>());
    private static volatile boolean skyHooked;

    private FrameworkCompatHook() {
    }

    public static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        String proc = lpparam.processName;
        HookLogger.log("容器判定 pkg=" + pkg + " proc=" + proc);

        // Dual Space / 元萝卜等容器里，guest 进程的包名常带容器前缀或进程后缀
        // （如 com.netease.sky:b002、dual.com.netease.sky），精确匹配会漏掉。
        boolean sky = matches(pkg, SKY) || matches(proc, SKY);
        boolean dwrg = !sky && (matches(pkg, DWRG) || matches(proc, DWRG));
        boolean tom = !sky && !dwrg && (matches(pkg, TOM) || matches(proc, TOM));
        boolean mrzh = !sky && !dwrg && !tom
                && (matchesOfficial(pkg, MRZH) || matchesOfficial(proc, MRZH));
        if (!sky && !dwrg && !tom && !mrzh) {
            return;
        }
        String label = sky ? "光遇"
                : (dwrg ? "第五人格" : (tom ? "猫和老鼠" : "明日之后"));
        HookLogger.log("框架兼容模式已启用 " + label
                + " pkg=" + pkg + "（全版本适用）");
        if (sky) {
            hookSky(lpparam.classLoader);
            installSkyActivityFallback();
        } else if (dwrg) {
            hookFixedPlatform("第五人格", PLATFORM_PC, lpparam.classLoader);
        } else if (tom) {
            hookFixedPlatform("猫和老鼠", PLATFORM_IOS, lpparam.classLoader);
        } else {
            hookFixedPlatform("明日之后", PLATFORM_IOS, lpparam.classLoader);
        }
    }

    /**
     * 仅匹配官方包：精确包名、进程后缀(:)、容器前缀（dual.com.netease.mrzh）。
     * 不匹配 {@code com.netease.mrzh.vivo} 等独立渠道包。
     */
    private static boolean matchesOfficial(String value, String game) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        return value.equals(game)
                || value.startsWith(game + ":")
                || value.endsWith("." + game);
    }

    /** 精确 / 进程后缀(:) / 容器前缀 / 容器后缀 都算命中。 */
    private static boolean matches(String value, String game) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        return value.equals(game)
                || value.startsWith(game + ":")
                || value.startsWith(game + ".")
                || value.endsWith("." + game);
    }

    /**
     * 容器里 handleLoadPackage 的 loader 有时是空壳，真实游戏类要等 Activity 起来才拿得到。
     * 挂一次 Activity.onCreate，用 Activity 的 classLoader 补挂（同进程只挂一次）。
     */
    private static void installSkyActivityFallback() {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!(param.thisObject instanceof Context)) {
                                return;
                            }
                            Context context = (Context) param.thisObject;
                            if (!skyHooked) {
                                skyHooked = true;
                                hookSky(context.getClassLoader());
                            }
                        }
                    });
        } catch (Throwable t) {
            HookLogger.log("容器补挂挂载失败: " + t);
        }
    }

    /** 光遇：三端字段 + ro.build.id，不碰 getPlatform。 */
    private static void hookSky(ClassLoader loader) {
        if (skyHooked) {
            return;
        }
        try {
            Class<?> jsonObject = XposedHelpers.findClass("org.json.JSONObject", loader);
            XposedHelpers.findAndHookMethod(jsonObject, "optBoolean",
                    String.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) {
                                return;
                            }
                            if ("select_platform".equals(String.valueOf(param.args[0]))) {
                                param.setResult(Boolean.TRUE);
                                Diag.hit("json");
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(jsonObject, "optJSONArray",
                    String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) {
                                return;
                            }
                            if ("select_platforms".equals(String.valueOf(param.args[0]))) {
                                JSONArray array = new JSONArray();
                                array.put(1);
                                array.put(2);
                                array.put(8);
                                param.setResult(array);
                                Diag.hit("json");
                            }
                        }
                    });
            skyHooked = true;
            HookLogger.mark(HookLogger.KEY_JSON, true, null);
            HookLogger.log("框架兼容：光遇三端字段已安装");
        } catch (Throwable t) {
            HookLogger.mark(HookLogger.KEY_JSON, false, String.valueOf(t));
            HookLogger.log("框架兼容：光遇三端字段安装失败: " + t);
        }

        SystemHook.install(loader);
        HookLogger.mark(HookLogger.KEY_CHANNEL, true, "skip:框架兼容模式不装渠道 Hook");
    }

    /**
     * 固定平台游戏（第五人格 → pc，猫和老鼠 / 明日之后 → ios）：
     * 只做 {@code Application.attach} / {@code Activity.onCreate} 里补挂
     * {@code SdkNetease.getPlatform()}，不装三端字段、不装渠道 Hook。
     */
    private static void hookFixedPlatform(final String label, final String platform,
                                          ClassLoader initialLoader) {
        final String platformName = PLATFORM_PC.equals(platform) ? "PC" : "iOS";
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0
                                    && param.args[0] instanceof Context) {
                                hookPlatform(label, platform,
                                        ((Context) param.args[0]).getClassLoader());
                            }
                        }
                    });
            HookLogger.log("框架兼容：" + label + " Application.attach Hook 已安装");
        } catch (Throwable t) {
            HookLogger.log("框架兼容：" + label + " attach Hook 失败: " + t);
        }

        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof Context) {
                                hookPlatform(label, platform,
                                        ((Context) param.thisObject).getClassLoader());
                            }
                        }
                    });
            HookLogger.log("框架兼容：" + label + " Activity.onCreate Hook 已安装");
        } catch (Throwable t) {
            HookLogger.log("框架兼容：" + label + " onCreate Hook 失败: " + t);
        }

        // 容器里 handleLoadPackage 的 loader 可能已经是真实游戏的 loader，先尝试一次。
        if (initialLoader != null) {
            hookPlatform(label, platform, initialLoader);
        }

        HookLogger.mark(HookLogger.KEY_PLATFORM, true, null);
        HookLogger.mark(HookLogger.KEY_JSON, true,
                "skip:" + label + "固定 " + platformName + "，不装三端字段");
        HookLogger.mark(HookLogger.KEY_CHANNEL, true, "skip:框架兼容模式不装渠道 Hook");
    }

    private static void hookPlatform(final String label, final String platform,
                                     ClassLoader loader) {
        if (loader == null || !PATCHED.add(System.identityHashCode(loader))) {
            return;
        }
        try {
            Class<?> sdk = XposedHelpers.findClass(SDK_CLASS, loader);
            XposedHelpers.findAndHookMethod(sdk, "getPlatform", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(platform);
                    Diag.hit("platform");
                }
            });
            HookLogger.log("框架兼容：" + label + " getPlatform → " + platform
                    + " @" + System.identityHashCode(loader));
        } catch (Throwable t) {
            // 加固包未解密时常见，下一次 onCreate 会再补一次。
            PATCHED.remove(System.identityHashCode(loader));
            HookLogger.log("框架兼容：" + label + " getPlatform 暂不可挂: " + t);
        }
    }
}
