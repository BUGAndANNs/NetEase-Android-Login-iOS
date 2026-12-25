package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.proxy.ProxyLog;

/** 外置 Apple ID（iOS）渠道（上游 v2.2.0 AppleChannelProvider.kt 的 Java 移植）。 */
public final class AppleChannelProvider {

    private static final String UPSTREAM_ORIGIN = "https://service.mkey.163.com";
    private static final String IOS_CV = "i5.19.2";
    private static final String IOS_APP_CHANNEL = "app_store";
    private static final String OPT_FIELDS =
            "nickname,avatar,realname_status,realname_verify_status,mobile_bind_status,"
                    + "mask_related_mobile,related_login_status,detect_is_new_user";

    private AppleChannelProvider() {}

    public static final class AppleDeviceState {
        public final String deviceId;
        public final String udid;

        public AppleDeviceState(String deviceId, String udid) {
            this.deviceId = deviceId;
            this.udid = udid;
        }
    }

    private static String normalizeShortGameId(String gameId) {
        String trimmed = gameId == null ? "" : gameId.trim();
        int dash = trimmed.lastIndexOf('-');
        return (dash >= 0 && dash + 1 < trimmed.length()) ? trimmed.substring(dash + 1) : trimmed;
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    public static AppleDeviceState ensureDevice(Context context, String gameKey, String gameId, String jfGameId)
            throws Exception {
        JSONObject saved = ChannelStore.loadDeviceJson(context, gameKey, "apple");
        String savedDevId = blankTo(saved.optString("deviceId", ""), "");
        String savedUdid = blankTo(saved.optString("udid", ""), "");
        if (!savedDevId.isEmpty() && !savedUdid.isEmpty()) {
            return new AppleDeviceState(savedDevId, savedUdid);
        }

        String udid = UUID.randomUUID().toString().toUpperCase(java.util.Locale.US);
        String mac = ChannelHttp.randomHex(16);
        String uniqueId = ChannelHttp.randomHex(16);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cv", IOS_CV);
        params.put("gv", "1.0.0");
        params.put("sv", "18.0");
        params.put("app_channel", IOS_APP_CHANNEL);
        params.put("app_mode", "2");
        params.put("game_id", gameId);
        params.put("jf_game_id", jfGameId);
        params.put("sc", "0");
        params.put("mac", mac);
        params.put("init_urs_device", "0");
        params.put("unique_id", uniqueId);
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
        ChannelHttp.HttpResp resp = ChannelHttp.request(
                UPSTREAM_ORIGIN + "/mpay/games/" + Uri.encode(gameId) + "/devices",
                "POST", headers, ChannelHttp.encodeForm(params), 15000, 20000);
        if (resp.statusCode < 200 || resp.statusCode > 299) {
            throw new IllegalStateException("初始化网易设备标识失败 (HTTP " + resp.statusCode + ")");
        }
        JSONObject devObj = new JSONObject(resp.body).optJSONObject("device");
        if (devObj == null) {
            throw new IllegalStateException("初始化设备响应缺少 device 字段");
        }
        String deviceId = blankTo(devObj.optString("id", ""), "");
        if (deviceId.isEmpty()) {
            throw new IllegalStateException("初始化设备返回空 device_id");
        }
        JSONObject savedObj = new JSONObject();
        savedObj.put("deviceId", deviceId);
        savedObj.put("udid", udid);
        ChannelStore.saveDeviceJson(context, gameKey, "apple", savedObj);
        return new AppleDeviceState(deviceId, udid);
    }

    public static String buildWebLoginUrl(String gameId, String jfGameId, String deviceId) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cv", IOS_CV);
        params.put("gv", "1.0.0");
        params.put("sv", "18.0");
        params.put("app_channel", IOS_APP_CHANNEL);
        params.put("app_mode", "2");
        params.put("game_id", gameId);
        params.put("jf_game_id", jfGameId);
        params.put("device_id", deviceId);
        params.put("sc", "0");
        params.put("opt_fields", OPT_FIELDS);
        return UPSTREAM_ORIGIN + "/mpay/api/users/login/apple/auth?" + ChannelHttp.encodeForm(params);
    }

