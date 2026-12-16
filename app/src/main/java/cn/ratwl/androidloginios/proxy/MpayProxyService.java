package cn.ratwl.androidloginios.proxy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.IOException;

import cn.ratwl.androidloginios.proxy.ProxyModes.ActiveProxyTarget;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyRuntimeState;
import cn.ratwl.androidloginios.ui.MainActivity;

/** 本地 MPay 代理前台服务（上游 Kotlin MpayProxyService.kt 的 Java 移植）。 */
public class MpayProxyService extends Service {

    public static final int DEFAULT_PORT = 18439;
    private static final String CHANNEL_ID = "netease_mpay_proxy";
    private static final int NOTIF_ID = 18439;
    private static final long WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L;

    private static volatile MpayProxyServer sharedServer;
    private static volatile ProxyRuntimeState runtimeState = new ProxyRuntimeState();
    private PowerManager.WakeLock wakeLock;

    private static synchronized MpayProxyServer getOrCreateServer(Context context) {
        if (sharedServer != null) return sharedServer;
        sharedServer = new MpayProxyServer(context.getApplicationContext());
        return sharedServer;
    }

    private static void publishState(ProxyRuntimeState state) {
        runtimeState = state;
    }

    public static ProxyRuntimeState getRuntimeState() { return runtimeState; }

    public static MpayProxyServer getSharedServer() { return sharedServer; }

    /** 确保代理已启动并更新目标，返回监听端口。 */
    public static int ensureStarted(Context context, ActiveProxyTarget target) throws IOException {
        Context appCtx = context.getApplicationContext();
        MpayProxyServer server = getOrCreateServer(appCtx);
        server.updateTarget(target);
        int port = server.isRunning() ? server.getPort() : server.start(DEFAULT_PORT);
        publishState(new ProxyRuntimeState(true, port, target));
        Intent intent = new Intent(appCtx, MpayProxyService.class);
        try {
            appCtx.startForegroundService(intent);
        } catch (Throwable t) {
            // Android 12+ 后台启动前台服务受限时，退回普通 startService
            try { appCtx.startService(intent); } catch (Throwable ignored) {}
        }
        return port;
    }

    public static void updateTargetIfRunning(Context context, ActiveProxyTarget target) {
        MpayProxyServer server = sharedServer;
        if (server == null || !server.isRunning()) return;
        server.updateTarget(target);
        int port = server.getPort();
        publishState(new ProxyRuntimeState(true, port, target));
        Context appCtx = context.getApplicationContext();
        try {
            appCtx.startForegroundService(new Intent(appCtx, MpayProxyService.class));
        } catch (Throwable ignored) {}
    }

    public static void stopProxy(Context context) {
        Context appCtx = context.getApplicationContext();
        if (sharedServer != null) sharedServer.stop();
        publishState(new ProxyRuntimeState(false, -1, sharedServer != null ? sharedServer.getActiveTarget() : null));
        try { appCtx.stopService(new Intent(appCtx, MpayProxyService.class)); } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        startAsForeground(buildNotification("正在运行本地 MPay 转发服务"));
        acquireWakeLock();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        acquireWakeLock();
        MpayProxyServer server = getOrCreateServer(this);
        try {
            int port = server.isRunning() ? server.getPort() : server.start(DEFAULT_PORT);
            ActiveProxyTarget target = server.getActiveTarget();
            publishState(new ProxyRuntimeState(true, port, target));
            String modeLabel = target != null ? target.mode.displayName() : "待命";
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification("127.0.0.1:" + port + " · " + modeLabel + "（等待目标游戏连接）"));
        } catch (IOException e) {
            ProxyLog.add("代理服务启动失败: " + e.getMessage());
            publishState(new ProxyRuntimeState(false, -1, server.getActiveTarget()));
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        if (sharedServer != null && sharedServer.isRunning()) sharedServer.stop();
        publishState(new ProxyRuntimeState(false, -1, sharedServer != null ? sharedServer.getActiveTarget() : null));
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void startAsForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                return;
            } catch (Throwable ignored) {}
        }
        startForeground(NOTIF_ID, notification);
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "neteaseios:mpayproxy");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
        wakeLock = null;
    }

    private void ensureChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "本地代理服务", NotificationManager.IMPORTANCE_LOW);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, flags);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("网易跨端 / 渠道服代理运行中")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
