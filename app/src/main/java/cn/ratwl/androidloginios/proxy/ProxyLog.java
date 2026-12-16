package cn.ratwl.androidloginios.proxy;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 代理日志环形缓冲（上游 Kotlin ProxyLog.kt 的 Java 移植，去掉 StateFlow）。 */
public final class ProxyLog {

    private ProxyLog() {}

    private static final int MAX_LINES = 150;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>(MAX_LINES + 4);

    public interface Listener {
        void onChanged(List<String> entries);
    }

    private static Listener listener;

    public static void setListener(Listener l) { listener = l; }

    public static synchronized void add(String message) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        if (LINES.size() >= MAX_LINES) LINES.removeFirst();
        LINES.addLast("[" + ts + "] " + message);
        publish();
    }

    public static synchronized void clear() {
        LINES.clear();
        publish();
    }

    public static synchronized List<String> entries() {
        return new ArrayList<>(LINES);
    }

    private static void publish() {
        if (listener != null) listener.onChanged(new ArrayList<>(LINES));
    }
}
