package cn.ratwl.androidloginios.proxy;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;

import java.io.File;
import java.io.FileInputStream;
import java.util.List;

/**
 * 探测目标游戏进程是否仍在运行（用于回到工具界面时清理过期的「代理运行中」状态）。
 *
 * Android 对普通应用限制读取其它应用的进程列表：
 * - ActivityManager.getRunningAppProcesses() 在多数系统上只返回本应用自己的进程；
 * - /proc 在 Android 7+ 以 hidepid=2 挂载，也看不到其它 uid 的进程。
 * 因此只有在能确认「拿到的是完整列表（看到了其它 uid 的进程）」时才给出 RUNNING / NOT_RUNNING，
 * 否则返回 UNKNOWN，避免误停正在运行的游戏会话。
 */
public final class GameProcessProbe {

    public enum Result { RUNNING, NOT_RUNNING, UNKNOWN }

    private GameProcessProbe() {}

    public static Result probe(Context context, String packageName) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) {
            return Result.UNKNOWN;
        }
        String pkg = packageName.trim();
        Result viaAm = probeByActivityManager(context, pkg);
        if (viaAm != Result.UNKNOWN) return viaAm;
        return probeByProc(pkg);
    }

    private static Result probeByActivityManager(Context context, String packageName) {
        try {
            ActivityManager am = (ActivityManager) context.getApplicationContext()
                    .getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return Result.UNKNOWN;
            List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null || procs.isEmpty()) return Result.UNKNOWN;
            int myUid = Process.myUid();
            boolean sawForeign = false;
            for (ActivityManager.RunningAppProcessInfo info : procs) {
                if (info == null || info.processName == null) continue;
                if (matchesProcess(info.processName, packageName)) return Result.RUNNING;
                if (info.uid != myUid) sawForeign = true;
            }
            return sawForeign ? Result.NOT_RUNNING : Result.UNKNOWN;
        } catch (Throwable t) {
            return Result.UNKNOWN;
        }
    }

    private static Result probeByProc(String packageName) {
        try {
            File[] entries = new File("/proc").listFiles();
            if (entries == null) return Result.UNKNOWN;
            int myUid = Process.myUid();
            boolean sawForeign = false;
            for (File f : entries) {
                String name = f.getName();
                if (name.isEmpty() || !Character.isDigit(name.charAt(0))) continue;
                String cmd = readCmdline(f);
                if (cmd == null) continue;
                if (matchesProcess(cmd, packageName)) return Result.RUNNING;
                if (readUid(f) != myUid) sawForeign = true;
            }
            return sawForeign ? Result.NOT_RUNNING : Result.UNKNOWN;
        } catch (Throwable t) {
            return Result.UNKNOWN;
        }
    }

    /** 只认主进程（进程名等于包名），忽略 :PushService 等子进程，避免游戏被划掉后仍被误判存活。 */
    private static boolean matchesProcess(String processName, String packageName) {
        return processName.equals(packageName);
    }

    private static String readCmdline(File procDir) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(new File(procDir, "cmdline"));
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n <= 0) return null;
            int end = 0;
            while (end < n && buf[end] != 0) end++;
            return new String(buf, 0, end, "UTF-8").trim();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static int readUid(File procDir) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(new File(procDir, "status"));
            byte[] buf = new byte[1024];
            int n = in.read(buf);
            if (n <= 0) return -1;
            String s = new String(buf, 0, n, "UTF-8");
            for (String line : s.split("\n")) {
                if (line.startsWith("Uid:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) return Integer.parseInt(parts[1]);
                }
            }
            return -1;
        } catch (Throwable t) {
            return -1;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
