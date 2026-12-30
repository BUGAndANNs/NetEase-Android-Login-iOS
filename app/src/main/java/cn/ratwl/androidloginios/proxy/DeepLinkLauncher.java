package cn.ratwl.androidloginios.proxy;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;

/** 深链拉起工具（上游 Kotlin DeepLinkLauncher.kt 的 Java 移植，加了多级兜底与失败原因日志）。 */
public final class DeepLinkLauncher {

    private DeepLinkLauncher() {}

    private static final String DEFAULT_DEEPLINK_ACTIVITY = "com.netease.ntunisdk.base.deeplink.UniDeepLinkActivity";

    /** 拉起结果；viaDeepLink=false 表示深链方式全部失败、改用启动器打开游戏。 */
    public static final class LaunchOutcome {
        public final Uri uri;
        public final boolean viaDeepLink;

        LaunchOutcome(Uri uri, boolean viaDeepLink) {
            this.uri = uri;
            this.viaDeepLink = viaDeepLink;
        }
    }

    /** 目标包与深链组件的系统状态快照，仅用于失败原因分析。 */
    private static final class Diagnostics {
        String packageName;
        boolean readable;
        boolean appEnabled = true;
        int appEnabledSetting;
        boolean componentFound;
        String componentName;
        boolean componentEnabled = true;
        boolean componentExported;
        int componentEnabledSetting;
        int ownResolvedEnabled;
        int ownResolvedWithDisabled;

        boolean appDisabled() {
            return !appEnabled || appEnabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || appEnabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        }

        boolean componentDisabled() {
            return !componentEnabled
                    || componentEnabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || componentEnabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || componentEnabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
        }
    }

    public static Uri buildColdStartUri(String baseDeepLinkUri, int port) {
        return Uri.parse(baseDeepLinkUri.trim()).buildUpon()
                .appendQueryParameter("CHANNEL_MAIN_HOST", "http://127.0.0.1:" + port)
                .appendQueryParameter("ENABLE_IP_V6", "0")
                .build();
    }

    public static Uri launchColdStart(Context context, String packageName, String deepLinkActivityName,
                                      String baseDeepLinkUri, int port, ProxyTargetMode mode) {
        List<String> list = new ArrayList<>();
        if (baseDeepLinkUri != null && !baseDeepLinkUri.trim().isEmpty()) list.add(baseDeepLinkUri);
        return launchColdStart(context, packageName, deepLinkActivityName, list, port, mode).uri;
    }

