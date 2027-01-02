package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.SmsSendResult;
import cn.ratwl.androidloginios.channel.ChannelModels.UcAccountChoice;
import cn.ratwl.androidloginios.channel.ChannelModels.UcLoginResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.proxy.ProxyLog;

/** 九游 / UC 渠道 Provider（上游 Kotlin UcChannelProvider.kt 的 Java 移植）。 */
public final class UcChannelProvider {

    private UcChannelProvider() {}

    private static final String APP_ID = "17";
    private static final String CLIENT_SDK_VER = "9.8.1.4";
    private static final int INIT_RSA_VER = 1;
    private static final String INIT_RSA_PUB_KEY_B64 =
            "MFwwDQYJKoZIhvcNAQEBBQADSwAwSAJBAKjnX9Dkb4gVT2PbXg9QLPUS" +
                    "moOQndKra4wfGwub16R/zjdqLJgDo6DisetD4diIw/1gjdSU+6nCEaiK" +
                    "+5a9F/8CAwEAAQ==";
    private static final String DEFAULT_HOST = "sdk.9game.cn";
    private static final String ACCOUNT_HOST = "sdk-account.9game.cn";
    private static final String RECHECK_CALLBACK_URL = "http://mikasa.ackerman/login/onRecheckSuccess";
    private static final Pattern RECHECK_CALLBACK_REGEX = Pattern.compile(
            "^https?://mikasa\\.ackerman/login/onRecheckSuccess(?:[?#].*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REDIRECT_URI_PARAM_REGEX = Pattern.compile(
            "([?&])redirect_uri=[^&#]*", Pattern.CASE_INSENSITIVE);

    private static final Map<String, String> HOST_MAP = new LinkedHashMap<String, String>();

    static {
        HOST_MAP.put("unifiedAccount.sendSmsCode", ACCOUNT_HOST);
        HOST_MAP.put("unifiedAccount.loginBySmsCode", ACCOUNT_HOST);
    }

    private static boolean isBlank(String v) {
        return v == null || v.trim().isEmpty();
    }

    private static boolean isNotBlank(String v) {
        return !isBlank(v);
    }

    private static boolean isNullOrBlank(String v) {
        return v == null || v.trim().isEmpty();
    }

    private static String blankTo(String v, String def) {
        return isBlank(v) ? def : v;
    }

    private static String trimToEmpty(String v) {
        return v == null ? "" : v.trim();
    }

    private static Integer toIntOrNull(String v) {
        if (v == null) return null;
        try {
            return Integer.valueOf(v);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String md5Upper(String s) {
        String target = (s == null || s.isEmpty()) ? "ffffffffffffffff" : s;
        return ChannelHttp.md5Hex(target).toUpperCase(Locale.US);
    }

    private static String stateCodeText(JSONObject st) {
        return st == null ? "null" : String.valueOf(st.optInt("code", -1));
    }

    private static String safeMsg(JSONObject st) {
        return st == null ? "" : st.optString("msg");
    }

    private static JSONObject ensureDevice(Context context, String gameKey)  throws Exception {
        JSONObject prev = ChannelStore.loadDeviceJson(context, gameKey, "uc");
        if (isNotBlank(prev.optString("androidId"))
                && isNotBlank(prev.optString("utdid"))
                && isNotBlank(prev.optString("csid"))) {
            return prev;
        }
        JSONObject dev = new JSONObject();
        dev.put("androidId", blankTo(prev.optString("androidId"), ChannelHttp.randomHex(16)));
        dev.put("utdid", blankTo(prev.optString("utdid"), ChannelHttp.randomHex(24)));
        dev.put("csid", blankTo(prev.optString("csid"), UUID.randomUUID().toString()));
        dev.put("firstInstallTime", prev.optLong("firstInstallTime", System.currentTimeMillis()));
        dev.put("rsaVer", prev.optInt("rsaVer", INIT_RSA_VER));
        dev.put("rsaPubKeyB64", blankTo(prev.optString("rsaPubKeyB64"), INIT_RSA_PUB_KEY_B64));
        dev.put("werewolf", prev.optString("werewolf"));
        dev.put("si", prev.optString("si"));
        ChannelStore.saveDeviceJson(context, gameKey, "uc", dev);
        return dev;
    }

    private static JSONObject buildClientData(JSONObject dev)  throws Exception {
        String mikasa = md5Upper("");
        String sola = md5Upper("");
        String ackerman = md5Upper(dev.optString("androidId"));
        String kaisa = md5Upper(dev.optString("csid"));
        String uya = md5Upper(dev.optString("utdid"));

        List<String> parts = new ArrayList<String>();
        parts.add("werewolf:" + dev.optString("werewolf"));
        parts.add("orient:L");
        parts.add("sola:" + sola);
        parts.add("csid:" + dev.optString("csid"));
        parts.add("netType:-2");
        parts.add("bssid:02:00:00:00:00:00");
        parts.add("utdid:" + dev.optString("utdid"));
        parts.add("net_id:-1");
        parts.add("imsi:");
        parts.add("osId:" + dev.optString("androidId"));
        parts.add("resY:1080");
        parts.add("resX:1920");
        parts.add("ssid:<unknown ssid>");
        parts.add("mac:");
        parts.add("kaisa:" + kaisa);
        parts.add("ackerman:" + ackerman);
        parts.add("imei:");
        parts.add("mikasa:" + mikasa);
        parts.add("model:Pixel 6");
        parts.add("mobi:");
        parts.add("net:wifi");
        parts.add("uya:" + uya);
        parts.add("oaId:null");

        StringBuilder exBuilder = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) exBuilder.append('|');
            exBuilder.append(parts.get(i));
        }

        JSONObject client = new JSONObject();
        client.put("ex", exBuilder.toString());
        client.put("fr", "API Level-33 - Google Pixel 6-13");
        client.put("os", "android");
        client.put("si", dev.optString("si"));
        client.put("ve", CLIENT_SDK_VER);
        client.put("mve", CLIENT_SDK_VER);
        client.put("appId", APP_ID);
        client.put("apiLevel", 33);
        client.put("ssid", "<unknown ssid>");
        return client;
    }

