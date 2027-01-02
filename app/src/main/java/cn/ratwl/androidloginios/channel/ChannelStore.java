package cn.ratwl.androidloginios.channel;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountEntry;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelAccountSummary;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount;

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
    private static final int MAX_SAVED_QR_ACCOUNTS = 10;

    private static final Map<String, String> QR_CHANNEL_NAME_MAP = new HashMap<>();
    static {
        QR_CHANNEL_NAME_MAP.put("nearme_vivo", "VIVO");
        QR_CHANNEL_NAME_MAP.put("oppo", "OPPO");
        QR_CHANNEL_NAME_MAP.put("huawei", "华为");
        QR_CHANNEL_NAME_MAP.put("honor_sdk", "荣耀");
        QR_CHANNEL_NAME_MAP.put("harmony", "鸿蒙");
        QR_CHANNEL_NAME_MAP.put("xiaomi_app", "小米");
        QR_CHANNEL_NAME_MAP.put("bilibili_sdk", "B站");
        QR_CHANNEL_NAME_MAP.put("uc_platform", "九游");
        QR_CHANNEL_NAME_MAP.put("4399com", "4399");
        QR_CHANNEL_NAME_MAP.put("myapp", "应用宝");
        QR_CHANNEL_NAME_MAP.put("kuaishou_new", "快手");
        QR_CHANNEL_NAME_MAP.put("233leyuan", "233乐园");
        QR_CHANNEL_NAME_MAP.put("360_assistant", "360");
        QR_CHANNEL_NAME_MAP.put("flyme", "魅族");
        QR_CHANNEL_NAME_MAP.put("lenovo_open", "联想");
        QR_CHANNEL_NAME_MAP.put("baidu", "百度");
        QR_CHANNEL_NAME_MAP.put("coolpad_sdk", "酷派");
        QR_CHANNEL_NAME_MAP.put("gionee", "金立");
        QR_CHANNEL_NAME_MAP.put("nubia", "努比亚");
        QR_CHANNEL_NAME_MAP.put("nubia_2", "努比亚");
        QR_CHANNEL_NAME_MAP.put("blackshark_sdk", "黑鲨");
        QR_CHANNEL_NAME_MAP.put("douyin", "抖音");
        QR_CHANNEL_NAME_MAP.put("toutiao_sdk", "头条");
        QR_CHANNEL_NAME_MAP.put("sogou", "搜狗");
        QR_CHANNEL_NAME_MAP.put("guopan", "果盘");
        QR_CHANNEL_NAME_MAP.put("appchina", "应用汇");
        QR_CHANNEL_NAME_MAP.put("dangle", "当乐");
        QR_CHANNEL_NAME_MAP.put("52tt", "TT语音");
        QR_CHANNEL_NAME_MAP.put("taptap", "TapTap");
        QR_CHANNEL_NAME_MAP.put("hykb", "好游快爆");
        QR_CHANNEL_NAME_MAP.put("iaround", "一号玩家");
    }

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

    private static String qrCacheKey(String gameKey) {
        return "qr_cache_" + gameKey;
    }

    private static boolean hasNonEmptyJsonStringValue(JSONObject obj) {
        if (obj == null) return false;
        java.util.Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String key = it.next();
            if (!obj.optString(key, "").trim().isEmpty()) return true;
        }
        return false;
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
                boolean hasIdToken = accountToken != null && !accountToken.optString("idToken", "").trim().isEmpty();
                JSONObject secondary = loginResp == null ? null
                        : loginResp.optJSONObject("secondaryTokenMap");
                return hasIdToken
                        || hasNonEmptyJsonStringValue(secondary)
                        || hasNonEmptyJsonStringValue(cred.optJSONObject("secondaryTokenMap"));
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

    // ── Saved 3rd-Party QR Channel Cache（上游 v2.2.5）──────────────────

    public static String qrChannelDisplayName(String loginChannel) {
        String name = QR_CHANNEL_NAME_MAP.get(loginChannel);
        return name != null ? name : (loginChannel == null ? "" : loginChannel);
    }

    private static List<JSONObject> loadSavedQrEntriesRaw(Context context, String gameKey) {
        List<JSONObject> list = new ArrayList<>();
        String raw = prefs(context).getString(qrCacheKey(gameKey), null);
        if (raw == null) return list;
        JSONArray arr;
        try { arr = new JSONArray(raw); } catch (Throwable t) { return list; }
        HashSet<String> seen = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject entry = arr.optJSONObject(i);
            if (entry == null) continue;
            String id = entry.optString("id", "");
            String ch = entry.optString("loginChannel", "");
            String userRaw = entry.optString("userJson", "");
            if (!id.trim().isEmpty() && !ch.trim().isEmpty() && !userRaw.trim().isEmpty()
                    && seen.add(id)) {
                list.add(entry);
            }
        }
        return list;
    }

    private static void saveQrEntriesRaw(Context context, String gameKey, List<JSONObject> entries) {
        SharedPreferences.Editor ed = prefs(context).edit();
        if (entries.isEmpty()) {
            ed.remove(qrCacheKey(gameKey));
        } else {
            JSONArray arr = new JSONArray();
            for (JSONObject item : entries) arr.put(item);
            ed.putString(qrCacheKey(gameKey), arr.toString());
        }
        ed.apply();
    }

    public static final class SavedQrStoredPayload {
        public final SavedQrChannelAccount account;
        public final JSONObject userObj;
        public final String refreshToken;

        SavedQrStoredPayload(SavedQrChannelAccount account, JSONObject userObj, String refreshToken) {
            this.account = account;
            this.userObj = userObj;
            this.refreshToken = refreshToken == null ? "" : refreshToken;
        }
    }

    private static SavedQrChannelAccount entryToSavedQrAccount(JSONObject entry) {
        long storedExp = entry.optLong("expiresAt", 0L);
        long expiresAt = storedExp;
        if (expiresAt <= 0L) {
            String rawUser = entry.optString("userJson", "");
            if (!rawUser.trim().isEmpty()) {
                try { expiresAt = extractQrJwtExpiresAtMs(new JSONObject(rawUser)); }
                catch (Throwable ignored) { expiresAt = 0L; }
            }
        }
        String refreshToken = entry.optString("refreshToken", "").trim();
        long storedRefExp = entry.optLong("refreshExpiresAt", 0L);
        long refreshExpiresAt;
        if (storedRefExp > 0L) refreshExpiresAt = storedRefExp;
        else if (!refreshToken.isEmpty()) refreshExpiresAt = decodeJwtExpMs(refreshToken);
        else refreshExpiresAt = 0L;
        String displayLabel = entry.optString("displayLabel", "");
        if (displayLabel.trim().isEmpty()) displayLabel = entry.optString("loginChannel", "");
        return new SavedQrChannelAccount(
                entry.optString("id", ""),
                entry.optString("loginChannel", ""),
                entry.optString("uid", ""),
                displayLabel,
                entry.optInt("srcClientType", 1),
                entry.optLong("savedAt", 0L),
                expiresAt,
                refreshExpiresAt,
                !refreshToken.isEmpty(),
                entry.optBoolean("invalidated", false));
    }

    /** 解析 JWT exp（秒或毫秒）为毫秒时间戳；非 JWT 返回 0。 */
    public static long decodeJwtExpMs(String token) {
        String raw = token == null ? "" : token.trim();
        if (raw.isEmpty()) return 0L;
        String[] parts = raw.split("\\.");
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) return 0L;
        byte[] payloadBytes;
        try {
            payloadBytes = Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Throwable t) { return 0L; }
        JSONObject payloadObj;
        try { payloadObj = new JSONObject(new String(payloadBytes, StandardCharsets.UTF_8)); }
        catch (Throwable t) { return 0L; }
        long exp = payloadObj.optLong("exp", 0L);
        if (exp >= 1_600_000_000L && exp <= 4_102_444_800L) return exp * 1000L;
        if (exp >= 1_600_000_000_000L && exp <= 4_102_444_800_000L) return exp;
        return 0L;
    }

    private static JSONObject decodeJsonFlexible(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.startsWith("{")) {
            try { return new JSONObject(trimmed); } catch (Throwable t) { return null; }
        }
        String b64Decoded = null;
        try {
            b64Decoded = new String(Base64.decode(trimmed, Base64.DEFAULT), StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {}
        if (b64Decoded == null) {
            try {
                b64Decoded = new String(Base64.decode(trimmed,
                        Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8).trim();
            } catch (Throwable ignored) {}
        }
        if (b64Decoded == null || !b64Decoded.startsWith("{")) return null;
        try { return new JSONObject(b64Decoded); } catch (Throwable t) { return null; }
    }

    public static JSONObject extractSauthJson(JSONObject userObj) {
        if (userObj == null) return null;
        JSONObject pcExt = userObj.optJSONObject("pc_ext_info");
        if (pcExt == null) return null;
        Object extraRaw = pcExt.opt("extra_unisdk_data");
        JSONObject extraObj = null;
        if (extraRaw instanceof JSONObject) extraObj = (JSONObject) extraRaw;
        else if (extraRaw instanceof String) extraObj = decodeJsonFlexible((String) extraRaw);
        if (extraObj == null) return null;
        Object sauthRaw = extraObj.opt("SAUTH_JSON");
        if (sauthRaw instanceof JSONObject) return (JSONObject) sauthRaw;
        if (sauthRaw instanceof String) return decodeJsonFlexible((String) sauthRaw);
        return null;
    }

    public static JSONObject replaceSauthAccessToken(JSONObject userObj, String newAccessToken) {
        if (newAccessToken == null || newAccessToken.trim().isEmpty() || userObj == null) return null;
        JSONObject copy;
        try { copy = new JSONObject(userObj.toString()); } catch (Throwable t) { return null; }
        JSONObject pcExt = copy.optJSONObject("pc_ext_info");
        if (pcExt == null) return null;
        Object extraRaw = pcExt.opt("extra_unisdk_data");
        boolean extraWasString = extraRaw instanceof String;
        JSONObject extraObj = null;
        if (extraRaw instanceof JSONObject) extraObj = (JSONObject) extraRaw;
        else if (extraRaw instanceof String) extraObj = decodeJsonFlexible((String) extraRaw);
        if (extraObj == null) return null;
        Object sauthRaw = extraObj.opt("SAUTH_JSON");
        boolean sauthWasPlainJsonString = sauthRaw instanceof String
                && ((String) sauthRaw).trim().startsWith("{");
        boolean sauthWasJsonObject = sauthRaw instanceof JSONObject;
        JSONObject sauthObj = null;
        if (sauthRaw instanceof JSONObject) sauthObj = (JSONObject) sauthRaw;
        else if (sauthRaw instanceof String) sauthObj = decodeJsonFlexible((String) sauthRaw);
        if (sauthObj == null) return null;
        try {
            sauthObj.put("access_token", newAccessToken);
            Object encodedSauth;
            if (sauthWasJsonObject) encodedSauth = sauthObj;
            else if (sauthWasPlainJsonString) encodedSauth = sauthObj.toString();
            else encodedSauth = Base64.encodeToString(
                    sauthObj.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            extraObj.put("SAUTH_JSON", encodedSauth);
            pcExt.put("extra_unisdk_data", extraWasString ? extraObj.toString() : extraObj);
            return copy;
        } catch (Throwable t) {
            return null;
        }
    }

    private static long extractQrJwtExpiresAtMs(JSONObject userObj) {
        JSONObject sauthObj = extractSauthJson(userObj);
        if (sauthObj != null) {
            for (String key : new String[]{"access_token", "sessionid", "token"}) {
                long exp = decodeJwtExpMs(sauthObj.optString(key, ""));
                if (exp > 0L) return exp;
            }
        }
        String userToken = userObj.optString("token", "").trim();
        long directExp = decodeJwtExpMs(userToken);
        if (directExp > 0L) return directExp;
        if (!userToken.isEmpty()) {
            try {
                String decodedTok = new String(Base64.decode(userToken, Base64.DEFAULT),
                        StandardCharsets.UTF_8).trim();
                long nestedExp = decodeJwtExpMs(decodedTok);
                if (nestedExp > 0L) return nestedExp;
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    public static List<SavedQrChannelAccount> listSavedQrAccounts(Context context, String gameKey) {
        List<SavedQrChannelAccount> out = new ArrayList<>();
        for (JSONObject entry : loadSavedQrEntriesRaw(context, gameKey)) {
            out.add(entryToSavedQrAccount(entry));
        }
        java.util.Collections.sort(out, new java.util.Comparator<SavedQrChannelAccount>() {
            @Override public int compare(SavedQrChannelAccount a, SavedQrChannelAccount b) {
                return Long.compare(b.savedAt, a.savedAt);
            }
        });
        return out;
    }

    public static SavedQrChannelAccount findSavedQrAccount(Context context, String gameKey, String recordId) {
        if (recordId == null || recordId.trim().isEmpty()) return null;
        for (JSONObject entry : loadSavedQrEntriesRaw(context, gameKey)) {
            if (recordId.equals(entry.optString("id", ""))) return entryToSavedQrAccount(entry);
        }
        return null;
    }

    public static SavedQrStoredPayload loadSavedQrEntry(Context context, String gameKey, String recordId) {
        if (recordId == null || recordId.trim().isEmpty()) return null;
        JSONObject entry = null;
        for (JSONObject candidate : loadSavedQrEntriesRaw(context, gameKey)) {
            if (recordId.equals(candidate.optString("id", ""))) { entry = candidate; break; }
        }
        if (entry == null) return null;
        String rawUser = entry.optString("userJson", "");
        if (rawUser.trim().isEmpty()) return null;
        try {
            JSONObject userObj = new JSONObject(rawUser);
            return new SavedQrStoredPayload(entryToSavedQrAccount(entry), userObj,
                    entry.optString("refreshToken", "").trim());
        } catch (Throwable t) {
            return null;
        }
    }

    public static JSONObject loadSavedQrUserJson(Context context, String gameKey, String recordId) {
        SavedQrStoredPayload payload = loadSavedQrEntry(context, gameKey, recordId);
        return payload == null ? null : payload.userObj;
    }

    public static SavedQrChannelAccount updateSavedQrTokens(Context context, String gameKey, String recordId,
                                                            JSONObject updatedUserObj, String refreshToken) {
        if (recordId == null || recordId.trim().isEmpty()) return null;
        List<JSONObject> list = loadSavedQrEntriesRaw(context, gameKey);
        int idx = -1;
        for (int i = 0; i < list.size(); i++) {
            if (recordId.equals(list.get(i).optString("id", ""))) { idx = i; break; }
        }
        if (idx < 0) return null;
        JSONObject entry = list.get(idx);
        try {
            if (updatedUserObj != null) {
                entry.put("userJson", updatedUserObj.toString());
                long newExp = extractQrJwtExpiresAtMs(updatedUserObj);
                if (newExp > 0L) entry.put("expiresAt", newExp);
            }
            if (refreshToken != null && !refreshToken.trim().isEmpty()) {
                String cleanRt = refreshToken.trim();
                entry.put("refreshToken", cleanRt);
                long rtExp = decodeJwtExpMs(cleanRt);
                if (rtExp > 0L) entry.put("refreshExpiresAt", rtExp);
            }
            entry.put("invalidated", false);
            entry.put("savedAt", System.currentTimeMillis());
        } catch (Throwable ignored) {}
        saveQrEntriesRaw(context, gameKey, list);
        return entryToSavedQrAccount(entry);
    }

    public static SavedQrChannelAccount markSavedQrInvalidated(Context context, String gameKey, String recordId,
                                                              boolean clearRefreshToken, boolean markInvalidated) {
        if (recordId == null || recordId.trim().isEmpty()) return null;
        List<JSONObject> list = loadSavedQrEntriesRaw(context, gameKey);
        int idx = -1;
        for (int i = 0; i < list.size(); i++) {
            if (recordId.equals(list.get(i).optString("id", ""))) { idx = i; break; }
        }
        if (idx < 0) return null;
        JSONObject entry = list.get(idx);
        if (clearRefreshToken) {
            entry.remove("refreshToken");
            entry.remove("refreshExpiresAt");
        }
        if (markInvalidated) {
            try { entry.put("invalidated", true); } catch (Throwable ignored) {}
        }
        saveQrEntriesRaw(context, gameKey, list);
        return entryToSavedQrAccount(entry);
    }

    /** 游戏内扫码成功后缓存第三方渠道凭据（记住账号开启时）。 */
    public static SavedQrChannelAccount saveScannedQrAccount(Context context, String gameKey, JSONObject userObj) {
        if (userObj == null) return null;
        String loginChannel = userObj.optString("login_channel", "").trim();
        String token = userObj.optString("token", "").trim();
        if (loginChannel.isEmpty() || "netease".equals(loginChannel)
                || "external_netease".equals(loginChannel) || token.isEmpty()) {
            return null;
        }
        String uid = userObj.optString("id", "").trim();
        if (uid.isEmpty()) return null;
        String id = loginChannel + ":" + uid;
        String channelName = qrChannelDisplayName(loginChannel);
        String uidTail = uid.length() >= 4 ? "(" + uid.substring(uid.length() - 4) + ")" : "";
        String rawNick = userObj.optString("nickname", "").trim();
        if (rawNick.isEmpty()) rawNick = userObj.optString("display_username", "").trim();
        if (rawNick.isEmpty()) rawNick = userObj.optString("client_username", "").trim();
        boolean genericNick = rawNick.isEmpty() || rawNick.equals(uid)
                || rawNick.equals(loginChannel + "_" + uid)
                || rawNick.equalsIgnoreCase(loginChannel);
        String displayLabel = genericNick ? channelName + "扫码" + uidTail : channelName + " · " + rawNick;
        JSONObject pcExt = userObj.optJSONObject("pc_ext_info");
        int srcClientType = pcExt == null ? 1 : pcExt.optInt("src_client_type", 1);
        long savedAt = System.currentTimeMillis();
        long expiresAt = extractQrJwtExpiresAtMs(userObj);
        JSONObject userCopy;
        try { userCopy = new JSONObject(userObj.toString()); } catch (Throwable t) { return null; }
        JSONObject newEntry = new JSONObject();
        try {
            newEntry.put("id", id);
            newEntry.put("loginChannel", loginChannel);
            newEntry.put("uid", uid);
            newEntry.put("displayLabel", displayLabel);
            newEntry.put("srcClientType", srcClientType);
            newEntry.put("savedAt", savedAt);
            newEntry.put("expiresAt", expiresAt);
            newEntry.put("invalidated", false);
            newEntry.put("userJson", userCopy.toString());
        } catch (Throwable ignored) {}
        List<JSONObject> list = loadSavedQrEntriesRaw(context, gameKey);
        List<JSONObject> kept = new ArrayList<>();
        for (JSONObject e : list) {
            if (!id.equals(e.optString("id", ""))) kept.add(e);
        }
        list = kept;
        list.add(0, newEntry);
        while (list.size() > MAX_SAVED_QR_ACCOUNTS) list.remove(list.size() - 1);
        saveQrEntriesRaw(context, gameKey, list);
        return entryToSavedQrAccount(newEntry);
    }

    public static boolean removeSavedQrAccount(Context context, String gameKey, String recordId) {
        if (recordId == null || recordId.trim().isEmpty()) return false;
        List<JSONObject> list = loadSavedQrEntriesRaw(context, gameKey);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (recordId.equals(list.get(i).optString("id", ""))) {
                list.remove(i);
                removed = true;
            }
        }
        if (!removed) return false;
        saveQrEntriesRaw(context, gameKey, list);
        return true;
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
