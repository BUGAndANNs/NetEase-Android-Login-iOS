package cn.ratwl.androidloginios;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

/**
 * 模块自身信息与对外常量。
 */
public final class ModuleInfo {
    private ModuleInfo() {
    }

    /** 当前版本名（不带 versionCode），注入进程读不到包信息时兜底打日志。 */
    public static final String VERSION = "0.10.1";

    /** 公众号 */
    public static final String WECHAT_PUBLIC_ACCOUNT = "CNRatwl";

    /** 开源仓库（GPL-3.0）。界面头部的 Github 入口指向这里。 */
    public static final String GITHUB_URL = "https://github.com/BUGAndANNs/NetEase-Android-Login-iOS";

    /** 作者 B 站空间。界面头部的 BiliBili 入口指向这里。 */
    public static final String BILIBILI_URL = "https://space.bilibili.com/30131237";

    /** 模块自身版本名，读不到时返回 "--"。 */
    public static String versionName(Context context) {
        try {
            String name = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            return name == null || name.trim().isEmpty() ? "--" : name.trim();
        } catch (Throwable t) {
            return "--";
        }
    }

    /** 模块自身 versionCode，读不到时返回 -1。 */
    public static long versionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 规范显示：versionName(versionCode)，如 0.9.5(82)。 */
    public static String versionLabel(Context context) {
        return versionLabelForPackage(context, context.getPackageName());
    }

    /** 读取任意已安装包的规范版本显示，供注入进程读取模块自身版本。 */
    public static String versionLabelForPackage(Context context, String packageName) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(packageName, 0);
            String name = info.versionName == null ? "" : info.versionName.trim();
            if (name.isEmpty()) return "--";
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            return code >= 0 ? name + "(" + code + ")" : name;
        } catch (Throwable t) {
            return "--";
        }
    }
}
