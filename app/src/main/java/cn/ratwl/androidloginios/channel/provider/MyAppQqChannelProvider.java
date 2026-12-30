package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;

import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelVerifyResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;

/** 应用宝（QQ）渠道 Provider（上游 Kotlin MyAppQqChannelProvider.kt 的 Java 移植）。 */
public final class MyAppQqChannelProvider {

    private MyAppQqChannelProvider() {}

    private static final String SIG_MAGIC = "5C2F##3[6$^(68#%#D3E96;]35q#FB46";
    private static final String QQ_CODE_KEY = "yyb@cloud_game:CQ8FA#";

    public static String buildLoginUrl(ChannelConfig config) {
        String qqAppId = config.get("offerId");
        return "https://openmobile.qq.com/oauth2.0/m_authorize"
                + "?client_id=" + ChannelHttp.quoteStrict(qqAppId) + "&scope=all"
                + "&redirect_uri=auth://tauth.qq.com/&style=qr&response_type=code";
    }

    private static String qrSessionKey(String gameKey) { return "myapp_qq:" + gameKey; }

    public static QrStartResult startQr(String gameKey, ChannelConfig config) throws Exception {
        return QqPtQrAuthHelper.startQr(qrSessionKey(gameKey), config.get("offerId"),
                "code", buildLoginUrl(config));
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        QqPtQrAuthHelper.PollOutcome outcome = QqPtQrAuthHelper.pollQr(qrSessionKey(gameKey));
        switch (outcome.kind) {
            case "PENDING": return QrPollResult.pending("等待 QQ 授权确认…");
            case "SCANNED": return QrPollResult.scanned("已扫码，请在 QQ 内确认登录…");
            case "EXPIRED": return QrPollResult.expired(outcome.message);
            case "ERROR": return QrPollResult.error(outcome.message);
            case "AUTHORIZED": {
                QqPtQrAuthHelper.OAuthFlowResult oauth = outcome.oauth;
                String nick;
                if ("CODE".equals(oauth.kind)) {
                    nick = handleCodeCallback(context, gameKey, config,
                            oauth.code, oauth.pf, oauth.pfKey);
                } else {
                    nick = handleImplicitCallback(context, gameKey, config,
                            oauth.accessToken, oauth.openid, oauth.payToken, oauth.expiresIn);
                }
                return QrPollResult.success(blankTo(nick, outcome.callbackNick));
            }
            default: return QrPollResult.error("QQ 扫码状态异常");
        }
    }

    public static void cancelQr(String gameKey) {
        QqPtQrAuthHelper.cancelQr(qrSessionKey(gameKey));
    }

