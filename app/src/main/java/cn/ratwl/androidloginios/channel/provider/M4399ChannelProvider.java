package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;

/** 4399 渠道 Provider（上游 Kotlin M4399ChannelProvider.kt 的 Java 移植）。 */
public final class M4399ChannelProvider {

    private M4399ChannelProvider() {}

    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36";
    public static final String CALLBACK_PREFIX = "https://m.4399api.com/openapi/oauth-callback.html";
    private static final String OAUTH_API = "https://m.4399api.com/openapiv2/oauth.html";
    private static final String REFRESH_API = "https://m.4399api.com/openapiv2/oauth-getinfobyrefresh.html";
    private static final String CANAL = "4399com";

    private static String buildUdid() {
        String ts = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date());
        String prefix = ts + ChannelHttp.md5Hex(ChannelHttp.randomHex(32)) + "00";
        return prefix + ChannelHttp.md5Hex("cn.m4399.uuid" + prefix).substring(0, 14);
    }

    private static String blankTo(String v, String def) {
        return v == null || v.trim().isEmpty() ? def : v;
    }

    private static JSONObject ensureDevice(Context context, String gameKey, ChannelConfig config, String uid)  throws Exception {
        JSONObject prev = ChannelStore.loadDeviceJson(context, gameKey, "m4399");
        String udid = blankTo(prev.optString("UDID", ""), buildUdid());
        JSONObject dev = new JSONObject();
        dev.put("DEVICE_IDENTIFIER", blankTo(prev.optString("DEVICE_IDENTIFIER", ""), "pc-idv-login"));
        dev.put("PLATFORM_TYPE", "android");
        dev.put("SDK_VERSION", config.sdkVersion);
        dev.put("GAME_KEY", config.get("gameKey", "114816"));
        dev.put("GAME_VERSION", config.get("gameVersion", "1.0.0"));
        dev.put("GAME_VERSION_CODE", config.getInt("gameVersionCode", 100));
        dev.put("BID", config.get("bid"));
        dev.put("RUNTIME", "android");
        dev.put("CANAL_IDENTIFIER", CANAL);
        dev.put("UDID", udid);
        dev.put("DEBUG", "false");
        dev.put("VIP_INFO", "");
        dev.put("TEAM", 0);
        dev.put("UID", uid);
        dev.put("SCREEN_RESOLUTION", "1080*1920");
        dev.put("DEVICE_MODEL", "Pixel 7");
        dev.put("SYSTEM_VERSION", "13");
        dev.put("NETWORK_TYPE", "wifi");
        if (prev.optString("UDID", "").trim().isEmpty()) {
            ChannelStore.saveDeviceJson(context, gameKey, "m4399", dev);
        }
        return dev;
    }

    private static JSONObject post4399(String url, JSONObject device, Map<String, String> extra) {
        String body = "device=" + ChannelHttp.quoteStrict(device.toString()) + "&" + ChannelHttp.encodeForm(extra);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        headers.put("User-Agent", USER_AGENT);
        try {
            ChannelHttp.HttpResp resp = ChannelHttp.request(url, "POST", headers, body, 15000, 20000);
            try { return new JSONObject(resp.body); } catch (Throwable t) { return new JSONObject(); }
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static boolean isOk(JSONObject data) {
        if (data == null) return false;
        String code = data.optString("code", "");
        JSONObject r = data.optJSONObject("result");
        if (r == null) return false;
        return ("100".equals(code) || "200".equals(code))
                && !r.optString("uid", "").trim().isEmpty()
                && !r.optString("state", "").trim().isEmpty();
    }

    public static String requestLoginUrl(Context context, String gameKey, ChannelConfig config)  throws Exception {
        JSONObject dev = ensureDevice(context, gameKey, config, "");
        JSONObject res = post4399(OAUTH_API, dev, mapOf("top_bar", "1"));
        String code = res.optString("code", "");
        JSONObject result = res.optJSONObject("result");
        String loginUrl = result == null ? "" : blankTo(result.optString("login_url", ""),
                result.optString("login_url_backup", ""));
        if (!"607".equals(code) || loginUrl.trim().isEmpty()) {
            throw new IllegalStateException("获取 4399 登录链接失败 (code=" + code + ")");
        }
        return loginUrl;
    }

    public static String handleCallback(Context context, String gameKey, ChannelConfig config,
                                        String callbackUrl, String cookieHeader) throws Exception {
        Uri uri = Uri.parse(callbackUrl);
        String refreshToken = blankTo(uri.getQueryParameter("refresh_token"), "");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", USER_AGENT);
        if (cookieHeader != null && !cookieHeader.trim().isEmpty()) headers.put("Cookie", cookieHeader);
        ChannelHttp.HttpResp resp;
        try {
            resp = ChannelHttp.request(callbackUrl, "GET", headers, null, 15000, 20000);
        } catch (Throwable t) {
            throw new IllegalStateException("4399 回调请求失败: " + t.getMessage());
        }
        JSONObject data = null;
        try { data = new JSONObject(resp.body); } catch (Throwable ignored) {}
        if (!isOk(data)) {
            String code = data == null ? "http_" + resp.statusCode : blankTo(data.optString("code", ""), "http_" + resp.statusCode);
            throw new IllegalStateException("4399 回调换取凭据失败 (code=" + code + ")");
        }
        JSONObject r = data.getJSONObject("result");
        String uid = r.optString("uid", "");
        String nick = blankTo(blankTo(r.optString("nick", ""), r.optString("username", "")), uid);
        // 多账号模式：仅同一账号重新登录时才沿用旧凭据里的 token，避免把别的账号 token 串过来
        JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.M4399);
        if (prev != null && !uid.equals(prev.optString("uid", ""))) prev = null;
        JSONObject dev = ensureDevice(context, gameKey, config, uid);
        JSONObject cred = new JSONObject();
        cred.put("uid", uid);
        cred.put("state", r.optString("state", ""));
        cred.put("accessToken", blankTo(r.optString("access_token", ""), prev == null ? "" : prev.optString("accessToken", "")));
        cred.put("refreshToken", blankTo(refreshToken, prev == null ? "" : prev.optString("refreshToken", "")));
        cred.put("nick", nick);
        cred.put("udid", dev.optString("UDID", ""));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.M4399, cred);
        return nick;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config)  throws Exception {
        JSONObject stored = ChannelStore.loadCredJson(context, gameKey, ChannelType.M4399);
        if (stored == null) return null;
        final String[] uid = {stored.optString("uid", "")};
        final String[] state = {stored.optString("state", "")};
        if (uid[0].trim().isEmpty() || state[0].trim().isEmpty()) return null;

        String refreshToken = stored.optString("refreshToken", "");
        final String[] accessToken = {stored.optString("accessToken", "")};
        final String[] nick = {blankTo(stored.optString("nick", ""), uid[0])};
        JSONObject dev = ensureDevice(context, gameKey, config, "");
        String udid = blankTo(stored.optString("udid", ""), dev.optString("UDID", ""));
        final String[] diag = {"cached"};

        if (!refreshToken.trim().isEmpty()) {
            try {
                JSONObject r = post4399(REFRESH_API, ensureDevice(context, gameKey, config, uid[0]),
                        mapOf("refresh_token", refreshToken, "source", "4399", "cloud_ext", ""));
                if (isOk(r)) {
                    JSONObject res = r.getJSONObject("result");
                    uid[0] = res.optString("uid", uid[0]);
                    state[0] = res.optString("state", state[0]);
                    accessToken[0] = blankTo(res.optString("access_token", ""), accessToken[0]);
                    nick[0] = blankTo(res.optString("nick", ""), nick[0]);
                    diag[0] = "rt_ok";
                }
            } catch (Throwable ignored) {}
        }
        if ("cached".equals(diag[0])) {
            try {
                JSONObject r = post4399(OAUTH_API, dev,
                        mapOf("state", state[0], "source", "4399", "refresh", "1"));
                if (isOk(r)) {
                    JSONObject res = r.getJSONObject("result");
                    uid[0] = res.optString("uid", uid[0]);
                    state[0] = res.optString("state", state[0]);
                    diag[0] = "state_ok";
                }
            } catch (Throwable ignored) {}
        }

        JSONObject updated = new JSONObject();
        updated.put("uid", uid[0]);
        updated.put("state", state[0]);
        updated.put("accessToken", accessToken[0]);
        updated.put("refreshToken", refreshToken);
        updated.put("nick", nick[0]);
        updated.put("udid", udid);
        updated.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.M4399, updated);

        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("get_access_token", "1");
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");
        return new ChannelSession(ChannelType.M4399,
                ChannelType.M4399.loginChannel, ChannelType.M4399.loginChannel,
                config.sdkVersion, uid[0], state[0], udid, nick[0], extra, diag[0]);
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
