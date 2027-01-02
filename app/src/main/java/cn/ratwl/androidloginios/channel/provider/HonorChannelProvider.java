package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;

import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpResp;

/** 荣耀渠道 Provider（上游 Kotlin HonorChannelProvider.kt 的 Java 移植）。 */
public final class HonorChannelProvider {

    private HonorChannelProvider() {}

    private static final String ACCOUNT_APP_ID = "com.hihonor.id";
    private static final String ACCOUNT_VER = "9.0.2.351";
    private static final String IFACE_VER = "60101";
    private static final String GAME_CENTER_API = "https://gamecenter-api-drcn.hispace.hihonorcloud.com";
    private static final int APK_VER = 20014303;
    private static final String APK_VER_NAME = "2.0.14.301";
    private static final int CORE_VER = 80014303;
    private static final String AREA_ID = "1";
    private static final String CH_ID = "HONOR_01";
    private static final String AMS_PKG = "com.hihonor.gameassistant.gameservice";

    private static final Map<String, List<String>> SITES = new LinkedHashMap<>();
    static {
        SITES.put("1", Arrays.asList("hnid-drcn.cloud.hihonor.com", "hnid-drcn.platform.hihonorcloud.com", "login.platform.hihonorcloud.com"));
        SITES.put("5", Arrays.asList("hnid-dra.cloud.hihonor.com", "hnid-dra.platform.hihonorcloud.com", "hnoauth-login-dra.cloud.hihonor.com"));
        SITES.put("7", Arrays.asList("hnid-dre.cloud.hihonor.com", "hnid-dre.platform.hihonorcloud.com", "hnoauth-login-dre.cloud.hihonor.com"));
        SITES.put("8", Arrays.asList("hnid-drru.cloud.hihonor.com", "hnid-drru.platform.hihonorcloud.com", "hnoauth-login-drru.cloud.hihonor.com"));
    }

    private static final class PendingHonor {
        final String qrToken;
        final String qrCode;
        final String qrSiteId;
        Map<String, String> cookies;
        final String stage;
        final JSONObject grantCred;
        final long grantAt;
        final boolean done;
        final String nick;
        final long completedAt;

        PendingHonor(String qrToken, String qrCode, String qrSiteId, Map<String, String> cookies) {
            this(qrToken, qrCode, qrSiteId, cookies, "qr", null, 0L, false, "", 0L);
        }

        PendingHonor(String qrToken, String qrCode, String qrSiteId, Map<String, String> cookies,
                     String stage, JSONObject grantCred, long grantAt) {
            this(qrToken, qrCode, qrSiteId, cookies, stage, grantCred, grantAt, false, "", 0L);
        }

        PendingHonor(String qrToken, String qrCode, String qrSiteId, Map<String, String> cookies,
                     String stage, JSONObject grantCred, long grantAt,
                     boolean done, String nick, long completedAt) {
            this.qrToken = qrToken == null ? "" : qrToken;
            this.qrCode = qrCode == null ? "" : qrCode;
            this.qrSiteId = qrSiteId == null ? "" : qrSiteId;
            this.cookies = cookies;
            this.stage = stage == null ? "qr" : stage;
            this.grantCred = grantCred;
            this.grantAt = grantAt;
            this.done = done;
            this.nick = nick == null ? "" : nick;
            this.completedAt = completedAt;
        }

        static PendingHonor completed(String nick) {
            return new PendingHonor("", "", "1", new LinkedHashMap<String, String>(),
                    "qr", null, 0L, true, nick, System.currentTimeMillis());
        }
    }

    private static final class OAuthCodeResult {
        final String code;
        final String error;
        final String detail;

        OAuthCodeResult(String code, String error, String detail) {
            this.code = code;
            this.error = error;
            this.detail = detail;
        }
    }

    private static final class HonorGameSession {
        final JSONObject unionToken;
        final String displayName;

        HonorGameSession(JSONObject unionToken, String displayName) {
            this.unionToken = unionToken;
            this.displayName = displayName;
        }
    }

    /** 对应 Kotlin Pair<HttpResp, MutableMap<String, String>>。 */
    private static final class AccountPostResult {
        final HttpResp resp;
        final Map<String, String> cookies;

        AccountPostResult(HttpResp resp, Map<String, String> cookies) {
            this.resp = resp;
            this.cookies = cookies;
        }
    }