    private static JSONObject buildGameData(ChannelConfig config, JSONObject dev)  throws Exception {
        JSONObject game = new JSONObject();
        game.put("cpId", 0);
        game.put("gameId", config.getInt("ucGameId", 0));
        game.put("channelId", "");
        game.put("serverId", 0);
        game.put("serverName", "");
        game.put("roleId", "");
        game.put("roleName", "");
        game.put("roleLevel", "");
        game.put("zoneId", "");
        game.put("zoneName", "");
        game.put("apkChannelId", "");
        game.put("versionCode", config.getInt("versionCode", 100));
        game.put("versionName", config.get("versionName", "1.0.0"));
        game.put("brandId", "JY");
        game.put("firstInstallTime", dev.optLong("firstInstallTime", System.currentTimeMillis()));
        game.put("packType", "net");
        game.put("sign", "");
        game.put("runtimeType", "");
        return game;
    }

    private static JSONObject callApi(ChannelConfig config, JSONObject dev, String service, JSONObject data)
            throws Exception {
        String pubB64 = blankTo(dev.optString("rsaPubKeyB64"), INIT_RSA_PUB_KEY_B64);
        byte[] aesKey = ChannelHttp.randomBytes(16);
        byte[] aesIv = ChannelHttp.randomBytes(16);

        JSONObject body = new JSONObject();
        body.put("id", System.currentTimeMillis());
        body.put("service", service);
        body.put("data", data);
        body.put("game", buildGameData(config, dev));
        body.put("client", buildClientData(dev));

        byte[] plainBytes = body.toString().getBytes(StandardCharsets.UTF_8);
        JSONObject encPayload = new JSONObject();
        encPayload.put("k", Base64.encodeToString(ChannelHttp.rsaPkcs1v15Encrypt(aesKey, pubB64), Base64.NO_WRAP));
        encPayload.put("i", Base64.encodeToString(ChannelHttp.rsaPkcs1v15Encrypt(aesIv, pubB64), Base64.NO_WRAP));
        encPayload.put("d", Base64.encodeToString(ChannelHttp.aes128CbcEncrypt(plainBytes, aesKey, aesIv), Base64.NO_WRAP));
        encPayload.put("v", dev.optInt("rsaVer", INIT_RSA_VER));

        String host = HOST_MAP.get(service);
        if (host == null) host = service.startsWith("unifiedAccount.") ? ACCOUNT_HOST : DEFAULT_HOST;
        // UC SDK API requires plain HTTP (HTTPS resets connection)
        String url = "http://" + host + "/ng/client/" + service + "?ver=0&df=adat&os=android";

        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("User-Agent", "okhttp/${project.version}");
        headers.put("Host", host);

        ChannelHttp.HttpResp resp = ChannelHttp.request(
                url, "POST", headers, encPayload.toString(), 15000, 20000);

        JSONObject rawJson;
        try {
            rawJson = new JSONObject(resp.body);
        } catch (Throwable t) {
            rawJson = new JSONObject();
        }
        int code = rawJson.optInt("c", -1);
        String encD = rawJson.optString("d");
        if (isBlank(encD)) {
            return new JSONObject()
                    .put("code", code)
                    .put("state", new JSONObject());
        }
        byte[] decBytes = ChannelHttp.aes128CbcDecrypt(
                Base64.decode(encD, Base64.DEFAULT), aesKey, aesIv);
        JSONObject result = new JSONObject(new String(decBytes, StandardCharsets.UTF_8));
        result.put("code", code);
        return result;
    }

