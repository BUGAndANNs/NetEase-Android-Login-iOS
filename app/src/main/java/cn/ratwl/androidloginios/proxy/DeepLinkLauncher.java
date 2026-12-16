package cn.ratwl.androidloginios.proxy;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;

/** 深链拉起工具（上游 Kotlin DeepLinkLauncher.kt 的 Java 移植）。 */
public final class DeepLinkLauncher {

    private DeepLinkLauncher() {}

    private static final String DEFAULT_DEEPLINK_ACTIVITY = "com.netease.ntunisdk.base.deeplink.UniDeepLinkActivity";

    public static Uri buildColdStartUri(String baseDeepLinkUri, int port) {
        return Uri.parse(baseDeepLinkUri.trim()).buildUpon()
                .appendQueryParameter("CHANNEL_MAIN_HOST", "http://127.0.0.1:" + port)
                .appendQueryParameter("ENABLE_IP_V6", "0")
                .build();
    }

    public static Uri launchColdStart(Context context, String packageName, String deepLinkActivityName,
                                      String baseDeepLinkUri, int port, ProxyTargetMode mode) {
        Uri uri = buildColdStartUri(baseDeepLinkUri, port);
        String activityClass = (deepLinkActivityName != null && !deepLinkActivityName.trim().isEmpty())
                ? deepLinkActivityName : DEFAULT_DEEPLINK_ACTIVITY;
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.setComponent(new ComponentName(packageName, activityClass));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ProxyLog.add("拉起深链 (" + mode.displayName() + "): " + packageName + " -> " + baseDeepLinkUri);
        try {
            context.startActivity(intent);
        } catch (Throwable t) {
            Intent fallback = new Intent(Intent.ACTION_VIEW, uri);
            fallback.setPackage(packageName);
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(fallback);
        }
        return uri;
    }

    public static void openAppDetailsSettings(Context context, String packageName) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + packageName));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
