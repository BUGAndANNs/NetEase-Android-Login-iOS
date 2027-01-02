package cn.ratwl.androidloginios.proxy;

import android.content.Context;
import android.content.res.XmlResourceParser;
import android.util.Base64;

import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.ratwl.androidloginios.channel.GameChannelCatalog;

/** 从目标游戏 APK 的 Manifest / assets 探测深链与 gameId（上游 Kotlin AppManifestInspector.kt 的移植）。 */
public final class AppManifestInspector {

    private AppManifestInspector() {}

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String DEFAULT_DEEPLINK_CLASS = "com.netease.ntunisdk.base.deeplink.UniDeepLinkActivity";

    /** 从游戏包 assets 的 UniSDK 配置解出的 GAS 签名参数（上游 v2.2.5）。 */
    public static final class UniSdkGasConfig {
        public final String gameId;
        public final String gas3BaseUrl;
        public final String signKey;

        public UniSdkGasConfig(String gameId, String gas3BaseUrl, String signKey) {
            this.gameId = gameId;
            this.gas3BaseUrl = gas3BaseUrl;
            this.signKey = signKey;
        }
    }

    public static final class GameProxyInspection {
        public final String packageName;
        public final String detectedGameId;
        public final String deepLinkActivityName;
        public final List<String> deepLinkActivityNames;
        public final List<String> detectedDeepLinkUris;
        public final Boolean usesCleartextTraffic;

        public GameProxyInspection(String packageName) {
            this(packageName, null, null, new ArrayList<String>(), null, new ArrayList<String>());
        }

        public GameProxyInspection(String packageName, String detectedGameId, String deepLinkActivityName,
                                   List<String> detectedDeepLinkUris, Boolean usesCleartextTraffic) {
            this(packageName, detectedGameId, deepLinkActivityName, detectedDeepLinkUris,
                    usesCleartextTraffic, new ArrayList<String>());
        }

        public GameProxyInspection(String packageName, String detectedGameId, String deepLinkActivityName,
                                   List<String> detectedDeepLinkUris, Boolean usesCleartextTraffic,
                                   List<String> deepLinkActivityNames) {
            this.packageName = packageName;
            this.detectedGameId = detectedGameId;
            this.deepLinkActivityName = deepLinkActivityName;
            this.deepLinkActivityNames = deepLinkActivityNames == null
                    ? new ArrayList<String>() : deepLinkActivityNames;
            this.detectedDeepLinkUris = detectedDeepLinkUris;
            this.usesCleartextTraffic = usesCleartextTraffic;
        }

        public String primaryDeepLinkUri() {
            return detectedDeepLinkUris.isEmpty() ? null : detectedDeepLinkUris.get(0);
        }

        public boolean hasUniDeepLink() {
            return deepLinkActivityName != null && !deepLinkActivityName.trim().isEmpty();
        }
    }

    private static final class ManifestResult {
        String activity;
        List<String> activities;
        List<String> uris;
        Boolean cleartext;
    }

    public static GameProxyInspection inspect(Context context, String packageName) {
        Context pkgCtx;
        try {
            pkgCtx = context.getApplicationContext().createPackageContext(packageName, 0);
        } catch (Throwable t) {
            return new GameProxyInspection(packageName);
        }
        ManifestResult result = parseManifest(pkgCtx, packageName);
        String detectedGameId = detectGameIdFromAssets(pkgCtx);
        return new GameProxyInspection(packageName, detectedGameId, result.activity,
                result.uris, result.cleartext, result.activities);
    }