    private static JSONObject initConfig(Context context, String gameKey, ChannelConfig config, boolean force)
            throws Exception {
        JSONObject dev = ensureDevice(context, gameKey);
        if (!force && isNotBlank(dev.optString("si"))) return dev;

        try {
            JSONObject skRes = callApi(config, dev, "system.getSecurityKey", new JSONObject());
            JSONObject state = skRes.optJSONObject("state");
            JSONObject data = skRes.optJSONObject("data");
            if (state != null && state.optInt("code", -1) == 1 && data != null) {
                String secKey = data.optString("securityKey");
                int bar = secKey.indexOf('|');
                if (bar > 0) {
                    Integer ver = toIntOrNull(secKey.substring(0, bar));
                    String b64 = secKey.substring(bar + 1);
                    if (ver != null && isNotBlank(b64)) {
                        // Validate key before saving
                        ChannelHttp.rsaPkcs1v15Encrypt(new byte[16], b64);
                        dev.put("rsaVer", ver.intValue());
                        dev.put("rsaPubKeyB64", b64);
                    }
                }
                String wf = blankTo(data.optString("device"), data.optString("crcCode"));
                if (isNotBlank(wf)) dev.put("werewolf", wf);
            }
        } catch (Throwable ignored) {}

        JSONObject siRes = callApi(config, dev, "si.apply", new JSONObject());
        JSONObject siState = siRes.optJSONObject("state");
        JSONObject siData = siRes.optJSONObject("data");
        if (siState != null && siState.optInt("code", -1) == 1 && siData != null) {
            String si = siData.optString("si");
            if (isNotBlank(si)) dev.put("si", si);
        }
        ChannelStore.saveDeviceJson(context, gameKey, "uc", dev);
        return dev;
    }

    /** 会话失效时自动重置 RSA 密钥与 si 重试，对齐上游 v2.2.2 九游续期修复。 */
    private static final class ApiOutcome {
        final JSONObject res;
        final JSONObject dev;

        ApiOutcome(JSONObject res, JSONObject dev) {
            this.res = res;
            this.dev = dev;
        }
    }

    private static ApiOutcome callApiWithSessionRetry(Context context, String gameKey, ChannelConfig config,
                                                      String service, JSONObject reqData) throws Exception {
        JSONObject dev = initConfig(context, gameKey, config, false);
        JSONObject first = null;
        try { first = callApi(config, dev, service, reqData); } catch (Throwable ignored) {}
        JSONObject firstState = first == null ? null : first.optJSONObject("state");
        if (firstState != null && firstState.optInt("code", -1) == 1) {
            return new ApiOutcome(first, dev);
        }
        if (isNotBlank(dev.optString("si"))) {
            dev.put("rsaVer", INIT_RSA_VER);
            dev.put("rsaPubKeyB64", INIT_RSA_PUB_KEY_B64);
            dev.put("si", "");
            JSONObject reinit = initConfig(context, gameKey, config, true);
            return new ApiOutcome(callApi(config, reinit, service, reqData), reinit);
        }
        return new ApiOutcome(first != null ? first : callApi(config, dev, service, reqData), dev);
    }

    private static String optCleanString(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        String value = obj.optString(key, "").trim();
        return value.equalsIgnoreCase("null") ? "" : value;
    }

    private static String formatAidLabel(JSONObject a, int idx) {
        if (a == null) return "小号 " + (idx + 1);
        String rem = optCleanString(a, "accountRemark");
        String desc = optCleanString(a, "description");
        String sub = optCleanString(a, "subDescription");
        String alias = optCleanString(a, "accountAlias");
        String rolePart = "";
        String roleInfoRaw = optCleanString(a, "accountRoleInfo");
        if (roleInfoRaw.startsWith("{")) {
            try {
                JSONObject ri = new JSONObject(roleInfoRaw);
                List<String> rParts = new ArrayList<>();
                String zoneName = optCleanString(ri, "zoneName");
                String roleName = optCleanString(ri, "roleName");
                String roleLevel = optCleanString(ri, "roleLevel");
                if (!zoneName.isEmpty()) rParts.add(zoneName);
                if (!roleName.isEmpty()) rParts.add(roleName);
                if (!roleLevel.isEmpty()) rParts.add("Lv." + roleLevel);
                if (!rParts.isEmpty()) rolePart = join(" ", rParts);
            } catch (Throwable ignored) {}
        }
        List<String> parts = new ArrayList<>();
        for (String p : new String[] { rem, desc, sub, rolePart, alias }) {
            if (!p.isEmpty() && !parts.contains(p)) parts.add(p);
        }
        if (parts.isEmpty()) {
            String aid = optCleanString(a, "accountId");
            return aid.isEmpty() ? ("小号 " + (idx + 1)) : aid;
        }
        return join(" · ", parts.subList(0, Math.min(2, parts.size())));
    }