    private static final ConcurrentHashMap<String, PendingHonor> PENDING = new ConcurrentHashMap<>();

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static String blankTo(String value, String fallback) { return isBlank(value) ? fallback : value; }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static String ctrId() {
        return String.valueOf(System.currentTimeMillis()) + ChannelHttp.randomDigits(19);
    }

    private static JSONObject ensureDevice(Context context, String gameKey)  throws Exception {
        JSONObject prev = ChannelStore.loadDeviceJson(context, gameKey, "honor");
        if (!isBlank(prev.optString("accountDeviceId"))) return prev;
        JSONObject dev = new JSONObject();
        dev.put("accountDeviceId", UUID.randomUUID().toString());
        dev.put("deviceId", ChannelHttp.randomHex(64));
        dev.put("brand", "HONOR");
        dev.put("manufacturer", "HONOR");
        dev.put("phoneType", "PGT-AN10");
        dev.put("androidVersion", "13");
        ChannelStore.saveDeviceJson(context, gameKey, "honor", dev);
        return dev;
    }

    private static AccountPostResult accountPost(String site, int svcIdx, String path, String body,
                                                 String contentType, JSONObject dev,
                                                 Map<String, String> jar) throws Exception {
        return accountPost(site, svcIdx, path, body, contentType, dev, jar,
                Collections.<String, String>emptyMap(), null, 20000);
    }

    private static AccountPostResult accountPost(String site, int svcIdx, String path, String body,
                                                 String contentType, JSONObject dev,
                                                 Map<String, String> jar,
                                                 Map<String, String> extraQuery,
                                                 Map<String, String> gameHeaders) throws Exception {
        return accountPost(site, svcIdx, path, body, contentType, dev, jar, extraQuery, gameHeaders, 20000);
    }

    private static AccountPostResult accountPost(String site, int svcIdx, String path, String body,
                                                 String contentType, JSONObject dev,
                                                 Map<String, String> jar,
                                                 Map<String, String> extraQuery,
                                                 Map<String, String> gameHeaders,
                                                 int readTimeoutMs) throws Exception {
        List<String> hosts = SITES.get(site);
        if (hosts == null) hosts = SITES.get("1");
        Map<String, String> query = new LinkedHashMap<>();
        query.put("Version", IFACE_VER);
        query.put("cVersion", "HiHonorID_" + ACCOUNT_VER);
        query.put("blackScreen", "0");
        query.put("appBrand", "HONOR");
        query.put("ctrID", ctrId());
        if (extraQuery != null) query.putAll(extraQuery);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", contentType);
        headers.put("x-apk-version", ACCOUNT_VER);
        headers.put("PKG", ACCOUNT_APP_ID);
        headers.put("UUID", dev.optString("accountDeviceId"));
        if (gameHeaders != null) {
            headers.putAll(gameHeaders);
        } else {
            headers.put("Authorization", String.valueOf(System.currentTimeMillis()));
        }
        String ck = ChannelHttp.serializeCookies(jar);
        if (!isBlank(ck)) headers.put("Cookie", ck);
        String url = "https://" + hosts.get(svcIdx) + path + "?" + ChannelHttp.encodeForm(query);
        HttpResp resp = ChannelHttp.request(url, "POST", headers, body, 15000, readTimeoutMs);
        return new AccountPostResult(resp, ChannelHttp.mergeSetCookies(jar, resp.setCookies));
    }

