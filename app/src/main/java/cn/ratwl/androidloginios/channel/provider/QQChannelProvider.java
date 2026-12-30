package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpResp;
import cn.ratwl.androidloginios.proxy.ProxyLog;

/** 外置 iOS QQ 渠道（上游 v2.2.2/v2.2.4 QQChannelProvider.kt 的 Java 移植）。 */
public final class QQChannelProvider {

    private QQChannelProvider() {}

    private static final String UPSTREAM_ORIGIN = "https://service.mkey.163.com";
    private static final String IOS_CV = "i5.19.2";
    private static final String IOS_APP_CHANNEL = "app_store";
    private static final String OPT_FIELDS =
            "nickname,avatar,realname_status,realname_verify_status,mobile_bind_status,"
                    + "mask_related_mobile,related_login_status,detect_is_new_user";

    public static final class IosQqDeviceState {
        public final String deviceId;
        public final String udid;

        public IosQqDeviceState(String deviceId, String udid) {
            this.deviceId = deviceId;
            this.udid = udid;
        }
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String normalizeShortGameId(String gameId) {
        String trimmed = gameId == null ? "" : gameId.trim();
        int dash = trimmed.lastIndexOf('-');
        return (dash >= 0 && dash + 1 < trimmed.length()) ? trimmed.substring(dash + 1) : trimmed;
    }

    public static String buildLoginUrl(ChannelConfig config) {
        return "https://openmobile.qq.com/oauth2.0/m_authorize"
                + "?client_id=" + ChannelHttp.quoteStrict(config.get("qq_app_id").trim())
                + "&scope=all&redirect_uri=auth://tauth.qq.com/&style=qr&response_type=token";
    }

    private static String qrSessionKey(String gameKey) { return "ios_qq:" + gameKey; }

    public static QrStartResult startQr(String gameKey, ChannelConfig config) throws Exception {
        return QqPtQrAuthHelper.startQr(qrSessionKey(gameKey), config.get("qq_app_id"),
                "token", buildLoginUrl(config));
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        QqPtQrAuthHelper.PollOutcome outcome = QqPtQrAuthHelper.pollQr(qrSessionKey(gameKey));
        switch (outcome.kind) {
            case "PENDING": return QrPollResult.pending("等待 QQ 授权确认…");
            case "SCANNED": return QrPollResult.scanned("已扫码，请在 QQ 内确认登录…");
            case "EXPIRED": return QrPollResult.expired(outcome.message);
            case "ERROR": return QrPollResult.error(outcome.message);
            case "AUTHORIZED":
                if ("IMPLICIT".equals(outcome.oauth.kind)) {
                    String nick = completeOAuthToken(context, gameKey, config,
                            outcome.oauth.accessToken, outcome.oauth.openid);
                    return QrPollResult.success(blankTo(nick, outcome.callbackNick));
                }
                return QrPollResult.error("QQ 返回了非预期授权码模式，请改用网页登录");
            default: return QrPollResult.error("QQ 扫码状态异常");
        }
    }

    public static void cancelQr(String gameKey) {
        QqPtQrAuthHelper.cancelQr(qrSessionKey(gameKey));
    }

