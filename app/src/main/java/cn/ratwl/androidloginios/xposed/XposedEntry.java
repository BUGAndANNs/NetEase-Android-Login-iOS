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
 * 模块入口，assets/xposed_init 指向这里。
 *
 * 两套注入逻辑由模块 App 里的「上游方案(理论全适配)」开关切换，默认关：
 * - 关：{@link FrameworkCompatHook}，光遇三端字段 + 固定平台游戏的 getPlatform 改写（第五人格 pc，猫和老鼠/明日之后 ios）。
 * - 开：{@link SystemHook} + {@link ChannelHook} + {@link JsonHook}，与 Naptila/netease-mumu 一致的三 Hook。
 *
 * 开关在 handleLoadPackage 里直接挂，不走 PlatformHook / ClassWatcher 那一套。
 * 另外只挂一个 Activity.onCreate 弹「模块已生效」提示，全 try/catch，不碰游戏 SDK。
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

        // 记录实际执行的方案，弹窗按这个显示（不是开关的期望值）。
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
