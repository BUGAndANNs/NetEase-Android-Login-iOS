package cn.ratwl.androidloginios.proxy;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.ratwl.androidloginios.core.FileLog;

/**
 * 统一运行日志（上游 Kotlin ProxyLog.kt 的 Java 移植，去掉 StateFlow）。
 *
 * <p>每一行同时进入：界面日志面板的环形缓冲（{@value #MAX_LINES} 行）与单文件日志
 * {@link FileLog}（异步落盘，每次进程启动覆盖写入），并转发到 logcat（tag: NetEaseLogin）。</p>
 */
public final class ProxyLog {

    private ProxyLog() {}

    private static final int MAX_LINES = 300;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>(MAX_LINES + 4);

    public interface Listener {
        void onChanged(List<String> entries);
    }

    private static Listener listener;

    public static void setListener(Listener l) { listener = l; }

    public static synchronized void add(String message) {
        String safe = message == null ? "" : message;
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        if (LINES.size() >= MAX_LINES) LINES.removeFirst();
        LINES.addLast("[" + ts + "] " + safe);
        // 文件日志：只入队，不阻塞当前线程；异常在 FileLog 内吞掉，不影响业务
        FileLog.append(safe);
        publish();
    }

    /** 清空界面环形缓冲，同时截断日志文件。 */
    public static synchronized void clear() {
        LINES.clear();
        FileLog.clear();
        publish();
    }

    public static synchronized List<String> entries() {
        return new ArrayList<>(LINES);
    }

    private static void publish() {
        if (listener != null) listener.onChanged(new ArrayList<>(LINES));
    }
}
