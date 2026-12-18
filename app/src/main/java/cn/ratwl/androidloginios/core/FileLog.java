package cn.ratwl.androidloginios.core;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 单文件运行日志 + 独立崩溃日志，优先写入用户可直接打开的公共下载目录。
 *
 * <p>运行日志：{@code Download/网易iOS登录/网易iOS登录.log}（Android 10+ 经 MediaStore 写入，
 * 无需存储权限；Android 8/9 在已授予存储权限时直接写入公共下载目录，否则回退应用专属外部目录 / 内部 files）。
 * 每个应用进程启动时覆盖写入，运行期经后台线程异步追加。</p>
 *
 * <p>崩溃日志：未捕获异常时先刷新运行日志，再把完整堆栈与崩溃前最近的运行日志写入同目录的
 * {@code 崩溃日志_yyyy_MM_dd_HH_mm_ss.log}（不随重启覆盖、不受清空日志影响）。</p>
 */
public final class FileLog {

    /** 运行日志文件名（固定单文件，每次启动覆盖写入）。 */
    public static final String FILE_NAME = "网易iOS登录.log";
    /** 崩溃日志文件名前缀（后接 yyyy_MM_dd_HH_mm_ss.log）。 */
    public static final String CRASH_PREFIX = "崩溃日志_";
    /** 公共下载目录下的子目录名。 */
    public static final String PUBLIC_FOLDER = "网易iOS登录";
    private static final String MIME_TEXT = "application/x-log";
    private static final String LOGCAT_TAG = "NetEaseLogin";
    private static final int MAX_QUEUE = 4096;
    private static final int BATCH = 64;
    private static final int LOGCAT_LIMIT = 3500;

