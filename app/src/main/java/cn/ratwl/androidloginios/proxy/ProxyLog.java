package cn.ratwl.androidloginios.proxy;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.ratwl.androidloginios.core.FileLog;

/**
 * 统一运行日志（移植自上游 ProxyLog.kt，去掉了 StateFlow）。
 * 每行同时进界面面板的环形缓冲（{@value #MAX_LINES} 行）和 FileLog 单文件日志，
 * 另外转发一份到 logcat（tag: NetEaseLogin）。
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