    public static LaunchOutcome launchColdStart(Context context, String packageName, String deepLinkActivityName,
                                                List<String> baseDeepLinkUris, int port, ProxyTargetMode mode) {
        Set<String> bases = new LinkedHashSet<>();
        if (baseDeepLinkUris != null) {
            for (String u : baseDeepLinkUris) {
                if (u != null && !u.trim().isEmpty()) bases.add(u.trim());
            }
        }
        if (bases.isEmpty()) throw new IllegalArgumentException("无可用深链");

        String activityClass = (deepLinkActivityName != null && !deepLinkActivityName.trim().isEmpty())
                ? deepLinkActivityName.trim() : DEFAULT_DEEPLINK_ACTIVITY;
        Uri lastUri = null;
        Throwable lastError = null;
        boolean anyNotFound = false;
        boolean anyNotExported = false;

        ProxyLog.add("[深链] 开始拉起: 目标=" + packageName + "，模式=" + mode.displayName()
                + "，本地代理=127.0.0.1:" + port + "，候选=" + bases.size() + " 条");
        Diagnostics diag = logPackageDiagnostics(context, packageName, activityClass, bases.iterator().next());
        if (diag.componentFound && diag.componentDisabled()) {
            if (tryRestoreDisabledComponent(context, diag)) {
                diag = logPackageDiagnostics(context, packageName, activityClass, bases.iterator().next());
                ProxyLog.add("[深链] 已恢复深链组件，重新诊断后继续拉起");
            }
        }

        int total = bases.size();
        int index = 0;
        for (String base : bases) {
            index++;
            Uri uri = buildColdStartUri(base, port);
            lastUri = uri;
            ProxyLog.add("[深链] 尝试 " + index + "/" + total + ": " + base);

            // 1. 组件直启（上游原逻辑）
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                intent.setComponent(new ComponentName(packageName, activityClass));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(intent);
                ProxyLog.add("[深链]   ① 组件直启: 成功（" + packageName + "/" + activityClass + "）");
                ProxyLog.add("[深链] 结果: 成功（候选 " + index + "/" + total + "，方式=①组件直启）");
                return new LaunchOutcome(uri, true);
            } catch (Throwable t) {
                lastError = t;
                String msg = safeMessage(t);
                if (isComponentNotFound(msg)) anyNotFound = true;
                if (isNotExported(msg)) anyNotExported = true;
                ProxyLog.add("[深链]   ① 组件直启: 失败 - " + msg);
            }

            // 2. 让系统按 URI 解析目标包内的 Activity，再用解析到的组件直启
            try {
                Intent probe = new Intent(Intent.ACTION_VIEW, uri);
                probe.addCategory(Intent.CATEGORY_DEFAULT);
                probe.addCategory(Intent.CATEGORY_BROWSABLE);
                List<ResolveInfo> resolved = context.getPackageManager().queryIntentActivities(probe, 0);
                boolean matched = false;
                for (ResolveInfo ri : resolved) {
                    ActivityInfo ai = ri.activityInfo;
                    if (ai == null || !packageName.equals(ai.packageName)) continue;
                    matched = true;
                    Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                    intent.setComponent(new ComponentName(ai.packageName, ai.name));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    context.startActivity(intent);
                    ProxyLog.add("[深链]   ② 系统解析后直启: 成功（解析到 " + ai.packageName + "/" + ai.name + "）");
                    ProxyLog.add("[深链] 结果: 成功（候选 " + index + "/" + total + "，方式=②系统解析后直启）");
                    return new LaunchOutcome(uri, true);
                }
                if (!matched) {
                    ProxyLog.add("[深链]   ② 系统解析后直启: 未命中本包（系统共解析到 "
                            + resolved.size() + " 个处理者）");
                }
            } catch (Throwable t) {
                lastError = t;
                ProxyLog.add("[深链]   ② 系统解析后直启: 异常 - " + safeMessage(t));
            }

            // 3. 包名限定隐式 VIEW（上游原兜底）
            try {
                Intent fallback = new Intent(Intent.ACTION_VIEW, uri);
                fallback.setPackage(packageName);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(fallback);
                ProxyLog.add("[深链]   ③ 包名隐式 VIEW: 成功（pkg=" + packageName + "）");
                ProxyLog.add("[深链] 结果: 成功（候选 " + index + "/" + total + "，方式=③包名隐式 VIEW）");
                return new LaunchOutcome(uri, true);
            } catch (Throwable t) {
                lastError = t;
                String msg = safeMessage(t);
                if (isNotExported(msg)) anyNotExported = true;
                ProxyLog.add("[深链]   ③ 包名隐式 VIEW: 失败 - " + msg);
            }
        }

        String reason = analyzeFailure(diag, anyNotFound, anyNotExported, lastError);

