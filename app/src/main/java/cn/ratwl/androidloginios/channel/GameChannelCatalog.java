package cn.ratwl.androidloginios.channel;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.proxy.ProxyLog;

/** 渠道目录：内置配置 + 云端静默同步 + 应用更新检查（移植自上游 GameChannelCatalog.kt）。 */
public final class GameChannelCatalog {

    private GameChannelCatalog() {}

    private static final String ASSET_FILE_NAME = "channel_catalog.json";
    private static final String CLOUD_CACHE_FILE_NAME = "channel_catalog_cloud.json";
    private static final int MAX_REMOTE_BYTES = 2 * 1024 * 1024;
    /** 目录同步请求的 User-Agent，使用目录版本号（上游 v2.0.4 起）。 */
    private static final String CATALOG_USER_AGENT_VERSION = "2.0.4";
    public static final String DEFAULT_GITHUB_RELEASES_URL =
            "https://github.com/BUGAndANNs/NetEase-Android-Login-iOS/releases/latest";
    /** 国内访问 GitHub 不稳，Release 链接走这个前缀（可换成其它反代）。 */
    public static final String GITHUB_MIRROR_PREFIX = "https://gh-proxy.com/";

    public enum CatalogSource { BUNDLED, CLOUD }

    public static final class CatalogMeta {
        public final String version;
        public final int configVersion;
        public final String updatedAt;
        public final String changelog;
        public final int gameCount;
        public final CatalogSource source;

        public CatalogMeta(String version, int configVersion, String updatedAt, String changelog,
                           int gameCount, CatalogSource source) {
            this.version = version;
            this.configVersion = configVersion;
            this.updatedAt = updatedAt;
            this.changelog = changelog;
            this.gameCount = gameCount;
            this.source = source;
        }

        public String displayVersion() {
            String trimmed = version == null ? "" : version.trim();
            if (trimmed.isEmpty()) return "v0";
            return trimmed.startsWith("v") || trimmed.startsWith("V") ? trimmed : "v" + trimmed;
        }
    }

    public static final class CatalogSyncResult {
        public enum Kind { UPDATED, UP_TO_DATE, FAILED }
        public final Kind kind;
        public final int previousConfigVersion;
        public final CatalogMeta meta;
        public final String sourceLabel;
        public final String reason;

        private CatalogSyncResult(Kind kind, int prev, CatalogMeta meta, String sourceLabel, String reason) {
            this.kind = kind;
            this.previousConfigVersion = prev;
            this.meta = meta;
            this.sourceLabel = sourceLabel;
            this.reason = reason;
        }
        public static CatalogSyncResult updated(int prev, CatalogMeta meta, String label) {
            return new CatalogSyncResult(Kind.UPDATED, prev, meta, label, null);
        }
        public static CatalogSyncResult upToDate(CatalogMeta meta) {
            return new CatalogSyncResult(Kind.UP_TO_DATE, 0, meta, null, null);
        }
        public static CatalogSyncResult failed(String reason) {
            return new CatalogSyncResult(Kind.FAILED, 0, null, null, reason);
        }
    }

    public static final class AppUpdateOffer {
        public final String currentVersion;
        public final String latestVersion;
        public final String changelog;
        public final String releaseUrl;

        public AppUpdateOffer(String currentVersion, String latestVersion, String changelog, String releaseUrl) {
            this.currentVersion = currentVersion;
            this.latestVersion = latestVersion;
            this.changelog = changelog;
            this.releaseUrl = releaseUrl;
        }
    }

    public static final class AppUpdateCheck {
        public final AppUpdateOffer offer;
        /** GitHub Release 接口是否成功返回（用于区分「已是最新」与「网络失败」）。 */
        public final boolean remoteReached;

        public AppUpdateCheck(AppUpdateOffer offer, boolean remoteReached) {
            this.offer = offer;
            this.remoteReached = remoteReached;
        }
    }

    private static final class RemoteEndpoint {
        final String label;
        final String url;
        final Map<String, String> headers;
        final int connectTimeoutMs;
        final int readTimeoutMs;