    private static IosQqDeviceState ensureDevice(Context context, String gameKey,
                                                 String gameId, String jfGameId) throws Exception {
        JSONObject saved = ChannelStore.loadDeviceJson(context, gameKey, "ios_qq");
        String savedDevId = blankTo(saved.optString("deviceId", ""), "");
        String savedUdid = blankTo(saved.optString("udid", ""), "");
        String savedGameId = blankTo(saved.optString("gameId", ""), "");
        if (!savedDevId.isEmpty() && !savedUdid.isEmpty()
                && (savedGameId.isEmpty() || savedGameId.equals(gameId))) {
            return new IosQqDeviceState(savedDevId, savedUdid);
        }
        String udid = savedUdid.isEmpty() ? UUID.randomUUID().toString().toUpperCase(Locale.US) : savedUdid;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cv", IOS_CV);
        params.put("gv", "1.0.0");
        params.put("sv", "18.0");
        params.put("app_channel", IOS_APP_CHANNEL);
        params.put("app_mode", "2");
        params.put("game_id", gameId);
        params.put("jf_game_id", jfGameId);
        params.put("sc", "0");
        params.put("mac", ChannelHttp.randomHex(16));
        params.put("init_urs_device", "0");
        params.put("unique_id", ChannelHttp.randomHex(16));
        params.put("device_name", "iPhone");
        params.put("device_type", "iPhone15,2");
        params.put("device_model", "iPhone15,2");
        params.put("resolution", "1179*2556");
        params.put("system_name", "iOS");
        params.put("system_version", "18.0");
        params.put("udid", udid);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("User-Agent", "NeteaseMobileGame/" + IOS_CV);
        HttpResp resp = ChannelHttp.request(
                UPSTREAM_ORIGIN + "/mpay/games/" + Uri.encode(gameId) + "/devices",
                "POST", headers, ChannelHttp.encodeForm(params), 15000, 20000);
        if (resp.statusCode < 200 || resp.statusCode > 299) {
            throw new IllegalStateException("初始化网易设备标识失败 (HTTP " + resp.statusCode + ")");
        }
        JSONObject devObj = new JSONObject(resp.body).optJSONObject("device");
        if (devObj == null) throw new IllegalStateException("初始化设备响应缺少 device 字段");
        String deviceId = blankTo(devObj.optString("id", ""), "");
        if (deviceId.isEmpty()) throw new IllegalStateException("初始化设备返回空 device_id");
        ChannelStore.saveDeviceJson(context, gameKey, "ios_qq",
                new JSONObject().put("deviceId", deviceId).put("udid", udid).put("gameId", gameId));
        return new IosQqDeviceState(deviceId, udid);
    }

    private static String fetchOpenId(String accessToken) throws Exception {
        HttpResp resp = ChannelHttp.request(
                "https://graph.qq.com/oauth2.0/me?access_token=" + ChannelHttp.quoteStrict(accessToken));
        if (resp.statusCode < 200 || resp.statusCode > 299) {
            throw new IllegalStateException("获取 QQ OpenID 失败 (HTTP " + resp.statusCode + ")");
        }
        String body = resp.body.trim();
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start < 0 || end <= start) throw new IllegalStateException("QQ OpenID 响应格式异常");
        JSONObject obj = new JSONObject(body.substring(start, end + 1));
        if (obj.has("error")) {
            throw new IllegalStateException("QQ 授权校验失败: "
                    + blankTo(obj.optString("error_description", ""), obj.optString("error", "")));
        }
        String openid = blankTo(obj.optString("openid", ""), "");
        if (openid.isEmpty()) throw new IllegalStateException("QQ 未返回有效 openid");
        return openid;
    }

