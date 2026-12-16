package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.UcAccountChoice;
import cn.ratwl.androidloginios.channel.ChannelModels.UcLoginResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;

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

    private static final Map<String, String> HOST_MAP = new LinkedHashMap<String, String>();

    static {
        HOST_MAP.put("unifiedAccount.sendSmsCode", "sdk-account.9game.cn");
        HOST_MAP.put("unifiedAccount.loginBySmsCode", "sdk-account.9game.cn");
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
        if (host == null) host = DEFAULT_HOST;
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

    public static void sendSms(Context context, String gameKey, ChannelConfig config, String mobile)
            throws Exception {
        sendSms(context, gameKey, config, mobile, "86");
    }

    public static void sendSms(Context context, String gameKey, ChannelConfig config,
                               String mobile, String countryCode) throws Exception {
        String m = mobile.trim();
        String cc = blankTo(trimToEmpty(countryCode), "86");
        if (m.isEmpty()) throw new IllegalArgumentException("请输入手机号");

        JSONObject dev = initConfig(context, gameKey, config, false);
        JSONObject reqData = new JSONObject();
        reqData.put("mobile", m);
        reqData.put("countryCode", cc);

        JSONObject res = callApi(config, dev, "unifiedAccount.sendSmsCode", reqData);
        JSONObject st = res.optJSONObject("state");
        if (st != null && st.optInt("code", -1) == 1) return;

        if (isNotBlank(dev.optString("si"))) {
            dev.put("rsaVer", INIT_RSA_VER);
            dev.put("rsaPubKeyB64", INIT_RSA_PUB_KEY_B64);
            dev.put("si", "");
            JSONObject reinit = initConfig(context, gameKey, config, true);
            JSONObject retry = callApi(config, reinit, "unifiedAccount.sendSmsCode", reqData);
            JSONObject st2 = retry.optJSONObject("state");
            if (st2 != null && st2.optInt("code", -1) == 1) return;
            throw new IllegalStateException(blankTo(safeMsg(st2),
                    "发送失败 (code=" + stateCodeText(st2) + ")"));
        }
        throw new IllegalStateException(blankTo(safeMsg(st),
                "发送失败 (code=" + stateCodeText(st) + ")"));
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode) {
        return loginBySms(context, gameKey, config, mobile, smsCode, "86", null, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode) {
        return loginBySms(context, gameKey, config, mobile, smsCode, countryCode, null, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode,
                                            String serviceTicket) {
        return loginBySms(context, gameKey, config, mobile, smsCode, countryCode, serviceTicket, null);
    }

    public static UcLoginResult loginBySms(Context context, String gameKey, ChannelConfig config,
                                            String mobile, String smsCode, String countryCode,
                                            String serviceTicket, String accountId) {
        try {
            String m = trimToEmpty(mobile);
            String code = trimToEmpty(smsCode);
            String cc = blankTo(trimToEmpty(countryCode), "86");
            if (m.isEmpty() || code.isEmpty()) {
                return UcLoginResult.error("请输入手机号和验证码");
            }

            JSONObject dev = initConfig(context, gameKey, config, false);
            JSONObject reqData = new JSONObject();
            reqData.put("mobile", m);
            reqData.put("countryCode", cc);
            reqData.put("smsCode", code);
            reqData.put("loginType", 1);
            if (!isNullOrBlank(serviceTicket)) reqData.put("serviceTicket", serviceTicket);
            if (!isNullOrBlank(accountId)) reqData.put("accountId", accountId);

            JSONObject res = callApi(config, dev, "unifiedAccount.loginBySmsCode", reqData);
            JSONObject st = res.optJSONObject("state");
            int sc = st == null ? -1 : st.optInt("code", -1);

            if (sc == 214) {
                JSONObject d = res.optJSONObject("data");
                if (d == null) d = new JSONObject();
                JSONArray rawList = d.optJSONArray("accountList");
                List<UcAccountChoice> accounts = new ArrayList<UcAccountChoice>();
                if (rawList != null) {
                    for (int i = 0; i < rawList.length(); i++) {
                        JSONObject a = rawList.optJSONObject(i);
                        if (a == null) continue;
                        String aid = a.optString("accountId");
                        if (isBlank(aid)) continue;
                        String desc = a.optString("description").trim();
                        String rem = a.optString("accountRemark").trim();
                        String label;
                        if (!desc.isEmpty() && !rem.isEmpty()) {
                            label = desc + " (" + rem + ")";
                        } else if (!desc.isEmpty()) {
                            label = desc;
                        } else if (!rem.isEmpty()) {
                            label = rem;
                        } else {
                            label = "账号 " + (i + 1);
                        }
                        accounts.add(new UcAccountChoice(aid, label));
                    }
                }
                return UcLoginResult.needSelectAccount(
                        blankTo(d.optString("mobile"), m),
                        d.optString("serviceTicket"),
                        accounts);
            }

            if (sc == 1) {
                JSONObject d = res.optJSONObject("data");
                if (d == null) d = new JSONObject();
                String sid = d.optString("sid").trim();
                String aid = blankTo(d.optString("accountId"), d.optString("ucid")).trim();
                if (sid.isEmpty() || aid.isEmpty()) {
                    return UcLoginResult.error("九游未返回有效 sid 或 accountId");
                }
                long timeout = d.optLong("timeout", 86400L);
                String nick = blankTo(
                        blankTo(
                                blankTo(d.optString("nickName"), d.optString("userName")),
                                d.optString("mobile")),
                        aid);
                JSONObject cred = new JSONObject();
                cred.put("sid", sid);
                cred.put("accountId", aid);
                cred.put("refreshToken", d.optString("refreshToken"));
                cred.put("sidExpireTime", System.currentTimeMillis() / 1000L + timeout);
                cred.put("nick", nick);
                cred.put("updatedAt", System.currentTimeMillis());
                ChannelStore.saveCredJson(context, gameKey, ChannelType.UC, cred);
                return UcLoginResult.success(nick);
            }

            return UcLoginResult.error(blankTo(safeMsg(st), "登录失败 (code=" + sc + ")"));
        } catch (Throwable err) {
            return UcLoginResult.error(err.getMessage() != null ? err.getMessage() : "请求异常");
        }
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config)  throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.UC);
        if (cred == null) return null;

        String sid = cred.optString("sid");
        String aid = cred.optString("accountId");
        String refreshToken = cred.optString("refreshToken");
        if (isBlank(sid) && isBlank(refreshToken)) return null;

        long now = System.currentTimeMillis() / 1000L;
        long expireTime = cred.optLong("sidExpireTime", 0L);
        boolean needRefresh = isBlank(sid) || isBlank(aid)
                || (expireTime > 0L && now >= expireTime - 300L);
        String diag = "cached";

        if (needRefresh && isNotBlank(refreshToken) && isNotBlank(sid)) {
            try {
                JSONObject dev = initConfig(context, gameKey, config, false);
                JSONObject req = new JSONObject();
                req.put("sid", sid);
                req.put("refreshToken", refreshToken);
                JSONObject res = callApi(config, dev, "ucid.user.refreshLogin", req);
                JSONObject st = res.optJSONObject("state");
                JSONObject d = res.optJSONObject("data");
                if (st != null && st.optInt("code", -1) == 1
                        && d != null && isNotBlank(d.optString("sid"))) {
                    sid = d.optString("sid");
                    String refreshedAid = blankTo(d.optString("accountId"), d.optString("ucid"));
                    if (isNotBlank(refreshedAid)) aid = refreshedAid;
                    String refreshedToken = d.optString("refreshToken");
                    if (isNotBlank(refreshedToken)) cred.put("refreshToken", refreshedToken);
                    cred.put("sid", sid);
                    cred.put("accountId", aid);
                    cred.put("sidExpireTime", now + d.optLong("timeout", 86400L));
                    cred.put("updatedAt", System.currentTimeMillis());
                    ChannelStore.saveCredJson(context, gameKey, ChannelType.UC, cred);
                    diag = "rt_ok";
                }
            } catch (Throwable ignored) {}
        }

        if (isBlank(sid) || isBlank(aid)) return null;

        JSONObject dev = ensureDevice(context, gameKey);
        Map<String, String> extra = new LinkedHashMap<String, String>();
        extra.put("get_access_token", "1");
        extra.put("realname", "{\"realname_type\":0,\"age\":22}");
        return new ChannelSession(
                ChannelType.UC,
                ChannelType.UC.loginChannel,
                ChannelType.UC.loginChannel,
                config.sdkVersion,
                aid,
                sid,
                dev.optString("csid"),
                blankTo(cred.optString("nick"), aid),
                extra,
                diag);
    }
}