        RemoteEndpoint(String label, String url, Map<String, String> headers, int ct, int rt) {
            this.label = label;
            this.url = url;
            this.headers = headers;
            this.connectTimeoutMs = ct;
            this.readTimeoutMs = rt;
        }
    }

    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/BUGAndANNs/NetEase-Android-Login-iOS/releases/latest";

    /** 应用更新检测线路：GitHub API 优先，失败再走 gh-proxy、ghfast。 */
    private static final List<RemoteEndpoint> GITHUB_LATEST_RELEASE_ENDPOINTS = new ArrayList<>();
    static {
        Map<String, String> headers = mapOf(
                "Accept", "application/vnd.github+json",
                "X-GitHub-Api-Version", "2022-11-28");
        GITHUB_LATEST_RELEASE_ENDPOINTS.add(new RemoteEndpoint(
                "GitHub API", GITHUB_LATEST_RELEASE_API, headers, 3000, 4500));
        GITHUB_LATEST_RELEASE_ENDPOINTS.add(new RemoteEndpoint(
                "gh-proxy", GITHUB_MIRROR_PREFIX + GITHUB_LATEST_RELEASE_API, headers, 3500, 5000));
        GITHUB_LATEST_RELEASE_ENDPOINTS.add(new RemoteEndpoint(
                "ghfast", "https://ghfast.top/" + GITHUB_LATEST_RELEASE_API, headers, 3500, 5000));
    }

    /**
     * 受控热更新的配置源：只读我们自己的仓库，不连上游。
     * 上游配置人工审核后 push 到这里，App 启动时静默拉取。
     */
    private static final String OWN_CATALOG_RAW =
            "https://raw.githubusercontent.com/BUGAndANNs/NetEase-Android-Login-iOS/main/app/src/main/assets/channel_catalog.json";
    private static final String OWN_CATALOG_API =
            "https://api.github.com/repos/BUGAndANNs/NetEase-Android-Login-iOS/contents/app/src/main/assets/channel_catalog.json?ref=main";

    private static final List<RemoteEndpoint> REMOTE_ENDPOINTS = new ArrayList<>();
    static {
        REMOTE_ENDPOINTS.add(new RemoteEndpoint("自有仓库 Raw", OWN_CATALOG_RAW,
                mapOf("Accept", "application/json"), 5000, 8000));
        REMOTE_ENDPOINTS.add(new RemoteEndpoint("自有仓库 API", OWN_CATALOG_API,
                mapOf("Accept", "application/vnd.github.raw+json", "X-GitHub-Api-Version", "2022-11-28"), 5000, 8000));
        REMOTE_ENDPOINTS.add(new RemoteEndpoint("gh-proxy", GITHUB_MIRROR_PREFIX + OWN_CATALOG_RAW,
                mapOf("Accept", "application/json"), 5000, 8000));
        REMOTE_ENDPOINTS.add(new RemoteEndpoint("ghfast", "https://ghfast.top/" + OWN_CATALOG_RAW,
                mapOf("Accept", "application/json"), 5000, 8000));
    }

    private static final class CatalogGameEntry {
        final String gameId;
        final String name;
        final Set<String> packages;
        final Map<String, JSONObject> channels;
        final Map<String, String> qrCreateParams;

        CatalogGameEntry(String gameId, String name, Set<String> packages,
                         Map<String, JSONObject> channels, Map<String, String> qrCreateParams) {
            this.gameId = gameId;
            this.name = name;
            this.packages = packages;
            this.channels = channels;
            this.qrCreateParams = qrCreateParams;
        }
    }

    private static final class LoadedCatalog {
        final CatalogMeta meta;
        final Map<String, CatalogGameEntry> games;

        LoadedCatalog(CatalogMeta meta, Map<String, CatalogGameEntry> games) {
            this.meta = meta;
            this.games = games;
        }
    }

    private static volatile LoadedCatalog cachedCatalog;

