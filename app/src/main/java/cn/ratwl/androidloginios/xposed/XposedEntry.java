package cn.ratwl.androidloginios.xposed;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;

import cn.ratwl.androidloginios.ModuleInfo;
import cn.ratwl.androidloginios.core.HookConfig;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 模块入口（assets/xposed_init 指向这里）。
 *
 * <p><b>v5.34 起提供两套注入逻辑，由模块 App 的「上游方案」开关切换（默认关）：</b></p>
 * <ul>
 *   <li>关（默认）→ {@link FrameworkCompatHook}：照搬旧源码对光遇 / 第五人格的极简 Hook，
 *       去掉版本验证、全版本适用（v9.1 起猫和老鼠固定 iOS 也走这条链路）。</li>
 *   <li>开 → {@link SystemHook} + {@link ChannelHook} + {@link JsonHook}：
 *       与 Naptila/netease-mumu 完全一致的三 Hook。</li>
 * </ul>
 *
 * <p>两条链路都在 {@code handleLoadPackage} 里直接挂，没有 PlatformHook.install、
 * ClassWatcher、AppLifecycle、CrashGuard、Diag 落盘轮询、iOS 登录桥、容器门禁。</p>
 *
 * <p>保留的只有可见性层：{@link HookLogger} 日志和一次「模块已生效」弹窗（含作者信息）。
 * 弹窗只挂 {@link Activity#onCreate(Bundle)} 一处，全 try/catch，不接触游戏 SDK。</p>
 */
public class XposedEntry implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || lpparam.appInfo == null || lpparam.packageName == null) {
            return;
        }
        // 最小自保：不给 android 框架进程和模块自己装 Hook。
        if ("android".equals(lpparam.packageName)
                || "cn.ratwl.androidloginios".equals(lpparam.packageName)) {
            return;
        }

        HookLogger.log("模块加载 " + moduleVersionLabel()
                + " pkg=" + lpparam.packageName
                + " proc=" + lpparam.processName);

        // 记录本次实际执行的方案（不是开关期望值），供弹窗如实展示。
        final String[] modeHolder = new String[]{"未生效"};
        final String[] prefHolder = new String[]{"未读取"};
        try {
            boolean upstream = HookConfig.useUpstream();
            prefHolder[0] = HookConfig.prefStatus();
            HookLogger.log("开关读取: " + prefHolder[0]
                    + " → 链路=" + (upstream ? "上游方案" : "南一框架方案"));
            if (upstream) {
                // 开关开启：与 netease-mumu 完全一致，三个 Hook 直接挂。
                SystemHook.install(lpparam.classLoader);
                ChannelHook.install(lpparam.classLoader, lpparam.packageName);
                JsonHook.install(lpparam.classLoader);
                modeHolder[0] = "上游方案";
            } else {
                // 默认：照搬旧源码极简逻辑（去掉版本验证，全版本适用）。
                FrameworkCompatHook.install(lpparam);
                modeHolder[0] = "南一框架方案";
            }
        } catch (Throwable t) {
            // 入口绝不向外抛异常，否则宿主直接起不来。
            HookLogger.log("注入过程异常: " + t);
        }

        installActivationToast(modeHolder[0], prefHolder[0]);
    }

    /** 注入进程里读取模块自身安装版本（0.9.5(82)），读不到时退回编译期版本名。 */
    private static String moduleVersionLabel() {
        try {
            android.content.Context app = android.app.AndroidAppHelper.currentApplication();
            if (app != null) {
                String label = ModuleInfo.versionLabelForPackage(app, "cn.ratwl.androidloginios");
                if (!"--".equals(label)) return label;
            }
        } catch (Throwable ignored) {
        }
        return ModuleInfo.VERSION;
    }

    /** 可见性层：弹一次「已生效 + 作者信息 + 真实模式」，只挂 Activity.onCreate。 */
    private static void installActivationToast(final String mode, final String prefRead) {
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.thisObject instanceof Context) {
                                Diag.showActivationToast((Context) param.thisObject, mode, prefRead);
                            }
                        }
                    });
        } catch (Throwable t) {
            HookLogger.log("弹窗挂载失败: " + t);
        }
    }
}
