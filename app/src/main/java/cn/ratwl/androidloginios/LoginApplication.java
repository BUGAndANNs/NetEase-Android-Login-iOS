package cn.ratwl.androidloginios;

import android.app.Application;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Process;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import cn.ratwl.androidloginios.core.FileLog;
import cn.ratwl.androidloginios.proxy.ProxyLog;

/**
 * 应用进程入口：初始化单文件日志（每次启动覆盖写入）并安装崩溃自动保存。
 */
public class LoginApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        FileLog.init(this);
        installCrashHandler();
        ProxyLog.add("================ 网易iOS登录 启动 ================");
        ProxyLog.add("版本: " + versionName() + " (" + versionCode() + ")  设备: "
                + Build.MANUFACTURER + " " + Build.MODEL + "  Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")");
        String path = FileLog.path();
        String where = FileLog.isPublicStorage() ? "公共下载目录，" : "";
        ProxyLog.add("日志文件: " + (path.isEmpty() ? "初始化失败（仅 logcat）" : path)
                + "（" + where + "每次启动覆盖写入，不保留上次运行日志）");
        ProxyLog.add("崩溃日志: 未捕获异常单独保存为同目录 "
                + FileLog.CRASH_PREFIX + "yyyy_MM_dd_HH_mm_ss.log");
    }

    /** 未捕获异常：同步写入崩溃堆栈到同一日志文件后再交回系统默认处理（闪退行为不变）。 */
    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                try {
                    String header = "时间: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                            .format(new Date())
                            + "\n线程: " + thread.getName() + " (id=" + thread.getId() + ")"
                            + "\n版本: " + versionName() + " (" + versionCode() + ")"
                            + "\n设备: " + Build.MANUFACTURER + " " + Build.MODEL
                            + " / Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
                    FileLog.writeCrash(header, error);
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    Process.killProcess(Process.myPid());
                    System.exit(10);
                }
            }
        });
    }

    private String versionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "?" : info.versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private long versionCode() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }
}