    private static JSONObject terminalInfo(ChannelConfig config, JSONObject dev, String openId, String token)  throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("openId", openId);
        obj.put("accessToken", token);
        obj.put("randomId", dev.optString("deviceId"));
        obj.put("chId", CH_ID);
        obj.put("pName", config.get("packageName"));
        obj.put("apkVer", APK_VER);
        obj.put("apkVerName", APK_VER_NAME);
        obj.put("hman", dev.optString("brand", "HONOR"));
        obj.put("htype", dev.optString("phoneType", "PGT-AN10"));
        obj.put("osVer", dev.optString("androidVersion", "13"));
        obj.put("language", "zh_CN");
        return obj;
    }

    private static HonorGameSession parseGameSession(JSONObject data) {
        if (data == null) return null;
        if (data.has("errorCode") && !data.isNull("errorCode") && !"0".equals(data.optString("errorCode"))) return null;
        JSONObject wrap = data.optJSONObject("loginData");
        if (wrap == null) wrap = data.optJSONObject("data");
        if (wrap == null) return null;
        if (wrap.has("errorCode") && !wrap.isNull("errorCode") && !"0".equals(wrap.optString("errorCode"))) return null;
        JSONObject ld = wrap.optJSONObject("data");
        if (ld == null) ld = wrap;
        JSONObject ut = ld.optJSONObject("unionToken");
        if (ut == null) return null;
        if (isBlank(ut.optString("openId")) || isBlank(ut.optString("token"))) return null;
        return new HonorGameSession(ut, ld.optString("displayName"));
    }

    private static OAuthCodeResult exchangeOAuthCode(ChannelConfig config, JSONObject cred, JSONObject dev,
                                                     boolean grantPermission) throws Exception {
        String st = cred.optString("serviceToken");
        if (st.length() < 20) return new OAuthCodeResult("", "", "empty_st");
        String pkg = config.get("packageName");
        String appId = config.get("appId");
        String siteId = blankTo(cred.optString("siteId", "1"), "1");
        String transformed = st.substring(0, 20) + ChannelHttp.sha256Hex(st + ":" + pkg);
        Map<String, String> body = mapOf(
                "grant_type", "service_token",
                "service_token", transformed,
                "scope", "openid",
                "device_type", "6",
                "package_name", pkg,
                "siteId", siteId,
                "device_id", dev.optString("accountDeviceId"),
                "need_code", "true",
                "app_version", "",
                "client_id", appId
        );
        if (grantPermission) body.put("isPermissionGranted", "1");
        AccountPostResult post = accountPost(
                siteId,
                2,
                "/oauth2/v3/silent_token",
                ChannelHttp.encodeForm(body),
                "application/x-www-form-urlencoded; charset=UTF-8",
                dev,
                Collections.<String, String>emptyMap(),
                mapOf("client_id", appId),
                mapOf("PKG", pkg, "APPID", appId, "UID", cred.optString("userId"))
        );
        HttpResp resp = post.resp;
        JSONObject d = null;
        try { d = new JSONObject(resp.body); } catch (Throwable ignored) {}
        if (d == null) return new OAuthCodeResult("", "", "http=" + resp.statusCode);
        String code = d.isNull("code") ? "" : d.optString("code", "").trim();
        if (!code.isEmpty()) return new OAuthCodeResult(code, "", "");
        String err = d.isNull("error") ? "" : d.optString("error", "").trim();
        String subErr = d.isNull("sub_error") ? "" : d.optString("sub_error", "").trim();
        String errDesc = d.isNull("error_description") ? "" : d.optString("error_description", "").trim();
        if (errDesc.length() > 60) errDesc = errDesc.substring(0, 60);
        StringBuilder parts = new StringBuilder();
        if (!subErr.isEmpty()) parts.append("sub=").append(subErr).append(' ');
        if (!err.isEmpty()) parts.append("err=").append(err).append(' ');
        if (!errDesc.isEmpty()) parts.append(errDesc).append(' ');
        if (parts.length() == 0) parts.append("http=").append(resp.statusCode);
        return new OAuthCodeResult("", err, parts.toString().trim());
    }

    private static OAuthCodeResult exchangeOAuthCode(ChannelConfig config, JSONObject cred, JSONObject dev) throws Exception {
        return exchangeOAuthCode(config, cred, dev, false);
    }

    private static HonorGameSession aggregateLogin(ChannelConfig config, String oauthCode, JSONObject dev) throws Exception {
        JSONObject body = new JSONObject();
        body.put("amsPackageName", AMS_PKG);
        body.put("appId", config.get("appId"));
        body.put("oauthCode", oauthCode);
        body.put("realNameAuthMode", 0);
        body.put("scene", 0);
        body.put("trackingStr", "");
        body.put("tInfo", terminalInfo(config, dev, "", ""));
        Map<String, String> headers = mapOf(
                "apkVer", String.valueOf(APK_VER),
                "core-version", String.valueOf(CORE_VER),
                "Area-Id", AREA_ID,
                "sdk-version", String.valueOf(CORE_VER),
                "x-uuid", dev.optString("deviceId"),
                "Content-Type", "application/json"
        );
        HttpResp resp = ChannelHttp.request(
                GAME_CENTER_API + "/game/union/sdk/v1/aggregate/login",
                "POST",
                headers,
                body.toString(),
                15000,
                20000
        );
        JSONObject data;
        try { data = new JSONObject(resp.body); } catch (Throwable t) { data = null; }
        return parseGameSession(data);
    }

    private static HonorGameSession configLogin(ChannelConfig config, String openId, String token, JSONObject dev) throws Exception {
        JSONObject body = new JSONObject();
        body.put("amsPackageName", AMS_PKG);
        body.put("appVersionCode", 0);
        body.put("realNameAuthMode", 0);
        body.put("scene", 0);
        body.put("trackingStr", "");
        body.put("tInfo", terminalInfo(config, dev, openId, token));
        Map<String, String> headers = mapOf(
                "apkVer", String.valueOf(APK_VER),
                "core-version", String.valueOf(CORE_VER),
                "Area-Id", AREA_ID,
                "sdk-version", String.valueOf(CORE_VER),
                "x-uuid", dev.optString("deviceId"),
                "Content-Type", "application/json"
        );
        HttpResp resp = ChannelHttp.request(
                GAME_CENTER_API + "/game/union/sdk/v1/aggregate/configLogin",
                "POST",
                headers,
                body.toString(),
                15000,
                20000
        );
        JSONObject data;
        try { data = new JSONObject(resp.body); } catch (Throwable t) { data = null; }
        return parseGameSession(data);
    }

    public static QrStartResult startQr(Context context, String gameKey) throws Exception {
        JSONObject dev = ensureDevice(context, gameKey);
        Map<String, String> body = mapOf(
                "version", IFACE_VER,
                "appID", ACCOUNT_APP_ID,
                "loginChannel", "7000700",
                "reqClientType", "701",
                "confirmFlag", "1",
                "lang", "zh_CN"
        );
        AccountPostResult post = accountPost(
                "1",
                0,
                "/DimensionalCode/getqrInfo",
                ChannelHttp.encodeForm(body),
                "application/x-www-form-urlencoded; charset=UTF-8",
                dev,
                Collections.<String, String>emptyMap()
        );
        HttpResp resp = post.resp;
        Map<String, String> cookies = post.cookies;
        JSONObject info;
        try { info = new JSONObject(resp.body); } catch (Throwable t) { info = new JSONObject(); }
        String content = info.optString("content");
        String qrToken = info.optString("qrToken");
        String afterQuestion;
        int qIdx = content.indexOf('?');
        afterQuestion = qIdx >= 0 ? content.substring(qIdx + 1) : "";
        Map<String, String> query = ChannelHttp.parseQuery(afterQuestion);
        String qrCodeValue = query.get("qRCode");
        if (qrCodeValue == null) qrCodeValue = "";
        String qrCode = blankTo(qrCodeValue, info.optString("qrCode"));
        String qrSiteValue = query.get("qrSiteID");
        if (qrSiteValue == null) qrSiteValue = "";
        String qrSiteId = blankTo(qrSiteValue, "1");
        if (isBlank(content) || isBlank(qrToken) || isBlank(qrCode)) {
            throw new IllegalStateException("荣耀二维码获取失败");
        }
        PENDING.put(gameKey, new PendingHonor(qrToken, qrCode, qrSiteId, cookies));
        return new QrStartResult(content, null, content,
                "请使用手机扫码登录，或点下方「网页登录」");
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        PendingHonor p = PENDING.get(gameKey);
        if (p == null) return QrPollResult.expired("请先生成二维码");
        if (p.done && System.currentTimeMillis() - p.completedAt < 60000L) {
            return QrPollResult.success(p.nick);
        }
        if ("grant".equals(p.stage)) {
            if (System.currentTimeMillis() - p.grantAt < 300000L) {
                return QrPollResult.needGrant("该账号尚未授权此游戏", "请确认未登错账号或选错渠道（如华为服）");
            }
            PENDING.remove(gameKey);
            return QrPollResult.expired("授权已过期，请重新扫码");
        }
        if (isBlank(p.qrToken)) {
            PENDING.remove(gameKey);
            return QrPollResult.expired("请先生成二维码");
        }
        JSONObject dev = ensureDevice(context, gameKey);
        AccountPostResult post;
        try {
            post = accountPost(
                    p.qrSiteId,
                    0,
                    "/DimensionalCode/async",
                    ChannelHttp.encodeForm(mapOf("qrToken", p.qrToken)),
                    "application/x-www-form-urlencoded; charset=UTF-8",
                    dev,
                    p.cookies,
                    Collections.<String, String>emptyMap(),
                    null,
                    25000);
        } catch (SocketTimeoutException timeout) {
            return QrPollResult.pending("等待扫码或网页确认…");
        }
        HttpResp resp = post.resp;
        p.cookies = post.cookies;
        JSONObject scan;
        try { scan = new JSONObject(resp.body); } catch (Throwable t) { scan = new JSONObject(); }
        String rc;
        if (scan.has("resultCode")) {
            Object rcObj = scan.opt("resultCode");
            String rcStr = rcObj == null ? "" : rcObj.toString();
            rc = blankTo(rcStr, "0");
        } else {
            rc = "0";
        }
        if ("103000201".equals(rc)) {
            PENDING.remove(gameKey);
            return QrPollResult.expired("二维码已过期，请重新生成");
        }
        String scanUserId = scan.optString("userID");
        String scanCode = scan.optString("code");
        if (!("0".equals(rc) && !isBlank(scanUserId) && !isBlank(scanCode))) {
            if ("103000202".equals(rc)) {
                return QrPollResult.scanned("已扫码，请在手机端确认…");
            } else {
                return QrPollResult.pending("等待扫码或网页确认…");
            }
        }

        String site = blankTo(scan.optString("siteID", "1"), "1");
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><LoginByQrCodeReq>");
        xml.append("<version>").append(IFACE_VER).append("</version>");
        xml.append("<accountType>").append(ChannelHttp.escapeXml(scan.optString("accountType", "0"))).append("</accountType>");
        xml.append("<userAccount>").append(ChannelHttp.escapeXml(scan.optString("userAccount"))).append("</userAccount>");
        xml.append("<userID>").append(ChannelHttp.escapeXml(scanUserId)).append("</userID>");
        xml.append("<qrCode>").append(ChannelHttp.escapeXml(p.qrCode)).append("</qrCode>");
        xml.append("<qrSiteID>").append(ChannelHttp.escapeXml(p.qrSiteId)).append("</qrSiteID>");
        xml.append("<code>").append(ChannelHttp.escapeXml(scanCode)).append("</code>");
        xml.append("<appID>").append(ACCOUNT_APP_ID).append("</appID>");
        xml.append("<reqClientType>7</reqClientType><loginChannel>7000000</loginChannel>");
        xml.append("<osVersion>").append(ChannelHttp.escapeXml(dev.optString("androidVersion", "13"))).append("</osVersion><plmn></plmn>");
        xml.append("<uuid>").append(ChannelHttp.escapeXml(dev.optString("accountDeviceId"))).append("</uuid>");
        xml.append("<languageCode>zh_CN</languageCode><deviceSecure>0</deviceSecure>");
        xml.append("<mainAcctLogin>1</mainAcctLogin><clientID></clientID>");
        xml.append("<riskToken>").append(ChannelHttp.escapeXml(scan.optString("riskToken"))).append("</riskToken>");
        xml.append("<deviceInfo><deviceID>").append(ChannelHttp.escapeXml(dev.optString("accountDeviceId"))).append("</deviceID>");
        xml.append("<deviceType>6</deviceType><terminalType>Android</terminalType></deviceInfo>");
        xml.append("<loginType>1</loginType></LoginByQrCodeReq>");

        AccountPostResult exPost = accountPost(
                site,
                1,
                "/AccountServer/IDM/loginByQrCode",
                xml.toString(),
                "text/html; charset=UTF-8",
                dev,
                p.cookies
        );
        HttpResp exResp = exPost.resp;
        String st = ChannelHttp.parseXmlTag(exResp.body, "serviceToken");
        if (isBlank(st)) {
            return QrPollResult.error("荣耀换取 serviceToken 失败");
        }
        String userId = blankTo(ChannelHttp.parseXmlTag(exResp.body, "userID"), scanUserId);
        String nick = blankTo(ChannelHttp.parseXmlTag(exResp.body, "nickName"),
                blankTo(scan.optString("userAccount"), userId));

        JSONObject cred = new JSONObject();
        cred.put("serviceToken", st);
        cred.put("siteId", site);
        cred.put("userId", userId);
        cred.put("nick", nick);
        cred.put("updatedAt", System.currentTimeMillis());
        OAuthCodeResult oauthRes = exchangeOAuthCode(config, cred, dev);
        if (isBlank(oauthRes.code)) {
            if ("1301".equals(oauthRes.error)) {
                PENDING.put(gameKey, new PendingHonor("", "", "1", null,
                        "grant", cred, System.currentTimeMillis()));
                return QrPollResult.needGrant("该账号尚未授权此游戏", "请确认未登错账号或选错渠道（如华为服）");
            }
            PENDING.remove(gameKey);
            String suffix = isBlank(oauthRes.detail) ? "" : " (" + oauthRes.detail + ")";
            return QrPollResult.error("荣耀获取游戏授权码失败" + suffix);
        }
        HonorGameSession sessionData = aggregateLogin(config, oauthRes.code, dev);
        if (sessionData == null) {
            PENDING.remove(gameKey);
            return QrPollResult.error("荣耀游戏中心登录失败");
        }
        cred.put("unionToken", sessionData.unionToken);
        if (!isBlank(sessionData.displayName)) {
            nick = sessionData.displayName;
            cred.put("nick", nick);
        }
        ChannelStore.saveCredJson(context, gameKey, ChannelType.HONOR, cred);
        PENDING.put(gameKey, PendingHonor.completed(nick));
        return QrPollResult.success(nick);
    }

    public static QrPollResult confirmGrant(Context context, String gameKey, ChannelConfig config) throws Exception {
        PendingHonor p = PENDING.get(gameKey);
        JSONObject cred = p == null ? null : p.grantCred;
        if (p == null || !"grant".equals(p.stage) || cred == null
                || System.currentTimeMillis() - p.grantAt > 300_000L) {
            PENDING.remove(gameKey);
            return QrPollResult.expired("授权已过期，请重新扫码");
        }
        JSONObject dev = ensureDevice(context, gameKey);
        OAuthCodeResult oauthRes = exchangeOAuthCode(config, cred, dev, true);
        if (isBlank(oauthRes.code)) {
            PENDING.remove(gameKey);
            String suffix = isBlank(oauthRes.detail) ? "" : " (" + oauthRes.detail + ")";
            return QrPollResult.error("荣耀授权失败" + suffix);
        }
        HonorGameSession sessionData = aggregateLogin(config, oauthRes.code, dev);
        if (sessionData == null) {
            PENDING.remove(gameKey);
            return QrPollResult.error("荣耀游戏中心登录失败");
        }
        cred.put("unionToken", sessionData.unionToken);
        String nick = cred.optString("nick");
        if (!isBlank(sessionData.displayName)) {
            nick = sessionData.displayName;
            cred.put("nick", nick);
        }
        ChannelStore.saveCredJson(context, gameKey, ChannelType.HONOR, cred);
        PENDING.put(gameKey, PendingHonor.completed(nick));
        return QrPollResult.success(nick);
    }

    public static void cancelQr(String gameKey) {
        PENDING.remove(gameKey);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.HONOR);
        if (cred == null) return null;
        JSONObject dev = ensureDevice(context, gameKey);
        JSONObject unionToken = cred.optJSONObject("unionToken");
        String nick = cred.optString("nick");
        String diag = "cached";

        HonorGameSession refreshed = null;
        if (unionToken != null && !isBlank(unionToken.optString("openId")) && !isBlank(unionToken.optString("token"))) {
            try {
                refreshed = configLogin(config, unionToken.optString("openId"), unionToken.optString("token"), dev);
            } catch (Throwable t) {
                refreshed = null;
            }
            if (refreshed != null) diag = "cfg_ok";
        }
        if (refreshed == null && !isBlank(cred.optString("serviceToken"))) {
            try {
                OAuthCodeResult oauthRes = exchangeOAuthCode(config, cred, dev);
                refreshed = !isBlank(oauthRes.code) ? aggregateLogin(config, oauthRes.code, dev) : null;
            } catch (Throwable t) {
                refreshed = null;
            }
            if (refreshed != null) diag = "st_ok";
        }
        if (refreshed != null) {
            unionToken = refreshed.unionToken;
            cred.put("unionToken", unionToken);
            if (!isBlank(refreshed.displayName)) {
                nick = refreshed.displayName;
                cred.put("nick", nick);
            }
            cred.put("updatedAt", System.currentTimeMillis());
            ChannelStore.saveCredJson(context, gameKey, ChannelType.HONOR, cred);
        }
        JSONObject ut = unionToken;
        if (ut == null) return null;
        String openId = ut.optString("openId");
        String token = ut.optString("token");
        if (isBlank(openId) || isBlank(token)) return null;

        Map<String, String> extra = mapOf(
                "get_access_token", "1",
                "realname", "{\"realname_type\":0,\"duration\":0}"
        );
        return new ChannelSession(ChannelType.HONOR,
                ChannelType.HONOR.loginChannel, ChannelType.HONOR.loginChannel,
                config.sdkVersion, openId, token, dev.optString("accountDeviceId"),
                blankTo(nick, openId), extra, diag);
    }
}
