package cn.ratwl.androidloginios.channel;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountEntry;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;

/**
 * 渠道凭据 / 配置存储（移植自上游 ChannelStore.kt，多了多账号支持）。
 * 同一个「游戏 × 渠道」可存多个账号：
 * - cred_list_<gameKey>_<channel>：JSON 数组，元素 {"key": 账号标识, "cred": 凭据}
 * - cred_active_<gameKey>_<channel>：当前生效账号的 key
 * - cred_<gameKey>_<channel>：当前账号的旧格式镜像，兼容老数据
 * 账号标识取各渠道的稳定字段（4399/B站 uid、华为/荣耀 userId、VIVO openId、OPPO ssoid、
 * 应用宝 openid、九游 accountId），同账号续期或切小号只更新原条目，新账号才追加。
 */
public final class ChannelStore {

    private ChannelStore() {}

    private static final String PREFS_NAME = "netease_channel_creds";

    private static final class StoredEntry {
        final String key;
        final JSONObject cred;

        StoredEntry(String key, JSONObject cred) {
            this.key = key;
            this.cred = cred;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String credKey(String gameKey, ChannelType channel) {
        return "cred_" + gameKey + "_" + channel.id;
    }

    private static String credListKey(String gameKey, ChannelType channel) {
        return "cred_list_" + gameKey + "_" + channel.id;
    }

    private static String credActiveKey(String gameKey, ChannelType channel) {
        return "cred_active_" + gameKey + "_" + channel.id;
    }

    private static String deviceKey(String gameKey, String group) {
        return "dev_" + gameKey + "_" + group;
    }

    private static String configKey(String packageName, ChannelType channel) {
        return "cfg_" + packageName + "_" + channel.id;
    }

    // ── 多账号读写 ────────────────────────────────────────────────────

    /** 各渠道用于区分账号的稳定标识字段；同标识再次保存视为更新，否则追加新账号。 */
    private static String accountKey(ChannelType channel, JSONObject cred) {
        if (cred == null) return "";
        String key;
        switch (channel) {
            case M4399:
            case BILIBILI:
                key = cred.optString("uid", "");
                break;
            case HUAWEI:
            case HONOR:
                key = cred.optString("userId", "");
                break;
            case VIVO:
                key = cred.optString("openId", "");
                if (key.trim().isEmpty()) key = cred.optString("subOpenId", "");
                break;
            case OPPO: {
                JSONObject loginResp = cred.optJSONObject("loginResp");
                key = loginResp == null ? "" : loginResp.optString("ssoid", "");
                if (key.trim().isEmpty()) key = cred.optString("chosenAccountId", "");
                break;
            }
            case MYAPP:
            case MYAPP_QQ:
                key = cred.optString("openid", "");
                break;
            case UC:
                key = cred.optString("passportKey", "");
                if (key.trim().isEmpty()) key = cred.optString("accountId", "");
                if (key.trim().isEmpty()) key = cred.optString("sid", "");
                break;
            case APPLE:
            case IOS_QQ:
                key = cred.optString("uid", "");
                break;
            default:
                key = firstNonBlank(cred, "uid", "openId", "userId", "openid", "accountId", "subOpenId");
                break;
        }
        return key == null ? "" : key.trim();
    }

    private static List<StoredEntry> readList(Context context, String gameKey, ChannelType channel) {
        List<StoredEntry> out = new ArrayList<>();
        SharedPreferences sp = prefs(context);
        String raw = sp.getString(credListKey(gameKey, channel), null);
        if (raw != null) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    JSONObject cred = item.optJSONObject("cred");
                    if (cred == null) continue;
                    String key = item.optString("key", "");
                    if (key.trim().isEmpty()) key = accountKey(channel, cred);
                    if (key.trim().isEmpty()) key = "default";
                    out.add(new StoredEntry(key.trim(), cred));
                }
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            // 迁移旧版单槽凭据
            String legacy = sp.getString(credKey(gameKey, channel), null);
            if (legacy != null) {
                try {
                    JSONObject cred = new JSONObject(legacy);
                    String key = accountKey(channel, cred);
                    if (key.trim().isEmpty()) key = "default";
                    out.add(new StoredEntry(key.trim(), cred));
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    private static int indexOfKey(List<StoredEntry> entries, String key) {
        if (key == null) return -1;
        for (int i = 0; i < entries.size(); i++) {
            if (key.equals(entries.get(i).key)) return i;
        }
        return -1;
    }

    private static String resolveActiveKey(Context context, String gameKey, ChannelType channel,
                                           List<StoredEntry> entries) {
        if (entries.isEmpty()) return "";
        String active = prefs(context).getString(credActiveKey(gameKey, channel), "");
        if (indexOfKey(entries, active) >= 0) return active;
        return entries.get(0).key;
    }

    private static void writeList(Context context, String gameKey, ChannelType channel,
                                  List<StoredEntry> entries, String activeKey) {
        SharedPreferences.Editor ed = prefs(context).edit();
        if (entries.isEmpty()) {
            ed.remove(credListKey(gameKey, channel));
            ed.remove(credActiveKey(gameKey, channel));
            ed.remove(credKey(gameKey, channel));
            ed.apply();
            return;
        }
        int activeIdx = indexOfKey(entries, activeKey);
        if (activeIdx < 0) activeIdx = 0;
        activeKey = entries.get(activeIdx).key;
        JSONArray arr = new JSONArray();
        try {
            for (StoredEntry e : entries) {
                JSONObject item = new JSONObject();
                item.put("key", e.key);
                item.put("cred", e.cred);
                arr.put(item);
            }
        } catch (Throwable ignored) {
        }
        ed.putString(credListKey(gameKey, channel), arr.toString());
        ed.putString(credActiveKey(gameKey, channel), activeKey);
        ed.putString(credKey(gameKey, channel), entries.get(activeIdx).cred.toString());
        ed.apply();
    }

    public static JSONObject loadCredJson(Context context, String gameKey, ChannelType channel) {
        List<StoredEntry> entries = readList(context, gameKey, channel);
        if (entries.isEmpty()) return null;
        String activeKey = resolveActiveKey(context, gameKey, channel, entries);
        int idx = indexOfKey(entries, activeKey);
        if (idx < 0) idx = 0;
        return entries.get(idx).cred;
    }

    /** 保存凭据：同账号标识则更新原条目，否则追加为新账号，并设为当前生效。 */
    public static void saveCredJson(Context context, String gameKey, ChannelType channel, JSONObject json) {
        if (json == null) return;
        List<StoredEntry> entries = readList(context, gameKey, channel);
        String key = accountKey(channel, json);
        if (key.trim().isEmpty()) key = "default";
        key = key.trim();
        int idx = indexOfKey(entries, key);
        if (idx >= 0) {
            entries.set(idx, new StoredEntry(key, json));
        } else {
            entries.add(new StoredEntry(key, json));
        }
        writeList(context, gameKey, channel, entries, key);
    }

    /** 清空该渠道的全部账号（保留旧接口语义）。 */
    public static void clearCred(Context context, String gameKey, ChannelType channel) {
        writeList(context, gameKey, channel, new ArrayList<StoredEntry>(), "");
    }

    /** 切换当前生效账号；返回是否成功。 */
    public static boolean setActiveAccount(Context context, String gameKey, ChannelType channel, String key) {
        List<StoredEntry> entries = readList(context, gameKey, channel);
        int idx = indexOfKey(entries, key);
        if (idx < 0) return false;
        writeList(context, gameKey, channel, entries, key);
        return true;
    }

    /**
     * 删除单个账号；返回删除后是否仍有剩余账号。
     * 若删除的是当前生效账号，自动切换到剩余的第一个账号。
     */
    public static boolean removeAccount(Context context, String gameKey, ChannelType channel, String key) {
        List<StoredEntry> entries = readList(context, gameKey, channel);
        int idx = indexOfKey(entries, key);
        if (idx >= 0) entries.remove(idx);
        if (entries.isEmpty()) {
            writeList(context, gameKey, channel, entries, "");
            return false;
        }
        String active = resolveActiveKey(context, gameKey, channel, entries);
        writeList(context, gameKey, channel, entries, active);
        return true;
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

    private static boolean isLoggedIn(ChannelType channel, JSONObject cred) {
        if (cred == null) return false;
        switch (channel) {
            case M4399:
                return !cred.optString("uid").isEmpty() && !cred.optString("state").isEmpty();
            case BILIBILI:
                return !cred.optString("uid").isEmpty() && !cred.optString("accessKey").isEmpty();
            case HUAWEI:
                return !cred.optString("serviceToken").isEmpty();
            case HONOR:
                return !cred.optString("serviceToken").isEmpty() || cred.optJSONObject("unionToken") != null;
            case VIVO:
                return !cred.optString("subOpenId").isEmpty() && cred.optJSONObject("cookies") != null;
            case OPPO: {
                JSONObject loginResp = cred.optJSONObject("loginResp");
                JSONObject accountToken = loginResp == null ? null : loginResp.optJSONObject("accountToken");
                return accountToken != null && !accountToken.optString("idToken").isEmpty();
            }
            case MYAPP:
            case MYAPP_QQ:
                return !cred.optString("openid").isEmpty() && !cred.optString("atk").isEmpty();
            case UC:
                return !cred.optString("sid").isEmpty()
                        || !cred.optString("refreshToken").isEmpty()
                        || !cred.optString("serviceTicket").isEmpty();
            case APPLE:
            case IOS_QQ:
                return !cred.optString("uid").isEmpty() && !cred.optString("token").isEmpty();
            default:
                return false;
        }
    }

    public static ChannelAccountSummary summarizeAccount(Context context, String gameKey, ChannelType channel) {
        List<StoredEntry> entries = readList(context, gameKey, channel);
        if (entries.isEmpty()) return new ChannelAccountSummary(channel, false);

        int activeIdx = indexOfKey(entries, resolveActiveKey(context, gameKey, channel, entries));
        if (activeIdx < 0) activeIdx = 0;

        // 构建所有已登录账号条目（按保存顺序）
        List<ChannelAccountEntry> accounts = new ArrayList<>();
        int activePosInList = -1;
        for (int i = 0; i < entries.size(); i++) {
            StoredEntry e = entries.get(i);
            if (!isLoggedIn(channel, e.cred)) continue;
            String uid = firstNonBlank(e.cred,
                    "uid", "subOpenId", "chosenAccountId", "openid", "userId", "accountId", "uuid");
            String nick = e.cred.optString("nick", "").trim();
            if (nick.isEmpty()) nick = uid;
            long updated = e.cred.optLong("updatedAt", 0L);
            accounts.add(new ChannelAccountEntry(e.key, nick, uid, updated));
            if (i == activeIdx) activePosInList = accounts.size() - 1;
        }
        if (accounts.isEmpty()) return new ChannelAccountSummary(channel, false);

        if (activePosInList < 0) {
            // 当前生效的条目失效时回退到第一个有效账号并同步
            String fallbackKey = accounts.get(0).key;
            setActiveAccount(context, gameKey, channel, fallbackKey);
            activeIdx = indexOfKey(entries, fallbackKey);
            if (activeIdx < 0) activeIdx = 0;
            activePosInList = 0;
        }

        JSONObject cred = entries.get(activeIdx).cred;
        String activeKey = accounts.get(activePosInList).key;
        String uid = firstNonBlank(cred,
                "uid", "subOpenId", "chosenAccountId", "openid", "userId", "accountId", "uuid");
        String nick = cred.optString("nick", "").trim();
        if (nick.isEmpty()) nick = uid;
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
            case UC:
                subs = parseSubAccounts(cred.optJSONArray("subAccounts"), "subOpenId", "nickName");
                selectedSubId = cred.optString("accountId");
                break;
            default:
                subs = new ArrayList<>();
                selectedSubId = "";
        }
        return new ChannelAccountSummary(channel, true, nick, uid, updatedAt, subs, selectedSubId,
                accounts, activeKey);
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
