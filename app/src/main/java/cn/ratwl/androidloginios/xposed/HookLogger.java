package cn.ratwl.androidloginios.xposed;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.XposedBridge;

/**
 * 模块侧的日志与「可见性」处理。
 * <p>
 * 面具 / LSPosed 里看 XposedBridge 日志；虚拟空间（元萝卜等）里日志很难拿到，
 * 所以注入结果同时用 Toast 喊一次——这是判断模块是否真的进了进程的唯一可靠信号。
 */
public final class HookLogger {

    public static final String TAG = "WYLoginIOS";

    /** 每次进程启动只随机插一条，不刷屏。 */
    public static final String CREDIT = "作者：南一          作者Q群：930369930";

    private static final AtomicInteger LOG_SEQ = new AtomicInteger();
    private static final AtomicBoolean CREDIT_SHOWN = new AtomicBoolean();
    /** 在前 5 条日志里随机挑一条附带作者信息，每条进程只出一次。 */
    private static final int CREDIT_AT = 1 + ThreadLocalRandom.current().nextInt(5);

    public static final String KEY_SYSTEM = "system";
    public static final String KEY_JSON = "json";
    public static final String KEY_CHANNEL = "channel";
    public static final String KEY_PLATFORM = "platform";

    private static boolean systemOk;
    private static boolean jsonOk;
    private static boolean channelOk;
    private static boolean platformOk;
    private static String systemError = "";
    private static String jsonError = "";
    private static String channelError = "";
    private static String platformError = "";

    private HookLogger() {
    }

    /**
     * 两条出口同时打：{@code XposedBridge.log}（面具 / LSPosed 日志页）和 {@code android.util.Log}
     * （{@code adb logcat -s WYLoginIOS}）。
     * <p>
     * 容器里 XposedBridge 的那条经常被吞掉、日志页也翻不到，但 logcat 是系统级的，只要能连 adb 就一定看得见。
     * 这是文件写不出去时的最后一条取证通道。
     */
    public static void log(String message) {
        raw(TAG + ": " + message);
        maybeCredit();
    }

    public static void log(Throwable t) {
        try {
            XposedBridge.log(t);
        } catch (Throwable ignored) {
        }
        maybeCredit();
    }

    /** 不经过 credit 的底层输出，避免递归。 */
    private static void raw(String line) {
        try {
            XposedBridge.log(line);
        } catch (Throwable ignored) {
        }
        try {
            android.util.Log.i(TAG, line.startsWith(TAG + ": ")
                    ? line.substring(TAG.length() + 2) : line);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 作者信息在每次进程启动的前 5 条日志里随机挑一条插入，只出一次。
     * 这样既能保证用户看得到，又不会每条日志都刷同一行。
     */
    private static void maybeCredit() {
        if (CREDIT_SHOWN.get()) {
            return;
        }
        int n = LOG_SEQ.incrementAndGet();
        if (n < CREDIT_AT) {
            return;
        }
        if (CREDIT_SHOWN.compareAndSet(false, true)) {
            raw(TAG + ": " + CREDIT);
        }
    }

    public static synchronized void mark(String key, boolean ok, String error) {
        if (KEY_SYSTEM.equals(key)) {
            systemOk = ok;
            systemError = error == null ? "" : error;
        } else if (KEY_JSON.equals(key)) {
            jsonOk = ok;
            jsonError = error == null ? "" : error;
        } else if (KEY_CHANNEL.equals(key)) {
            channelOk = ok;
            channelError = error == null ? "" : error;
        } else if (KEY_PLATFORM.equals(key)) {
            platformOk = ok;
            platformError = error == null ? "" : error;
        }
    }

    public static synchronized String summary() {
        return "机型=" + state(systemOk, systemError)
                + " 三端=" + state(jsonOk, jsonError)
                + " 渠道=" + state(channelOk, channelError)
                + " 平台=" + state(platformOk, platformError);
    }

    /** 四类 Hook 是否都正常（被有意跳过也算正常）。 */
    public static synchronized boolean allOk() {
        return systemOk && jsonOk && channelOk && platformOk;
    }

    private static String state(boolean ok, String error) {
        if (ok) {
            // skip:开头表示「这个 Hook 被有意跳过」，比如光遇不再强制 getPlatform
            return error.startsWith("skip:") ? error.substring(5) : "OK";
        }
        return error.isEmpty() ? "FAIL" : "FAIL(" + shortError(error) + ")";
    }

    private static String shortError(String error) {
        String text = error.replace('\n', ' ');
        return text.length() > 42 ? text.substring(0, 42) : text;
    }
}
