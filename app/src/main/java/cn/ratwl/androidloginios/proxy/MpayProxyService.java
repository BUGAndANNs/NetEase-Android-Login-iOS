package cn.ratwl.androidloginios.proxy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.proxy.ProxyModes.ActiveProxyTarget;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyRuntimeState;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;
import cn.ratwl.androidloginios.ui.MainActivity;

/** 本地 MPay 代理前台服务（上游 Kotlin MpayProxyService.kt 的 Java 移植）。 */
public class MpayProxyService extends Service {

    public static final int DEFAULT_PORT = 18439;
    public static final String PREFS_PROXY = "proxy_prefs";
    private static final String CHANNEL_ID = "netease_mpay_proxy";
    private static final int NOTIF_ID = 18439;
    private static final long WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L;
    private static final String PREF_FLOATING_OVERLAY = "proxy_floating_overlay";

    private static volatile MpayProxyServer sharedServer;
    private static volatile ProxyRuntimeState runtimeState = new ProxyRuntimeState();
    private static volatile long accountRevision = 0L;
    private PowerManager.WakeLock wakeLock;
    private ProxyFloatingOverlay floatingOverlay;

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

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_PROXY, Context.MODE_PRIVATE);
    }

    /** 是否已授予「显示在其他应用上层」权限。 */
    public static boolean hasOverlayPermission(Context context) {
        return Settings.canDrawOverlays(context.getApplicationContext());
    }

    /** 悬浮窗防冻结开关是否已开启。 */
    public static boolean isOverlayEnabled(Context context) {
        return prefs(context).getBoolean(PREF_FLOATING_OVERLAY, false);
    }

    public static void setOverlayEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_FLOATING_OVERLAY, enabled).apply();
    }

    /** 跳转系统悬浮窗权限页；不可用时退回应用详情页（对齐上游 v2.0.4）。 */
    public static void openOverlayPermissionSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.getPackageName()));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Throwable t) {
            DeepLinkLauncher.openAppDetailsSettings(context, context.getPackageName());
        }
    }

    /** 开关变化后，如果代理正在运行，重新进入服务以同步悬浮窗显示状态。 */
    public static void syncOverlayIfRunning(Context context) {
        MpayProxyServer server = sharedServer;
        if (server == null || !server.isRunning()) {
            return;
        }
        Context appCtx = context.getApplicationContext();
        Intent intent = new Intent(appCtx, MpayProxyService.class);
        try {
            appCtx.startForegroundService(intent);
        } catch (Throwable t) {
            try { appCtx.startService(intent); } catch (Throwable ignored) {}
        }
    }

    /** 确保代理已启动并更新目标，返回监听端口。 */
    public static int ensureStarted(Context context, ActiveProxyTarget target) throws IOException {
        Context appCtx = context.getApplicationContext();
        MpayProxyServer server = getOrCreateServer(appCtx);
        ProxyLog.add("[代理] ensureStarted: 模式=" + target.mode.displayName()
                + "，游戏=" + target.packageName + "，此前运行中=" + server.isRunning());
        server.updateTarget(target);
        int port = server.isRunning() ? server.getPort() : server.start(DEFAULT_PORT);
        ProxyLog.add("[代理] 本地监听端口=" + port);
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
        ProxyLog.add("[代理] 运行中目标更新为: " + target.mode.displayName()
                + "（游戏=" + target.packageName + "，记住账号=" + target.persistQrLogin + "）");
        server.updateTarget(target);
        int port = server.getPort();
        publishState(new ProxyRuntimeState(true, port, target));
        Context appCtx = context.getApplicationContext();
        try {
            appCtx.startForegroundService(new Intent(appCtx, MpayProxyService.class));
        } catch (Throwable ignored) {}
    }

    /** 账号存储变化（扫码缓存新增/续期/失效）后刷新运行时状态与悬浮窗列表。 */
    public static void notifyAccountStoreChanged(Context context) {
        accountRevision += 1L;
        MpayProxyServer server = sharedServer;
        boolean running = server != null && server.isRunning();
        int port = running ? server.getPort() : -1;
        publishState(new ProxyRuntimeState(running, port, server != null ? server.getActiveTarget() : null));
        if (running) {
            syncOverlayIfRunning(context);
        }
    }

    public static long getAccountRevision() { return accountRevision; }

    public static void stopProxy(Context context) {
        Context appCtx = context.getApplicationContext();
        ProxyLog.add("[代理] 请求停止代理服务");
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
            ProxyLog.add("[代理] 前台服务 onStartCommand: 端口=" + port + "，模式=" + modeLabel);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification("127.0.0.1:" + port + " · " + modeLabel + "（等待目标游戏连接）"));
            syncOverlay(target);
        } catch (IOException e) {
            ProxyLog.add("代理服务启动失败: " + e.getMessage());
            if (floatingOverlay != null) floatingOverlay.hide();
            publishState(new ProxyRuntimeState(false, -1, server.getActiveTarget()));
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (floatingOverlay != null) {
            floatingOverlay.onScreenMetricsChanged();
        }
    }

    @Override
    public void onDestroy() {
        ProxyLog.add("[代理] 前台服务 onDestroy");
        if (floatingOverlay != null) {
            floatingOverlay.hide();
            floatingOverlay = null;
        }
        releaseWakeLock();
        if (sharedServer != null && sharedServer.isRunning()) sharedServer.stop();
        publishState(new ProxyRuntimeState(false, -1, sharedServer != null ? sharedServer.getActiveTarget() : null));
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private ProxyFloatingOverlay ensureOverlay() {
        if (floatingOverlay != null) {
            return floatingOverlay;
        }
        floatingOverlay = new ProxyFloatingOverlay(this, new ProxyFloatingOverlay.Callback() {
            @Override
            public void onSwitchMode(ProxyTargetMode mode) {
                switchModeFromOverlay(mode);
            }

            @Override
            public void onSwitchChannelAccount(ChannelType channel, String accountKey) {
                switchChannelAccountFromOverlay(channel, accountKey);
            }

            @Override
            public void onOpenMainApp() {
                ProxyLog.add("[悬浮窗] 点击「主界面」");
                try {
                    Intent intent = new Intent(MpayProxyService.this, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(intent);
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onStopProxy() {
                ProxyLog.add("[悬浮窗] 点击「停止代理」");
                stopProxy(MpayProxyService.this);
            }
        });
        return floatingOverlay;
    }

    /** 当前游戏已登录的渠道（用于悬浮窗快捷切换，对齐上游 v2.0.4）。 */
    private List<ChannelType> loggedInChannels(ActiveProxyTarget target) {
        List<ChannelType> result = new ArrayList<>();
        if (target == null) {
            return result;
        }
        Set<ChannelType> supported = GameChannelCatalog.supportedChannelsFor(
                this, target.packageName, target.detectedGameId);
        for (ChannelType channel : ChannelType.values()) {
            if (!supported.contains(channel)) {
                continue;
            }
            if (ChannelStore.summarizeAccount(this, target.gameKey, channel).loggedIn) {
                result.add(channel);
            }
        }
        return result;
    }

    private void syncOverlay(ActiveProxyTarget target) {
        MpayProxyServer server = sharedServer;
        boolean running = server != null && server.isRunning();
        if (running && isOverlayEnabled(this) && hasOverlayPermission(this)) {
            List<ChannelType> channels = loggedInChannels(target);
            List<cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount> savedQr =
                    target != null
                            ? ChannelStore.listSavedQrAccounts(this, target.gameKey)
                            : new ArrayList<cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount>();
            ProxyLog.add("[悬浮窗] 同步显示/更新悬浮面板: 模式="
                    + (target != null ? target.mode.displayName() : "默认") + "，已登录渠道数=" + channels.size()
                    + "，扫码缓存=" + savedQr.size());
            ensureOverlay().showOrUpdate(
                    target != null ? target.mode : ProxyTargetMode.OFFICIAL_ANDROID,
                    target != null ? target.gameKey : "",
                    channels,
                    savedQr);
        } else if (floatingOverlay != null) {
            ProxyLog.add("[悬浮窗] 同步隐藏悬浮面板（running=" + running + "，开关="
                    + isOverlayEnabled(this) + "，权限=" + hasOverlayPermission(this) + "）");
            floatingOverlay.hide();
        }
    }

    /** 悬浮窗内切换安卓 / iOS 官服或渠道服：实时更新代理目标、持久化选择并同步通知。 */
    private void switchModeFromOverlay(ProxyTargetMode mode) {
        MpayProxyServer server = sharedServer;
        if (server == null || !server.isRunning()) {
            return;
        }
        ActiveProxyTarget current = server.getActiveTarget();
        if (current == null || current.mode == mode) {
            return;
        }
        ActiveProxyTarget updated = current.withMode(mode);
        ProxyLog.add("[悬浮窗] 切换模式: " + current.mode.displayName() + " -> " + mode.displayName());
        server.updateTarget(updated);
        try {
            getSharedPreferences(PREFS_PROXY, MODE_PRIVATE).edit()
                    .putString("proxy_mode_" + updated.packageName, mode.id()).apply();
        } catch (Throwable ignored) {
        }
        int port = server.getPort();
        publishState(new ProxyRuntimeState(true, port, updated));
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(
                    "127.0.0.1:" + port + " · " + mode.displayName() + "（等待目标游戏连接）"));
        }
        syncOverlay(updated);
        String msg;
        if (mode instanceof ProxyTargetMode.Channel) {
            msg = "已切换为 " + mode.displayName() + "，游戏内点扫码登录生效";
        } else if (mode instanceof ProxyTargetMode.SavedQr) {
            msg = "已切换为 " + mode.displayName() + "，游戏内点扫码登录生效";
        } else {
            msg = "已切换为 " + mode.displayName();
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** 悬浮窗内选择渠道服账号：先设为该渠道当前生效账号，再切到该渠道模式。 */
    private void switchChannelAccountFromOverlay(ChannelType channel, String accountKey) {
        MpayProxyServer server = sharedServer;
        if (server == null || !server.isRunning()) {
            return;
        }
        ActiveProxyTarget current = server.getActiveTarget();
        if (current == null || channel == null || accountKey == null) {
            return;
        }
        if (!ChannelStore.setActiveAccount(this, current.gameKey, channel, accountKey)) {
            ProxyLog.add("[悬浮窗] 切换账号失败: " + channel.shortName + " / " + accountKey);
            Toast.makeText(this, "切换账号失败，请重新选择", Toast.LENGTH_SHORT).show();
            return;
        }
        ProxyLog.add("[悬浮窗] 选择账号: " + channel.shortName + " / " + accountKey);
        switchModeFromOverlay(new ProxyTargetMode.Channel(channel));
        cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary summary =
                ChannelStore.summarizeAccount(this, current.gameKey, channel);
        String nick = summary != null && summary.nick != null ? summary.nick.trim() : "";
        if (nick.isEmpty() && summary != null) nick = summary.uid;
        if (nick == null) nick = "";
        Toast.makeText(this, "已切换为 " + channel.shortName + " 账号「" + nick
                + "」，游戏内点扫码登录生效", Toast.LENGTH_SHORT).show();
    }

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