    public static String completeWebLogin(Context context, String gameKey, String gameId, String jfGameId,
                                          AppleDeviceState device, String rawUserJson) throws Exception {
        JSONObject root = new JSONObject(rawUserJson.trim());
        JSONObject user = root.optJSONObject("user");
        if (user == null) user = root;
        String uid = blankTo(user.optString("id", ""), "");
        String token = blankTo(user.optString("token", ""), "");
        if (uid.isEmpty() || token.isEmpty()) {
            throw new IllegalStateException("Apple 授权返回缺少账号或会话凭据");
        }
        String nick = pickNick(user, uid);
        JSONObject cred = new JSONObject();
        cred.put("uid", uid);
        cred.put("token", token);
        cred.put("nick", nick);
        cred.put("deviceId", device.deviceId);
        cred.put("udid", device.udid);
        cred.put("gameId", gameId);
        cred.put("jfGameId", jfGameId);
        cred.put("realnameStatus", user.optInt("realname_status", 1));
        cred.put("realnameVerifyStatus", user.optInt("realname_verify_status", 2));
        cred.put("mobileBindStatus", user.optInt("mobile_bind_status", 0));
        cred.put("relatedLoginStatus", user.optInt("related_login_status", 0));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.APPLE, cred);
        return nick;
    }

    private static String pickNick(JSONObject user, String fallback) {
        String nick = blankTo(user.optString("nickname", ""), "");
        if (nick.isEmpty()) nick = blankTo(user.optString("display_username", ""), "");
        if (nick.isEmpty()) nick = blankTo(user.optString("client_username", ""), "");
        return nick.isEmpty() ? fallback : nick;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.APPLE);
        if (cred == null) return null;
        String uid = blankTo(cred.optString("uid", ""), "");
        String token = blankTo(cred.optString("token", ""), "");
        String deviceId = blankTo(cred.optString("deviceId", ""), "");
        String udid = blankTo(cred.optString("udid", ""), "");
        if (uid.isEmpty() || token.isEmpty() || deviceId.isEmpty()) {
            return null;
        }

        String gameId = blankTo(cred.optString("gameId", ""), "");
        if (gameId.isEmpty()) gameId = blankTo(config.get("game_id"), gameKey);
        String jfGameId = blankTo(cred.optString("jfGameId", ""), "");
        if (jfGameId.isEmpty()) {
            jfGameId = blankTo(config.get("jf_game_id"), normalizeShortGameId(gameId));
        }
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
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "NeteaseMobileGame/" + IOS_CV);
        ChannelHttp.HttpResp refreshOutcome = null;
        try {
            refreshOutcome = ChannelHttp.request(refreshUrl, "GET", headers, null, 15000, 20000);
        } catch (IOException ignored) {
        } catch (Throwable ignored) {
        }

        String diag = "cached";
        if (refreshOutcome != null) {
            if (refreshOutcome.statusCode == 401 || refreshOutcome.statusCode == 403) {
                ProxyLog.add("[Apple] 会话已失效 (HTTP " + refreshOutcome.statusCode + ")，请重新登录 Apple ID");
                return null;
            }
            if (refreshOutcome.statusCode >= 200 && refreshOutcome.statusCode <= 299) {
                JSONObject userObj = null;
                try {
                    userObj = new JSONObject(refreshOutcome.body).optJSONObject("user");
                } catch (Throwable ignored) {
                }
                if (userObj != null) {
                    String refreshedToken = blankTo(userObj.optString("token", ""), "");
                    if (!refreshedToken.isEmpty()) token = refreshedToken;
                    String refreshedNick = pickNick(userObj, "");
                    if (!refreshedNick.isEmpty()) nick = refreshedNick;
                    realnameStatus = userObj.optInt("realname_status", realnameStatus);
                    realnameVerifyStatus = userObj.optInt("realname_verify_status", realnameVerifyStatus);
                    mobileBindStatus = userObj.optInt("mobile_bind_status", mobileBindStatus);
                    relatedLoginStatus = userObj.optInt("related_login_status", relatedLoginStatus);
                    cred.put("token", token);
                    cred.put("nick", nick);
                    cred.put("realnameStatus", realnameStatus);
                    cred.put("realnameVerifyStatus", realnameVerifyStatus);
                    cred.put("mobileBindStatus", mobileBindStatus);
                    cred.put("relatedLoginStatus", relatedLoginStatus);
                    cred.put("updatedAt", System.currentTimeMillis());
                    ChannelStore.saveCredJson(context, gameKey, ChannelType.APPLE, cred);
                    diag = "refreshed";
                }
            }
        }

        Map<String, String> extraSauth = new LinkedHashMap<>();
        extraSauth.put("realname_status", String.valueOf(realnameStatus));
        extraSauth.put("realname_verify_status", String.valueOf(realnameVerifyStatus));
        extraSauth.put("mobile_bind_status", String.valueOf(mobileBindStatus));
        extraSauth.put("related_login_status", String.valueOf(relatedLoginStatus));
        return new ChannelSession(ChannelType.APPLE, "netease", IOS_APP_CHANNEL, "5.19.2",
                uid, token, udid.isEmpty() ? deviceId : udid, nick, extraSauth, diag);
    }
}