    private static File cloudCacheFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), CLOUD_CACHE_FILE_NAME);
    }

    public static String formatVersionLabel(String version) {
        String trimmed = version == null ? "" : version.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) trimmed = trimmed.substring(1).trim();
        return trimmed.isEmpty() ? "0" : trimmed;
    }

    private static final class ParsedVersion {
        final List<Integer> numbers;
        final String suffix;
        final Integer build;
        ParsedVersion(List<Integer> numbers, String suffix, Integer build) {
            this.numbers = numbers;
            this.suffix = suffix;
            this.build = build;
        }
    }

    private static ParsedVersion parseVersion(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim();
        if (cleaned.startsWith("v")) cleaned = cleaned.substring(1);
        if (cleaned.startsWith("V")) cleaned = cleaned.substring(1);
        cleaned = cleaned.trim();
        if (cleaned.isEmpty()) return null;
        // 规范格式 versionName(versionCode)，如 0.9.4(81)；括号内为构建号。
        Integer build = null;
        int openParen = cleaned.lastIndexOf('(');
        int closeParen = cleaned.lastIndexOf(')');
        if (openParen >= 0 && closeParen == cleaned.length() - 1 && closeParen > openParen + 1) {
            try {
                int code = Integer.parseInt(cleaned.substring(openParen + 1, closeParen).trim());
                if (code < 0) return null;
                build = code;
                cleaned = cleaned.substring(0, openParen).trim();
            } catch (Throwable t) { return null; }
        }
        if (cleaned.isEmpty()) return null;
        int dashIdx = cleaned.indexOf('-');
        String core = dashIdx >= 0 ? cleaned.substring(0, dashIdx) : cleaned;
        String suffix = dashIdx >= 0 ? cleaned.substring(dashIdx + 1).trim() : "";
        String[] parts = core.split("\\.");
        List<Integer> numbers = new ArrayList<>();
        for (String part : parts) {
            try {
                int n = Integer.parseInt(part.trim());
                if (n < 0) return null;
                numbers.add(n);
            } catch (Throwable t) { return null; }
        }
        if (numbers.isEmpty()) return null;
        // 旧版两段式版本号（如 9.4）等价于新格式 0.9.4，避免改格式后被旧 Release 误判为有更新。
        if (numbers.size() == 2 && numbers.get(0) > 0) {
            List<Integer> normalized = new ArrayList<>(3);
            normalized.add(0);
            normalized.addAll(numbers);
            numbers = normalized;
        }
        return new ParsedVersion(numbers, suffix, build);
    }

    public static boolean isValidVersion(String raw) { return parseVersion(raw) != null; }

    private static boolean isOwnVersionScheme(String raw) {
        ParsedVersion parsed = parseVersion(raw);
        return parsed != null && !parsed.numbers.isEmpty() && parsed.numbers.get(0) == 0;
    }

    public static int compareVersion(String a, String b) {
        ParsedVersion pa = parseVersion(a);
        ParsedVersion pb = parseVersion(b);
        if (pa == null && pb == null) return a.compareTo(b);
        if (pa == null) return -1;
        if (pb == null) return 1;
        int maxLen = Math.max(pa.numbers.size(), pb.numbers.size());
        for (int i = 0; i < maxLen; i++) {
            int na = i < pa.numbers.size() ? pa.numbers.get(i) : 0;
            int nb = i < pb.numbers.size() ? pb.numbers.get(i) : 0;
            if (na != nb) return Integer.compare(na, nb);
        }
        if (!pa.suffix.isEmpty() || !pb.suffix.isEmpty()) {
            if (pa.suffix.isEmpty()) return 1;
            if (pb.suffix.isEmpty()) return -1;
            int suffixCmp = pa.suffix.compareToIgnoreCase(pb.suffix);
            if (suffixCmp != 0) return suffixCmp;
        }
        // 版本名相同时用括号里的 versionCode 比较；任一方未带构建号则只比较版本名。
        if (pa.build != null && pb.build != null) return Integer.compare(pa.build, pb.build);
        return 0;
    }

    private static String unwrapIfGitHubContentsEnvelope(String rawText) {
        JSONObject obj;
        try { obj = new JSONObject(rawText); } catch (Throwable t) { return rawText; }
        if (obj.has("games")) return rawText;
        String encoding = obj.optString("encoding", "");
        String content = obj.optString("content", "");
        if (encoding.equalsIgnoreCase("base64") && !content.trim().isEmpty()) {
            try {
                String cleaned = content.replace("\n", "").replace("\r", "").trim();
                String decoded = new String(Base64.decode(cleaned, Base64.DEFAULT), StandardCharsets.UTF_8);
                if (!decoded.trim().isEmpty()) return decoded;
            } catch (Throwable ignored) {}
        }
        return rawText;
    }

    private static LoadedCatalog parseCatalog(String rawJson, CatalogSource source) {
        JSONObject root;
        try { root = new JSONObject(rawJson); } catch (Throwable t) { return null; }
        JSONObject gamesObj = root.optJSONObject("games");
        if (gamesObj == null) return null;
        Map<String, CatalogGameEntry> games = new LinkedHashMap<>();
        java.util.Iterator<String> keys = gamesObj.keys();
        while (keys.hasNext()) {
            String gid = keys.next();
            JSONObject gObj = gamesObj.optJSONObject(gid);
            if (gObj == null) continue;
            Set<String> pkgs = new LinkedHashSet<>();
            String pkg = gObj.optString("package", "");
            if (!pkg.trim().isEmpty()) pkgs.add(pkg);
            JSONArray pkgArr = gObj.optJSONArray("packages");
            if (pkgArr != null) {
                for (int i = 0; i < pkgArr.length(); i++) {
                    String p = pkgArr.optString(i, "");
                    if (!p.trim().isEmpty()) pkgs.add(p);
                }
            }
            Map<String, JSONObject> chMap = new LinkedHashMap<>();
            JSONObject chObj = gObj.optJSONObject("channels");
            if (chObj != null) {
                java.util.Iterator<String> ck = chObj.keys();
                while (ck.hasNext()) {
                    String chId = ck.next();
                    JSONObject cfg = chObj.optJSONObject(chId);
                    if (cfg != null) {
                        chMap.put(chId, cfg);
                        for (String pkgKey : new String[]{"packageName", "gamePackage", "bid", "package_name"}) {
                            String pv = cfg.optString(pkgKey, "");
                            if (!pv.trim().isEmpty()) pkgs.add(pv);
                        }
                    }
                }
            }
            Map<String, String> qrParams = new LinkedHashMap<>();
            JSONObject qrObj = gObj.optJSONObject("qr_code_params");
            if (qrObj != null) {
                java.util.Iterator<String> qk = qrObj.keys();
                while (qk.hasNext()) {
                    String k = qk.next();
                    Object v = qrObj.opt(k);
                    if (k != null && !k.trim().isEmpty() && v != null && v != JSONObject.NULL) {
                        qrParams.put(k, String.valueOf(v));
                    }
                }
            }
            games.put(gid, new CatalogGameEntry(gid, gObj.optString("name", ""), pkgs, chMap, qrParams));
        }
        if (games.isEmpty()) return null;
        String rawVersion = root.opt("version") != null ? root.opt("version").toString().trim() : "";
        String version = isValidVersion(rawVersion) ? rawVersion : "";
        int configVersion = root.optInt("config_version", 0);
        CatalogMeta meta = new CatalogMeta(version, configVersion,
                root.optString("updated_at", ""), root.optString("changelog", ""),
                games.size(), source);
        return new LoadedCatalog(meta, games);
    }

    private static LoadedCatalog loadBundled(Context context) {
        String raw = null;
        try {
            InputStream is = context.getApplicationContext().getAssets().open(ASSET_FILE_NAME);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            raw = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {}
        if (raw != null) {
            LoadedCatalog parsed = parseCatalog(raw, CatalogSource.BUNDLED);
            if (parsed != null) return parsed;
        }
        return new LoadedCatalog(new CatalogMeta("", 0, "", "", 0, CatalogSource.BUNDLED),
                new LinkedHashMap<String, CatalogGameEntry>());
    }

    private static LoadedCatalog loadCachedCloud(Context context) {
        File file = cloudCacheFile(context);
        if (!file.isFile()) return null;
        try {
            String raw = readFile(file);
            return parseCatalog(raw, CatalogSource.CLOUD);
        } catch (Throwable t) { return null; }
    }

    private static String readFile(File file) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        java.io.FileInputStream fis = new java.io.FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        } finally { fis.close(); }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static LoadedCatalog loadCatalog(Context context) {
        LoadedCatalog c = cachedCatalog;
        if (c != null) return c;
        synchronized (GameChannelCatalog.class) {
            if (cachedCatalog != null) return cachedCatalog;
            LoadedCatalog bundled = loadBundled(context);
            LoadedCatalog cloud = loadCachedCloud(context);
            LoadedCatalog chosen = (cloud != null && cloud.meta.configVersion > bundled.meta.configVersion
                    && cloud.meta.configVersion > 0) ? cloud : bundled;
            cachedCatalog = chosen;
            return chosen;
        }
    }

    public static CatalogMeta currentMeta(Context context) { return loadCatalog(context).meta; }

    public static CatalogSyncResult syncFromCloud(Context context) {
        Context appCtx = context.getApplicationContext();
        LoadedCatalog current = loadCatalog(appCtx);
        String lastError = "网络不可用";
        for (RemoteEndpoint endpoint : REMOTE_ENDPOINTS) {
            try {
                String raw = unwrapIfGitHubContentsEnvelope(downloadRemoteJson(endpoint));
                LoadedCatalog parsed = parseCatalog(raw, CatalogSource.CLOUD);
                if (parsed == null || parsed.meta.configVersion <= 0) {
                    lastError = endpoint.label + " 返回配置格式无效";
                    continue;
                }
                if (parsed.meta.configVersion > current.meta.configVersion) {
                    writeCloudCacheAtomically(appCtx, raw);
                    synchronized (GameChannelCatalog.class) { cachedCatalog = parsed; }
                    ProxyLog.add("渠道配置已静默更新: cfg v" + current.meta.configVersion + " -> v"
                            + parsed.meta.configVersion + " (" + endpoint.label + ", " + parsed.meta.gameCount + " 款)");
                    return CatalogSyncResult.updated(current.meta.configVersion, parsed.meta, endpoint.label);
                }
                ProxyLog.add("[热更新] " + endpoint.label + " 云端 cfg v"
                        + parsed.meta.configVersion + " 不高于本地 cfg v" + current.meta.configVersion
                        + "，使用现有配置");
                return CatalogSyncResult.upToDate(
                        parsed.meta.configVersion < current.meta.configVersion
                                ? current.meta : parsed.meta);
            } catch (Exception e) {
                lastError = endpoint.label + ": " + (e.getMessage() != null ? e.getMessage() : "请求失败");
                ProxyLog.add("[热更新] " + lastError);
            }
        }
        ProxyLog.add("[热更新] 所有线路失败，回退内置配置: " + lastError);
        return CatalogSyncResult.failed(lastError);
    }

    public static AppUpdateOffer checkAppUpdate(Context context, CatalogMeta syncedCatalogMeta) {
        return checkAppUpdateDetailed(context, syncedCatalogMeta).offer;
    }

    /**
     * 检查应用更新：查本仓库 GitHub 最新 Release，失败再退回渠道目录版本。
     * 更新说明优先取 Release body，为空时用目录内置的 changelog。
     */
    public static AppUpdateCheck checkAppUpdateDetailed(Context context, CatalogMeta syncedCatalogMeta) {
        String currentAppVersion;
        try {
            PackageInfo info = context.getApplicationContext().getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            String name = info.versionName == null ? "" : info.versionName.trim();
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            currentAppVersion = name.isEmpty() ? "" : (code >= 0 ? name + "(" + code + ")" : name);
        } catch (Throwable t) { currentAppVersion = ""; }
        if (!isValidVersion(currentAppVersion)) return new AppUpdateCheck(null, false);

        CatalogMeta meta = syncedCatalogMeta != null
                ? syncedCatalogMeta : loadCatalog(context.getApplicationContext()).meta;
        // 目录的 version 是上游版本体系（2.x），只在符合本项目 0.x 版本体系时才参与更新判断。
        boolean catalogNewer = isOwnVersionScheme(meta.version)
                && compareVersion(meta.version, currentAppVersion) > 0;
        String catalogChangelog = catalogNewer && meta.changelog != null
                ? meta.changelog.trim() : "";

        boolean remoteReached = false;
        AppUpdateOffer releaseOffer = null;
        for (RemoteEndpoint endpoint : GITHUB_LATEST_RELEASE_ENDPOINTS) {
            try {
                JSONObject root = new JSONObject(downloadRemoteJson(endpoint));
                String tag = root.optString("tag_name", "").trim();
                if (tag.isEmpty()) {
                    // 限流 / 反代错误页被包装成 JSON 等，换下一条线路
                    continue;
                }
                remoteReached = true;
                if (!root.optBoolean("draft", false) && !root.optBoolean("prerelease", false)) {
                    if (isValidVersion(tag) && compareVersion(tag, currentAppVersion) > 0) {
                        String htmlUrl = root.optString("html_url", "").trim();
                        if (!htmlUrl.startsWith("https://github.com/")) htmlUrl = DEFAULT_GITHUB_RELEASES_URL;
                        String body = root.optString("body", "").trim();
                        if (body.length() > 6000) body = body.substring(0, 6000) + "…";
                        String changelog = body.isEmpty() ? catalogChangelog : body;
                        releaseOffer = new AppUpdateOffer(currentAppVersion, tag, changelog, htmlUrl);
                    }
                }
                break; // 任一线路成功返回 GitHub 数据即可（即使当前已是最新）
            } catch (Throwable t) {
                // 当前线路超时 / 被拦截，继续尝试下一线路
                ProxyLog.add("[更新] 线路「" + endpoint.label + "」失败: "
                        + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            }
        }
        if (releaseOffer != null) return new AppUpdateCheck(releaseOffer, true);

        if (catalogNewer) {
            return new AppUpdateCheck(new AppUpdateOffer(currentAppVersion, meta.version,
                    catalogChangelog, DEFAULT_GITHUB_RELEASES_URL), remoteReached);
        }
        return new AppUpdateCheck(null, remoteReached);
    }

    private static String downloadRemoteJson(RemoteEndpoint endpoint) throws IOException {
        URL url = new URL(endpoint.url);
        if (!url.getProtocol().equalsIgnoreCase("https")) throw new IOException("仅允许 HTTPS 远程配置源");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(endpoint.connectTimeoutMs);
            conn.setReadTimeout(endpoint.readTimeoutMs);
            conn.setInstanceFollowRedirects(true);
            conn.setUseCaches(false);
            for (Map.Entry<String, String> e : endpoint.headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", "netease-ios/" + CATALOG_USER_AGENT_VERSION);
            int code = conn.getResponseCode();
            InputStream rawStream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (rawStream == null) throw new IOException("HTTP " + code);
            String enc = conn.getContentEncoding() == null ? "" : conn.getContentEncoding().toLowerCase(Locale.US);
            InputStream stream = enc.contains("gzip") ? new GZIPInputStream(rawStream) : rawStream;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0, n;
            while ((n = stream.read(buf)) != -1) {
                total += n;
                if (total > MAX_REMOTE_BYTES) throw new IOException("配置文件超过大小限制");
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static void writeCloudCacheAtomically(Context context, String rawJson) throws IOException {
        File target = cloudCacheFile(context);
        File tmp = new File(target.getParentFile(), CLOUD_CACHE_FILE_NAME + ".tmp");
        writeFile(tmp, rawJson);
        if (!tmp.renameTo(target)) {
            writeFile(target, rawJson);
            tmp.delete();
        }
    }

    private static void writeFile(File file, String content) throws IOException {
        java.io.FileOutputStream fos = new java.io.FileOutputStream(file);
        try { fos.write(content.getBytes(StandardCharsets.UTF_8)); } finally { fos.close(); }
    }

    public static String normalizeShortGameId(String rawGameId) {
        String trimmed = rawGameId == null ? "" : rawGameId.trim();
        if (trimmed.isEmpty()) return "";
        int dash = trimmed.lastIndexOf('-');
        return (dash >= 0 && dash + 1 < trimmed.length()) ? trimmed.substring(dash + 1) : trimmed;
    }

    public static String resolveGameIdForPackage(Context context, String packageName, String detectedGameId) {
        String shortDetected = normalizeShortGameId(detectedGameId);
        Map<String, CatalogGameEntry> catalog = loadCatalog(context).games;
        if (!shortDetected.isEmpty() && catalog.containsKey(shortDetected)) return shortDetected;
        for (CatalogGameEntry entry : catalog.values()) {
            boolean match = false;
            for (String p : entry.packages) {
                if (p.equals(packageName) || packageName.startsWith(p + ".") || p.startsWith(packageName + ".")) {
                    match = true;
                    break;
                }
            }
            if (match) return entry.gameId;
        }
        return shortDetected.isEmpty() ? packageName : shortDetected;
    }

    /**
     * 某款游戏 create_login 的自定义扫码参数（比如阴阳师 g37 的 cv / app_channel）。
     * 没配置返回空 Map，调用方用默认 cv=c3.15.0。
     */
    public static Map<String, String> resolveQrCreateParams(Context context, String packageName, String detectedGameId) {
        Map<String, CatalogGameEntry> catalog = loadCatalog(context).games;
        String gameId = resolveGameIdForPackage(context, packageName, detectedGameId);
        CatalogGameEntry entry = catalog.get(gameId);
        if (entry == null) {
            for (CatalogGameEntry e : catalog.values()) {
                if (e.packages.contains(packageName)) { entry = e; break; }
            }
        }
        return entry == null ? java.util.Collections.<String, String>emptyMap() : entry.qrCreateParams;
    }

    public static ChannelConfig resolveConfig(Context context, String packageName, String detectedGameId, ChannelType channel) {
        String gameId = resolveGameIdForPackage(context, packageName, detectedGameId);
        ChannelConfig custom = ChannelStore.loadCustomConfig(context, packageName, channel);
        if (custom != null) return enrichOfficialIosChannelConfig(custom, gameId, detectedGameId);
        Map<String, CatalogGameEntry> catalog = loadCatalog(context).games;
        CatalogGameEntry entry = catalog.get(gameId);
        if (entry == null && packageName != null && !packageName.trim().isEmpty()) {
            for (CatalogGameEntry e : catalog.values()) {
                if (e.packages.contains(packageName)) { entry = e; break; }
            }
        }
        if (entry == null) return null;
        JSONObject raw = entry.channels.get(channel.catalogKey());
        if (raw == null) return null;
        return enrichOfficialIosChannelConfig(ChannelConfig.fromJson(channel, raw, false), entry.gameId, detectedGameId);
    }

    /** iOS 官服外置渠道（Apple ID / iOS QQ）的 game_id / jf_game_id 自动补全。 */
    private static ChannelConfig enrichOfficialIosChannelConfig(ChannelConfig config, String catalogGameId, String detectedGameId) {
        if (!config.channel.isOfficialIosChannel()) return config;
        if (!config.getBoolean("enabled", true)) return null;
        String shortId = config.get("jf_game_id");
        if (shortId.isEmpty()) shortId = normalizeShortGameId(catalogGameId);
        String effectiveGameId = config.get("game_id");
        if (effectiveGameId.isEmpty() && detectedGameId != null) effectiveGameId = detectedGameId.trim();
        if (effectiveGameId.isEmpty()) effectiveGameId = catalogGameId == null ? "" : catalogGameId;
        if (effectiveGameId.isEmpty()) return null;
        Map<String, String> merged = new LinkedHashMap<>(config.params);
        merged.put("enabled", "true");
        merged.put("game_id", effectiveGameId);
        if (!shortId.isEmpty()) merged.put("jf_game_id", shortId);
        return new ChannelConfig(config.channel, config.sdkVersion, merged, config.custom);
    }

    public static Set<ChannelType> supportedChannelsFor(Context context, String packageName, String detectedGameId) {
        Set<ChannelType> supported = new LinkedHashSet<>();
        for (ChannelType channel : ChannelType.values()) {
            ChannelConfig cfg = resolveConfig(context, packageName, detectedGameId, channel);
            if (cfg != null && cfg.isConfigured()) supported.add(channel);
        }
        return supported;
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