        // 4. 深链都失败：用启动器打开游戏，附上深链数据；本地代理参数是否生效取决于游戏是否读取
        ProxyLog.add("[深链] " + total + " 条候选均失败，改用启动器打开游戏");
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                if (lastUri != null) launch.setData(lastUri);
                context.startActivity(launch);
                ProxyLog.add("[深链]   ④ 启动器回退: 成功（已打开游戏主入口，未带有效深链）");
                ProxyLog.add("[深链] 结果: 降级（游戏已打开，但本地代理可能不生效）");
                ProxyLog.add("[深链] 可能原因: " + reason);
                return new LaunchOutcome(lastUri, false);
            }
            ProxyLog.add("[深链]   ④ 启动器回退: 失败 - 系统未返回游戏启动入口");
        } catch (Throwable t) {
            lastError = t;
            ProxyLog.add("[深链]   ④ 启动器回退: 失败 - " + safeMessage(t));
        }
        ProxyLog.add("[深链] 结果: 失败（游戏无法通过深链或启动器打开）");
        ProxyLog.add("[深链] 可能原因: " + reason);
        throw new IllegalStateException("无法拉起游戏 " + packageName + "，原因见日志「深链」段落");
    }

    /** 输出目标包/组件的系统状态，并返回快照用于失败分析。 */
    private static Diagnostics logPackageDiagnostics(Context context, String packageName,
                                                     String activityClass, String sampleBase) {
        Diagnostics d = new Diagnostics();
        d.packageName = packageName;
        try {
            PackageManager pm = context.getPackageManager();
            // 带 MATCH_DISABLED_COMPONENTS，才能区分「清单里没有组件」和「组件被系统禁用」
            PackageInfo pi = getPackageInfoIncludingDisabled(pm, packageName);
            d.readable = true;
            long vc = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode() : pi.versionCode;
            ApplicationInfo appInfo = pm.getApplicationInfo(packageName, 0);
            d.appEnabled = appInfo.enabled;
            d.appEnabledSetting = pm.getApplicationEnabledSetting(packageName);
            ProxyLog.add("[深链] 诊断: 游戏版本=" + pi.versionName + "(" + vc + ")"
                    + "，应用启用=" + (d.appEnabled ? "是" : "否")
                    + "（" + enabledSettingLabel(d.appEnabledSetting) + "）");
            ActivityInfo[] acts = pi.activities;
            if (acts != null) {
                for (ActivityInfo ai : acts) {
                    if (ai.name == null) continue;
                    if (ai.name.equals(activityClass) || ai.name.endsWith(".UniDeepLinkActivity")) {
                        d.componentFound = true;
                        d.componentName = ai.name;
                        String owner = ai.packageName != null ? ai.packageName : packageName;
                        ComponentName cn = new ComponentName(owner, ai.name);
                        d.componentEnabled = ai.enabled;
                        d.componentExported = ai.exported;
                        d.componentEnabledSetting = pm.getComponentEnabledSetting(cn);
                        ProxyLog.add("[深链] 诊断: 深链组件=" + ai.name
                                + "（清单存在: enabled=" + (ai.enabled ? "是" : "否")
                                + "，exported=" + (ai.exported ? "是" : "否")
                                + "，系统开关=" + enabledSettingLabel(d.componentEnabledSetting) + "）");
                        if (d.componentDisabled()) {
                            ProxyLog.add("[深链] 诊断: 深链组件已被禁用，系统无法拉起；"
                                    + "请在系统设置中恢复组件启用，或执行 pm enable "
                                    + owner + "/" + ai.name);
                        }
                    }
                }
            }
            if (!d.componentFound) {
                ProxyLog.add("[深链] 诊断: 游戏清单共 " + (acts == null ? 0 : acts.length)
                        + " 个 Activity（含已禁用），未找到 " + activityClass + " 或 *UniDeepLinkActivity");
            }
            if (sampleBase != null && !sampleBase.trim().isEmpty()) {
                Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse(sampleBase.trim()));
                probe.addCategory(Intent.CATEGORY_DEFAULT);
                probe.addCategory(Intent.CATEGORY_BROWSABLE);
                List<ResolveInfo> normal = pm.queryIntentActivities(probe, 0);
                List<ResolveInfo> withDisabled = pm.queryIntentActivities(
                        probe, PackageManager.MATCH_DISABLED_COMPONENTS);
                int ownEnabled = 0;
                for (ResolveInfo ri : normal) {
                    if (ri.activityInfo != null && packageName.equals(ri.activityInfo.packageName)) ownEnabled++;
                }
                int own = 0;
                for (ResolveInfo ri : withDisabled) {
                    if (ri.activityInfo != null && packageName.equals(ri.activityInfo.packageName)) own++;
                }
                d.ownResolvedEnabled = ownEnabled;
                d.ownResolvedWithDisabled = own;
                ProxyLog.add("[深链] 诊断: 系统解析 " + sampleBase.trim()
                        + " -> 命中 " + normal.size() + " 个（含禁用共 " + withDisabled.size()
                        + " 个；属于本包 " + own + " 个，其中正常可解析 " + ownEnabled + " 个）");
            }
        } catch (Throwable t) {
            ProxyLog.add("[深链] 诊断失败: " + safeMessage(t));
        }
        return d;
    }

    private static PackageInfo getPackageInfoIncludingDisabled(PackageManager pm, String packageName)
            throws PackageManager.NameNotFoundException {
        try {
            return pm.getPackageInfo(packageName,
                    PackageManager.GET_ACTIVITIES | PackageManager.MATCH_DISABLED_COMPONENTS);
        } catch (Throwable ignored) {
            return pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES);
        }
    }

    /** 已授权 root 时尝试一键恢复被停用的深链组件；返回是否确认恢复成功。 */
    private static boolean tryRestoreDisabledComponent(Context context, Diagnostics d) {
        if (d == null || !d.componentFound || !d.componentDisabled() || d.componentName == null) return false;
        String cmd = "pm enable " + d.packageName + "/" + d.componentName;
        try {
            Process su = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            boolean exited = su.waitFor(20, TimeUnit.SECONDS);
            if (!exited) {
                su.destroy();
                ProxyLog.add("[深链] 一键恢复: 等待 root 授权超时，请手动执行 " + cmd);
                return false;
            }
            StringBuilder out = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(su.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (out.length() < 400) out.append(line).append(" ");
            }
            reader.close();
            int code = su.exitValue();
            ProxyLog.add("[深链] 一键恢复: su -c \"" + cmd + "\" → exit=" + code
                    + (out.length() > 0 ? "，" + out.toString().trim() : ""));
            if (code != 0) return false;

            PackageManager pm = context.getPackageManager();
            ComponentName cn = new ComponentName(d.packageName, d.componentName);
            int state = pm.getComponentEnabledSetting(cn);
            PackageInfo pi = getPackageInfoIncludingDisabled(pm, d.packageName);
            if (pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (d.componentName.equals(ai.name)) {
                        if (ai.enabled
                                && state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                                && state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                                && state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                            ProxyLog.add("[深链] 一键恢复: 深链组件已启用（系统开关="
                                    + enabledSettingLabel(state) + "）");
                            return true;
                        }
                    }
                }
            }
            ProxyLog.add("[深链] 一键恢复: 命令已执行，但组件仍为禁用状态");
        } catch (Throwable t) {
            ProxyLog.add("[深链] 一键恢复: 不可用（" + safeMessage(t) + "），请手动执行 " + cmd);
        }
        return false;
    }

    private static String analyzeFailure(Diagnostics d, boolean anyNotFound,
                                         boolean anyNotExported, Throwable lastError) {
        List<String> reasons = new ArrayList<>();
        if (!d.readable) {
            reasons.add("读取游戏安装信息失败，游戏可能未安装或当前用户不可见");
        }
        if (d.appDisabled()) {
            reasons.add("游戏被停用或冻结");
        }
        boolean componentDisabled = d.componentFound && d.componentDisabled();
        if (componentDisabled) {
            String fix = d.componentName != null
                    ? "（可在应用设置中恢复组件启用，或执行 pm enable "
                        + d.packageName + "/" + d.componentName + "）"
                    : "";
            reasons.add("深链组件被禁用，系统禁止拉起" + fix);
        }
        if (d.readable && !d.componentFound) {
            reasons.add("游戏清单（含已禁用组件）里没有深链组件");
        }
        if (d.componentFound && !d.componentExported && !componentDisabled) {
            reasons.add("深链组件未导出（exported=false），系统禁止外部启动");
        }
        if (anyNotExported) {
            reasons.add("系统拒绝跨应用启动深链组件（not exported）");
        }
        if (!componentDisabled && d.ownResolvedEnabled == 0 && d.ownResolvedWithDisabled > 0) {
            reasons.add("本包处理深链的组件处于禁用状态，系统正常解析不到");
        }
        if (!d.componentFound && anyNotFound) {
            reasons.add("系统找不到深链组件，常见原因是游戏版本过旧或安装包不含深链组件，建议更新游戏后重试");
        }
        if (reasons.isEmpty() && lastError != null) {
            reasons.add("最后异常: " + safeMessage(lastError));
        }
        if (reasons.isEmpty()) {
            reasons.add("原因未定位，请查看上方各步骤失败信息");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < reasons.size(); i++) {
            if (i > 0) sb.append("；");
            sb.append(reasons.get(i));
        }
        return sb.toString();
    }

    private static boolean isComponentNotFound(String msg) {
        return msg != null && (msg.contains("Unable to find explicit activity")
                || msg.contains("does not exist")
                || msg.contains("Unable to find activity"));
    }

    private static boolean isNotExported(String msg) {
        return msg != null && (msg.contains("not exported") || msg.contains("Permission Denial"));
    }

    private static String safeMessage(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private static String enabledSettingLabel(int state) {
        switch (state) {
            case PackageManager.COMPONENT_ENABLED_STATE_ENABLED:
                return "已启用";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED:
                return "已停用";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER:
                return "用户停用";
            case PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED:
                return "停用至使用";
            default:
                return "默认";
        }
    }

    public static void openAppDetailsSettings(Context context, String packageName) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + packageName));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