    private static String fetchQqNickname(String qqAppId, String openid, String accessToken) {
        try {
            HttpResp resp = ChannelHttp.request(
                    "https://graph.qq.com/user/get_user_info"
                            + "?access_token=" + ChannelHttp.quoteStrict(accessToken)
                            + "&oauth_consumer_key=" + ChannelHttp.quoteStrict(qqAppId)
                            + "&openid=" + ChannelHttp.quoteStrict(openid));
            return new JSONObject(resp.body).optString("nickname", "").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static JSONObject loginMpayQq(String gameId, String jfGameId, String deviceId,
                                          String openid, String accessToken) throws Exception {
        String un = ChannelHttp.md5Hex(openid);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cv", IOS_CV);
        params.put("gv", "1.0.0");
        params.put("sv", "18.0");
        params.put("app_channel", IOS_APP_CHANNEL);
        params.put("app_mode", "2");
        params.put("game_id", gameId);
        params.put("jf_game_id", jfGameId);
        params.put("device_id", deviceId);
        params.put("ext_user_id", openid);
        params.put("ext_access_token", accessToken);
        params.put("opt_fields", OPT_FIELDS);
        params.put("sc", "0");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("User-Agent", "NeteaseMobileGame/" + IOS_CV);
        HttpResp resp = ChannelHttp.request(
                UPSTREAM_ORIGIN + "/mpay/api/users/login/qq?un=" + ChannelHttp.quoteStrict(un),
                "POST", headers, ChannelHttp.encodeForm(params), 15000, 20000);
        JSONObject root = null;
        try { root = new JSONObject(resp.body.trim()); } catch (Throwable ignored) {}
        if (resp.statusCode < 200 || resp.statusCode > 299 || root == null) {
            int code = root == null ? resp.statusCode : root.optInt("code", resp.statusCode);
            String reason = root == null ? "" : blankTo(root.optString("reason", ""), "HTTP " + resp.statusCode);
            throw new IllegalStateException("iOS QQ 登录失败: " + reason + " (code=" + code + ")");
        }
        JSONObject user = root.optJSONObject("user");
        if (user == null) throw new IllegalStateException("iOS QQ 登录响应缺少 user 字段");
        if (blankTo(user.optString("id", ""), "").isEmpty()
                || blankTo(user.optString("token", ""), "").isEmpty()) {
            throw new IllegalStateException("iOS QQ 登录返回缺少账号或会话凭据");
        }
        return user;
    }

    public static String completeOAuthToken(Context context, String gameKey, ChannelConfig config,
                                            String accessToken, String openidHint) throws Exception {
        String atk = accessToken.trim();
        if (atk.isEmpty()) throw new IllegalStateException("QQ 授权未返回 access_token");
        String qqAppId = config.get("qq_app_id").trim();
        if (qqAppId.isEmpty()) throw new IllegalStateException("缺少 iOS QQ AppID 配置");
        String gameId = blankTo(config.get("game_id").trim(), gameKey);
        String jfGameId = blankTo(config.get("jf_game_id").trim(), normalizeShortGameId(gameId));
        String openid = !blankTo(openidHint, "").isEmpty() ? openidHint.trim() : fetchOpenId(atk);
        IosQqDeviceState device = ensureDevice(context, gameKey, gameId, jfGameId);
        JSONObject user = loginMpayQq(gameId, jfGameId, device.deviceId, openid, atk);
        String uid = blankTo(user.optString("id", ""), "");
        String token = blankTo(user.optString("token", ""), "");
        String qqNick = fetchQqNickname(qqAppId, openid, atk);
        String nick = blankTo(blankTo(blankTo(blankTo(user.optString("nickname", ""), qqNick),
                user.optString("display_username", "")), user.optString("client_username", "")), uid);
        JSONObject cred = new JSONObject();
        cred.put("uid", uid);
        cred.put("token", token);
        cred.put("nick", nick);
        cred.put("deviceId", device.deviceId);
        cred.put("udid", device.udid);
        cred.put("gameId", gameId);
        cred.put("jfGameId", jfGameId);
        cred.put("qqOpenId", openid);
        cred.put("qqAccessToken", atk);
        cred.put("realnameStatus", user.optInt("realname_status", 1));
        cred.put("realnameVerifyStatus", user.optInt("realname_verify_status", 2));
        cred.put("mobileBindStatus", user.optInt("mobile_bind_status", 0));
        cred.put("relatedLoginStatus", user.optInt("related_login_status", 0));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.IOS_QQ, cred);
        return nick;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config)
            throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.IOS_QQ);
        if (cred == null) return null;
        String uid = blankTo(cred.optString("uid", ""), "");
        String token = blankTo(cred.optString("token", ""), "");
        String deviceId = blankTo(cred.optString("deviceId", ""), "");
        String udid = blankTo(cred.optString("udid", ""), "");
        if (uid.isEmpty() || token.isEmpty() || deviceId.isEmpty()) return null;

        String gameId = blankTo(blankTo(cred.optString("gameId", ""), config.get("game_id")), gameKey);
        String jfGameId = blankTo(blankTo(cred.optString("jfGameId", ""), config.get("jf_game_id")),
                normalizeShortGameId(gameId));
        String nick = blankTo(cred.optString("nick", ""), uid);
        int realnameStatus = cred.optInt("realnameStatus", 1);
        int realnameVerifyStatus = cred.optInt("realnameVerifyStatus", 2);
        int mobileBindStatus = cred.optInt("mobileBindStatus", 0);
        int relatedLoginStatus = cred.optInt("relatedLoginStatus", 0);

