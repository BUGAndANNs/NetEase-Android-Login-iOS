package cn.ratwl.androidloginios.channel;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;

/** 渠道凭据/配置存储（上游 Kotlin ChannelStore.kt 的 Java 移植）。 */
public final class ChannelStore {

    private ChannelStore() {}

    private static final String PREFS_NAME = "netease_channel_creds";

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String credKey(String gameKey, ChannelType channel) {
        return "cred_" + gameKey + "_" + channel.id;
    }

    private static String deviceKey(String gameKey, String group) {
        return "dev_" + gameKey + "_" + group;
    }

    private static String configKey(String packageName, ChannelType channel) {
        return "cfg_" + packageName + "_" + channel.id;
    }

    public static JSONObject loadCredJson(Context context, String gameKey, ChannelType channel) {
        String raw = prefs(context).getString(credKey(gameKey, channel), null);
        if (raw == null) return null;
        try { return new JSONObject(raw); } catch (Throwable t) { return null; }
    }

    public static void saveCredJson(Context context, String gameKey, ChannelType channel, JSONObject json) {
        prefs(context).edit().putString(credKey(gameKey, channel), json.toString()).apply();
    }

    public static void clearCred(Context context, String gameKey, ChannelType channel) {
        prefs(context).edit().remove(credKey(gameKey, channel)).apply();
    }

    public static JSONObject loadDeviceJson(Context context, String gameKey, String group) {
        String raw = prefs(context).getString(deviceKey(gameKey, group), null);
        if (raw != null) {
            try {
                JSONObject obj = new JSONObject(raw);
                if (obj != null) return obj;
            } catch (Throwable ignored) {}
        }
        return new JSONObject();
    }

    public static void saveDeviceJson(Context context, String gameKey, String group, JSONObject json) {
        prefs(context).edit().putString(deviceKey(gameKey, group), json.toString()).apply();
    }

    public static ChannelConfig loadCustomConfig(Context context, String packageName, ChannelType channel) {
        String raw = prefs(context).getString(configKey(packageName, channel), null);
        if (raw == null) return null;
        JSONObject json;
        try { json = new JSONObject(raw); } catch (Throwable t) { return null; }
        return ChannelConfig.fromJson(channel, json, true);
    }

    public static void saveCustomConfig(Context context, String packageName, ChannelConfig config) {
        prefs(context).edit()
                .putString(configKey(packageName, config.channel), config.toJson().toString())
                .apply();
    }

    public static void clearCustomConfig(Context context, String packageName, ChannelType channel) {
        prefs(context).edit().remove(configKey(packageName, channel)).apply();
    }

    public static ChannelAccountSummary summarizeAccount(Context context, String gameKey, ChannelType channel) {
        JSONObject cred = loadCredJson(context, gameKey, channel);
        if (cred == null) return new ChannelAccountSummary(channel, false);

        boolean loggedIn;
        switch (channel) {
            case M4399:
                loggedIn = !cred.optString("uid").isEmpty() && !cred.optString("state").isEmpty();
                break;
            case BILIBILI:
                loggedIn = !cred.optString("uid").isEmpty() && !cred.optString("accessKey").isEmpty();
                break;
            case HUAWEI:
                loggedIn = !cred.optString("serviceToken").isEmpty();
                break;
            case HONOR:
                loggedIn = !cred.optString("serviceToken").isEmpty() || cred.optJSONObject("unionToken") != null;
                break;
            case VIVO:
                loggedIn = !cred.optString("subOpenId").isEmpty() && cred.optJSONObject("cookies") != null;
                break;
            case OPPO: {
                JSONObject loginResp = cred.optJSONObject("loginResp");
                JSONObject accountToken = loginResp == null ? null : loginResp.optJSONObject("accountToken");
                loggedIn = accountToken != null && !accountToken.optString("idToken").isEmpty();
                break;
            }
            case MYAPP:
            case MYAPP_QQ:
                loggedIn = !cred.optString("openid").isEmpty() && !cred.optString("atk").isEmpty();
                break;
            case UC:
                loggedIn = !cred.optString("sid").isEmpty() || !cred.optString("refreshToken").isEmpty();
                break;
            default:
                loggedIn = false;
        }
        if (!loggedIn) return new ChannelAccountSummary(channel, false);

        String uid = firstNonBlank(cred,
                "uid", "subOpenId", "chosenAccountId", "openid", "userId", "accountId", "uuid");
        String nick = cred.optString("nick");
        if (nick.trim().isEmpty()) nick = uid;
        long updatedAt = cred.optLong("updatedAt", 0L);

        List<ChannelSubAccount> subs;
        String selectedSubId;
        switch (channel) {
            case VIVO:
                subs = parseSubAccounts(cred.optJSONArray("subAccounts"), "subOpenId", "nickName");
                selectedSubId = cred.optString("subOpenId");
                break;
            case OPPO:
                subs = parseSubAccounts(cred.optJSONArray("accounts"), "accountId", "label");
                selectedSubId = cred.optString("chosenAccountId");
                break;
            default:
                subs = new ArrayList<>();
                selectedSubId = "";
        }
        return new ChannelAccountSummary(channel, true, nick, uid, updatedAt, subs, selectedSubId);
    }

    private static String firstNonBlank(JSONObject obj, String... keys) {
        for (String key : keys) {
            String v = obj.optString(key, "");
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return "";
    }

    private static List<ChannelSubAccount> parseSubAccounts(JSONArray arr, String idKey, String labelKey) {
        List<ChannelSubAccount> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString(idKey, "");
            if (!id.trim().isEmpty()) {
                String label = item.optString(labelKey, "");
                if (label.trim().isEmpty()) label = "默认帐号";
                list.add(new ChannelSubAccount(id, label));
            }
        }
        return list;
    }
}
