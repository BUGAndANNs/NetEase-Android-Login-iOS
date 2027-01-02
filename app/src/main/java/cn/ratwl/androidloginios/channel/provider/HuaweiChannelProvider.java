package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;

import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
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
import cn.ratwl.androidloginios.proxy.ProxyLog;

/** 华为渠道 Provider（上游 Kotlin HuaweiChannelProvider.kt 的 Java 移植）。 */
public final class HuaweiChannelProvider {

    private HuaweiChannelProvider() {}

    private static final String QR_HOST = "https://id1.cloud.huawei.com";
    private static final String AS_HOST = "https://setting1.hicloud.com";
    private static final String OAUTH_HOST = "https://oauth-login.platform.hicloud.com";
    private static final String GAME_API = "https://jgw-drcn.jos.dbankcloud.cn/gameservice/api/gbClientApi";
    private static final String VER = "53000";
    private static final String UA = "com.huawei.hwid/5.3.0.312 (Linux; Android 12; SM-G9910) RestClient/5.3.0.312";

    /** 对应上游 ProxyDebugFlags.ENABLE_DEBUG_SETTINGS（源码中的编译期常量 false）。 */
    private static final boolean ENABLE_DEBUG_SETTINGS = false;

    private static final class PendingHuawei {
        final String qrToken;
        final String qrCode;
        Map<String, String> cookies;
        final boolean done;
        final String nick;
        final long completedAt;

        PendingHuawei(String qrToken, String qrCode, Map<String, String> cookies) {
            this(qrToken, qrCode, cookies, false, "", 0L);
        }

        PendingHuawei(String qrToken, String qrCode, Map<String, String> cookies,
                      boolean done, String nick, long completedAt) {
            this.qrToken = qrToken == null ? "" : qrToken;
            this.qrCode = qrCode == null ? "" : qrCode;
            this.cookies = cookies == null ? new LinkedHashMap<String, String>() : cookies;
            this.done = done;
            this.nick = nick == null ? "" : nick;
            this.completedAt = completedAt;
        }
    }

    /** 对应 Kotlin Pair<HttpResp, MutableMap<String, String>>。 */
    private static final class HwPostResult {
        final HttpResp resp;
        final Map<String, String> cookies;

        HwPostResult(HttpResp resp, Map<String, String> cookies) {
            this.resp = resp;
            this.cookies = cookies;
        }
    }

    private static final ConcurrentHashMap<String, PendingHuawei> PENDING = new ConcurrentHashMap<>();

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static String blankTo(String value, String fallback) { return isBlank(value) ? fallback : value; }

    private static String ctrId() {
        return String.valueOf(System.currentTimeMillis()) + ChannelHttp.randomDigits(19);
    }

    private static JSONObject ensureDevice(Context context, String gameKey)  throws Exception {
        JSONObject prev = ChannelStore.loadDeviceJson(context, gameKey, "huawei");
        if (!isBlank(prev.optString("device_uuid"))) return prev;
        JSONObject dev = new JSONObject();
        dev.put("device_uuid", UUID.randomUUID().toString());
        dev.put("deviceId", ChannelHttp.randomHex(64));
        dev.put("deviceIdType", 4);
        dev.put("brand", "HUAWEI");
        dev.put("manufacturer", "HUAWEI");
        dev.put("phoneType", "ALN-AL00");
        dev.put("androidVersion", "12");
        ChannelStore.saveDeviceJson(context, gameKey, "huawei", dev);
        return dev;
    }

    private static HwPostResult hwPost(String url, String body, String contentType,
                                       Map<String, String> jar) throws Exception {
        return hwPost(url, body, contentType, jar, 20000);
    }

