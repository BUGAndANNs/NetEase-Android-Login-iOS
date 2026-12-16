package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSubAccount;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;

/** VIVO 渠道 Provider（上游 Kotlin VivoChannelProvider.kt 的 Java 移植）。 */
public final class VivoChannelProvider {

    private VivoChannelProvider() {}

    public static final String LOGIN_URL =
            "https://passport.vivo.com.cn/#/login?client_id=67&redirect_uri=https%3A%2F%2Fjoint.vivo.com.cn%2Fgame-subaccount-login%3Ffrom%3Dlogin";
    public static final String CALLBACK_PREFIX = "https://joint.vivo.com.cn/game-subaccount-login";
    public static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/105.0.0.0 Safari/537.36 Edg/105.0.1343.27";
    private static final String GET_BASE_URL = "https://joint.vivo.com.cn/h5/union/get";
    private static final String USE_URL = "https://joint.vivo.com.cn/h5/union/use";

    private static final class ResultPair {
        final JSONObject data;
        final Map<String, String> cookies;

        ResultPair(JSONObject data, Map<String, String> cookies) {
            this.data = data;
            this.cookies = cookies;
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

    private static String blankTo(String v, String def) {
        return (v == null || v.trim().isEmpty()) ? def : v;
    }

    private static String substringBeforeDash(String v) {
        int idx = v.indexOf('-');
        return idx < 0 ? v : v.substring(0, idx);
    }

    private static ResultPair fetchSubAccounts(String gamePackage, Map<String, String> cookies) throws Exception {
        String url = GET_BASE_URL + "?gamePackage=" + ChannelHttp.quoteStrict(gamePackage);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cookie", ChannelHttp.serializeCookies(cookies));
        headers.put("User-Agent", USER_AGENT);
        ChannelHttp.HttpResp resp = ChannelHttp.request(url, "GET", headers, null, 15000, 20000);
        Map<String, String> merged = ChannelHttp.mergeSetCookies(cookies, resp.setCookies);
        JSONObject json = null;
        try { json = new JSONObject(resp.body); } catch (Throwable ignored) {}
        JSONObject data = (json != null && json.optInt("code", -1) == 0) ? json.optJSONObject("data") : null;
        return new ResultPair(data, merged);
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
        ChannelHttp.HttpResp resp = ChannelHttp.request(
                USE_URL, "POST", headers, ChannelHttp.encodeForm(form), 15000, 20000);
        Map<String, String> merged = ChannelHttp.mergeSetCookies(cookies, resp.setCookies);
        JSONObject json = null;
        try { json = new JSONObject(resp.body); } catch (Throwable ignored) {}
        String token = (json != null && json.optInt("code", -1) == 0) ? json.optString("data") : "";
        return new TokenResult(token, merged);
    }

    public static String handleCallback(Context context, String gameKey, ChannelConfig config,
                                        String callbackUrl, String cookieHeader) throws Exception {
        Uri uri = Uri.parse(callbackUrl);
        String openidParam = uri.getQueryParameter("openid");
        if (openidParam == null) openidParam = "";
        Map<String, String> initialCookies = ChannelHttp.parseCookieString(cookieHeader);
        // Fetch callback URL once so any Set-Cookie from joint.vivo.com.cn is merged
        ChannelHttp.HttpResp cbResp = null;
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
        ResultPair fetched = fetchSubAccounts(gamePackage, cookies);
        JSONObject data = fetched.data;
        cookies = fetched.cookies;
        if (data == null) {
            throw new IllegalStateException("VIVO 登录成功但拉取小号列表失败，请确认游戏包名参数正确");
        }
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
        if (subs.isEmpty()) {
            throw new IllegalStateException("未找到可用的 VIVO 小号");
        }

        JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.VIVO);
        String prevSubId = prev == null ? "" : prev.optString("subOpenId");
        ChannelSubAccount chosen = null;
        for (ChannelSubAccount s : subs) {
            if (s.id.equals(prevSubId)) { chosen = s; break; }
        }
        if (chosen == null) chosen = subs.get(0);
        TokenResult used = useSubAccount(gamePackage, cookies, chosen.id);
        String openToken = used.token;
        cookies = used.cookies;

        JSONArray subsJson = new JSONArray();
        for (ChannelSubAccount s : subs) {
            JSONObject entry = new JSONObject();
            entry.put("subOpenId", s.id);
            entry.put("nickName", s.label);
            subsJson.put(entry);
        }
        String mainNick = blankTo(data.optString("nickName"), data.optString("openId", openidParam));
        String displayNick = mainNick + "-" + chosen.label;
        JSONObject cred = new JSONObject();
        cred.put("openId", blankTo(data.optString("openId"), openidParam));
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
        TokenResult used = useSubAccount(config.get("gamePackage"), cookies, subOpenId);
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
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.VIVO);
        if (cred == null) return null;
        String subOpenId = cred.optString("subOpenId");
        Map<String, String> cookies = ChannelHttp.jsonToCookies(cred.optJSONObject("cookies"));
        if (subOpenId.trim().isEmpty() || cookies.isEmpty()) return null;

        String openToken = cred.optString("openToken");
        String diag = "cached";
        try {
            TokenResult refreshed = useSubAccount(config.get("gamePackage"), cookies, subOpenId);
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