    private static String join(String sep, List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    private static JSONArray normalizeAidList(List<JSONObject> rawList) {
        JSONArray out = new JSONArray();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (JSONObject a : rawList) {
            String id = optCleanString(a, "accountId");
            if (id.isEmpty() || !seen.add(id)) continue;
            JSONObject item = new JSONObject();
            try {
                item.put("subOpenId", id);
                item.put("nickName", formatAidLabel(a, out.length()));
            } catch (Throwable ignored) {}
            out.put(item);
        }
        return out;
    }

    private static List<JSONObject> jsonArrayToObjects(JSONArray arr) {
        List<JSONObject> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item != null) out.add(item);
        }
        return out;
    }

    private static String findSubLabel(JSONArray subAccounts, String accountId) {
        if (subAccounts == null || isBlank(accountId)) return "";
        for (int i = 0; i < subAccounts.length(); i++) {
            JSONObject item = subAccounts.optJSONObject(i);
            if (item != null && optCleanString(item, "subOpenId").equals(accountId)) {
                return optCleanString(item, "nickName");
            }
        }
        return "";
    }

    /** 分页拉取九游全部小号（loginAccountSwitch + pageQueryGameAccount）。 */
    private static JSONArray fetchAllSubAccounts(ChannelConfig config, JSONObject dev,
                                                  String serviceTicket, JSONArray initialList,
                                                  int initialTotal) {
        String st = serviceTicket.trim();
        List<JSONObject> allRaw = jsonArrayToObjects(initialList);
        int total = initialTotal;
        if (st.isEmpty() || st.equalsIgnoreCase("null")) return normalizeAidList(allRaw);

        if (allRaw.isEmpty()) {
            try {
                JSONObject r1 = callApi(config, dev, "unifiedAccount.loginAccountSwitch",
                        new JSONObject().put("serviceTicket", st));
                JSONObject s1 = r1.optJSONObject("state");
                if (s1 != null && s1.optInt("code", -1) == 1) {
                    JSONObject d = r1.optJSONObject("data");
                    if (d != null) {
                        allRaw.addAll(jsonArrayToObjects(d.optJSONArray("accountList")));
                        total = d.optInt("totalCount", allRaw.size());
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (allRaw.size() <= 1) {
            try {
                JSONObject rp1 = callApi(config, dev, "unifiedAccount.pageQueryGameAccount",
                        new JSONObject().put("serviceTicket", st).put("page", 1).put("size", 10));
                JSONObject s1 = rp1.optJSONObject("state");
                if (s1 != null && s1.optInt("code", -1) == 1) {
                    JSONObject d = rp1.optJSONObject("data");
                    if (d != null) {
                        allRaw.addAll(jsonArrayToObjects(d.optJSONArray("accountList")));
                        int tc = d.optInt("totalCount", 0);
                        if (tc > total) total = tc;
                    }
                }
            } catch (Throwable ignored) {}
        }
        int page = 2;
        while (page <= 5 && ((total > allRaw.size()) || (total == 0 && allRaw.size() >= (page - 1) * 10))) {
            JSONObject rp;
            try {
                rp = callApi(config, dev, "unifiedAccount.pageQueryGameAccount",
                        new JSONObject().put("serviceTicket", st).put("page", page).put("size", 10));
            } catch (Throwable ignored) { break; }
            JSONObject s = rp.optJSONObject("state");
            JSONObject d = rp.optJSONObject("data");
            if (s == null || s.optInt("code", -1) != 1 || d == null) break;
            List<JSONObject> more = jsonArrayToObjects(d.optJSONArray("accountList"));
            int tc = d.optInt("totalCount", 0);
            if (tc > 0) total = tc;
            if (more.isEmpty()) break;
            allRaw.addAll(more);
            if (more.size() < 10) break;
            page++;
        }
        return normalizeAidList(allRaw);
    }

    private static JSONObject buildLoginByServiceTicketReq(String serviceTicket, String accountId,
                                                           String refreshToken) {
        JSONObject req = new JSONObject();
        try {
            req.put("clusterCode", "");
            req.put("serviceTicket", serviceTicket);
            req.put("accountId", accountId);
            req.put("silent", false);
            if (!isBlank(refreshToken)) req.put("refreshToken", refreshToken);
        } catch (Throwable ignored) {}
        return req;
    }

    /** 免短信一键切换九游小号（需长效 serviceTicket）。 */
    public static String switchSubAccount(Context context, String gameKey, ChannelConfig config,
                                          String targetAccountId) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.UC);
        if (cred == null) throw new IllegalStateException("当前未登录九游账号");
        String sub = targetAccountId.trim();
        if (sub.isEmpty()) throw new IllegalArgumentException("目标小号无效");
        String savedSt = optCleanString(cred, "serviceTicket");
        if (savedSt.isEmpty()) {
            throw new IllegalStateException("当前账号缺少长效票据，请重新短信登录一次以启用免短信切小号");
        }
        ApiOutcome outcome = callApiWithSessionRetry(context, gameKey, config,
                "unifiedAccount.loginByServiceTicket",
                buildLoginByServiceTicketReq(savedSt, sub, optCleanString(cred, "refreshToken")));
        JSONObject res = outcome.res;
        JSONObject st = res == null ? null : res.optJSONObject("state");
        JSONObject d = res == null ? new JSONObject() : res.optJSONObject("data");
        if (d == null) d = new JSONObject();
        String newSid = optCleanString(d, "sid");
        if (st == null || st.optInt("code", -1) != 1 || newSid.isEmpty()) {
            throw new IllegalStateException(blankTo(st == null ? "" : optCleanString(st, "msg"),
                    "切小号失败 (code=" + (st == null ? -1 : st.optInt("code", -1)) + ")"));
        }
        long now = System.currentTimeMillis() / 1000L;
        String aid = blankTo(blankTo(optCleanString(d, "accountId"), optCleanString(d, "ucid")), sub);
        JSONArray subAccounts = cred.optJSONArray("subAccounts");
        String subLabel = blankTo(blankTo(findSubLabel(subAccounts, aid), findSubLabel(subAccounts, sub)),
                d.optJSONObject("accountInfo") == null ? "" : formatAidLabel(d.optJSONObject("accountInfo"), 0));
        if (subLabel.isEmpty()) subLabel = aid;
        String baseNick = blankTo(blankTo(optCleanString(cred, "mobile"), optCleanString(d, "mobile")),
                optCleanString(cred, "passportKey"));
        String nick = (!baseNick.isEmpty() && !baseNick.equals(subLabel)) ? (baseNick + "-" + subLabel) : subLabel;
        cred.put("sid", newSid);
        cred.put("accountId", aid);
        String newRt = optCleanString(d, "refreshToken");
        if (!newRt.isEmpty()) cred.put("refreshToken", newRt);
        String newSt = optCleanString(d, "serviceTicket");
        if (!newSt.isEmpty()) cred.put("serviceTicket", newSt);
        cred.put("sidExpireTime", now + d.optLong("timeout", 86400L));
        cred.put("nick", nick);
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.UC, cred);
        return nick;
    }

    // ── Security Recheck Helpers ────────────────────────────────────────

    private static boolean isRecheckCode(int code) {
        return code == 112 || code == 113 || code == 213;
    }

    private static String appendRecheckRedirectUri(String rawUrl) throws Exception {
        String u = rawUrl == null ? "" : rawUrl.trim();
        if (u.isEmpty()) return "";
        String enc = URLEncoder.encode(RECHECK_CALLBACK_URL, "UTF-8");
        if (REDIRECT_URI_PARAM_REGEX.matcher(u).find()) {
            return REDIRECT_URI_PARAM_REGEX.matcher(u).replaceAll("$1redirect_uri=" + enc);
        }
        int hashIdx = u.indexOf('#');
        String base = hashIdx >= 0 ? u.substring(0, hashIdx) : u;
        String hash = hashIdx >= 0 ? u.substring(hashIdx) : "";
        String sep = base.contains("?") ? "&" : "?";
        return base + sep + "redirect_uri=" + enc + hash;
    }

    private static String extractRecheckUrl(JSONObject res) {
        if (res == null) return "";
        JSONObject d = res.optJSONObject("data");
        if (d == null) return "";
        String rawUrl = optCleanString(d, "authUrl");
        if (rawUrl.isEmpty()) rawUrl = optCleanString(d, "auth_url");
        if (rawUrl.isEmpty()) return "";
        try {
            return appendRecheckRedirectUri(rawUrl);
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean isRecheckCallbackUrl(String url) {
        String u = url == null ? "" : url.trim();
        return !u.isEmpty() && RECHECK_CALLBACK_REGEX.matcher(u).matches();
    }

    public static String extractRecheckAuthCode(String callbackUrl) {
        String normalized = callbackUrl == null ? "" : callbackUrl.replace('#', '?');
        Uri uri;
        try {
            uri = Uri.parse(normalized);
        } catch (Throwable t) {
            return "";
        }
        if (uri == null) return "";
        for (String key : new String[]{"auth_code", "authCode", "token", "st", "code"}) {
            String v = uri.getQueryParameter(key);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    public static SmsSendResult sendSms(Context context, String gameKey, ChannelConfig config, String mobile) {
        return sendSms(context, gameKey, config, mobile, "86", null);
    }

    public static SmsSendResult sendSms(Context context, String gameKey, ChannelConfig config,
                                        String mobile, String countryCode) {
        return sendSms(context, gameKey, config, mobile, countryCode, null);
    }

    public static SmsSendResult sendSms(Context context, String gameKey, ChannelConfig config,
                                        String mobile, String countryCode, String authCode) {
        try {
            String m = trimToEmpty(mobile);
            String cc = blankTo(trimToEmpty(countryCode), "86");
            String ac = authCode == null ? "" : authCode.trim();
            if (m.isEmpty()) return SmsSendResult.error("请输入手机号");

            JSONObject dev = initConfig(context, gameKey, config, false);
            JSONObject reqData = new JSONObject();
            reqData.put("mobile", m);
            reqData.put("countryCode", cc);
            if (!ac.isEmpty()) reqData.put("authCode", ac);
            JSONObject first = callApi(config, dev, "unifiedAccount.sendSmsCode", reqData);
            JSONObject st1 = first.optJSONObject("state");
            int sc1 = st1 == null ? -1 : st1.optInt("code", -1);
            if (sc1 == 1) return SmsSendResult.sent();
            if (isRecheckCode(sc1)) {
                String authUrl = extractRecheckUrl(first);
                if (isNotBlank(authUrl)) {
                    ProxyLog.add("[UC] 触发二次安全验证 (send_sms, code=" + sc1 + ")");
                    return SmsSendResult.needRecheck(authUrl,
                            blankTo(optCleanString(st1, "msg"), "触发九游二次安全验证"));
                }
                return SmsSendResult.error("触发九游安全风控(code=" + sc1 + ")，未返回验证地址，请稍后重试");
            }

            if (isNotBlank(dev.optString("si")) && ac.isEmpty()) {
                dev.put("rsaVer", INIT_RSA_VER);
                dev.put("rsaPubKeyB64", INIT_RSA_PUB_KEY_B64);
                dev.put("si", "");
                JSONObject reinit = initConfig(context, gameKey, config, true);
                JSONObject retry = callApi(config, reinit, "unifiedAccount.sendSmsCode", reqData);
                JSONObject st2 = retry.optJSONObject("state");
                int sc2 = st2 == null ? -1 : st2.optInt("code", -1);
                if (sc2 == 1) return SmsSendResult.sent();
                if (isRecheckCode(sc2)) {
                    String authUrl = extractRecheckUrl(retry);
                    if (isNotBlank(authUrl)) {
                        ProxyLog.add("[UC] 触发二次安全验证 (send_sms, code=" + sc2 + ")");
                        return SmsSendResult.needRecheck(authUrl,
                                blankTo(optCleanString(st2, "msg"), "触发九游二次安全验证"));
                    }
                    return SmsSendResult.error("触发九游安全风控(code=" + sc2 + ")，未返回验证地址，请稍后重试");
                }
                return SmsSendResult.error(blankTo(optCleanString(st2, "msg"),
                        "发送失败 (code=" + sc2 + ")"));
            }

            return SmsSendResult.error(blankTo(optCleanString(st1, "msg"),
                    "发送失败 (code=" + sc1 + ")"));
        } catch (Throwable err) {
            return SmsSendResult.error(err.getMessage() != null ? err.getMessage() : "发送失败");
        }
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode) {
        return loginBySms(context, gameKey, config, mobile, smsCode, "86", null, null, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode) {
        return loginBySms(context, gameKey, config, mobile, smsCode, countryCode, null, null, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode,
                                            String serviceTicket) {
        return loginBySms(context, gameKey, config, mobile, smsCode, countryCode, serviceTicket, null, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode,
                                            String serviceTicket, String accountId) {
        return loginBySms(context, gameKey, config, mobile, smsCode, countryCode, serviceTicket, accountId, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode,
                                            String serviceTicket, String accountId, String authCode) {
        try {
            String m = trimToEmpty(mobile);
            String code = trimToEmpty(smsCode);
            String cc = blankTo(trimToEmpty(countryCode), "86");
            String ac = authCode == null ? "" : authCode.trim();
            if (m.isEmpty() || code.isEmpty()) {
                return UcLoginResult.error("请输入手机号和验证码");
            }

            JSONObject dev = initConfig(context, gameKey, config, false);
            JSONObject reqData = new JSONObject();
            reqData.put("mobile", m);
            reqData.put("countryCode", cc);
            reqData.put("smsCode", code);
            reqData.put("loginType", 1);
            if (!ac.isEmpty()) reqData.put("authCode", ac);
            if (!isNullOrBlank(serviceTicket)) reqData.put("serviceTicket", serviceTicket);
            if (!isNullOrBlank(accountId)) reqData.put("accountId", accountId);

            JSONObject res = callApi(config, dev, "unifiedAccount.loginBySmsCode", reqData);
            JSONObject st = res.optJSONObject("state");
            int sc = st == null ? -1 : st.optInt("code", -1);

            if (sc == 214) {
                JSONObject d = res.optJSONObject("data");
                if (d == null) d = new JSONObject();
                String st214 = optCleanString(d, "serviceTicket");
                String mob214 = blankTo(optCleanString(d, "mobile"), m);
                JSONArray subs = fetchAllSubAccounts(config, dev, st214,
                        d.optJSONArray("accountList"), d.optInt("totalCount", 0));
                List<UcAccountChoice> accounts = new ArrayList<UcAccountChoice>();
                for (int i = 0; i < subs.length(); i++) {
                    JSONObject item = subs.optJSONObject(i);
                    if (item == null) continue;
                    String aid = optCleanString(item, "subOpenId");
                    if (aid.isEmpty()) continue;
                    accounts.add(new UcAccountChoice(aid, optCleanString(item, "nickName")));
                }
                if (accounts.isEmpty()) return UcLoginResult.error("未获取到可用的九游小号列表");
                return UcLoginResult.needSelectAccount(mob214, st214, accounts);
            }

            if (sc == 1) {
                JSONObject d = res.optJSONObject("data");
                if (d == null) d = new JSONObject();
                String sid = optCleanString(d, "sid");
                String aid = blankTo(optCleanString(d, "accountId"), optCleanString(d, "ucid"));
                if (sid.isEmpty() || aid.isEmpty()) {
                    return UcLoginResult.error("九游未返回有效 sid 或 accountId");
                }
                long timeout = d.optLong("timeout", 86400L);
                String savedSt = optCleanString(d, "serviceTicket");
                String mob = blankTo(optCleanString(d, "mobile"), m);
                String passportKey = blankTo(blankTo(mob, optCleanString(d, "localId")), aid);
                JSONArray subAccounts = savedSt.isEmpty()
                        ? new JSONArray() : fetchAllSubAccounts(config, dev, savedSt, null, 0);
                String subLabel = findSubLabel(subAccounts, aid);
                String baseNick = blankTo(blankTo(blankTo(mob, optCleanString(d, "nickName")),
                        optCleanString(d, "userName")), aid);
                String nick = (!subLabel.isEmpty() && !subLabel.equals(baseNick))
                        ? (baseNick + "-" + subLabel) : baseNick;
                JSONObject cred = new JSONObject();
                cred.put("sid", sid);
                cred.put("accountId", aid);
                cred.put("passportKey", passportKey);
                cred.put("mobile", mob);
                cred.put("refreshToken", optCleanString(d, "refreshToken"));
                if (!savedSt.isEmpty()) cred.put("serviceTicket", savedSt);
                if (subAccounts.length() > 0) cred.put("subAccounts", subAccounts);
                cred.put("sidExpireTime", System.currentTimeMillis() / 1000L + timeout);
                cred.put("nick", nick);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.UC, cred);
                return UcLoginResult.success(nick);
            }

            if (isRecheckCode(sc)) {
                String authUrl = extractRecheckUrl(res);
                if (isNotBlank(authUrl)) {
                    ProxyLog.add("[UC] 触发二次安全验证 (login, code=" + sc + ")");
                    return UcLoginResult.needRecheck(authUrl,
                            blankTo(optCleanString(st, "msg"), "触发九游二次安全验证"));
                }
                return UcLoginResult.error("触发九游安全风控(code=" + sc + ")，未返回验证地址，请稍后重试");
            }

            return UcLoginResult.error(blankTo(safeMsg(st), "登录失败 (code=" + sc + ")"));
        } catch (Throwable err) {
            return UcLoginResult.error(err.getMessage() != null ? err.getMessage() : "请求异常");
        }
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        return prepareSession(context, gameKey, config, false);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config,
                                                boolean forceRefresh) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.UC);
        if (cred == null) return null;

        String sid = optCleanString(cred, "sid");
        String aid = optCleanString(cred, "accountId");
        String refreshToken = optCleanString(cred, "refreshToken");
        String serviceTicket = optCleanString(cred, "serviceTicket");
        if (sid.isEmpty() && refreshToken.isEmpty() && serviceTicket.isEmpty()) return null;

        long now = System.currentTimeMillis() / 1000L;
        long expireTime = cred.optLong("sidExpireTime", 0L);
        boolean expiredLocally = expireTime > 0L && now >= expireTime;
        boolean needRefresh = forceRefresh || sid.isEmpty() || aid.isEmpty()
                || (expireTime > 0L && now >= expireTime - 300L);
        String diag = "cached";
        boolean refreshed = false;
        JSONObject activeDev = null;

        if (needRefresh) {
            if (!refreshToken.isEmpty() && !sid.isEmpty()) {
                try {
                    ApiOutcome outcome = callApiWithSessionRetry(context, gameKey, config,
                            "ucid.user.refreshLogin",
                            new JSONObject().put("sid", sid).put("refreshToken", refreshToken));
                    activeDev = outcome.dev;
                    JSONObject st = outcome.res == null ? null : outcome.res.optJSONObject("state");
                    JSONObject d = outcome.res == null ? null : outcome.res.optJSONObject("data");
                    if (st != null && st.optInt("code", -1) == 1 && d != null
                            && !optCleanString(d, "sid").isEmpty()) {
                        sid = optCleanString(d, "sid");
                        String newAid = blankTo(optCleanString(d, "accountId"), optCleanString(d, "ucid"));
                        if (!newAid.isEmpty()) aid = newAid;
                        String newRt = optCleanString(d, "refreshToken");
                        if (!newRt.isEmpty()) refreshToken = newRt;
                        String newSt = optCleanString(d, "serviceTicket");
                        if (!newSt.isEmpty()) serviceTicket = newSt;
                        cred.put("sid", sid);
                        cred.put("accountId", aid);
                        cred.put("refreshToken", refreshToken);
                        if (!serviceTicket.isEmpty()) cred.put("serviceTicket", serviceTicket);
                        cred.put("sidExpireTime", now + d.optLong("timeout", 86400L));
                        cred.put("updatedAt", System.currentTimeMillis());
                        refreshed = true;
                        diag = "rt_ok";
                    }
                } catch (Throwable ignored) {}
            }
            if (!refreshed && !serviceTicket.isEmpty() && !aid.isEmpty()) {
                try {
                    ApiOutcome outcome = callApiWithSessionRetry(context, gameKey, config,
                            "unifiedAccount.loginByServiceTicket",
                            buildLoginByServiceTicketReq(serviceTicket, aid, refreshToken));
                    activeDev = outcome.dev;
                    JSONObject st = outcome.res == null ? null : outcome.res.optJSONObject("state");
                    JSONObject d = outcome.res == null ? null : outcome.res.optJSONObject("data");
                    if (st != null && st.optInt("code", -1) == 1 && d != null
                            && !optCleanString(d, "sid").isEmpty()) {
                        sid = optCleanString(d, "sid");
                        String newAid = blankTo(optCleanString(d, "accountId"), optCleanString(d, "ucid"));
                        if (!newAid.isEmpty()) aid = newAid;
                        String newRt = optCleanString(d, "refreshToken");
                        if (!newRt.isEmpty()) refreshToken = newRt;
                        String newSt = optCleanString(d, "serviceTicket");
                        if (!newSt.isEmpty()) serviceTicket = newSt;
                        cred.put("sid", sid);
                        cred.put("accountId", aid);
                        cred.put("refreshToken", refreshToken);
                        if (!serviceTicket.isEmpty()) cred.put("serviceTicket", serviceTicket);
                        cred.put("sidExpireTime", now + d.optLong("timeout", 86400L));
                        cred.put("updatedAt", System.currentTimeMillis());
                        refreshed = true;
                        diag = "st_ok";
                    }
                } catch (Throwable ignored) {}
            }
            if (refreshed && forceRefresh && !serviceTicket.isEmpty()) {
                try {
                    JSONObject dev = activeDev != null ? activeDev : initConfig(context, gameKey, config, false);
                    JSONArray subs = fetchAllSubAccounts(config, dev, serviceTicket, null, 0);
                    if (subs.length() > 0) {
                        cred.put("subAccounts", subs);
                        String subLabel = findSubLabel(subs, aid);
                        String baseNick = blankTo(optCleanString(cred, "mobile"), optCleanString(cred, "passportKey"));
                        if (!subLabel.isEmpty()) {
                            cred.put("nick", (!baseNick.isEmpty() && !baseNick.equals(subLabel))
                                    ? (baseNick + "-" + subLabel) : subLabel);
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (refreshed) {
                ChannelStore.saveCredJson(context, gameKey, ChannelType.UC, cred);
            } else if (forceRefresh || expiredLocally) {
                return null;
            }
        }

        if (sid.isEmpty() || aid.isEmpty()) return null;

        JSONObject dev = activeDev != null ? activeDev : ensureDevice(context, gameKey);
        Map<String, String> extra = new LinkedHashMap<String, String>();
        extra.put("get_access_token", "1");
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");
        return new ChannelSession(
                ChannelType.UC,
                config.get("login_channel", ChannelType.UC.loginChannel),
                config.get("app_channel", ChannelType.UC.loginChannel),
                config.sdkVersion,
                aid,
                sid,
                dev.optString("csid"),
                blankTo(cred.optString("nick"), aid),
                extra,
                diag);
    }
}
