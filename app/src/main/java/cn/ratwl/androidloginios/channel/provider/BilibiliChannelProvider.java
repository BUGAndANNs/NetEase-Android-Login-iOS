package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;

/** B 站渠道 Provider（上游 Kotlin BilibiliChannelProvider.kt 的 Java 移植）。 */
public final class BilibiliChannelProvider {

    private BilibiliChannelProvider() {}

    private static final String QR_GEN_URL = "https://wpg-api.biligame.com/api/pcg/qrcode/login/generate";
    private static final String QR_POLL_URL = "https://wpg-api.biligame.com/api/pcg/qrcode/login/status/poll";
    private static final String AUTO_LOGIN_URL = "https://wpg-api.biligame.com/api/pcg/auto.login";

    private static final ConcurrentHashMap<String, String> PENDING_TICKETS = new ConcurrentHashMap<>();

    private static String sign(Map<String, String> params, String appKey) {
        java.util.List<String> keys = new java.util.ArrayList<>(params.keySet());
        java.util.Collections.sort(keys);
        StringBuilder plain = new StringBuilder();
        for (String k : keys) {
            if (k.equals("sign")) continue;
            String v = params.get(k);
            plain.append(v != null ? v : "");
        }
        return ChannelHttp.md5Hex(plain.toString() + appKey);
    }

    public static QrStartResult startQr(String gameKey, ChannelConfig config) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("game_id", config.get("biliGameId"));
        params.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000L));
        params.put("sign", sign(params, config.get("appKey")));

        ChannelHttp.HttpResp resp = ChannelHttp.request(QR_GEN_URL, "POST",
                mapOf("Content-Type", "application/x-www-form-urlencoded"),
                ChannelHttp.encodeForm(params), 15000, 20000);
        JSONObject data = new JSONObject(resp.body);
        String ticket = data.optString("ticket", "");
        int code = data.optInt("code", -1);
        if (code != 0 || ticket.trim().isEmpty()) {
            throw new IllegalStateException("B站二维码生成失败 (code=" + code + ")");
        }
        String redirectUrl = data.optString("redirect_url", "");
        if (redirectUrl.trim().isEmpty()) redirectUrl = "https://game.bilibili.com/sdk/scanH5/";
        String gameBaseId = data.has("game_base_id") && !data.isNull("game_base_id")
                ? String.valueOf(data.opt("game_base_id")) : "";
        char sep = redirectUrl.contains("?") ? '&' : '?';
        String qrContent = redirectUrl + sep + "ticket=" + ChannelHttp.quoteStrict(ticket)
                + "&fromNative=false&id=" + ChannelHttp.quoteStrict(gameBaseId);
        PENDING_TICKETS.put(gameKey, ticket);
        return new QrStartResult(qrContent, null, null, "请使用哔哩哔哩 App 扫码并确认登录");
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) {
        String ticket = PENDING_TICKETS.get(gameKey);
        if (ticket == null) return QrPollResult.expired("请先生成二维码");
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("game_id", config.get("biliGameId"));
            params.put("is_gov_ver", "1");
            params.put("merchant_id", "");
            params.put("ticket", ticket);
            params.put("timestamp", String.valueOf(System.currentTimeMillis() / 1000L));
            params.put("zone_id", "");
            params.put("sign", sign(params, config.get("appKey")));

            ChannelHttp.HttpResp resp = ChannelHttp.request(QR_POLL_URL, "POST",
                    mapOf("Content-Type", "application/x-www-form-urlencoded"),
                    ChannelHttp.encodeForm(params), 15000, 20000);
            JSONObject data;
            try { data = new JSONObject(resp.body); } catch (Throwable t) { data = new JSONObject(); }
            int code = data.optInt("code", -1);
            String accessKey = data.optString("access_key", "");
            String uid = data.optString("uid", "");
            if (code == 0 && !accessKey.trim().isEmpty() && !uid.trim().isEmpty()) {
                PENDING_TICKETS.remove(gameKey);
                String nick = data.optString("uname", "");
                if (nick.trim().isEmpty()) nick = uid;
                JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.BILIBILI);
                String prevUdid = prev == null ? "" : prev.optString("udid", "");
                if (prevUdid.trim().isEmpty()) prevUdid = ChannelHttp.randomHex(32);
                JSONObject cred = new JSONObject();
                cred.put("uid", uid);
                cred.put("accessKey", accessKey);
                cred.put("nick", nick);
                cred.put("expires", data.optLong("expires", System.currentTimeMillis() / 1000L + 30L * 86400L));
                cred.put("udid", prevUdid);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.BILIBILI, cred);
                return QrPollResult.success(nick);
            }
            return QrPollResult.pending("等待哔哩哔哩 App 扫码确认...");
        } catch (Throwable t) {
            return QrPollResult.error(t.getMessage() != null ? t.getMessage() : "轮询失败");
        }
    }

    public static void cancelQr(String gameKey) {
        PENDING_TICKETS.remove(gameKey);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.BILIBILI);
        if (cred == null) return null;
        String uid = cred.optString("uid", "");
        String accessKey = cred.optString("accessKey", "");
        String nick = cred.optString("nick", "");
        if (nick.trim().isEmpty()) nick = uid;
        if (uid.trim().isEmpty() || accessKey.trim().isEmpty()) return null;

        final String[] uidRef = {uid};
        final String[] accessKeyRef = {accessKey};
        final String[] nickRef = {nick};
        final String[] diag = {"cached"};
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("access_key", accessKeyRef[0]);
            params.put("game_id", config.get("biliGameId"));
            params.put("is_gov_ver", "1");
            params.put("sign", sign(params, config.get("appKey")));
            ChannelHttp.HttpResp resp = ChannelHttp.request(
                    AUTO_LOGIN_URL + "?" + ChannelHttp.encodeForm(params), "POST");
            JSONObject data = new JSONObject(resp.body);
            if (data.optInt("code", -1) == 0 && !data.optString("uid", "").trim().isEmpty()) {
                uidRef[0] = data.optString("uid");
                String ak = data.optString("access_key", "");
                if (!ak.trim().isEmpty()) accessKeyRef[0] = ak;
                String un = data.optString("uname", "");
                if (!un.trim().isEmpty()) nickRef[0] = un;
                cred.put("uid", uidRef[0]);
                cred.put("accessKey", accessKeyRef[0]);
                cred.put("nick", nickRef[0]);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.BILIBILI, cred);
                diag[0] = "auto_ok";
            }
        } catch (Throwable ignored) {}

        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("get_access_token", "1");
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");
        String udid = cred.optString("udid", "");
        if (udid.trim().isEmpty()) udid = ChannelHttp.randomHex(32);
        return new ChannelSession(ChannelType.BILIBILI,
                ChannelType.BILIBILI.loginChannel, ChannelType.BILIBILI.loginChannel,
                config.sdkVersion, uidRef[0], accessKeyRef[0], udid, nickRef[0], extra, diag[0]);
    }

    private static Map<String, String> mapOf(String k, String v) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(k, v);
        return m;
    }
}