    /** 从游戏包 assets 读取 UniSDK 的 JF_LOG_KEY / UNISDK_SERVER_KEY / GAS 地址（上游 v2.2.5）。 */
    public static UniSdkGasConfig inspectUniSdkGasConfig(Context context, String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) return null;
        Context pkgCtx;
        try {
            pkgCtx = context.getApplicationContext().createPackageContext(packageName, 0);
        } catch (Throwable t) {
            return null;
        }
        String[] prioritized = {"netease_data", "unisdk_qrcode_data", "gmbridge_data", "protocol_data"};
        List<String> candidates = new ArrayList<>();
        for (String p : prioritized) candidates.add(p);
        try {
            String[] all = pkgCtx.getAssets().list("");
            if (all != null) {
                for (String name : all) {
                    if (name != null && name.endsWith("_data") && !candidates.contains(name)) {
                        candidates.add(name);
                    }
                }
            }
        } catch (Throwable ignored) {}
        for (String assetName : candidates) {
            String raw;
            try {
                java.io.InputStream is = pkgCtx.getAssets().open(assetName);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                is.close();
                raw = new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
            } catch (Throwable t) {
                continue;
            }
            if (raw.isEmpty()) continue;
            JSONObject obj = parseMaybeBase64Json(raw);
            if (obj == null) continue;
            String rawKey = obj.optString("JF_LOG_KEY", "");
            if (rawKey.trim().isEmpty()) continue;
            String serverKey = obj.optString("UNISDK_SERVER_KEY", "");
            String signKey = decodeUniSdkStr(serverKey, rawKey).trim();
            if (signKey.isEmpty()) continue;
            String rawGid = obj.optString("JF_GAMEID", "");
            if (rawGid.trim().isEmpty()) rawGid = obj.optString("YY_GAMEID", "");
            String gameId = GameChannelCatalog.normalizeShortGameId(decodeUniSdkStr(serverKey, rawGid).trim());
            String rawUrl = obj.optString("UNISDK_JF_GAS3_URL", "");
            String gas3Url = decodeUniSdkStr(serverKey, rawUrl).trim();
            if (gas3Url.isEmpty() && !gameId.isEmpty()) {
                gas3Url = "https://mgbsdk.matrix.netease.com/" + gameId + "/sdk/";
            }
            if (!gameId.isEmpty() && gas3Url.startsWith("http")) {
                String normalizedUrl = gas3Url.endsWith("/") ? gas3Url : gas3Url + "/";
                return new UniSdkGasConfig(gameId, normalizedUrl, signKey);
            }
        }
        return null;
    }

    private static JSONObject parseMaybeBase64Json(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.startsWith("{")) {
            try { return new JSONObject(trimmed); } catch (Throwable t) { return null; }
        }
        try {
            String decoded = new String(Base64.decode(trimmed, Base64.DEFAULT),
                    StandardCharsets.UTF_8).trim();
            if (!decoded.startsWith("{")) return null;
            return new JSONObject(decoded);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 对应 UniSDK StrUtil.validate：用 124 字节 UNISDK_SERVER_KEY 表解字符串。 */
    private static String decodeUniSdkStr(String serverKeyB64, String value) {
        if (serverKeyB64 == null || serverKeyB64.trim().isEmpty()
                || value == null || value.isEmpty()) {
            return value == null ? "" : value;
        }
        byte[] raw;
        try {
            raw = Base64.decode(serverKeyB64, Base64.DEFAULT);
        } catch (Throwable t) {
            return value;
        }
        if (raw.length != 124) return value;
        Map<Byte, Byte> map = new HashMap<>(62);
        for (int i = 0; i < 62; i++) {
            byte k = (byte) ((raw[i] - 76) + raw[i + 62]);
            map.put(k, raw[i + 62]);
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            Byte mapped = map.get(bytes[i]);
            if (mapped != null) bytes[i] = mapped;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static ManifestResult parseManifest(Context pkgCtx, String packageName) {
        ManifestResult out = new ManifestResult();
        out.uris = new ArrayList<>();
        out.activities = new ArrayList<>();
        out.activity = null;
        out.cleartext = null;
        try {
            XmlResourceParser xml = pkgCtx.getAssets().openXmlResourceParser("AndroidManifest.xml");
            try {
                boolean inTargetActivity = false;
                boolean inIntentFilter = false;
                LinkedHashSet<String> schemes = new LinkedHashSet<>();
                LinkedHashSet<String> hosts = new LinkedHashSet<>();
                LinkedHashSet<String> paths = new LinkedHashSet<>();

                int event = xml.getEventType();
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        String name = xml.getName();
                        if ("application".equals(name)) {
                            String v = xml.getAttributeValue(ANDROID_NS, "usesCleartextTraffic");
                            if (v != null) out.cleartext = v.equalsIgnoreCase("true") || "1".equals(v);
                        } else if ("activity".equals(name) || "activity-alias".equals(name)) {
                            String rawName = nullToEmpty(xml.getAttributeValue(ANDROID_NS, "name"));
                            String resolved = resolveClassName(packageName, rawName);
                            String targetAttr = nullToEmpty(xml.getAttributeValue(ANDROID_NS, "targetActivity"));
                            String resolvedTarget = resolveClassName(packageName, targetAttr);
                            boolean isUni = resolved.equals(DEFAULT_DEEPLINK_CLASS)
                                    || resolved.endsWith(".UniDeepLinkActivity")
                                    || resolvedTarget.equals(DEFAULT_DEEPLINK_CLASS)
                                    || resolvedTarget.endsWith(".UniDeepLinkActivity");
                            if (isUni) {
                                inTargetActivity = true;
                                if (!resolved.isEmpty() && !out.activities.contains(resolved)) {
                                    out.activities.add(resolved);
                                }
                                if (out.activity == null) out.activity = resolved;
                            }
                        } else if ("intent-filter".equals(name)) {
                            if (inTargetActivity) {
                                inIntentFilter = true;
                                schemes.clear();
                                hosts.clear();
                                paths.clear();
                            }
                        } else if ("data".equals(name)) {
                            if (inTargetActivity && inIntentFilter) {
                                String s = readAttr(xml, "scheme");
                                if (s != null && !s.trim().isEmpty()) schemes.add(s);
                                String h = readAttr(xml, "host");
                                if (h != null && !h.trim().isEmpty()) hosts.add(h);
                                String p = readAttr(xml, "path");
                                if (p == null) p = readAttr(xml, "pathPrefix");
                                if (p == null) p = readAttr(xml, "pathPattern");
                                if (p != null && !p.trim().isEmpty()) paths.add(p.replace(".*", ""));
                            }
                        }
                    } else if (event == XmlPullParser.END_TAG) {
                        String name = xml.getName();
                        if ("intent-filter".equals(name)) {
                            if (inTargetActivity && inIntentFilter) {
                                flushFilter(schemes, hosts, paths, out.uris);
                                inIntentFilter = false;
                            }
                        } else if ("activity".equals(name) || "activity-alias".equals(name)) {
                            inTargetActivity = false;
                            inIntentFilter = false;
                        }
                    }
                    event = xml.next();
                }
            } finally {
                xml.close();
            }
        } catch (Throwable ignored) {}

        // Prefer ntes:// URIs first, then non-http(s), then by length
        List<String> ordered = new ArrayList<>(out.uris);
        java.util.Collections.sort(ordered, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                boolean aNtes = a.startsWith("ntes://");
                boolean bNtes = b.startsWith("ntes://");
                if (aNtes != bNtes) return aNtes ? -1 : 1;
                boolean aHttp = a.startsWith("http://") || a.startsWith("https://");
                boolean bHttp = b.startsWith("http://") || b.startsWith("https://");
                if (aHttp != bHttp) return aHttp ? 1 : -1;
                return Integer.compare(a.length(), b.length());
            }
        });
        out.uris = ordered;
        return out;
    }

    private static void flushFilter(LinkedHashSet<String> schemes, LinkedHashSet<String> hosts,
                                    LinkedHashSet<String> paths, List<String> uris) {
        if (schemes.isEmpty()) return;
        for (String scheme : schemes) {
            if (hosts.isEmpty()) {
                uris.add(scheme + "://game.mobile");
            } else {
                for (String host : hosts) {
                    if (paths.isEmpty()) {
                        uris.add(scheme + "://" + host);
                    } else {
                        for (String path : paths) {
                            String normPath = path.startsWith("/") ? path : "/" + path;
                            uris.add(scheme + "://" + host + normPath);
                        }
                    }
                }
            }
        }
        schemes.clear();
        hosts.clear();
        paths.clear();
    }

    private static String readAttr(XmlResourceParser xml, String name) {
        String v = xml.getAttributeValue(ANDROID_NS, name);
        if (v != null) return v;
        for (int i = 0; i < xml.getAttributeCount(); i++) {
            if (name.equals(xml.getAttributeName(i))) return xml.getAttributeValue(i);
        }
        return null;
    }

    private static String resolveClassName(String packageName, String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        if (raw.startsWith(".")) return packageName + raw;
        if (!raw.contains(".")) return packageName + "." + raw;
        return raw;
    }

    private static String detectGameIdFromAssets(Context pkgCtx) {
        String[] candidates = {"ntunisdk_common_data", "netease_data", "ntunisdk_data"};
        for (String assetName : candidates) {
            String content = null;
            try {
                java.io.InputStream is = pkgCtx.getAssets().open(assetName);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                is.close();
                content = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            } catch (Throwable t) { continue; }
            String extracted = extractGameId(content);
            if (extracted != null && !extracted.trim().isEmpty()) {
                return GameChannelCatalog.normalizeShortGameId(extracted);
            }
        }
        return null;
    }

    private static final Pattern GAME_ID_PATTERN = Pattern.compile(
            "(?:COMMON_JF_GAMEID|JF_GAMEID|JF_OPEN_LOG_GAMEID|GAME_ID)\\s*[:=]\\s*[\"']?([a-zA-Z0-9_-]+)[\"']?");

    private static String extractGameId(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        JSONObject obj = parseMaybeBase64Json(trimmed);
        if (obj != null) {
            String serverKey = obj.optString("UNISDK_SERVER_KEY", "");
            String id = obj.optString("COMMON_JF_GAMEID", "");
            if (id.trim().isEmpty()) id = obj.optString("JF_GAMEID", "");
            if (id.trim().isEmpty()) id = obj.optString("JF_OPEN_LOG_GAMEID", "");
            if (id.trim().isEmpty()) id = obj.optString("GAME_ID", "");
            if (!id.trim().isEmpty()) return decodeUniSdkStr(serverKey, id);
        }
        Matcher m = GAME_ID_PATTERN.matcher(trimmed);
        return m.find() ? m.group(1) : null;
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }
}
