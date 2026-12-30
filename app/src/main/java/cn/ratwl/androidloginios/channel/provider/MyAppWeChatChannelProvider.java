package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;

import org.json.JSONObject;

import java.util.Iterator;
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

/** 应用宝（微信）渠道 Provider（上游 Kotlin MyAppWeChatChannelProvider.kt 的 Java 移植）。 */
public final class MyAppWeChatChannelProvider {

    private MyAppWeChatChannelProvider() {}

    private static final String SIG_MAGIC = "5C2F##3[6$^(68#%#D3E96;]35q#FB46";

    private static final class PendingMyApp {
        final String uuid;
        final String ts;
        final String sig;

        PendingMyApp(String uuid, String ts, String sig) {
            this.uuid = uuid;
            this.ts = ts;
            this.sig = sig;
        }
    }

    private static final ConcurrentHashMap<String, PendingMyApp> pending = new ConcurrentHashMap<>();

    private static String ysdkSig(String ts) {
        return ChannelHttp.md5Hex(ts + SIG_MAGIC);
    }

    public static QrStartResult startQr(String gameKey, ChannelConfig config) throws Exception {
        String wxAppId = config.get("wxAppId");
        String ts = String.valueOf(System.currentTimeMillis());
        String sig = ysdkSig(ts);
        Map<String, String> params1 = new LinkedHashMap<>();
        params1.put("noncestr", "netease-all-" + ts);
        params1.put("scope", "snsapi_userinfo,snsapi_friend,snsapi_message");
        params1.put("wx_appid", wxAppId);
        params1.put("loginplatform", "2");
        params1.put("sig", sig);
        params1.put("appid", wxAppId);
        params1.put("timestamp", ts);
        ChannelHttp.HttpResp r1 = ChannelHttp.request(
                "https://ysdk.qq.com/auth/wx_scan_code_login?" + ChannelHttp.encodeForm(params1),
                "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
        JSONObject j1 = new JSONObject(r1.body);
        if (r1.statusCode != 200 || j1.optInt("ret", -1) != 0) {
            throw new IllegalStateException("微信扫码初始化失败 (ret=" + j1.optInt("ret", -1) + ")");
        }
        Map<String, String> qrParams = new LinkedHashMap<>();
        Iterator<String> keys = j1.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (k.equals("msg") || k.equals("ret")) continue;
            qrParams.put(k, j1.optString(k));
        }
        ChannelHttp.HttpResp r2 = ChannelHttp.request(
                "https://open.weixin.qq.com/connect/sdk/qrconnect?" + ChannelHttp.encodeForm(qrParams),
                "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
        JSONObject j2 = new JSONObject(r2.body);
        JSONObject qrcodeObj = j2.optJSONObject("qrcode");
        String qrB64 = qrcodeObj == null ? "" : qrcodeObj.optString("qrcodebase64", "");
        String uuid = j2.optString("uuid");
        if (isBlank(qrB64) || isBlank(uuid)) {
            throw new IllegalStateException("获取微信二维码失败");
        }
        pending.put(gameKey, new PendingMyApp(uuid, ts, sig));
        return new QrStartResult(null, qrB64, null, "请使用另一台设备的微信扫码并确认（应用宝微信渠道）");
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        PendingMyApp p = pending.get(gameKey);
        if (p == null) return QrPollResult.expired("请先生成二维码");
        ChannelHttp.HttpResp resp = ChannelHttp.request(
                "https://long.open.weixin.qq.com/connect/l/qrconnect?f=json&uuid=" + ChannelHttp.quoteStrict(p.uuid),
                "GET", new LinkedHashMap<String, String>(), null, 15000, 25000);
        JSONObject poll;
        try { poll = new JSONObject(resp.body); } catch (Throwable t) { poll = new JSONObject(); }
        String errCode = poll.optString("wx_errcode");
        if (errCode.equals("403")) {
            pending.remove(gameKey);
            return QrPollResult.error("用户已取消微信授权");
        }
        if (errCode.equals("402")) {
            pending.remove(gameKey);
            return QrPollResult.expired("微信二维码已过期，请重新生成");
        }
        String wxCode = poll.optString("wx_code");
        if (isBlank(wxCode)) {
            if (errCode.equals("404")) {
                return QrPollResult.scanned("已扫码，请在微信上确认登录...");
            } else {
                return QrPollResult.pending("等待微信扫码确认...");
            }
        }

        String wxAppId = config.get("wxAppId");
        Map<String, String> params3 = new LinkedHashMap<>();
        params3.put("channel", "00000000");
        params3.put("code", wxCode);
        params3.put("offerid", config.get("offerId"));
        params3.put("platform", "desktop_m_wechat");
        params3.put("client_hope_switch", "1");
        params3.put("wx_appid", wxAppId);
        params3.put("version", config.sdkVersion);
        params3.put("sig", p.sig);
        params3.put("anti_hope_switch", "1");
        params3.put("appid", wxAppId);
        params3.put("timestamp", p.ts);
        ChannelHttp.HttpResp r3 = ChannelHttp.request(
                "https://ysdk.qq.com/auth/wx_verify_code?" + ChannelHttp.encodeForm(params3),
                "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
        JSONObject v = new JSONObject(r3.body);
        String openid = v.optString("openid");
        String atk = v.optString("atk");
        if (r3.statusCode != 200 || v.optInt("ret", -1) != 0 || isBlank(openid) || isBlank(atk)) {
            return QrPollResult.error("微信校验失败 (ret=" + v.optInt("ret", -1) + ")");
        }

        String nick = take(openid, 10);
        try {
            String url = "https://api.weixin.qq.com/sns/userinfo?access_token=" + ChannelHttp.quoteStrict(atk)
                    + "&openid=" + ChannelHttp.quoteStrict(openid);
            ChannelHttp.HttpResp uResp = ChannelHttp.request(
                    url, "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
            JSONObject uJson = new JSONObject(uResp.body);
            String n = uJson.optString("nickname");
            if (isNotBlank(n)) nick = n;
        } catch (Throwable ignored) {}
        JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.MYAPP);
        JSONObject cred = new JSONObject();
        cred.put("openid", openid);
        cred.put("atk", atk);
        cred.put("rtk", v.optString("rtk"));
        cred.put("atkExpire", v.optLong("atk_expire", 7200L));
        cred.put("issuedAt", System.currentTimeMillis() / 1000L);
        cred.put("pf", v.optString("pf"));
        cred.put("pfKey", v.optString("pfKey"));
        cred.put("nick", nick);
        cred.put("udid", blankTo(prev == null ? "" : prev.optString("udid"), ChannelHttp.randomHex(32)));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.MYAPP, cred);
        pending.remove(gameKey);
        return QrPollResult.success(nick);
    }

    public static void cancelQr(String gameKey) {
        pending.remove(gameKey);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        return prepareSession(context, gameKey, config, false);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config,
                                                boolean forceRefresh) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.MYAPP);
        if (cred == null) return null;
        String openid = cred.optString("openid");
        String atk = cred.optString("atk");
        String rtk = cred.optString("rtk");
        if (isBlank(openid) || isBlank(atk)) return null;

