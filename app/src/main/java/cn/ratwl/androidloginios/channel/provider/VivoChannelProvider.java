package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpRawResp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpResp;

/** VIVO 渠道 Provider（同步上游 v2.2.3 扫码登录、网页登录兜底与小号重试）。 */
public final class VivoChannelProvider {

    private VivoChannelProvider() {}

    public static final String LOGIN_URL =
            "https://passport.vivo.com.cn/#/login?client_id=67&redirect_uri=https%3A%2F%2Fjoint.vivo.com.cn%2Fgame-subaccount-login%3Ffrom%3Dlogin";
    public static final String CALLBACK_PREFIX = "https://joint.vivo.com.cn/game-subaccount-login";
    public static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/105.0.0.0 Safari/537.36 Edg/105.0.1343.27";
    private static final String GET_BASE_URL = "https://joint.vivo.com.cn/h5/union/get";
    private static final String USE_URL = "https://joint.vivo.com.cn/h5/union/use";

    private static final String PASSPORT_BASE_URL = "https://passport.vivo.com.cn";
    private static final String PASSPORT_AUTH_URL =
            "https://passport.vivo.com.cn/v3/web/login/authorize?client_id=67&redirect_uri=https%3A%2F%2Fjoint.vivo.com.cn%2Fgame-subaccount-login%3Ffrom%3Dlogin";
    private static final String QR_RSA_SPKI =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAgF21fulwAZs3l6ru8M2f" +
            "LPDO9Y4+0zOF0Dblz7nOmrGYGDIpcPwegNYLvpQrcFq2YjfCzVF+n1xd+k8hiYxd" +
            "wggp9oiB9UCN4MLr+qOZXtWKxBJDQAOn3w+tu0SwGwKsONI+CDGtF5l5yfjAunTY" +
            "wLduc3aqZjPmo2UXbGdGqrGbxPS5lY3/kZykce+i+txO7vYfJevHYyg5eaOGfpjN" +
            "8/666L60mv+Xpqd272c3VcbjbYW5ZJCljhZnHR+cPeAyn6P5encb0afQhoyz0LnA" +
            "RiRP51C9Nv4avG/RbGgD2o4asbaEXJ6zPgDxRE4e34EkhGM46XcmmJeQSA54LSJ4" +
            "3QIDAQAB";
    private static final String QR_AES_IV_STR = "16-Bytes--String";

    private static final class SubFetchResult {
        final JSONObject data;
        final Map<String, String> cookies;
        final Integer code;
        final String msg;
        final int httpStatus;

        SubFetchResult(JSONObject data, Map<String, String> cookies, Integer code, String msg, int httpStatus) {
            this.data = data;
            this.cookies = cookies;
            this.code = code;
            this.msg = msg;
            this.httpStatus = httpStatus;
        }
    }

    private static final class TokenResult {
        final String token;
        final Map<String, String> cookies;

        TokenResult(String token, Map<String, String> cookies) {
            this.token = token;
            this.cookies = cookies;
        }
    }

    private static final class SafePostResult {
        final JSONObject data;
        final Map<String, String> cookies;

        SafePostResult(JSONObject data, Map<String, String> cookies) {
            this.data = data;
            this.cookies = cookies;
        }
    }

    private static final class PendingVivoQr {
        final String scanCodeNum;
        volatile String stage = "scan";
        volatile Map<String, String> cookies = new LinkedHashMap<>();
        volatile String nickName = "";
        volatile String openId = "";

        PendingVivoQr(String scanCodeNum, Map<String, String> cookies) {
            this.scanCodeNum = scanCodeNum;
            this.cookies = cookies;
        }
    }

    private static final Map<String, PendingVivoQr> PENDING_QR = new ConcurrentHashMap<>();

    private static String blankTo(String v, String def) {
        return (v == null || v.trim().isEmpty()) ? def : v;
    }