    private static HwPostResult hwPost(String url, String body, String contentType,
                                       Map<String, String> jar, int readTimeoutMs) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", contentType);
        headers.put("Authorization", String.valueOf(System.currentTimeMillis()));
        headers.put("User-Agent", UA);
        String ck = ChannelHttp.serializeCookies(jar);
        if (!isBlank(ck)) headers.put("Cookie", ck);
        HttpResp resp = ChannelHttp.request(url + "&ctrID=" + ctrId(), "POST", headers, body, 15000, readTimeoutMs);
        Map<String, String> merged = ChannelHttp.mergeSetCookies(jar, resp.setCookies);
        return new HwPostResult(resp, merged);
    }

    public static QrStartResult startQr(Context context, String gameKey) throws Exception {
        ensureDevice(context, gameKey);
        String url = QR_HOST + "/DimensionalCode/getqrInfo?Version=" + VER
                + "&cVersion=HwID_5.3.0.312&blackScreen=0&appBrand=HUAWEI";
        String body = "version=53000&appID=com.huawei.hwid&loginChannel=7000700&reqClientType=701&confirmFlag=1&lang=zh_CN";
        HwPostResult post = hwPost(url, body, "application/x-www-form-urlencoded; charset=UTF-8",
                Collections.<String, String>emptyMap());
        HttpResp resp = post.resp;
        JSONObject data;
        try { data = new JSONObject(resp.body); } catch (Throwable t) { data = new JSONObject(); }
        String qrToken = data.optString("qrToken");
        String content = data.optString("content");
        if (isBlank(qrToken) || isBlank(content)) {
            throw new IllegalStateException("华为二维码获取失败 (HTTP " + resp.statusCode + ")");
        }
        PENDING.put(gameKey, new PendingHuawei(qrToken, data.optString("qrCode"), post.cookies));
        return new QrStartResult(content, null, content,
                "请使用手机扫码登录，或点下方「网页登录」");
    }

    public static QrPollResult pollQr(Context context, String gameKey) throws Exception {
        PendingHuawei p = PENDING.get(gameKey);
        if (p == null) return QrPollResult.expired("请先生成二维码");
        if (p.done && System.currentTimeMillis() - p.completedAt < 60000L) {
            return QrPollResult.success(p.nick);
        }
        if (isBlank(p.qrToken)) {
            PENDING.remove(gameKey);
            return QrPollResult.expired("请先生成二维码");
        }
        String url = QR_HOST + "/DimensionalCode/async?Version=" + VER
                + "&cVersion=HwID_5.3.0.312&blackScreen=0&appBrand=HUAWEI";
        HwPostResult post;
        try {
            post = hwPost(url,
                    "qrToken=" + ChannelHttp.quoteStrict(p.qrToken),
                    "application/x-www-form-urlencoded; charset=UTF-8",
                    p.cookies, 25000);
        } catch (SocketTimeoutException timeout) {
            return QrPollResult.pending("等待扫码或网页确认…");
        }
        HttpResp resp = post.resp;
        p.cookies = post.cookies;
        JSONObject scan;
        try { scan = new JSONObject(resp.body); } catch (Throwable t) { scan = new JSONObject(); }
        String rc = "0";
        if (scan.has("resultCode")) {
            Object rcObj = scan.opt("resultCode");
            rc = rcObj == null ? "0" : rcObj.toString();
            if (isBlank(rc)) rc = "0";
        }
        if ("103000201".equals(rc)) {
            PENDING.remove(gameKey);
            return QrPollResult.expired("二维码已过期，请重新生成");
        }
        String userId = scan.optString("userID");
        if (isBlank(userId)) {
            if (ENABLE_DEBUG_SETTINGS) {
                Iterator<String> keyIt = scan.keys();
                List<String> keyList = new ArrayList<>();
                while (keyIt.hasNext()) keyList.add(keyIt.next());
                String keys = String.join(",", keyList);
                String dbgRc = blankTo(rc, scan.optString("errorCode"));
                ProxyLog.add("[DBG][华为] async HTTP " + resp.statusCode + " pending (rc=" + dbgRc + ", keys=[" + keys + "])");
            }
            if ("103000202".equals(rc)) {
                return QrPollResult.scanned("已扫码，请在手机端确认…");
            }
            return QrPollResult.pending("等待扫码或网页确认…");
        }
        if (ENABLE_DEBUG_SETTINGS) {
            ProxyLog.add("[DBG][华为] async 已拿到授权，开始 loginByQrCode (site="
                    + scan.optString("siteID", "1") + ", acctType=" + scan.optString("accountType", "0") + ")");
        }

        JSONObject dev = ensureDevice(context, gameKey);
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><LoginByQrCodeReq>");
        xml.append("<version>").append(VER).append("</version>");
        xml.append("<accountType>").append(ChannelHttp.escapeXml(scan.optString("accountType", "0"))).append("</accountType>");
        xml.append("<userAccount>").append(ChannelHttp.escapeXml(scan.optString("userAccount"))).append("</userAccount>");
        xml.append("<userID>").append(ChannelHttp.escapeXml(userId)).append("</userID>");
        xml.append("<qrCode>").append(ChannelHttp.escapeXml(p.qrCode)).append("</qrCode>");
        xml.append("<qrSiteID>").append(ChannelHttp.escapeXml(scan.optString("siteID", "1"))).append("</qrSiteID>");
        xml.append("<code>").append(ChannelHttp.escapeXml(scan.optString("code"))).append("</code>");
        xml.append("<appID>com.huawei.hwid</appID>");
        xml.append("<reqClientType>7</reqClientType><loginChannel>7000000</loginChannel>");
        xml.append("<osVersion>12</osVersion><plmn></plmn>");
        xml.append("<uuid>").append(ChannelHttp.escapeXml(dev.optString("device_uuid"))).append("</uuid>");
        xml.append("<languageCode>zh_CN</languageCode><deviceSecure>0</deviceSecure>");
        xml.append("<mainAcctLogin>1</mainAcctLogin><clientID></clientID><riskToken></riskToken>");
        xml.append("<deviceInfo><deviceID>").append(ChannelHttp.escapeXml(dev.optString("device_uuid"))).append("</deviceID>");
        xml.append("<deviceType>6</deviceType><terminalType>Android</terminalType></deviceInfo>");
        xml.append("<loginType>1</loginType></LoginByQrCodeReq>");

        String exUrl = AS_HOST + "/AccountServer/IDM/loginByQrCode?Version=" + VER
                + "&cVersion=HwID_5.3.0.312&blackScreen=0&appBrand=HUAWEI";
        HttpResp exResp = hwPost(exUrl, xml.toString(), "text/html; charset=UTF-8", p.cookies).resp;
        String st = ChannelHttp.parseXmlTag(exResp.body, "serviceToken");
        if (isBlank(st)) {
            String errCode = ChannelHttp.parseXmlTag(exResp.body, "errorCode");
            String errDesc = ChannelHttp.parseXmlTag(exResp.body, "errorDesc");
            if (ENABLE_DEBUG_SETTINGS) {
                ProxyLog.add("[DBG][华为] loginByQrCode 失败: HTTP " + exResp.statusCode
                        + " errCode=" + errCode + " errDesc=" + errDesc);
            }
            return QrPollResult.error("华为换取 serviceToken 失败" + (!isBlank(errCode) ? " (" + errCode + ")" : ""));
        }
        String nick = blankTo(ChannelHttp.parseXmlTag(exResp.body, "nickName"),
                blankTo(scan.optString("userAccount"), userId));

        JSONObject cred = new JSONObject();
        cred.put("serviceToken", st);
        cred.put("userId", userId);
        cred.put("nick", nick);
        cred.put("accessToken", "");
        cred.put("expiredTime", 0L);
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.HUAWEI, cred);
        PENDING.put(gameKey, new PendingHuawei("", "", new LinkedHashMap<String, String>(),
                true, nick, System.currentTimeMillis()));
        return QrPollResult.success(nick);
    }

    public static void cancelQr(String gameKey) {
        PENDING.remove(gameKey);
    }

    private static String ensureGameAccessToken(ChannelConfig config, JSONObject cred, JSONObject dev,
                                                boolean needOpenId) throws Exception {
        return ensureGameAccessToken(config, cred, dev, needOpenId, false);
    }

    private static String ensureGameAccessToken(ChannelConfig config, JSONObject cred, JSONObject dev,
                                                boolean needOpenId, boolean forceRefresh) throws Exception {
        long now = System.currentTimeMillis() / 1000L;
        String existing = cred.optString("accessToken");
        long expiredTime = cred.optLong("expiredTime", 0L);
        if (!forceRefresh && !isBlank(existing) && expiredTime > now + 60L
                && (!needOpenId || !isBlank(cred.optString("openId")))) return existing;
        String st = cred.optString("serviceToken");
        if (st.length() < 20) return "";
        String pkg = config.get("packageName");
        String appId = config.get("appId");
        String transformed = st.substring(0, 20) + ChannelHttp.sha256Hex(st + ":" + pkg);
        String url = OAUTH_HOST + "/oauth2/v3/silent_token?client_id=" + appId
                + "&sdkVersion=61400300&ctrID=" + ctrId();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "service_token");
        form.put("service_token", transformed);
        form.put("scope", "openid");
        form.put("device_type", "6");
        form.put("package_name", pkg);
        form.put("siteId", "1");
        form.put("device_id", dev.optString("device_uuid"));
        form.put("need_code", "true");
        form.put("client_id", appId);
        String body = ChannelHttp.encodeForm(form);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Authorization", String.valueOf(System.currentTimeMillis()));
        headers.put("User-Agent", UA);
        HttpResp resp = ChannelHttp.request(url, "POST", headers, body, 15000, 20000);
        JSONObject data;
        try { data = new JSONObject(resp.body); } catch (Throwable t) { data = new JSONObject(); }
        String at = data.optString("access_token");
        if (isBlank(at) || data.has("error")) return "";
        long ttl = data.optLong("expire_in", data.optLong("expires_in", 3600L));
        cred.put("accessToken", at);
        String openId = data.optString("open_id");
        if (!isBlank(openId)) cred.put("openId", openId);
        cred.put("expiredTime", now + ttl);
        return at;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        return prepareSession(context, gameKey, config, false);
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config,
                                                boolean forceRefresh) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.HUAWEI);
        if (cred == null) return null;
        if (isBlank(cred.optString("serviceToken"))) return null;
        JSONObject dev = ensureDevice(context, gameKey);

        if (config.getBoolean("openidAuth")) {
            String at = ensureGameAccessToken(config, cred, dev, true, forceRefresh);
            ChannelStore.saveCredJson(context, gameKey, ChannelType.HUAWEI, cred);
            String openId = cred.optString("openId");
            if (isBlank(at) || isBlank(openId)) return null;
            JSONObject sdkInfo = new JSONObject();
            sdkInfo.put("openid", openId);
            sdkInfo.put("accessToken", at);
            sdkInfo.put("transtition_version", 2);
            JSONObject extraObj = new JSONObject();
            extraObj.put("playerLevel", "0");
            extraObj.put("sdk_info", sdkInfo);
            String extraData = extraObj.toString();
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("anonymous", "");
            extra.put("get_access_token", "1");
            extra.put("extra_data", extraData);
            extra.put("timestamp", "");
            extra.put("realname", "{\"realname_type\":0,\"duration\":0}");
            return new ChannelSession(ChannelType.HUAWEI,
                    ChannelType.HUAWEI.loginChannel, ChannelType.HUAWEI.loginChannel,
                    config.sdkVersion, openId, at, dev.optString("device_uuid"),
                    blankTo(cred.optString("nick"), openId), extra, "hw_openid_ok");
        }

        JSONObject authData = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String at = ensureGameAccessToken(config, cred, dev, false, forceRefresh && attempt == 0);
            if (isBlank(at)) return null;
            String appId = config.get("appId");
            Map<String, String> bodyParams = new LinkedHashMap<>();
            bodyParams.put("hmsSdkVersionCode", "60100302");
            bodyParams.put("hmsSdkVersionName", "6.1.0.302");
            bodyParams.put("hmsApkVersionName", "6.14.0.302");
            bodyParams.put("hmsApkVersionCode", "61400302");
            bodyParams.put("kitver", "61400300");
            bodyParams.put("thirdAppVersion", "1.5.99");
            bodyParams.put("clientPackage", "com.huawei.gamebox");
            bodyParams.put("locale", "zh_CN");
            bodyParams.put("timeZone", "Asia/Shanghai");
            bodyParams.put("serviceType", "47");
            bodyParams.put("odm", "0");
            bodyParams.put("countryCode", "CN");
            bodyParams.put("deviceId", dev.optString("deviceId"));
            bodyParams.put("deviceIdType", String.valueOf(dev.optInt("deviceIdType", 4)));
            bodyParams.put("brand", dev.optString("brand", "HUAWEI"));
            bodyParams.put("manufacturer", dev.optString("manufacturer", "HUAWEI"));
            bodyParams.put("phoneType", dev.optString("phoneType", "ALN-AL00"));
            bodyParams.put("androidVersion", dev.optString("androidVersion", "12"));
            bodyParams.put("method", "client.hms.gs.getGameAuthSign");
            bodyParams.put("appId", appId);
            bodyParams.put("cpId", config.get("cpId"));
            bodyParams.put("gamePackage", config.get("packageName"));
            bodyParams.put("idType", "2");
            bodyParams.put("gamePopTime", "0");
            bodyParams.put("extraBody", "json=" + new JSONObject().put("appId", appId));
            bodyParams.put("accessToken", at);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/x-www-form-urlencoded");
            headers.put("User-Agent", "com.huawei.hms.game/6.14.0.300 (Linux; Android 12; "
                    + dev.optString("phoneType", "ALN-AL00") + ") RestClient/7.0.6.300");
            HttpResp resp = ChannelHttp.request(GAME_API, "POST", headers,
                    ChannelHttp.encodeForm(bodyParams), 15000, 20000);
            JSONObject d;
            try { d = new JSONObject(resp.body); } catch (Throwable t) { d = new JSONObject(); }
            if ("0".equals(d.optString("rtnCode")) && !isBlank(d.optString("playerId"))
                    && !isBlank(d.optString("gameAuthSign")) && !isBlank(d.optString("ts"))) {
                authData = d;
                break;
            }
            if ("2".equals(d.optString("rtnCode"))) {
                cred.put("accessToken", "");
                cred.put("expiredTime", 0L);
            } else {
                break;
            }
        }

        ChannelStore.saveCredJson(context, gameKey, ChannelType.HUAWEI, cred);
        if (authData == null) return null;
        String playerLevel;
        if (authData.has("playerLevel") && !authData.isNull("playerLevel")) {
            Object plv = authData.opt("playerLevel");
            playerLevel = blankTo(plv == null ? "" : plv.toString(), "1");
        } else {
            playerLevel = "1";
        }
        boolean useExtraSdkInfo = config.getBoolean("extraSdkInfo");
        String extraData;
        if (useExtraSdkInfo) {
            JSONObject sdkInfo = new JSONObject();
            sdkInfo.put("transtition_version", 1);
            sdkInfo.put("openId", authData.optString("openId"));
            sdkInfo.put("accessToken", cred.optString("accessToken"));
            JSONObject extraObj = new JSONObject();
            extraObj.put("playerLevel", playerLevel);
            extraObj.put("sdk_info", sdkInfo);
            extraData = extraObj.toString();
        } else {
            extraData = playerLevel;
        }
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("anonymous", "");
        extra.put("get_access_token", useExtraSdkInfo ? "1" : "0");
        extra.put("extra_data", extraData);
        extra.put("timestamp", authData.optString("ts"));
        extra.put("realname", "{\"realname_type\":0,\"duration\":0}");
        return new ChannelSession(ChannelType.HUAWEI,
                ChannelType.HUAWEI.loginChannel, ChannelType.HUAWEI.loginChannel,
                config.sdkVersion, authData.optString("playerId"), authData.optString("gameAuthSign"),
                dev.optString("device_uuid"), blankTo(cred.optString("nick"), authData.optString("playerId")),
                extra, "hw_sign_ok");
    }
}