    private static final Object LOCK = new Object();
    private static final LinkedBlockingQueue<String> QUEUE = new LinkedBlockingQueue<>(MAX_QUEUE);
    private static final ThreadLocal<SimpleDateFormat> FORMAT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US));

    private static volatile boolean started;
    private static volatile boolean stopped;
    private static volatile int dropped;
    private static volatile String logPath = "";
    private static Context appContext;
    private static Uri logUri;
    private static File logFile;
    private static OutputStream rawStream;
    private static BufferedWriter writer;
    private static boolean publicStorage;
    private static Thread worker;

    private FileLog() {}

    /** 应用启动时调用一次：截断旧日志并启动写入线程。 */
    public static void init(Context context) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        synchronized (FileLog.class) {
            if (started) {
                return;
            }
            started = true;
            appContext = app;
        }
        synchronized (LOCK) {
            openRunLogLocked();
        }
        Thread t = new Thread(FileLog::loop, "LoginFileLog");
        t.setDaemon(true);
        worker = t;
        t.start();
    }

    /** 日志文件绝对路径（公共下载目录优先）；初始化失败时返回空串。 */
    public static String path() {
        return logPath == null ? "" : logPath;
    }

    /** 当前是否已写入公共下载目录。 */
    public static boolean isPublicStorage() {
        return publicStorage;
    }

    /** 追加一行日志：只入队，不阻塞调用线程。 */
    public static void append(String message) {
        String safe = message == null ? "" : message;
        logcat(safe);
        if (!started || stopped) {
            return;
        }
        String line = "[" + FORMAT.get().format(new Date()) + "] " + safe;
        if (!QUEUE.offer(line)) {
            dropped++;
        }
    }

    /** 清空内存缓冲并截断当前运行日志文件（界面「清空日志」使用；不删除崩溃日志）。 */
    public static void clear() {
        QUEUE.clear();
        dropped = 0;
        synchronized (LOCK) {
            if (writer == null) {
                return;
            }
            try {
                writer.flush();
            } catch (Throwable ignored) {
            }
            closeWriterLocked();
            reopenTruncateLocked();
        }
    }

    /**
     * Android 8/9 授予存储权限后，把当前运行日志迁移到公共下载目录并继续写入。
     * Android 10+ 始终走 MediaStore，无需调用。
     */
    public static boolean switchToPublicStorageIfPossible(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return false;
        }
        if (context != null) {
            appContext = context.getApplicationContext();
        }
        synchronized (LOCK) {
            if (logUri != null || publicStorage || appContext == null) {
                return false;
            }
            if (!hasLegacyStoragePermission()) {
                return false;
            }
            String current = tailOfFile(logFile, 512 * 1024, 4000);
            try {
                if (writer != null) {
                    writer.flush();
                }
            } catch (Throwable ignored) {
            }
            closeWriterLocked();
            File previous = logFile;
            if (!openLegacyPublicLogLocked()) {
                // 打开公共目录失败时恢复原日志目标，避免日志丢失
                if (previous != null) {
                    openFileLocked(previous, true);
                }
                return false;
            }
            try {
                if (writer != null && current != null && !current.isEmpty()) {
                    writer.write(current);
                    writer.flush();
                }
            } catch (Throwable ignored) {
            }
            return true;
        }
    }

    // ==================================================================
    // 打开与切换日志目标（均需持有 LOCK）
    // ==================================================================

    private static boolean openRunLogLocked() {
        closeWriterLocked();
        logUri = null;
        logFile = null;
        logPath = "";
        publicStorage = false;
        if (appContext == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (openMediaStoreLogLocked()) {
                return true;
            }
        } else if (hasLegacyStoragePermission()) {
            if (openLegacyPublicLogLocked()) {
                return true;
            }
        }
        File ext = appContext.getExternalFilesDir(null);
        if (ext != null && openFileLocked(new File(ext, FILE_NAME), false)) {
            return true;
        }
        return openFileLocked(new File(appContext.getFilesDir(), FILE_NAME), false);
    }

    private static boolean openMediaStoreLogLocked() {
        if (appContext == null) {
            return false;
        }
        ContentResolver cr = appContext.getContentResolver();
        OutputStream os = null;
        try {
            Uri uri = null;
            // 依次尝试可覆盖的公共日志（含 MediaStore 在同名文件已存在时自动追加的 " (1)" 副本）
            for (Uri candidate : findRunLogCandidates(cr, FILE_NAME)) {
                try {
                    OutputStream candidateStream = cr.openOutputStream(candidate, "wt");
                    if (candidateStream != null) {
                        os = candidateStream;
                        uri = candidate;
                        break;
                    }
                } catch (Throwable ignored) {
                    // 非本应用所有的旧文件：尝试删除后重建同名文件
                    try {
                        cr.delete(candidate, null, null);
                    } catch (Throwable ignoredDelete) {
                    }
                }
            }
            if (os == null) {
                Uri inserted = insertDownload(cr, FILE_NAME);
                if (inserted == null) {
                    return false;
                }
                os = cr.openOutputStream(inserted, "wt");
                if (os == null) {
                    try {
                        cr.delete(inserted, null, null);
                    } catch (Throwable ignored) {
                    }
                    return false;
                }
                uri = inserted;
            }
            rawStream = os;
            writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8), 8192);
            logUri = uri;
            logFile = null;
            logPath = downloadDisplayPath(cr, uri, FILE_NAME);
            publicStorage = true;
            return true;
        } catch (Throwable t) {
            try {
                if (os != null) {
                    os.close();
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private static boolean openLegacyPublicLogLocked() {
        if (appContext == null) {
            return false;
        }
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), PUBLIC_FOLDER);
            if (!dir.exists() && !dir.mkdirs()) {
                return false;
            }
            if (!openFileLocked(new File(dir, FILE_NAME), false)) {
                return false;
            }
            publicStorage = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean openFileLocked(File target, boolean append) {
        closeWriterLocked();
        try {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            FileOutputStream fos = new FileOutputStream(target, append);
            rawStream = fos;
            writer = new BufferedWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8), 8192);
            logUri = null;
            logFile = target;
            logPath = target.getAbsolutePath();
            publicStorage = false;
            return true;
        } catch (Throwable t) {
            rawStream = null;
            writer = null;
            return false;
        }
    }

    /** 关闭后按当前目标重新打开并截断（清空日志用）。 */
    private static void reopenTruncateLocked() {
        try {
            if (logUri != null && appContext != null) {
                OutputStream os = appContext.getContentResolver().openOutputStream(logUri, "wt");
                if (os != null) {
                    rawStream = os;
                    writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8), 8192);
                }
            } else if (logFile != null) {
                FileOutputStream fos = new FileOutputStream(logFile, false);
                rawStream = fos;
                writer = new BufferedWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8), 8192);
            }
        } catch (Throwable t) {
            rawStream = null;
            writer = null;
        }
    }

    /** 崩溃落盘前若 writer 已被关闭，则尝试以追加方式重新打开。 */
    private static void openAppendIfClosedLocked() {
        if (writer != null) {
            return;
        }
        try {
            if (logUri != null && appContext != null) {
                OutputStream os = appContext.getContentResolver().openOutputStream(logUri, "wa");
                if (os != null) {
                    rawStream = os;
                    writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8), 8192);
                }
            } else if (logFile != null) {
                FileOutputStream fos = new FileOutputStream(logFile, true);
                rawStream = fos;
                writer = new BufferedWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8), 8192);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasLegacyStoragePermission() {
        if (appContext == null) {
            return false;
        }
        try {
            return appContext.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================================================================
    // MediaStore（Android 10+ 公共下载目录）
    // ==================================================================

    private static String downloadRelativePath() {
        return Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_FOLDER + "/";
    }

    private static Uri findDownloadUri(ContentResolver cr, String displayName) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return null;
        }
        try {
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String[] projection = {MediaStore.Downloads._ID};
            String selection = MediaStore.Downloads.DISPLAY_NAME + "=? AND "
                    + MediaStore.Downloads.RELATIVE_PATH + "=?";
            String[] args = {displayName, downloadRelativePath()};
            try (Cursor c = cr.query(collection, projection, selection, args,
                    MediaStore.Downloads.DATE_MODIFIED + " DESC")) {
                if (c != null && c.moveToFirst()) {
                    long id = c.getLong(0);
                    return ContentUris.withAppendedId(collection, id);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 查询公共下载目录中属于当前运行日志的候选文件：精确同名及 MediaStore 自动重命名的
     * "网易iOS登录.log (1)" 等副本，按修改时间倒序，优先复用最新一个。
     */
    private static List<Uri> findRunLogCandidates(ContentResolver cr, String fileName) {
        List<Uri> result = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return result;
        }
        try {
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String[] projection = {MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME};
            String selection = MediaStore.Downloads.RELATIVE_PATH + "=?";
            String[] args = {downloadRelativePath()};
            try (Cursor c = cr.query(collection, projection, selection, args,
                    MediaStore.Downloads.DATE_MODIFIED + " DESC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        String name = c.getString(1);
                        if (name == null) {
                            continue;
                        }
                        if (name.equals(fileName) || name.startsWith(fileName + " (")) {
                            result.add(ContentUris.withAppendedId(collection, c.getLong(0)));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static Uri insertDownload(ContentResolver cr, String displayName) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return null;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            values.put(MediaStore.Downloads.MIME_TYPE, MIME_TEXT);
            values.put(MediaStore.Downloads.RELATIVE_PATH, downloadRelativePath());
            return cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String downloadDisplayPath(ContentResolver cr, Uri uri, String fallbackName) {
        String rel = downloadRelativePath();
        String name = fallbackName;
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try (Cursor c = cr.query(uri, new String[]{
                    MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.RELATIVE_PATH},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME);
                    int ri = c.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH);
                    if (ni >= 0 && c.getString(ni) != null) {
                        name = c.getString(ni);
                    }
                    if (ri >= 0 && c.getString(ri) != null) {
                        rel = c.getString(ri);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (rel != null && !rel.endsWith("/")) {
            rel = rel + "/";
        }
        return new File(Environment.getExternalStorageDirectory(), (rel == null ? "" : rel) + name)
                .getAbsolutePath();
    }

    // ==================================================================
    // 崩溃日志（独立文件，按日期时间命名）
    // ==================================================================

    /**
     * 崩溃落盘：停止异步线程并把队列残留刷入运行日志；随后把完整堆栈与崩溃前最近的运行日志
     * 写入同目录的独立崩溃文件 {@code 崩溃日志_yyyy_MM_dd_HH_mm_ss.log}（保留历史崩溃文件）。
     * 整个过程吞掉所有异常，保证不影响系统默认崩溃处理。
     */
    public static void writeCrash(String header, Throwable error) {
        Thread t = worker;
        String crashPath = "";
        String block;
        String stamp = new SimpleDateFormat("yyyy_MM_dd_HH_mm_ss", Locale.US).format(new Date());
        String crashName = CRASH_PREFIX + stamp + ".log";
        synchronized (LOCK) {
            // 先拿锁再停写入线程：避免后台线程先退出并把 writer 关掉，导致残留日志写不进去
            stopped = true;
            if (t != null) {
                try {
                    t.interrupt();
                } catch (Throwable ignored) {
                }
            }
            openAppendIfClosedLocked();
            if (writer != null) {
                try {
                    String leftover;
                    while ((leftover = QUEUE.poll()) != null) {
                        writer.write(leftover);
                        writer.newLine();
                    }
                    writer.flush();
                    syncRawStreamLocked();
                } catch (Throwable ignored) {
                } finally {
                    closeWriterLocked();
                }
            }
            StringBuilder sb = new StringBuilder(4096);
            sb.append("==================== 应用崩溃日志 ====================\n");
            if (header != null && !header.isEmpty()) {
                sb.append(header).append('\n');
            }
            if (error != null) {
                StringWriter sw = new StringWriter(1024);
                PrintWriter pw = new PrintWriter(sw);
                error.printStackTrace(pw);
                pw.flush();
                sb.append(sw);
                if (sb.charAt(sb.length() - 1) != '\n') {
                    sb.append('\n');
                }
            }
            String tail = tailOfCurrentLogLocked(48 * 1024, 160);
            if (tail != null && !tail.trim().isEmpty()) {
                sb.append("\n-------------------- 崩溃前最近运行日志 --------------------\n");
                sb.append(tail);
                if (!tail.endsWith("\n")) {
                    sb.append('\n');
                }
            }
            sb.append("======================================================\n");
            block = sb.toString();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && appContext != null) {
                crashPath = writeMediaStoreCrash(block, crashName);
            }
            if (crashPath.isEmpty()) {
                File dir = logFile != null && logFile.getParentFile() != null
                        ? logFile.getParentFile() : fallbackCrashDir();
                if (dir != null) {
                    try {
                        if (!dir.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            dir.mkdirs();
                        }
                        File crashFile = uniqueFile(dir, crashName);
                        try (FileOutputStream out = new FileOutputStream(crashFile, false)) {
                            out.write(block.getBytes(StandardCharsets.UTF_8));
                            out.flush();
                            try {
                                out.getFD().sync();
                            } catch (Throwable ignored) {
                            }
                        }
                        crashPath = crashFile.getAbsolutePath();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        try {
            Log.e(LOGCAT_TAG, limit((crashPath.isEmpty() ? "" : "崩溃日志文件: " + crashPath + "\n") + block));
        } catch (Throwable ignored) {
        }
    }

    private static String writeMediaStoreCrash(String block, String baseName) {
        if (appContext == null) {
            return "";
        }
        ContentResolver cr = appContext.getContentResolver();
        Uri uri = null;
        try {
            int dot = baseName.lastIndexOf('.');
            String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
            String ext = dot > 0 ? baseName.substring(dot) : "";
            String name = baseName;
            for (int i = 2; i < 1000 && findDownloadUri(cr, name) != null; i++) {
                name = stem + "_" + i + ext;
            }
            uri = insertDownload(cr, name);
            if (uri == null) {
                return "";
            }
            ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "w");
            if (pfd == null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
                return "";
            }
            try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pfd)) {
                out.write(block.getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    out.getFD().sync();
                } catch (Throwable ignored) {
                }
            }
            return downloadDisplayPath(cr, uri, name);
        } catch (Throwable t) {
            if (uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
            return "";
        }
    }

    private static File fallbackCrashDir() {
        if (appContext == null) {
            return null;
        }
        File ext = appContext.getExternalFilesDir(null);
        return ext != null ? ext : appContext.getFilesDir();
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) {
            return f;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            File alt = new File(dir, base + "_" + i + ext);
            if (!alt.exists()) {
                return alt;
            }
        }
        return f;
    }

    // ==================================================================
    // 日志尾部读取（崩溃上下文）
    // ==================================================================

    private static String tailOfCurrentLogLocked(int maxBytes, int maxLines) {
        if (logUri != null && appContext != null) {
            return tailOfUri(logUri, maxBytes, maxLines);
        }
        return tailOfFile(logFile, maxBytes, maxLines);
    }

    private static String tailOfUri(Uri uri, int maxBytes, int maxLines) {
        if (uri == null || appContext == null) {
            return "";
        }
        InputStream in = null;
        try {
            in = appContext.getContentResolver().openInputStream(uri);
            if (in == null) {
                return "";
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                bos.write(buf, 0, r);
                if (bos.size() > maxBytes * 2) {
                    byte[] all = bos.toByteArray();
                    int keep = maxBytes;
                    bos.reset();
                    bos.write(all, all.length - keep, keep);
                }
            }
            byte[] data = bos.toByteArray();
            int offset = data.length > maxBytes ? data.length - maxBytes : 0;
            String text = new String(data, offset, data.length - offset, StandardCharsets.UTF_8);
            if (offset > 0) {
                int nl = text.indexOf('\n');
                if (nl >= 0) {
                    text = text.substring(nl + 1);
                }
            }
            return lastLines(text, maxLines);
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 读取文件尾部作为崩溃上下文；文件不存在或读取失败返回空串。 */
    private static String tailOfFile(File file, int maxBytes, int maxLines) {
        if (file == null || !file.isFile()) {
            return "";
        }
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long len = raf.length();
            if (len <= 0) {
                return "";
            }
            int toRead = (int) Math.min(len, maxBytes);
            byte[] buf = new byte[toRead];
            raf.seek(len - toRead);
            int off = 0;
            while (off < toRead) {
                int r = raf.read(buf, off, toRead - off);
                if (r < 0) {
                    break;
                }
                off += r;
            }
            String text = new String(buf, 0, off, StandardCharsets.UTF_8);
            if (len > toRead) {
                int nl = text.indexOf('\n');
                if (nl >= 0) {
                    text = text.substring(nl + 1);
                }
            }
            return lastLines(text, maxLines);
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String lastLines(String text, int maxLines) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String[] lines = text.split("\n", -1);
        if (lines.length <= maxLines) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = lines.length - maxLines; i < lines.length; i++) {
            sb.append(lines[i]);
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    // ==================================================================
    // 异步写入线程
    // ==================================================================

    private static void loop() {
        List<String> batch = new ArrayList<>(BATCH);
        while (true) {
            try {
                if (stopped) {
                    break;
                }
                String first = QUEUE.poll(400, TimeUnit.MILLISECONDS);
                if (stopped) {
                    break;
                }
                if (first == null) {
                    flushLocked();
                    continue;
                }
                writeLine(first);
                int n;
                while (!stopped && (n = QUEUE.drainTo(batch, BATCH)) > 0) {
                    for (int i = 0; i < n; i++) {
                        writeLine(batch.get(i));
                    }
                    batch.clear();
                }
                flushLocked();
            } catch (InterruptedException e) {
                if (stopped) {
                    break;
                }
            } catch (Throwable ignored) {
                // 写日志失败不能影响业务
            }
        }
        synchronized (LOCK) {
            closeWriterLocked();
        }
    }

    private static void writeLine(String line) {
        synchronized (LOCK) {
            if (writer == null) {
                return;
            }
            try {
                int d = dropped;
                if (d > 0) {
                    dropped = 0;
                    writer.write("[" + FORMAT.get().format(new Date()) + "] （日志过多，已丢弃 " + d + " 行）");
                    writer.newLine();
                }
                writer.write(line);
                writer.newLine();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void flushLocked() {
        synchronized (LOCK) {
            if (writer == null) {
                return;
            }
            try {
                writer.flush();
            } catch (Throwable ignored) {
            }
            syncRawStreamLocked();
        }
    }

    private static void syncRawStreamLocked() {
        try {
            if (rawStream instanceof FileOutputStream) {
                ((FileOutputStream) rawStream).getFD().sync();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void closeWriterLocked() {
        if (writer != null) {
            try {
                writer.flush();
            } catch (Throwable ignored) {
            }
            try {
                writer.close();
            } catch (Throwable ignored) {
            }
        }
        if (rawStream != null) {
            try {
                rawStream.close();
            } catch (Throwable ignored) {
            }
        }
        writer = null;
        rawStream = null;
    }

    private static void logcat(String message) {
        try {
            Log.i(LOGCAT_TAG, limit(message));
        } catch (Throwable ignored) {
        }
    }

    private static String limit(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= LOGCAT_LIMIT ? message : message.substring(0, LOGCAT_LIMIT) + "…";
    }
}