    private static String substringBeforeDash(String v) {
        int idx = v.indexOf('-');
        return idx < 0 ? v : v.substring(0, idx);
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (Throwable ignored) {}
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static SubFetchResult fetchSubAccounts(String gamePackage, Map<String, String> cookies) throws Exception {
        String url = GET_BASE_URL + "?gamePackage=" + ChannelHttp.quoteStrict(gamePackage);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cookie", ChannelHttp.serializeCookies(cookies));
        headers.put("User-Agent", USER_AGENT);
        HttpResp resp = ChannelHttp.request(url, "GET", headers, null, 15000, 20000);
        Map<String, String> merged = ChannelHttp.mergeSetCookies(cookies, resp.setCookies);
        JSONObject json = null;
        try { json = new JSONObject(resp.body); } catch (Throwable ignored) {}
        Integer code = (json != null && json.has("code")) ? json.optInt("code", -1) : null;
        JSONObject data = (code != null && code == 0) ? json.optJSONObject("data") : null;
        return new SubFetchResult(data, merged, code, json == null ? "" : json.optString("msg", ""), resp.statusCode);
    }

    private static SubFetchResult fetchSubAccountsWithRetry(String gamePackage, Map<String, String> cookies) {
        Map<String, String> curCookies = new LinkedHashMap<>(cookies);
        SubFetchResult last = new SubFetchResult(null, curCookies, null, "", 0);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) sleepQuietly(500L);
            SubFetchResult res;
            try {
                res = fetchSubAccounts(gamePackage, curCookies);
            } catch (Throwable err) {
                res = new SubFetchResult(null, curCookies, null,
                        err.getMessage() == null ? "" : err.getMessage(), 0);
            }
            curCookies = res.cookies;
            JSONArray subs = res.data == null ? null : res.data.optJSONArray("subAccounts");
            if (res.data != null && subs != null && subs.length() > 0) return res;
            last = res;
        }
        return last;
    }

    private static TokenResult useSubAccount(String gamePackage, Map<String, String> cookies,
                                             String subOpenId) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("noLoading", "true");
        form.put("subOpenId", subOpenId);
        form.put("gamePackage", gamePackage);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Cookie", ChannelHttp.serializeCookies(cookies));
        headers.put("User-Agent", USER_AGENT);
        HttpResp resp = ChannelHttp.request(
                USE_URL, "POST", headers, ChannelHttp.encodeForm(form), 15000, 20000);
        Map<String, String> merged = ChannelHttp.mergeSetCookies(cookies, resp.setCookies);
        JSONObject json = null;
        try { json = new JSONObject(resp.body); } catch (Throwable ignored) {}
        String token = (json != null && json.optInt("code", -1) == 0) ? json.optString("data") : "";
        return new TokenResult(token, merged);
    }

    private static TokenResult useSubAccountWithRetry(String gamePackage, Map<String, String> cookies,
                                                      String subOpenId) {
        TokenResult first;
        try {
            first = useSubAccount(gamePackage, cookies, subOpenId);
        } catch (Throwable ignored) {
            first = new TokenResult("", new LinkedHashMap<>(cookies));
        }
        if (!first.token.trim().isEmpty()) return first;
        sleepQuietly(300L);
        try {
            return useSubAccount(gamePackage, first.cookies, subOpenId);
        } catch (Throwable ignored) {
            return new TokenResult("", first.cookies);
        }
    }

    // ── 扫码登录（Passport SafePost）─────────────────────────────────────

    private static SafePostResult passportSafePost(String path, Map<String, String> params,
                                                   Map<String, String> cookies) throws Exception {
        long ts = System.currentTimeMillis();
        Map<String, String> full = new LinkedHashMap<>(params);
        full.put("countryCode", "CN");
        full.put("deviceType", "pc");
        full.put("timeStamp", String.valueOf(ts));
        full.put("nounce", ChannelHttp.md5Hex(ts + "" + (int) (Math.random() * 1000)));
        full.put("locale", "zh_CN");
        full.put("authcookie", "1");
        full.put("e", "3");
        full.put("msminv", "26060500");

        String aesKeyStr = ChannelHttp.randomHex(16);
        byte[] aesKey = aesKeyStr.getBytes(StandardCharsets.UTF_8);
        byte[] aesIv = QR_AES_IV_STR.getBytes(StandardCharsets.UTF_8);
        byte[] plainBytes = ChannelHttp.encodeForm(full).getBytes(StandardCharsets.UTF_8);
        String encData = ChannelHttp.bytesToHex(ChannelHttp.aes128CbcEncrypt(plainBytes, aesKey, aesIv));
        String encKey = Base64.encodeToString(
                ChannelHttp.rsaPkcs1v15Encrypt(aesKey, QR_RSA_SPKI), Base64.NO_WRAP);
        String body = ChannelHttp.encodeForm(mapOf("encData", encData, "encKey", encKey, "encVer", "1_1_2"));
        Map<String, String> headers = mapOf(
                "Content-Type", "application/x-www-form-urlencoded",
                "Origin", PASSPORT_BASE_URL,
                "Referer", PASSPORT_BASE_URL + "/",
                "X-Requested-With", "XMLHttpRequest",
                "User-Agent", USER_AGENT);
        String cookieStr = ChannelHttp.serializeCookies(cookies);
        if (!cookieStr.isEmpty()) headers.put("Cookie", cookieStr);

        HttpResp resp = ChannelHttp.request(PASSPORT_BASE_URL + path, "POST", headers, body, 15000, 20000);
        Map<String, String> mergedCookies = ChannelHttp.mergeSetCookies(cookies, resp.setCookies);
        String raw = resp.body.trim();
        JSONObject data;
        if (raw.startsWith("enc:")) {
            byte[] dec = ChannelHttp.aes128CbcDecrypt(hexToBytes(raw.substring(4)), aesKey, aesIv);
            data = new JSONObject(new String(dec, StandardCharsets.UTF_8));
        } else if (raw.startsWith("{")) {
            data = new JSONObject(raw);
        } else {
            data = new JSONObject();
        }
        return new SafePostResult(data, mergedCookies);
    }

    public static QrStartResult startQr(String gameKey, ChannelConfig config) throws Exception {
        if (config.get("gamePackage").trim().isEmpty()) {
            throw new IllegalStateException("当前游戏缺少 VIVO 包名配置");
        }
        SafePostResult res = passportSafePost(
                "/pass/QRCode/login/generateQRCode", mapOf("QRCodeScene", "pcLogin"),
                new LinkedHashMap<String, String>());
        JSONObject d = res.data;
        String scanCodeNum = d.optJSONObject("data") == null
                ? "" : d.optJSONObject("data").optString("scanCodeNum", "").trim();
        int code = d.optInt("code", -1);
        if (code != 0 || scanCodeNum.isEmpty()) {
            throw new IllegalStateException("VIVO 二维码获取失败：" + blankTo(d.optString("msg"), "code=" + code));
        }
        PENDING_QR.put(gameKey, new PendingVivoQr(scanCodeNum, res.cookies));
        return new QrStartResult(scanCodeNum, null, LOGIN_URL,
                "请打开“设置”>“vivo账号”扫码登录，或点下方「网页登录」");
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        PendingVivoQr pending = PENDING_QR.get(gameKey);
        if (pending == null) return QrPollResult.expired("二维码会话已过期，请刷新二维码");
        String gamePackage = config.get("gamePackage");
        if (gamePackage.trim().isEmpty()) {
            PENDING_QR.remove(gameKey);
            return QrPollResult.error("当前游戏缺少 VIVO 包名配置");
        }
        if (!"confirm".equals(pending.stage)) {
            SafePostResult res = passportSafePost(
                    "/pass/QRCode/login/checkQRCodeState",
                    mapOf("scanCodeNum", pending.scanCodeNum), pending.cookies);
            pending.cookies = res.cookies;
            int code = res.data.optInt("code", -1);
            if (code == 15015) return QrPollResult.pending("等待扫码确认…");
            if (code == 15016) {
                PENDING_QR.remove(gameKey);
                return QrPollResult.expired("二维码已过期，请重新生成");
            }
            if (code == 0) {
                pending.stage = "confirm";
                JSONObject dataObj = res.data.optJSONObject("data");
                if (dataObj != null) {
                    String nick = dataObj.optString("nickName", "").trim();
                    String oid = dataObj.optString("openid", "").trim();
                    if (!nick.isEmpty()) pending.nickName = nick;
                    if (!oid.isEmpty()) pending.openId = oid;
                }
                return QrPollResult.scanned("已扫码，请在手机端确认登录…");
            }
            PENDING_QR.remove(gameKey);
            return QrPollResult.error("VIVO 扫码状态查询失败："
                    + blankTo(res.data.optString("msg"), "code=" + code));
        }

        SafePostResult confirm = passportSafePost(
                "/pass/QRCode/login/checkUserConfirm",
                mapOf("scanCodeNum", pending.scanCodeNum, "rememberMe", "true", "clientId", "67"),
                pending.cookies);
        Map<String, String> cookies = confirm.cookies;
        int cCode = confirm.data.optInt("code", -1);
        if (cCode == 15021) {
            pending.cookies = cookies;
            return QrPollResult.scanned("已扫码，请在手机端确认登录…");
        }
        if (cCode == 15016 || cCode == 15022) {
            PENDING_QR.remove(gameKey);
            return QrPollResult.expired(cCode == 15022
                    ? "已在手机端取消登录，请重新生成二维码" : "二维码已过期，请重新生成");
        }
        if (cCode != 0) {
            PENDING_QR.remove(gameKey);
            return QrPollResult.error("VIVO 扫码确认失败："
                    + blankTo(confirm.data.optString("msg"), "code=" + cCode));
        }

        JSONObject cdData = confirm.data.optJSONObject("data");
        String authOpenId = blankTo(pending.openId,
                cdData == null ? "" : cdData.optString("openid", ""));
        SubFetchResult info = fetchSubAccounts(gamePackage, cookies);
        cookies = info.cookies;
        JSONArray rawSubs = info.data == null ? null : info.data.optJSONArray("subAccounts");
        if (rawSubs == null || rawSubs.length() == 0) {
            try {
                Map<String, String> authHeaders = mapOf(
                        "Referer", PASSPORT_BASE_URL + "/",
                        "User-Agent", USER_AGENT,
                        "Cookie", ChannelHttp.serializeCookies(cookies));
                HttpRawResp ar = ChannelHttp.requestRaw(PASSPORT_AUTH_URL, "GET", authHeaders,
                        null, 15000, 20000, false);
                String arSetCookies = ar.firstHeader("set-cookie");
                if (arSetCookies == null) arSetCookies = "";
                cookies = ChannelHttp.mergeSetCookies(cookies,
                        java.util.Collections.singletonList(arSetCookies));
                String loc = blankTo(ar.firstHeader("location"), "");
                if (loc.contains("openid=")) {
                    String qOid = ChannelHttp.parseQuery(loc.substring(loc.indexOf('?') + 1)).get("openid");
                    if (qOid != null && !qOid.trim().isEmpty()) authOpenId = qOid;
                }
                if (loc.toLowerCase().startsWith("http://") || loc.toLowerCase().startsWith("https://")) {
                    HttpResp cb = ChannelHttp.request(loc, "GET", authHeaders, null, 15000, 20000);
                    cookies = ChannelHttp.mergeSetCookies(cookies, cb.setCookies);
                }
            } catch (Throwable ignored) {}
            info = fetchSubAccountsWithRetry(gamePackage, cookies);
            cookies = info.cookies;
        }
        JSONObject data = info.data;
        rawSubs = data == null ? null : data.optJSONArray("subAccounts");
        if (data == null || rawSubs == null || rawSubs.length() == 0) {
            PENDING_QR.remove(gameKey);
            StringBuilder detail = new StringBuilder();
            if (info.code != null) detail.append("code=").append(info.code);
            if (!info.msg.trim().isEmpty()) {
                if (detail.length() > 0) detail.append(' ');
                detail.append(info.msg);
            }
            if (detail.length() == 0) detail.append("请确认游戏包名参数正确");
            return QrPollResult.error("VIVO 扫码成功但拉取小号失败 (" + detail + ")");
        }
        String nick = saveFetchedAccount(context, gameKey, gamePackage, data,
                authOpenId, pending.nickName, cookies);
        PENDING_QR.remove(gameKey);
        return QrPollResult.success(nick);
    }

    public static void cancelQr(String gameKey) {
        PENDING_QR.remove(gameKey);
    }

    // ── WebView 回调登录 ────────────────────────────────────────────────

    public static String handleCallback(Context context, String gameKey, ChannelConfig config,
                                        String callbackUrl, String cookieHeader) throws Exception {
        Uri uri = Uri.parse(callbackUrl);
        String openidParam = uri.getQueryParameter("openid");
        if (openidParam == null) openidParam = "";
        Map<String, String> initialCookies = ChannelHttp.parseCookieString(cookieHeader);
        HttpResp cbResp = null;
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", USER_AGENT);
            if (!initialCookies.isEmpty()) headers.put("Cookie", ChannelHttp.serializeCookies(initialCookies));
            cbResp = ChannelHttp.request(callbackUrl, "GET", headers, null, 15000, 20000);
        } catch (Throwable ignored) {}
        Map<String, String> cookies = cbResp != null
                ? ChannelHttp.mergeSetCookies(initialCookies, cbResp.setCookies)
                : initialCookies;

        String gamePackage = config.get("gamePackage");
        SubFetchResult info = fetchSubAccountsWithRetry(gamePackage, cookies);
        cookies = info.cookies;
        JSONObject data = info.data;
        if (data == null) {
            throw new IllegalStateException("VIVO 登录成功但拉取小号列表失败，请确认游戏包名参数正确");
        }
        return saveFetchedAccount(context, gameKey, gamePackage, data, openidParam, "", cookies);
    }

    private static String saveFetchedAccount(Context context, String gameKey, String gamePackage,
                                             JSONObject data, String fallbackOpenId, String fallbackNick,
                                             Map<String, String> initialCookies) throws Exception {
        JSONArray rawSubs = data.optJSONArray("subAccounts");
        if (rawSubs == null) rawSubs = new JSONArray();
        List<ChannelSubAccount> subs = new ArrayList<>();
        for (int i = 0; i < rawSubs.length(); i++) {
            JSONObject item = rawSubs.optJSONObject(i);
            if (item == null) continue;
            String subId = item.optString("subOpenId");
            if (!subId.trim().isEmpty()) {
                subs.add(new ChannelSubAccount(subId, item.optString("nickName", "默认帐号")));
            }
        }
        if (subs.isEmpty()) throw new IllegalStateException("未找到可用的 VIVO 小号");

        String resolvedOpenId = blankTo(data.optString("openId"), fallbackOpenId);
        JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.VIVO);
        String prevSubId = prev == null ? "" : prev.optString("subOpenId");
        ChannelSubAccount chosen = null;
        for (ChannelSubAccount s : subs) {
            if (s.id.equals(prevSubId)) { chosen = s; break; }
        }
        if (chosen == null) chosen = subs.get(0);
        TokenResult used = useSubAccountWithRetry(gamePackage, initialCookies, chosen.id);
        String openToken = used.token;
        Map<String, String> cookies = used.cookies;

        JSONArray subsJson = new JSONArray();
        for (ChannelSubAccount s : subs) {
            subsJson.put(new JSONObject().put("subOpenId", s.id).put("nickName", s.label));
        }
        String mainNick = blankTo(blankTo(data.optString("nickName"), fallbackNick), resolvedOpenId);
        String displayNick = mainNick.isEmpty() ? chosen.label : (mainNick + "-" + chosen.label);
        JSONObject cred = new JSONObject();
        cred.put("openId", resolvedOpenId);
        cred.put("mainNick", mainNick);
        cred.put("nick", displayNick);
        cred.put("subOpenId", chosen.id);
        cred.put("openToken", openToken);
        cred.put("subAccounts", subsJson);
        cred.put("cookies", ChannelHttp.cookiesToJson(cookies));
        cred.put("udid", blankTo(prev == null ? "" : prev.optString("udid"), ChannelHttp.randomHex(32)));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.VIVO, cred);
        return displayNick;
    }

    public static boolean selectSubAccount(Context context, String gameKey, ChannelConfig config,
                                           String subOpenId) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.VIVO);
        if (cred == null) return false;
        Map<String, String> cookies = ChannelHttp.jsonToCookies(cred.optJSONObject("cookies"));
        TokenResult used = useSubAccountWithRetry(config.get("gamePackage"), cookies, subOpenId);
        String openToken = used.token;
        Map<String, String> merged = used.cookies;
        if (openToken.trim().isEmpty()) return false;

        JSONArray subs = cred.optJSONArray("subAccounts");
        String subNick = subOpenId;
        if (subs != null) {
            for (int i = 0; i < subs.length(); i++) {
                JSONObject obj = subs.optJSONObject(i);
                if (obj == null) continue;
                if (obj.optString("subOpenId").equals(subOpenId)) {
                    subNick = obj.optString("nickName", subOpenId);
                    break;
                }
            }
        }
        String mainNick = blankTo(cred.optString("mainNick"), substringBeforeDash(cred.optString("nick")));
        cred.put("subOpenId", subOpenId);
        cred.put("openToken", openToken);
        cred.put("nick", mainNick + "-" + subNick);
        cred.put("cookies", ChannelHttp.cookiesToJson(merged));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.VIVO, cred);
        return true;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) {
        return prepareSession(context, gameKey, config, false);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config,
                                                boolean forceRefresh) {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.VIVO);
        if (cred == null) return null;
        String subOpenId = cred.optString("subOpenId");
        Map<String, String> cookies = ChannelHttp.jsonToCookies(cred.optJSONObject("cookies"));
        if (subOpenId.trim().isEmpty() || cookies.isEmpty()) return null;

        String gamePackage = config.get("gamePackage");
        if (forceRefresh && !gamePackage.trim().isEmpty()) {
            try {
                SubFetchResult res = fetchSubAccounts(gamePackage, cookies);
                cookies = res.cookies;
                JSONObject data = res.data;
                if (data != null) {
                    JSONArray rawSubs = data.optJSONArray("subAccounts");
                    if (rawSubs != null && rawSubs.length() > 0) {
                        JSONArray subsJson = new JSONArray();
                        String activeSubLabel = "";
                        for (int i = 0; i < rawSubs.length(); i++) {
                            JSONObject item = rawSubs.optJSONObject(i);
                            if (item == null) continue;
                            String id = item.optString("subOpenId");
                            if (!id.trim().isEmpty()) {
                                String label = item.optString("nickName", "默认帐号");
                                subsJson.put(new JSONObject().put("subOpenId", id).put("nickName", label));
                                if (id.equals(subOpenId)) activeSubLabel = label;
                            }
                        }
                        if (subsJson.length() > 0) {
                            cred.put("subAccounts", subsJson);
                            String mainNick = blankTo(data.optString("nickName"), cred.optString("mainNick"));
                            if (!mainNick.isEmpty()) {
                                cred.put("mainNick", mainNick);
                                if (!activeSubLabel.isEmpty()) cred.put("nick", mainNick + "-" + activeSubLabel);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        String openToken = cred.optString("openToken");
        String diag = "cached";
        try {
            TokenResult refreshed = useSubAccount(gamePackage, cookies, subOpenId);
            String refreshedToken = refreshed.token;
            Map<String, String> merged = refreshed.cookies;
            if (!refreshedToken.trim().isEmpty()) {
                openToken = refreshedToken;
                cred.put("openToken", openToken);
                cred.put("cookies", ChannelHttp.cookiesToJson(merged));
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.VIVO, cred);
                diag = "use_ok";
            }
        } catch (Throwable ignored) {}
        if (openToken.trim().isEmpty()) return null;

        String udid = blankTo(cred.optString("udid"), ChannelHttp.randomHex(32));
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("get_access_token", "1");
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");
        return new ChannelSession(ChannelType.VIVO,
                ChannelType.VIVO.loginChannel, ChannelType.VIVO.loginChannel,
                config.sdkVersion, subOpenId, openToken, udid,
                blankTo(cred.optString("nick"), subOpenId), extra, diag);
    }
}
