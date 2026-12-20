package cn.ratwl.androidloginios.xposed;

import android.content.Context;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 内存计数 + 日志输出。不落盘，结论全部走 HookLogger。
 * hit() 记录首次命中，runSelfTest() 主动调一次被 hook 的方法，结果只留在内存里。
 */
public final class Diag {

    private static final Map<String, AtomicInteger> HITS = new LinkedHashMap<>();
    private static volatile String selfTest = "";
    private static final AtomicBoolean ACTIVATION_TOASTED = new AtomicBoolean();

    private Diag() {
    }

    /**
     * 弹一次「模块已生效」，显示作者和本次实际走的方案。
     * 模式取入口分流的结果而不是开关期望值，容器里读不到开关时能直接看出来。
     * 每进程只弹一次，异常全吞。
     */
    public static void showActivationToast(Context context, String mode, String prefRead) {
        if (context == null || !ACTIVATION_TOASTED.compareAndSet(false, true)) {
            return;
        }
        try {
            String safeMode = (mode == null || mode.isEmpty()) ? "未知" : mode;
            String line = "模式·" + safeMode;
            if (prefRead != null && prefRead.contains("不可读")) {
                line += "（开关未读到）";
            }
            String text = "网易iOS登录·模块已生效\n"
                    + "作者：南一·Q群：930369930\n"
                    + line;
            Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_LONG).show();
            HookLogger.log("注入提示已弹出 模式=" + safeMode + " 开关=" + prefRead);
        } catch (Throwable t) {
            HookLogger.log("注入提示失败: " + t);
        }
    }

    /** 记录一次 Hook 命中；每个 key 只打一条日志。 */
    public static void hit(String key) {
        try {
            boolean first;
            synchronized (HITS) {
                AtomicInteger counter = HITS.get(key);
                if (counter == null) {
                    counter = new AtomicInteger();
                    HITS.put(key, counter);
                    first = true;
                } else {
                    first = false;
                }
                counter.incrementAndGet();
            }
            if (first) {
                HookLogger.log("首次命中: " + key);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 一行说明，直接进日志。 */
    public static void note(String line) {
        HookLogger.log(line);
    }

    /** 注入瞬间的在场证明，只打日志，不写文件。 */
    public static void bootMarker(String packageName, String processName) {
        HookLogger.log("注入证明 pkg=" + packageName + " proc=" + processName
                + "（stage=handleLoadPackage）");
    }

    /** 旧调用，现在不弹兜底 Toast；注入有没有成功看 LSPosed 日志。 */
    public static void loadToast(String processName) {
        // 日志模式：刻意留空，避免 system Context Toast 在 KSU / 新安卓上成为崩溃面。
    }

    /** 兼容旧调用：不再有 Toast 需要压制。 */
    public static void markCreatedToast() {
        // no-op
    }

    /** 兼容旧调用：不再初始化文件目录。 */
    public static void init(Context context) {
        // no-op：日志模式，不落盘
    }

    /** 主动调一次被 Hook 的方法，把自检结果写进内存并打日志。 */
    public static void runSelfTest(ClassLoader classLoader, Context context) {
        try {
            StringBuilder out = new StringBuilder();
            out.append("自检 prop=").append(probeProperty(classLoader))
                    .append(" json=").append(probeJson(classLoader))
                    .append(" channel=").append(probeChannel(classLoader, context));
            selfTest = out.toString();
            HookLogger.log(selfTest);
        } catch (Throwable t) {
            selfTest = "自检失败: " + t.getClass().getSimpleName();
            HookLogger.log(selfTest);
        }
    }

    private static String probeProperty(ClassLoader classLoader) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties", false, classLoader);
            Object value = cls.getMethod("get", String.class).invoke(null, "ro.build.id");
            return String.valueOf(value);
        } catch (Throwable t) {
            return "err:" + shortName(t);
        }
    }

    private static String probeJson(ClassLoader classLoader) {
        try {
            Class<?> cls = Class.forName("org.json.JSONObject", false, classLoader);
            Object json = cls.getConstructor().newInstance();
            return String.valueOf(cls.getMethod("optJSONArray", String.class)
                    .invoke(json, "select_platforms"));
        } catch (Throwable t) {
            return "err:" + shortName(t);
        }
    }

    private static String probeChannel(ClassLoader classLoader, Context context) {
        if (context == null) {
            return "skip";
        }
        Class<?> cls = null;
        String[] names = {
                "com.netease.ntunisdk.modules.deviceinfo.AppChannel",
                "com.netease.ntunisdk.base.utils.cps.ApkChanneling"
        };
        for (String name : names) {
            try {
                cls = Class.forName(name, false, classLoader);
                break;
            } catch (Throwable ignored) {
            }
        }
        if (cls == null) {
            return "noclass";
        }
        try {
            return String.valueOf(cls.getMethod("getAppChannel", Context.class)
                    .invoke(null, context));
        } catch (Throwable ignored) {
        }
        try {
            return String.valueOf(cls.getMethod("getChannel", Context.class)
                    .invoke(null, context));
        } catch (Throwable t) {
            return "err:" + shortName(t);
        }
    }

    /** 定时把当前结论打一条日志，不再写文件。 */
    public static void flush(boolean force) {
        HookLogger.log("diag 结论=" + HookLogger.summary() + " hits=" + hitsText());
    }

    public static String selfTestLine() {
        return selfTest;
    }

    /** Toast 文案用：明确告诉用户日志模式不落盘。 */
    public static String pathHint() {
        return "（日志模式，不落盘）";
    }

    public static boolean publicVisible() {
        return false;
    }

    private static String hitsText() {
        StringBuilder out = new StringBuilder();
        synchronized (HITS) {
            for (Map.Entry<String, AtomicInteger> entry : HITS.entrySet()) {
                if (out.length() > 0) {
                    out.append(',');
                }
                out.append(entry.getKey()).append('=').append(entry.getValue().get());
            }
        }
        return out.length() == 0 ? "0" : out.toString();
    }

    private static String shortName(Throwable t) {
        String name = t.getClass().getSimpleName();
        return name.isEmpty() ? t.getClass().getName() : name;
    }
}