        Map<String, String> refreshParams = new LinkedHashMap<>();
        refreshParams.put("token", token);
        refreshParams.put("verify_status", "0");
        refreshParams.put("login_for", "1");
        refreshParams.put("opt_fields", OPT_FIELDS);
        refreshParams.put("cv", IOS_CV);
        refreshParams.put("gv", "1.0.0");
        refreshParams.put("sv", "18.0");
        refreshParams.put("app_channel", IOS_APP_CHANNEL);
        refreshParams.put("app_mode", "2");
        refreshParams.put("jf_game_id", jfGameId);
        refreshParams.put("sc", "0");
        String refreshUrl = UPSTREAM_ORIGIN + "/mpay/games/" + Uri.encode(gameId)
                + "/devices/" + Uri.encode(deviceId) + "/users/" + Uri.encode(uid)
                + "?" + ChannelHttp.encodeForm(refreshParams);
        HttpResp refreshOutcome = null;
        try {
            refreshOutcome = ChannelHttp.request(refreshUrl, "GET",
                    mapOf("User-Agent", "NeteaseMobileGame/" + IOS_CV), null, 15000, 20000);
        } catch (Throwable ignored) {}
        String diag = "cached";
        if (refreshOutcome != null) {
            if (refreshOutcome.statusCode == 401 || refreshOutcome.statusCode == 403) {
                String savedOpenId = blankTo(cred.optString("qqOpenId", ""), "");
                String savedAtk = blankTo(cred.optString("qqAccessToken", ""), "");
                JSONObject reloginUser = null;
                if (!savedOpenId.isEmpty() && !savedAtk.isEmpty()) {
                    try { reloginUser = loginMpayQq(gameId, jfGameId, deviceId, savedOpenId, savedAtk); }
                    catch (Throwable ignored) {}
                }
                if (reloginUser == null) {
                    ProxyLog.add("[iOS QQ] 会话已失效 (HTTP " + refreshOutcome.statusCode + ")，请重新登录 iOS QQ");
                    return null;
                }
                String newToken = blankTo(reloginUser.optString("token", ""), "");
                if (newToken.isEmpty()) {
                    ProxyLog.add("[iOS QQ] 会话续签返回空凭据，请重新登录 iOS QQ");
                    return null;
                }
                token = newToken;
                applyUserFields(reloginUser, cred);
                nick = cred.optString("nick", nick);
                realnameStatus = cred.optInt("realnameStatus", realnameStatus);
                realnameVerifyStatus = cred.optInt("realnameVerifyStatus", realnameVerifyStatus);
                mobileBindStatus = cred.optInt("mobileBindStatus", mobileBindStatus);
                relatedLoginStatus = cred.optInt("relatedLoginStatus", relatedLoginStatus);
                cred.put("token", token);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.IOS_QQ, cred);
                diag = "reauth_qq";
            } else if (refreshOutcome.statusCode >= 200 && refreshOutcome.statusCode <= 299) {
                JSONObject userObj = null;
                try { userObj = new JSONObject(refreshOutcome.body).optJSONObject("user"); } catch (Throwable ignored) {}
                if (userObj != null) {
                    applyUserFields(userObj, cred);
                    String refreshedToken = blankTo(userObj.optString("token", ""), "");
                    if (!refreshedToken.isEmpty()) {
                        token = refreshedToken;
                        cred.put("token", token);
                    }
                    nick = cred.optString("nick", nick);
                    realnameStatus = cred.optInt("realnameStatus", realnameStatus);
                    realnameVerifyStatus = cred.optInt("realnameVerifyStatus", realnameVerifyStatus);
                    mobileBindStatus = cred.optInt("mobileBindStatus", mobileBindStatus);
                    relatedLoginStatus = cred.optInt("relatedLoginStatus", relatedLoginStatus);
                    cred.put("updatedAt", System.currentTimeMillis());
                    ChannelStore.saveCredJson(context, gameKey, ChannelType.IOS_QQ, cred);
                    diag = "refreshed";
                }
            }
        }
        Map<String, String> extra = mapOf(
                "realname_status", String.valueOf(realnameStatus),
                "realname_verify_status", String.valueOf(realnameVerifyStatus),
                "mobile_bind_status", String.valueOf(mobileBindStatus),
                "related_login_status", String.valueOf(relatedLoginStatus));
        return new ChannelSession(ChannelType.IOS_QQ, "netease", IOS_APP_CHANNEL, "5.19.2",
                uid, token, udid.isEmpty() ? deviceId : udid, nick, extra, diag);
    }

    private static void applyUserFields(JSONObject user, JSONObject cred) throws Exception {
        String refreshedNick = blankTo(blankTo(blankTo(user.optString("nickname", ""),
                user.optString("display_username", "")), user.optString("client_username", "")), "");
        if (!refreshedNick.isEmpty()) cred.put("nick", refreshedNick);
        if (user.has("realname_status")) cred.put("realnameStatus", user.optInt("realname_status", 1));
        if (user.has("realname_verify_status")) cred.put("realnameVerifyStatus", user.optInt("realname_verify_status", 2));
        if (user.has("mobile_bind_status")) cred.put("mobileBindStatus", user.optInt("mobile_bind_status", 0));
        if (user.has("related_login_status")) cred.put("relatedLoginStatus", user.optInt("related_login_status", 0));
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