    public static ChannelVerifyResult verifySession(Context context, String gameKey, ChannelConfig config) {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.MYAPP_QQ);
        if (cred == null) return ChannelVerifyResult.expired("未找到 QQ 登录凭据，请重新登录");
        String openid = cred.optString("openid", "");
        String atk = cred.optString("atk", "");
        String qqAppId = config.get("offerId");
        if (isBlank(openid) || isBlank(atk) || isBlank(qqAppId)) {
            return ChannelVerifyResult.expired("QQ 登录凭据不完整，请重新登录");
        }
        try {
            String url = "https://graph.qq.com/user/get_user_info"
                    + "?access_token=" + ChannelHttp.quoteStrict(atk)
                    + "&oauth_consumer_key=" + ChannelHttp.quoteStrict(qqAppId)
                    + "&openid=" + ChannelHttp.quoteStrict(openid);
            ChannelHttp.HttpResp resp = ChannelHttp.request(url, "GET");
            JSONObject json = null;
            try { json = new JSONObject(resp.body); } catch (Throwable ignored) {}
            if (resp.statusCode >= 200 && resp.statusCode <= 299 && json != null && json.optInt("ret", -1) == 0) {
                String nick = blankTo(json.optString("nickname", ""),
                        blankTo(cred.optString("nick", ""), openid));
                cred.put("nick", nick);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.MYAPP_QQ, cred);
                return ChannelVerifyResult.valid(nick);
            }
            return ChannelVerifyResult.expired("QQ 授权已过期或失效，请重新登录");
        } catch (IOException e) {
            return ChannelVerifyResult.networkError("网络连接异常，请检查网络后重试");
        } catch (Exception e) {
            return ChannelVerifyResult.expired("QQ 授权校验失败，请重新登录");
        }
    }

    public static String handleCodeCallback(Context context, String gameKey, ChannelConfig config,
                                            String code, String pf, String pfKey) throws Exception {
        String qqAppId = config.get("offerId");
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        JSONObject bodyObj = new JSONObject();
        bodyObj.put("appID", qqAppId);
        bodyObj.put("loginCode", code);
        String body = bodyObj.toString();
        String signStr = "POST\n/cmd/QQCodeLogin\njson\nysdk\n" + timestamp + "\n" + body;
        String digest = ChannelHttp.hmacSha256Base64(QQ_CODE_KEY, signStr);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "json");
        headers.put("Auth-Secret-ID", "ysdk");
        headers.put("Auth-Secret-Digest", digest);
        headers.put("Auth-Request-Time", timestamp);
        ChannelHttp.HttpResp resp = ChannelHttp.request(
                "https://ysdk.qq.com/cmd/QQCodeLogin?", "POST", headers, body, 15000, 20000);
        JSONObject json = new JSONObject(resp.body);
        if (json.optInt("code", -1) != 0) {
            throw new IllegalStateException("QQ 授权码交换失败 (code=" + json.optInt("code", -1) + ")");
        }
        JSONObject data = json.optJSONObject("data");
        if (data == null) throw new IllegalStateException("QQ 授权返回缺少 data");
        if (data.optInt("ret", -1) != 0) {
            throw new IllegalStateException("QQ 登录校验失败 (ret=" + data.optInt("ret", -1) + ")");
        }
        String openid = data.optString("openID");
        String atk = data.optString("accessToken");
        long expiresIn = data.optLong("expiresIn", 5184000L);
        return saveQqSession(context, gameKey, qqAppId, openid, atk,
                data.optString("refreshToken"), expiresIn, pf, pfKey);
    }

    public static String handleImplicitCallback(Context context, String gameKey, ChannelConfig config,
                                                String accessToken, String openid, String payToken,
                                                long expiresIn) throws Exception {
        String qqAppId = config.get("offerId");
        String ts = String.valueOf(System.currentTimeMillis());
        String sig = ChannelHttp.md5Hex(ts + SIG_MAGIC);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("channel", "00000000");
        params.put("offerid", qqAppId);
        params.put("atk", accessToken);
        params.put("ptk", payToken);
        params.put("openid", openid);
        params.put("loginType", "0");
        params.put("loginplatform", "0");
        params.put("platform", "desktop_m_qq");
        params.put("isCheckATK", "1");
        params.put("isCheckPTK", "1");
        params.put("version", config.sdkVersion);
        params.put("sig", sig);
        params.put("timestamp", ts);
        params.put("appid", qqAppId);
        params.put("client_hope_switch", "1");
        params.put("anti_hope_switch", "1");
        params.put("visitor_switch", "-1");
        params.put("regChannel", "");
        String query = ChannelHttp.encodeForm(params);
        ChannelHttp.HttpResp resp = ChannelHttp.request(
                "https://ysdk.qq.com/auth/qq_verify_login?" + query, "GET",
                new LinkedHashMap<String, String>(), null, 15000, 20000);
        JSONObject json = new JSONObject(resp.body);
        if (resp.statusCode != 200 || json.optInt("ret", -1) != 0) {
            throw new IllegalStateException("QQ YSDK 验证失败 (ret=" + json.optInt("ret", -1) + ")");
        }
        String finalAtk = blankTo(json.optString("atk"), accessToken);
        String finalOpenId = blankTo(json.optString("openid"), openid);
        long finalExpire = json.optLong("atk_expire", expiresIn);
        if (finalExpire <= 0) finalExpire = 7200L;
        return saveQqSession(context, gameKey, qqAppId, finalOpenId, finalAtk,
                json.optString("rtk"), finalExpire, json.optString("pf"), json.optString("pfKey"));
    }

    private static String saveQqSession(Context context, String gameKey, String qqAppId,
                                        String openid, String atk, String rtk, long atkExpire,
                                        String pf, String pfKey)  throws Exception {
        if (isBlank(openid) || isBlank(atk)) {
            throw new IllegalStateException("QQ 未返回有效 openid 或 token");
        }
        String nick = take(openid, 10);
        try {
            String url = "https://graph.qq.com/user/get_user_info?access_token=" + ChannelHttp.quoteStrict(atk)
                    + "&oauth_consumer_key=" + ChannelHttp.quoteStrict(qqAppId)
                    + "&openid=" + ChannelHttp.quoteStrict(openid);
            ChannelHttp.HttpResp uResp = ChannelHttp.request(
                    url, "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
            JSONObject uJson = new JSONObject(uResp.body);
            String n = uJson.optString("nickname");
            if (isNotBlank(n)) nick = n;
        } catch (Throwable ignored) {}
        JSONObject prev = ChannelStore.loadCredJson(context, gameKey, ChannelType.MYAPP_QQ);
        JSONObject cred = new JSONObject();
        cred.put("openid", openid);
        cred.put("atk", atk);
        cred.put("rtk", rtk);
        cred.put("atkExpire", atkExpire);
        cred.put("issuedAt", System.currentTimeMillis() / 1000L);
        cred.put("pf", pf);
        cred.put("pfKey", pfKey);
        cred.put("nick", nick);
        cred.put("udid", blankTo(prev == null ? "" : prev.optString("udid"), ChannelHttp.randomHex(32)));
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.MYAPP_QQ, cred);
        return nick;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config)  throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.MYAPP_QQ);
        if (cred == null) return null;
        String openid = cred.optString("openid");
        String atk = cred.optString("atk");
        if (isBlank(openid) || isBlank(atk)) return null;

        JSONObject extraDataObj = new JSONObject();
        extraDataObj.put("login_type", 2);
        extraDataObj.put("session_id", "openid");
        extraDataObj.put("session_type", "kp_actoken");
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

        return new ChannelSession(ChannelType.MYAPP_QQ,
                ChannelType.MYAPP_QQ.loginChannel,
                ChannelType.MYAPP_QQ.loginChannel,
                config.sdkVersion,
                openid,
                atk,
                blankTo(cred.optString("udid"), ChannelHttp.randomHex(32)),
                blankTo(cred.optString("nick"), openid),
                extra,
                "qq_ok");
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static boolean isNotBlank(String s) { return !isBlank(s); }

    private static String blankTo(String s, String fallback) { return isBlank(s) ? fallback : s; }

    private static String take(String s, int n) {
        if (s == null) return "";
        return s.substring(0, Math.min(n, s.length()));
    }
}