        long now = System.currentTimeMillis() / 1000L;
        boolean valid = cred.optLong("issuedAt", 0L) + cred.optLong("atkExpire", 7200L) > now + 120L;
        String diag = "cached";
        if ((forceRefresh || !valid) && isNotBlank(rtk)) {
            JSONObject d = null;
            try {
                Map<String, String> params = new LinkedHashMap<>();
                params.put("appid", config.get("wxAppId"));
                params.put("grant_type", "refresh_token");
                params.put("refresh_token", rtk);
                ChannelHttp.HttpResp resp = ChannelHttp.request(
                        "https://api.weixin.qq.com/sns/oauth2/refresh_token?" + ChannelHttp.encodeForm(params),
                        "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
                d = new JSONObject(resp.body);
            } catch (Throwable ignored) {}
            if (d != null) {
                if (isNotBlank(d.optString("access_token")) && isNotBlank(d.optString("refresh_token"))
                        && !d.has("errcode")) {
                    atk = d.optString("access_token");
                    rtk = d.optString("refresh_token");
                    String newOpenid = d.optString("openid");
                    if (isNotBlank(newOpenid)) openid = newOpenid;
                    cred.put("openid", openid);
                    cred.put("atk", atk);
                    cred.put("rtk", rtk);
                    cred.put("atkExpire", d.optLong("expires_in", 7200L));
                    cred.put("issuedAt", now);
                    cred.put("updatedAt", System.currentTimeMillis());
                    ChannelStore.saveCredJson(context, gameKey, ChannelType.MYAPP, cred);
                    diag = "rt_ok";
                } else if (d.has("errcode") && (forceRefresh || !valid)) {
                    return null;
                }
            }
        }

        JSONObject extraDataObj = new JSONObject();
        extraDataObj.put("login_type", 8);
        extraDataObj.put("session_id", "hy_gameid");
        extraDataObj.put("session_type", "wc_actoken");
        extraDataObj.put("openid", openid);
        extraDataObj.put("openkey", atk);
        extraDataObj.put("pf", cred.optString("pf"));
        extraDataObj.put("pfkey", cred.optString("pfKey"));
        extraDataObj.put("zoneid", "1");
        String extraData = extraDataObj.toString();

        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("get_access_token", "1");
        extra.put("extra_data", extraData);
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");

        return new ChannelSession(ChannelType.MYAPP,
                ChannelType.MYAPP.loginChannel,
                ChannelType.MYAPP.loginChannel,
                config.sdkVersion,
                openid,
                atk,
                blankTo(cred.optString("udid"), ChannelHttp.randomHex(32)),
                blankTo(cred.optString("nick"), openid),
                extra,
                diag);
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static boolean isNotBlank(String s) { return !isBlank(s); }

    private static String blankTo(String s, String fallback) { return isBlank(s) ? fallback : s; }

    private static String take(String s, int n) {
        if (s == null) return "";
        return s.substring(0, Math.min(n, s.length()));
    }
}
