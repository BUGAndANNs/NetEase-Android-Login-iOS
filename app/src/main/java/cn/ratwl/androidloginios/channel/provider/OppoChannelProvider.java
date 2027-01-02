package cn.ratwl.androidloginios.channel.provider;

import android.content.Context;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.QrPollResult;
import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpRawResp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpResp;

/** OPPO 渠道 Provider（上游 Kotlin OppoChannelProvider.kt 的 Java 移植）。 */
public final class OppoChannelProvider {

    private OppoChannelProvider() {}

    public static final String LOGIN_URL = "https://muc.heytap.com/account-external-sdk/login";
    public static final String WEBVIEW_UA =
            "Mozilla/5.0 (Linux; Android 12.0.0; MI=8 Build/V417IR; wv) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/101.0.4951.61 "
                    + "Safari/537.36 DayNight/0 ColorOSVersion/ language/zh languageTag/zh-CN "
                    + "locale/zh_CN timeZone/Asia/Shanghai model/MI appPackageName/com.heytap.htms "
                    + "appVersion/2012701 foldMode/ largeScreen/false displayWidth/1600 displayHeight/864 "
                    + "realScreenWidth/1600 realScreenHeight/900 navHeight/72 isThird/1 X-BusinessSystem/other "
                    + "hardwareType/Mobile isMagicWindow/0 isTalkBackState/0 JSBridge/2 ClientType/UserCenter "
                    + "usercenter/2.1.27_efe796d_250819_outgoing_dom_f91d222_250808 WebFitMethod/1 switchHost/1 "
                    + "localstorageEncrypt/1 deepThemeColor/rgba(0,189,19,1.0) themeColor/rgba(0,189,19,1.0) "
                    + "isPanel/0 regionCode/CN Business/account";

    private static final String PKG_ACCOUNT_SDK = "com.oplus.account.open.sdk";
    private static final String PKG_HOST = "com.heytap.htms";
    private static final int APP_VERSION = 2012701;
    private static final String APP_VERSION_STR = "2012701";
    private static final String BIZK = "3cd48b0c781835478b0a1783a9eff0c9";
    private static final String BIZK_SECRET = "6CyfIPKEDKF0RIR3fdtFsQ==";
    private static final String BIZ_APP_KEY = "cd73441423364d90a6ac6fe2bc727542";
    private static final String APP_ID = "31288517";
    private static final String PKG_NAME_SIGN = "00e7ec6745698936072925f64fc2a3e8";
    private static final String OPEN_ACCOUNT_BASE = "https://uc-client-cn.heytapmobi.com";
    private static final String AUTH_VERIFY_BASE = "https://client-uc.heytapmobi.com";
    private static final String GAMESDK_BASE = "https://isdk.heytapmobi.com";

    private static final String ID_V1_BASE_URL = "https://id-cn.heytap.com";
    private static final String ID_V1_SIGN_KEY = "4iAEb620alQ8s8c8ss8o0K8sS";
    private static final String ID_V1_SIGN_SECRET = "80620774fE983aab1E8C564e3f213b62";
    private static final String ID_V1_AC_APP_KEY = "CuGsbe6HdAe6vDBHFew2Di";
    private static final String ID_V1_RSA_PUB_SPKI =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDpgSW5VkZ6/xvh+wMXezrOokNd" +
            "iupuvuMj4RVJy44byWDupl4H37z907A26RVdFzMeyLUQB4rsDIaXdxCODlljWW+/" +
            "K96uF5MsDtOFUBw7VlOclIjcYTv/YDQEul8JoXoOuy1Yf3b5sbTpTuVTcl97tAuL" +
            "J8PoGe2K7N3B1eUQqQIDAQAB";
    private static final String ID_V1_SCENE_WEB = "7ZnczV5V9PmYBpMCKTiL";
    private static final String ID_V1_SCENE_ANDROID_SDK = "99m1eE15MAUPz7pEtMUw";
    private static final String ID_V1_CAPTCHA_APP_ID = "4060aaa7cc8011b8664cb83cf655c3c0";
    private static final String ID_V1_CAPTCHA_DOMAIN = "https://captcha-sec.heytapmobi.com";
    private static final String ID_V1_VERIFY_ORIGIN = "https://id.heytap.com";

    private static final class PendingOppoQr {
        final String deviceId;
        final String traceId;
        final String aesKey;
        final String aesIv;
        final String encKey;
        final String encIv;
        String qid;
        boolean confirmed;
        String processToken = "";
        String sceneId = "";
        boolean usedSdkHeaders;

        PendingOppoQr(String deviceId, String traceId, String aesKey, String aesIv,
                      String encKey, String encIv, String qid) {
            this.deviceId = deviceId;
            this.traceId = traceId;
            this.aesKey = aesKey;
            this.aesIv = aesIv;
            this.encKey = encKey;
            this.encIv = encIv;
            this.qid = qid;
        }
    }

    private static final Map<String, PendingOppoQr> PENDING_QR = new ConcurrentHashMap<>();

    private static final String SIGN2_OAK = "a78b923440df20ce";
    private static final String SIGN2_SALT = "a31cfccd172003e00f5ac59c95387a3b";
    private static final String RSA_BLOB_STORENEW =
            "STORENEW"
                    + "MIICeAIBADANBgkqhkiG9w0BAQEFAASCAmIwggJeAgEAAoGBANYFY/UJGSzhIhpx6YM5KJ9yRHc7YeURxzb9tDvJvMfENHlnP3DtVkOIjERbpsSd76fjtZnMWY60TpGLGyrNkvuV40L15JQhHAo9yURpPQoI0eg3SLFmTEI/MUiPRCwfwYf2deqKKlsmMSysYYHX9JiGzQuWiYZaawxprSuiqDGvAgMBAAECgYEAtQ0QV00gGABISljNMy5aeDBBTSBWG2OjxJhxLRbndZM81OsMFysgC7dq+bUS6ke1YrDWgsoFhRxxTtx/2gDYciGp/c/h0Td5pGw7T9W6zo2xWI5oh1WyTnn0Xj17O9CmOk4fFDpJ6bapL+fyDy7gkEUChJ9+p66WSAlsfUhJ2TECQQD5sFWMGE2IiEuz4fIPaDrNSTHeFQQr/ZpZ7VzB2tcG7GyZRx5YORbZmX1jR7l3H4F98MgqCGs88w6FKnCpxDK3AkEA225CphAcfyiH0ShlZxEXBgIYt3V8nQuc/g2KJtiV6eeFkxmOMHbVTPGkARvt5VoPYEjwPTg43oqTDJVtlWagyQJBAOvEeJLno9aHNExvznyD4/pR4hec6qqLNgMyIYMfHCl6d3UodVvC1HO1/nMPl+4GvuRnxuoBtxj/PTe7AlUbYPMCQQDOkf4sVv58tqslO+I6JNyHy3F5RCELtuMUR6rG5x46FLqqwGQbO8ORq+m5IZHTV/Uhr4h6GXNwDQRh1EpVW0gBAkAp/v3tPI1riz6UuG0I6uf5er26yl5evPyPrjrD299L4Qy/1EIunayC7JYcSGlR01+EDYYgwUkec+QgrRC/NstV";

    private static final AtomicInteger rsqCounter =
            new AtomicInteger((int) (System.currentTimeMillis() / 1000L % 100000L));

    /** 对应 Kotlin data class OppoDeviceState。 */
    public static final class OppoDeviceState {
        public final String guidUuid;
        public final String vaid;
        public final String udid;
        public final String deviceId;

        public OppoDeviceState(String guidUuid, String vaid, String udid, String deviceId) {
            this.guidUuid = guidUuid;
            this.vaid = vaid;
            this.udid = udid;
            this.deviceId = deviceId;
        }

        public String guid() { return PKG_HOST + guidUuid; }
    }

    /** 对应 Kotlin data class GameSdkLoginResp。 */
    private static final class GameSdkLoginResp {
        final String code;
        final String msg;
        final String ticket;
        final String userName;
        final int age;

        GameSdkLoginResp(String code, String msg, String ticket, String userName, int age) {
            this.code = code;
            this.msg = msg;
            this.ticket = ticket;
            this.userName = userName;
            this.age = age;
        }
    }

    /** 对应 Kotlin data class OppoRoleAccount。 */
    private static final class OppoRoleAccount {
        final String accountId;
        final String accountName;
        final String roleName;
        final long loginTime;

        OppoRoleAccount(String accountId, String accountName, String roleName, long loginTime) {
            this.accountId = accountId;
            this.accountName = accountName;
            this.roleName = roleName;
            this.loginTime = loginTime;
        }
    }

    /** 对应 Kotlin data class LatestRoleResp。 */
    private static final class LatestRoleResp {
        final String code;
        final String msg;
        final List<OppoRoleAccount> accounts;

        LatestRoleResp(String code, String msg, List<OppoRoleAccount> accounts) {
            this.code = code;
            this.msg = msg;
            this.accounts = accounts;
        }
    }

    /** 对应 Kotlin Pair<JSONArray, Map<String, String>>。 */
    private static final class FormattedAccounts {
        final JSONArray array;
        final Map<String, String> labels;

        FormattedAccounts(JSONArray array, Map<String, String> labels) {
            this.array = array;
            this.labels = labels;
        }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }

    private static String blankTo(String value, String fallback) { return isBlank(value) ? fallback : value; }

    private static String trimEndSlash(String s) {
        int i = s.length();
        while (i > 0 && s.charAt(i - 1) == '/') i--;
        return s.substring(0, i);
    }

    private static String trimStartSlash(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == '/') i++;
        return s.substring(i);
    }

    private static int sdkVer(ChannelConfig config) {
        try { return Integer.parseInt(config.sdkVersion); } catch (Throwable t) { return 6070105; }
    }

    public static OppoDeviceState ensureDevice(Context context, String gameKey)  throws Exception {
        return ensureDevice(context, gameKey, "");
    }

    public static OppoDeviceState ensureDevice(Context context, String gameKey, String deviceIdOverride)  throws Exception {
        JSONObject prev = ChannelStore.loadDeviceJson(context, gameKey, "oppo");
        String guidUuid = blankTo(prev.optString("guidUuid"), UUID.randomUUID().toString().replace("-", ""));
        String vaid = prev.optString("vaid");
        if (!vaid.matches("^\\d{8}[0-9a-f]{32}$")) {
            vaid = new SimpleDateFormat("yyMMddHH", Locale.US).format(new Date())
                    + guidUuid.substring(0, Math.min(32, guidUuid.length()));
        }
        String udid = blankTo(prev.optString("udid"), ChannelHttp.randomHex(32));
        String devId = !isBlank(deviceIdOverride) ? deviceIdOverride : prev.optString("deviceId");

        if (isBlank(prev.optString("guidUuid")) || isBlank(prev.optString("vaid"))
                || !devId.equals(prev.optString("deviceId"))) {
            JSONObject saved = new JSONObject();
            saved.put("guidUuid", guidUuid);
            saved.put("vaid", vaid);
            saved.put("udid", udid);
            saved.put("deviceId", devId);
            ChannelStore.saveDeviceJson(context, gameKey, "oppo", saved);
        }
        return new OppoDeviceState(guidUuid, vaid, udid, devId);
    }

    private static String jsonToBase64(JSONObject obj) {
        return Base64.encodeToString(obj.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    public static Map<String, String> buildVipHeaders(OppoDeviceState dev)  throws Exception {
        JSONObject rawXDevice = new JSONObject().put("wd", 1600).put("ht", 900).put("devicetype", "Mobile");
        JSONObject rawXApp = new JSONObject();
        rawXApp.put("ucVersion", 0);
        rawXApp.put("ucPackage", "");
        rawXApp.put("acVersion", 200202);
        rawXApp.put("acPackage", PKG_ACCOUNT_SDK);
        rawXApp.put("payVersion", 0);
        rawXApp.put("appPackage", PKG_HOST);
        rawXApp.put("deviceId", dev.deviceId);
        rawXApp.put("appVersion", APP_VERSION);
        rawXApp.put("instantVersion", "");
        rawXApp.put("hostPackage", PKG_HOST);
        rawXApp.put("hostVersion", APP_VERSION);
        rawXApp.put("fromHT", "true");
        rawXApp.put("overseaClient", "false");
        rawXApp.put("foldMode", "");
        JSONObject rawXContext = new JSONObject();
        rawXContext.put("country", "CN");
        rawXContext.put("maskRegion", "CN");
        rawXContext.put("timeZone", "Asia/Shanghai");
        rawXContext.put("locale", "zh_CN");
        JSONObject rawXSdk = new JSONObject();
        rawXSdk.put("sdkName", "UCBasic");
        rawXSdk.put("sdkBuildTime", "2024-01-16 14:58:22");
        rawXSdk.put("sdkVersionName", "2.0.8");
        rawXSdk.put("headerRevisedVersion", 1);
        JSONObject rawXSys = new JSONObject();
        rawXSys.put("romVersion", "0");
        rawXSys.put("osVersion", "12.0.0");
        rawXSys.put("androidVersion", "31");
        rawXSys.put("osVersionCode", "31");
        rawXSys.put("osBuildTime", 1752315442000L);
        rawXSys.put("uid", "0");
        rawXSys.put("utype", "P");
        rawXSys.put("betaEnv", false);
        rawXSys.put("rpname", "dipper");
        rawXSys.put("rotaver", "0");
        rawXSys.put("guid", dev.guid());
        JSONObject rawXSystem = new JSONObject();
        rawXSystem.put("uid", "0");
        rawXSystem.put("usn", "");
        rawXSystem.put("utype", "P");
        rawXSystem.put("rpname", "dipper");
        rawXSystem.put("rotaver", "0");
        JSONObject rawXDeviceInfo = new JSONObject();
        rawXDeviceInfo.put("model", "MI");
        rawXDeviceInfo.put("ht", 900);
        rawXDeviceInfo.put("wd", 1600);
        rawXDeviceInfo.put("brand", "Xiaomi");
        rawXDeviceInfo.put("hardwareType", "Mobile");
        rawXDeviceInfo.put("nfc", false);
        rawXDeviceInfo.put("lsd", false);
        JSONObject emptySec = new JSONObject();
        emptySec.put("imei", "");
        emptySec.put("imei1", "");
        emptySec.put("mac", "");
        emptySec.put("serialNum", "");
        emptySec.put("serial", "");
        emptySec.put("wifissid", "");
        emptySec.put("hasPermission", false);
        emptySec.put("deviceName", "");
        emptySec.put("marketName", "");
        String emptySecStr = emptySec.toString();

        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Ext-App", "/" + APP_VERSION_STR + "/" + PKG_HOST);
        headers.put("Ext-Instant-Version", "");
        headers.put("Ext-Mobile", "//" + dev.deviceId + "/1/CN");
        headers.put("Ext-System", "MI/12.0.0/2/Xiaomi//CHINA+MOBILE/200202/");
        headers.put("X-APP", ChannelHttp.quoteStrict(rawXApp.toString()));
        headers.put("X-BIZ-PACKAGE", PKG_HOST);
        headers.put("X-BIZ-VERSION", "2.1.27_efe796d_250819_outgoing_dom");
        headers.put("X-BusinessSystem", "other");
        headers.put("X-Client-Country", "CN");
        headers.put("X-Client-Device", dev.deviceId);
        headers.put("X-Client-GUID", dev.guid());
        headers.put("X-Client-HTOSVersion", "0");
        headers.put("X-Client-Locale", "zh_CN");
        headers.put("X-Client-Timezone", "Asia/Shanghai");
        headers.put("X-Client-package", PKG_ACCOUNT_SDK);
        headers.put("X-Context", ChannelHttp.quoteStrict(rawXContext.toString()));
        headers.put("X-Device", jsonToBase64(rawXDevice));
        headers.put("X-Device-Info", ChannelHttp.quoteStrict(rawXDeviceInfo.toString()));
        headers.put("X-From-HT", "true");
        headers.put("X-Op-Upgrade", "true");
        headers.put("X-SDK", ChannelHttp.quoteStrict(rawXSdk.toString()));
        headers.put("X-SDK-TYPE", "open");
        headers.put("X-SDK-VERSION", "2.2.2");
        headers.put("X-Safety", emptySecStr);
        headers.put("X-Security", emptySecStr);
        headers.put("X-Sys", ChannelHttp.quoteStrict(rawXSys.toString()));
        headers.put("X-Sys-TalkBackState", "false");
        headers.put("X-System", jsonToBase64(rawXSystem));
        headers.put("accept-language", "zh-CN");
        return headers;
    }

    private static JSONObject mockOk(JSONObject data)  throws Exception {
        return new JSONObject().put("code", 0).put("msg", "success!").put("data", data);
    }

    public static JSONObject buildMockMethodResult(String method, OppoDeviceState dev)  throws Exception {
        if ("accountExternalSdk.getSDKConfig".equals(method)) {
            JSONObject envInfo = new JSONObject();
            envInfo.put("appId", APP_ID);
            envInfo.put("deviceId", dev.deviceId);
            envInfo.put("envParam", "");
            envInfo.put("pkgName", PKG_ACCOUNT_SDK);
            envInfo.put("pkgNameSign", PKG_NAME_SIGN);
            JSONObject data = new JSONObject();
            data.put("bizk", BIZK);
            data.put("brand", "other");
            data.put("business", PKG_HOST);
            data.put("country", "CN");
            data.put("envInfo", envInfo.toString());
            return mockOk(data);
        } else if ("vip.getClientContext".equals(method)) {
            JSONObject data = new JSONObject();
            data.put("ColorOsVersion", "0");
            data.put("GUID", dev.guid());
            data.put("appVersion", 0);
            data.put("buzRegion", "");
            data.put("deviceId", dev.guid());
            data.put("deviceRegion", "CN");
            data.put("fromPackageName", PKG_HOST);
            data.put("isHTExp", false);
            data.put("language", "zh");
            data.put("languageTag", "zh-CN");
            data.put("locale", "zh_CN");
            data.put("model", "MI");
            data.put("openId", dev.guid());
            data.put("packagename", PKG_HOST);
            data.put("payApkVersionCode", 0);
            data.put("romBuildDisplay", "V417IR release-keys");
            data.put("timeZone", "Asia/Shanghai");
            return mockOk(data);
        } else if ("account.getCurrentDomain".equals(method)) {
            return mockOk(new JSONObject().put("domain", OPEN_ACCOUNT_BASE));
        } else if ("vip.reportWebLog".equals(method) || "vip.setClientTitle".equals(method)) {
            return mockOk(new JSONObject());
        } else if ("accountExternalSdk.getSupportThirdLoginTypes".equals(method)) {
            return mockOk(new JSONObject().put("loginTypes", "[]"));
        } else if ("accountExternalSdk.isOpLogin".equals(method)) {
            return new JSONObject().put("code", 5999).put("msg", "handleJsApi failed! exception")
                    .put("data", new JSONObject());
        } else if ("account.getClientHeader".equals(method) || "vip.setTitle".equals(method)) {
            return new JSONObject().put("code", 1).put("msg", "unsupported operation!")
                    .put("data", new JSONObject());
        } else if ("vip.getToken".equals(method)) {
            JSONObject data = new JSONObject();
            data.put("accountName", "");
            data.put("classifyByAge", "");
            data.put("country", "");
            data.put("ssoid", "");
            data.put("ssoid_s", "");
            data.put("token", "");
            data.put("token_s", "");
            return mockOk(data);
        } else if ("vip.getHeaderJson".equals(method)) {
            JSONObject h = new JSONObject();
            for (Map.Entry<String, String> e : buildVipHeaders(dev).entrySet()) h.put(e.getKey(), e.getValue());
            return mockOk(h);
        } else {
            return new JSONObject().put("code", -1).put("msg", "unknown method").put("data", new JSONObject());
        }
    }

    private static String buildEnvParamMinimal()  throws Exception {
        long nowMs = System.currentTimeMillis();
        long upMs = SystemClock.elapsedRealtime();
        JSONObject payload = new JSONObject();
        JSONObject sysInfo = new JSONObject();
        sysInfo.put("osVersion", "V10.0.11.0");
        sysInfo.put("romVersion", "V417IR release-keys");
        sysInfo.put("apiVersion", 31);
        sysInfo.put("secVersion", "2018-10-01");
        sysInfo.put("bootloaderVersion", "unknown");
        sysInfo.put("usbStatus", false);
        sysInfo.put("curTime", nowMs);
        sysInfo.put("upTime", upMs);
        sysInfo.put("activeTime", upMs);
        payload.put("SysInfo", sysInfo);
        JSONObject devInfo = new JSONObject();
        devInfo.put("buildID", "1.0.0.0");
        devInfo.put("model", "MI");
        devInfo.put("product", "dipper");
        devInfo.put("brand", "Xiaomi");
        devInfo.put("hwName", "Xiaomi");
        devInfo.put("platform", "phone");
        payload.put("DevInfo", devInfo);
        JSONObject netInfo = new JSONObject();
        netInfo.put("networkType", "");
        netInfo.put("cellIP", "");
        netInfo.put("isVpn", false);
        netInfo.put("vpnIP", "");
        payload.put("NetInfo", netInfo);
        JSONObject envInfo = new JSONObject();
        envInfo.put("isRoot", false);
        envInfo.put("isVirtual", false);
        envInfo.put("vmApp", "");
        envInfo.put("hookFrame", false);
        envInfo.put("hookMethods", false);
        envInfo.put("isFileExist", false);
        envInfo.put("OSisDebuggable", false);
        envInfo.put("roSecure", 1);
        payload.put("EnvInfo", envInfo);
        JSONObject hardInfo = new JSONObject();
        hardInfo.put("screenSize", "1600,900");
        hardInfo.put("screenDpi", 240);
        hardInfo.put("cpuID", "fp asimd aes pmull sha1 sha2 crc32 atomics,ARMv8 processor rev 1 (aarch64),8,placeholder,null");
        hardInfo.put("cpuType", "arm64-v8a,armeabi-v7a,armeabi");
        hardInfo.put("btName", "NOP");
        hardInfo.put("btMac", JSONObject.NULL);
        payload.put("HardInfo", hardInfo);
        JSONObject otherInfo = new JSONObject();
        otherInfo.put("batteryStatus", "charging");
        otherInfo.put("batteryPresent", true);
        otherInfo.put("batteryHealth", 2);
        otherInfo.put("sdkVersion", "1.1.0");
        payload.put("OtherInfo", otherInfo);
        return ChannelHttp.quoteStrict(payload.toString());
    }

    private static String buildEnvInfoPkg(String deviceId)  throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("appId", APP_ID);
        obj.put("deviceId", deviceId);
        obj.put("envParam", buildEnvParamMinimal());
        obj.put("pkgName", PKG_ACCOUNT_SDK);
        obj.put("pkgNameSign", PKG_NAME_SIGN);
        return obj.toString();
    }

    private static String javaValueToString(Object value) {
        if (value == null) return "null";
        if (value instanceof Boolean) return ((Boolean) value) ? "true" : "false";
        if (value instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) value;
            List<Map.Entry<?, ?>> sorted = new ArrayList<Map.Entry<?, ?>>(m.entrySet());
            Collections.sort(sorted, new Comparator<Map.Entry<?, ?>>() {
                @Override
                public int compare(Map.Entry<?, ?> a, Map.Entry<?, ?> b) {
                    return String.valueOf(a.getKey()).compareTo(String.valueOf(b.getKey()));
                }
            });
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : sorted) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(javaValueToString(e.getKey())).append("=").append(javaValueToString(e.getValue()));
            }
            sb.append("}");
            return sb.toString();
        }
        if (value instanceof List<?>) {
            List<?> list = (List<?>) value;
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object o : list) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(javaValueToString(o));
            }
            sb.append("]");
            return sb.toString();
        }
        return String.valueOf(value);
    }

    private static String signOpenAccountRequest(Map<String, Object> fields) {
        List<String> parts = new ArrayList<String>();
        for (Map.Entry<String, Object> e : fields.entrySet()) {
            String name = e.getKey();
            Object value = e.getValue();
            if ("sign".equals(name) || value == null) continue;
            if (value instanceof String && isBlank((String) value)) continue;
            if (value instanceof java.util.Collection<?> && ((java.util.Collection<?>) value).isEmpty()) continue;
            if (value instanceof Map<?, ?> && ((Map<?, ?>) value).isEmpty()) continue;
            parts.add(name + "=" + javaValueToString(value) + "&");
        }
        Collections.sort(parts, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.toLowerCase(Locale.US).compareTo(b.toLowerCase(Locale.US));
            }
        });
        StringBuilder builder = new StringBuilder();
        for (String p : parts) builder.append(p);
        String src = builder.toString();
        String withKey = (src.isEmpty() || src.endsWith("&"))
                ? src + "key=" + BIZK_SECRET : src + "&key=" + BIZK_SECRET;
        return ChannelHttp.md5Hex(withKey);
    }

    private static JSONObject postPlainOpenAccount(String baseUrl, String path, OppoDeviceState dev,
                                                   Map<String, Object> payloadFields) throws Exception {
        return postPlainOpenAccount(baseUrl, path, dev, payloadFields,
                Collections.<String, String>emptyMap());
    }

    private static JSONObject postPlainOpenAccount(String baseUrl, String path, OppoDeviceState dev,
                                                   Map<String, Object> payloadFields,
                                                   Map<String, String> extraHeaders) throws Exception {
        Map<String, String> headers = buildVipHeaders(dev);
        headers.put("is_open_account", "true");
        headers.put("Accept", "application/json");
        headers.put("X-Protocol-Ver", "3.0");
        headers.put("X-Protocol-Version", "3.0");
        headers.put("Content-Type", "application/json; charset=UTF-8");
        for (String drop : new String[]{"X-Key", "X-I-V", "X-Security", "X-Safety", "X-Protocol", "X-Session-Ticket"}) {
            headers.remove(drop);
        }
        headers.putAll(extraHeaders);

        JSONObject bodyObj = new JSONObject();
        for (Map.Entry<String, Object> e : payloadFields.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (v == null) {
                bodyObj.put(k, JSONObject.NULL);
            } else if (v instanceof Map<?, ?>) {
                JSONObject m = new JSONObject();
                for (Map.Entry<?, ?> me : ((Map<?, ?>) v).entrySet()) {
                    if (me.getKey() != null) {
                        m.put(String.valueOf(me.getKey()), me.getValue() != null ? me.getValue() : JSONObject.NULL);
                    }
                }
                bodyObj.put(k, m);
            } else {
                bodyObj.put(k, v);
            }
        }
        String url = trimEndSlash(baseUrl) + "/" + trimStartSlash(path);
        HttpRawResp raw = ChannelHttp.requestRaw(url, "POST", headers,
                bodyObj.toString().getBytes(StandardCharsets.UTF_8), 15000, 20000);
        String text = new String(raw.bodyBytes, StandardCharsets.UTF_8);
        try { return new JSONObject(text); } catch (Throwable t) { return new JSONObject(); }
    }

    public static String buildVerifyUrlFromCallExecutor(OppoDeviceState dev, JSONObject param) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<String, Object>();
        fields.put("mspBizK", param.optString("bizk"));
        fields.put("mspBizSec", param.optString("bizs"));
        fields.put("appId", blankTo(param.optString("appId"), "3574817"));
        fields.put("ssoId", "");
        fields.put("businessId", param.optString("businessId"));
        fields.put("deviceId", "");
        fields.put("userToken", "");
        fields.put("processToken", param.optString("processToken"));
        fields.put("captchaCode", "");
        fields.put("envParam", buildEnvParamMinimal());
        fields.put("isBiometricClear", true);
        fields.put("isLockScreenClear", false);
        fields.put("validateSdkVersion", "2.2.1");
        fields.put("duid", dev.guid());
        fields.put("source", "app");
        fields.put("bizk", BIZK);
        fields.put("timestamp", System.currentTimeMillis());
        fields.put("sign", signOpenAccountRequest(fields));

        Map<String, String> extraHeaders = new LinkedHashMap<String, String>();
        extraHeaders.put("X-Sys-TalkBackState", "false");
        extraHeaders.put("X-BusinessSystem", "other");
        extraHeaders.put("X-Client-package", PKG_HOST);
        extraHeaders.put("Ext-Mobile", "///1/CN");
        extraHeaders.put("X-Client-DUID", dev.guid());

        JSONObject resp = postPlainOpenAccount(AUTH_VERIFY_BASE,
                "api/v2/business/authentication/auth", dev, fields, extraHeaders);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) data = resp.optJSONObject("result");
        String verifyUrl = data == null ? "" : data.optString("verificationUrl");
        if (isBlank(verifyUrl)) throw new IllegalStateException("OPPO 获取安全校验页地址失败");
        return verifyUrl;
    }

    private static JSONObject authorizeOpenAccount(OppoDeviceState dev, String idToken) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<String, Object>();
        fields.put("bizk", BIZK);
        fields.put("timestamp", System.currentTimeMillis());
        fields.put("envInfo", buildEnvInfoPkg(dev.deviceId));
        fields.put("accountIdToken", idToken);
        fields.put("bizAppKey", BIZ_APP_KEY);
        fields.put("sign", signOpenAccountRequest(fields));
        return postPlainOpenAccount(OPEN_ACCOUNT_BASE, "api/authorize", dev, fields);
    }

    private static JSONObject refreshOpenAccount(OppoDeviceState dev, JSONObject loginResp) throws Exception {
        JSONObject accountToken = loginResp.optJSONObject("accountToken");
        if (accountToken == null) accountToken = new JSONObject();
        JSONObject secMap = loginResp.optJSONObject("secondaryTokenMap");
        Map<String, String> pkgSignMap = null;
        if (secMap != null) {
            String v = secMap.optString(PKG_HOST);
            if (!isBlank(v)) {
                pkgSignMap = new LinkedHashMap<String, String>();
                pkgSignMap.put(PKG_HOST, v);
            }
        }
        Map<String, Object> fields = new LinkedHashMap<String, Object>();
        fields.put("bizk", BIZK);
        fields.put("timestamp", System.currentTimeMillis());
        fields.put("refreshToken", accountToken.optString("refreshToken"));
        fields.put("ssoid", loginResp.optString("ssoid"));
        fields.put("primaryToken", loginResp.optString("primaryToken"));
        fields.put("packageSignMap", pkgSignMap);
        fields.put("refreshTicket", loginResp.optString("refreshTicket"));
        fields.put("envInfo", buildEnvInfoPkg(dev.deviceId));
        fields.put("accessToken", accountToken.optString("accessToken"));
        fields.put("sign", signOpenAccountRequest(fields));
        return postPlainOpenAccount(OPEN_ACCOUNT_BASE, "api/token/refresh", dev, fields);
    }

    private static String pickSecondaryToken(JSONObject cred) {
        JSONObject lr = cred.optJSONObject("loginResp");
        JSONObject sec1 = lr == null ? null : lr.optJSONObject("secondaryTokenMap");
        JSONObject sec2 = cred.optJSONObject("secondaryTokenMap");
        if (sec1 != null) {
            String v = sec1.optString(PKG_HOST);
            if (!isBlank(v)) return v;
        }
        if (sec2 != null) {
            String v = sec2.optString(PKG_HOST);
            if (!isBlank(v)) return v;
        }
        List<JSONObject> maps = new ArrayList<JSONObject>();
        if (sec1 != null) maps.add(sec1);
        if (sec2 != null) maps.add(sec2);
        for (JSONObject m : maps) {
            if (m.length() == 1) {
                String k = m.keys().next();
                String v = m.optString(k);
                if (!isBlank(v)) return v;
            }
        }
        return "";
    }

    // ── GameSDK (isdk.heytapmobi.com + Sign2 + Proto3) ──────────────────

    private static Map<String, String> buildGameSdkHeaders(String fullUrl, OppoDeviceState dev, int sdkVersion) {
        String ua = ChannelHttp.quoteStrict("Xiaomi/M2102K1AC/32/12/unknown/" + sdkVersion + "/2401/" + sdkVersion);
        String ocs = ChannelHttp.quoteStrict("Xiaomi/M2102K1AC/32/12/unknown/" + sdkVersion + "/unknown/" + sdkVersion);
        long tMs = System.currentTimeMillis();
        String deviceIdHdr = "///" + dev.vaid;
        URI uri = URI.create(fullUrl);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        String prefix = SIGN2_OAK + SIGN2_SALT + ocs + tMs + deviceIdHdr + path + query;
        String sign = ChannelHttp.md5Hex(prefix + prefix.length() + RSA_BLOB_STORENEW);

        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Accept", "application/x-protostuff; charset=UTF-8");
        headers.put("User-Agent", ua);
        headers.put("t", String.valueOf(tMs));
        headers.put("id", deviceIdHdr);
        headers.put("udid", dev.udid);
        headers.put("oaid", "");
        headers.put("vaid", dev.vaid);
        headers.put("MkMixId", "");
        headers.put("ocs", ocs);
        headers.put("ch", "2401");
        headers.put("oak", SIGN2_OAK);
        headers.put("locale", "-;cn");
        headers.put("rom", "unknown");
        headers.put("pid", "1001");
        headers.put("country", "CN");
        headers.put("sdkversion", String.valueOf(sdkVersion));
        headers.put("sdkType", "0");
        headers.put("net", "wifi");
        headers.put("sign", sign);
        headers.put("appversion", "2.0.15");
        headers.put("appid", "OPPO#1001#CN");
        headers.put("ouidStatus", "false");
        headers.put("clientTime", String.valueOf(tMs));
        headers.put("ct", String.valueOf(tMs));
        headers.put("h", "900");
        headers.put("w", "1600");
        headers.put("rsq", String.valueOf(rsqCounter.incrementAndGet()));
        headers.put("extOriginalUrl", fullUrl);
        return headers;
    }

    private static GameSdkLoginResp callGameSdkLogin(String pkgName, String secondaryToken,
                                                     OppoDeviceState dev, int sdkVersion) throws Exception {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("adId", "");
        params.put("pkgName", pkgName);
        params.put("token", secondaryToken);
        String query = ChannelHttp.encodeForm(params);
        String fullUrl = GAMESDK_BASE + "/gamesdk/v2/user/login?" + query;
        HttpRawResp raw = ChannelHttp.requestRaw(fullUrl, "GET",
                buildGameSdkHeaders(fullUrl, dev, sdkVersion), null, 15000, 20000);
        if (raw.statusCode != 200) {
            throw new IllegalStateException("OPPO GameSDK user/login HTTP " + raw.statusCode);
        }
        return decodeGameAccountsDto(raw.bodyBytes);
    }

    private static LatestRoleResp callGameSdkLatestRole(String pkgName, String secondaryToken,
                                                        OppoDeviceState dev, int sdkVersion) throws Exception {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("pkgName", pkgName);
        params.put("token", secondaryToken);
        String query = ChannelHttp.encodeForm(params);
        String fullUrl = GAMESDK_BASE + "/gamesdk/v2/user/account-latest-role?" + query;
        HttpRawResp raw = ChannelHttp.requestRaw(fullUrl, "GET",
                buildGameSdkHeaders(fullUrl, dev, sdkVersion), null, 15000, 20000);
        if (raw.statusCode != 200) {
            throw new IllegalStateException("OPPO GameSDK latest-role HTTP " + raw.statusCode);
        }
        return decodeLatestGameAccountsDto(raw.bodyBytes);
    }

    // ── QR Login (Identity V1 Envelope) ────────────────────────────────

    private static PendingOppoQr createQrSessionCtx(String deviceId, String qid) throws Exception {
        String aesKey = ChannelHttp.randomHex(16);
        String aesIv = ChannelHttp.randomHex(16);
        String encKey = Base64.encodeToString(
                ChannelHttp.rsaOaepSha1Encrypt(aesKey.getBytes(StandardCharsets.UTF_8), ID_V1_RSA_PUB_SPKI),
                Base64.NO_WRAP);
        String encIv = Base64.encodeToString(
                ChannelHttp.rsaOaepSha1Encrypt(aesIv.getBytes(StandardCharsets.UTF_8), ID_V1_RSA_PUB_SPKI),
                Base64.NO_WRAP);
        return new PendingOppoQr(
                isBlank(deviceId) ? ChannelHttp.randomHex(32) : deviceId,
                "LG_" + ChannelHttp.randomHex(32),
                aesKey, aesIv, encKey, encIv, qid);
    }

    private static JSONObject identityV1Post(PendingOppoQr ctx, String path, JSONObject bodyObj,
                                             Map<String, String> extraHeaders) throws Exception {
        String plain = bodyObj.toString();
        String reqTime = String.valueOf(System.currentTimeMillis());
        String rb = ChannelHttp.md5Hex(plain);
        String sigStr = "requestBody=" + rb + "&requestTime=" + reqTime + "&signAlgorithm=HMAC1_SK" + ID_V1_SIGN_KEY;
        String sign = ChannelHttp.hmacSha1Base64(ID_V1_SIGN_SECRET, sigStr);
        byte[] keyBytes = ctx.aesKey.getBytes(StandardCharsets.UTF_8);
        byte[] ivBytes = ctx.aesIv.getBytes(StandardCharsets.UTF_8);
        String encData = Base64.encodeToString(
                ChannelHttp.aes128CtrCrypt(plain.getBytes(StandardCharsets.UTF_8), keyBytes, ivBytes),
                Base64.NO_WRAP);
        String payload = JSONObject.quote(ctx.encKey + "." + ctx.encIv + "." + encData);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json;charset=UTF-8");
        headers.put("Accept", "application/json");
        headers.put("X-Envelope-Version", "V1");
        headers.put("X-Sign-Key", ID_V1_SIGN_KEY);
        headers.put("X-Sign", sign);
        headers.put("X-RequestTime", reqTime);
        headers.put("X-App-AcAppKey", ID_V1_AC_APP_KEY);
        headers.put("X-App-DeviceId", ctx.deviceId);
        headers.put("X-App-FromHT", "true");
        headers.put("X-App-OverseaClient", "false");
        headers.put("X-App-TraceId", ctx.traceId);
        headers.put("X-Biz-AppKey", BIZ_APP_KEY);
        headers.put("X-Device-Brand", "OPPO");
        headers.put("X-Device-ClientType", "WEB");
        headers.put("X-Web-Client-Type", "pc");
        headers.put("X-Timezone", "GMT+8");
        headers.put("Accept-Language", "zh-CN");
        if (extraHeaders != null) headers.putAll(extraHeaders);
        HttpResp resp = ChannelHttp.request(ID_V1_BASE_URL + path, "POST", headers, payload, 15000, 20000);
        String raw = resp.body.trim();
        if (raw.isEmpty()) throw new IllegalStateException("OPPO 扫码接口空响应 HTTP " + resp.statusCode);
        if (raw.startsWith("{")) return new JSONObject(raw);
        byte[] decBytes = ChannelHttp.aes128CtrCrypt(Base64.decode(raw, Base64.DEFAULT), keyBytes, ivBytes);
        return new JSONObject(new String(decBytes, StandardCharsets.UTF_8));
    }

    private static String extractV1Err(JSONObject res, String fallback) {
        JSONObject err = res == null ? null : res.optJSONObject("error");
        String msg = err == null ? "" : err.optString("message", "").trim();
        if (msg.isEmpty()) msg = fallback;
        String code = (res != null && res.has("code")) ? String.valueOf(res.optInt("code", -1)) : "";
        return code.isEmpty() ? msg : (msg + " (code=" + code + ")");
    }

    private static JSONObject buildCheckBody(PendingOppoQr p, String sceneId, String cap) throws Exception {
        JSONObject body = new JSONObject();
        body.put("accountId", p.qid);
        body.put("sceneId", sceneId);
        body.put("fromRegisterPage", false);
        body.put("deviceToken", "{}");
        if (!cap.isEmpty()) {
            body.put("captchaCode", cap);
            body.put("captchaAppId", ID_V1_CAPTCHA_APP_ID);
        }
        return body;
    }

    private static QrPollResult needCaptchaResult(PendingOppoQr p, String cap) {
        p.confirmed = true;
        return QrPollResult.needCaptcha(
                ID_V1_CAPTCHA_DOMAIN,
                ID_V1_CAPTCHA_APP_ID,
                cap.isEmpty() ? "OPPO 触发安全校验，请完成下方滑块验证" : "滑块校验未通过，请重试",
                "验证通过后将自动登录，无需重新扫码");
    }

    private static String jsonKeysCsv(JSONObject obj) {
        StringBuilder sb = new StringBuilder();
        if (obj != null) {
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                if (sb.length() > 0) sb.append(",");
                sb.append(keys.next());
            }
        }
        return sb.toString();
    }

    public static QrStartResult startQr(Context context, String gameKey, ChannelConfig config) throws Exception {
        if (config.get("packageName").trim().isEmpty()) {
            throw new IllegalStateException("当前游戏缺少 OPPO 包名配置");
        }
        OppoDeviceState dev = ensureDevice(context, gameKey);
        PendingOppoQr ctx = createQrSessionCtx(dev.guidUuid, "");
        JSONObject res = identityV1Post(ctx, "/identity/v1/authn/scan-code/generate-qrcode",
                new JSONObject().put("appId", "usercenter-web"), null);
        JSONObject data = res.optJSONObject("data");
        String qid = data == null ? "" : data.optString("qid", "").trim();
        String qrcodeUrl = data == null ? "" : data.optString("qrcodeUrl", "").trim();
        if (res.optInt("code", -1) != 200 || qid.isEmpty() || qrcodeUrl.isEmpty()) {
            throw new IllegalStateException("OPPO 二维码获取失败：" + extractV1Err(res, "未知错误"));
        }
        String qrImgB64;
        if (qrcodeUrl.toLowerCase().startsWith("http://") || qrcodeUrl.toLowerCase().startsWith("https://")) {
            HttpRawResp imgResp = ChannelHttp.requestRaw(qrcodeUrl, "GET",
                    new LinkedHashMap<String, String>(), null, 15000, 20000);
            if (imgResp.statusCode < 200 || imgResp.statusCode > 299 || imgResp.bodyBytes.length == 0) {
                throw new IllegalStateException("OPPO 二维码图片下载失败 (HTTP " + imgResp.statusCode + ")");
            }
            qrImgB64 = Base64.encodeToString(imgResp.bodyBytes, Base64.NO_WRAP);
        } else {
            qrImgB64 = qrcodeUrl;
        }
        ctx.qid = qid;
        PENDING_QR.put(gameKey, ctx);
        return new QrStartResult(null, qrImgB64, LOGIN_URL,
                "请使用手机，进入“设置-账号”扫码登录，或点下方「网页登录」");
    }

    public static QrPollResult pollQr(Context context, String gameKey, ChannelConfig config,
                                      String captchaCode, String verifyTicket, String verifyProcessToken)
            throws Exception {
        PendingOppoQr p = PENDING_QR.get(gameKey);
        if (p == null) return QrPollResult.expired("二维码会话已过期，请刷新二维码");

        Map<String, String> sdkHeaders = new LinkedHashMap<>();
        sdkHeaders.put("X-Biz-AppId", APP_ID);
        sdkHeaders.put("X-App-HostPackage", PKG_HOST);
        sdkHeaders.put("X-Biz-Package", PKG_HOST);
        sdkHeaders.put("X-Biz-Version", "2.1.27_efe796d_250819_outgoing_dom");
        sdkHeaders.put("X-Sdk-Type", "open");
        sdkHeaders.put("X-Sdk-Version", "2.2.2");
        sdkHeaders.put("X-Protocol-Version", "3.0");
        JSONObject xApp = new JSONObject();
        xApp.put("appPackage", PKG_HOST);
        xApp.put("hostPackage", PKG_HOST);
        xApp.put("appVersion", APP_VERSION);
        xApp.put("ucPackage", PKG_ACCOUNT_SDK);
        xApp.put("fromHT", "true");
        sdkHeaders.put("X-App", xApp.toString());

        String vt = verifyTicket == null ? "" : verifyTicket.trim();
        String cap = captchaCode == null ? "" : captchaCode.trim();
        String processToken;
        String ticket;

        if (!vt.isEmpty()) {
            String pt = verifyProcessToken == null ? "" : verifyProcessToken.trim();
            if (pt.isEmpty()) pt = p.processToken == null ? "" : p.processToken.trim();
            if (pt.isEmpty()) {
                PENDING_QR.remove(gameKey);
                return QrPollResult.expired("二次验证会话已过期，请重新扫码");
            }
            processToken = pt;
            ticket = vt;
            Map<String, String> judgeHeaders = p.usedSdkHeaders ? sdkHeaders : null;
            JSONObject judgeRes = identityV1Post(p, "/completion/v1/redirect-judge",
                    new JSONObject()
                            .put("reRegister", false)
                            .put("processToken", processToken)
                            .put("ticket", ticket),
                    judgeHeaders);
            if (judgeRes.optInt("code", -1) != 200) {
                PENDING_QR.remove(gameKey);
                return QrPollResult.error("OPPO 扫码确认失败 [completion]："
                        + extractV1Err(judgeRes, "流程校验失败"));
            }
            JSONObject judgeData = judgeRes.optJSONObject("data");
            if (judgeData != null) {
                String updatedTicket = judgeData.optString("ticket", "");
                if (!isBlank(updatedTicket)) ticket = updatedTicket;
                if (!isBlank(judgeData.optString("completionUrl", ""))
                        && !judgeData.optBoolean("loginInterceptGuide", false)) {
                    PENDING_QR.remove(gameKey);
                    return QrPollResult.error("OPPO 账号需补全信息，请点击下方「网页登录」完成");
                }
            }
        } else {
            if (!p.confirmed || cap.isEmpty()) {
                JSONObject stRes = identityV1Post(p, "/identity/v1/authn/scan-code/check-qrcode",
                        new JSONObject().put("qid", p.qid), null);
                JSONObject stData = stRes.optJSONObject("data");
                if (stRes.optInt("code", -1) != 200 || stData == null) {
                    return QrPollResult.error("OPPO 扫码状态查询失败：" + extractV1Err(stRes, "未知错误"));
                }
                String st = stData.optString("qrCodeStatus", "");
                if ("INITIAL".equals(st)) return QrPollResult.pending("等待扫码确认…");
                if ("SCANNED".equals(st)) return QrPollResult.scanned("已扫码，请在手机端确认登录…");
                if ("EXPIRED".equals(st) || "INVALID".equals(st)
                        || "CANCELED_LOGIN".equals(st) || "CANCELED_AUTHORIZE".equals(st)) {
                    PENDING_QR.remove(gameKey);
                    return QrPollResult.expired(st.startsWith("CANCELED")
                            ? "已取消扫码登录" : "二维码已过期，请重新生成");
                }
                if ("CONFIRMED".equals(st)) {
                    p.confirmed = true;
                } else {
                    return QrPollResult.pending("等待确认 (" + st + ")…");
                }
            }

            boolean usedSdkHeaders = false;
            String usedSceneId = ID_V1_SCENE_WEB;
            JSONObject checkRes = identityV1Post(p, "/identity/v1/authn/check",
                    buildCheckBody(p, ID_V1_SCENE_WEB, cap),
                    mapOf("X-Validation-Method", "scan"));
            String pt = checkRes.optInt("code", -1) == 200 && checkRes.optJSONObject("data") != null
                    ? checkRes.optJSONObject("data").optString("processToken", "") : "";
            if (isBlank(pt)) {
                if (checkRes.optInt("code", -1) == 101001) {
                    return needCaptchaResult(p, cap);
                }
                Map<String, String> retryHeaders = new LinkedHashMap<>(sdkHeaders);
                retryHeaders.put("X-Validation-Method", "scan");
                JSONObject retryRes = identityV1Post(p, "/identity/v1/authn/check",
                        buildCheckBody(p, ID_V1_SCENE_ANDROID_SDK, cap), retryHeaders);
                String retryToken = retryRes.optInt("code", -1) == 200 && retryRes.optJSONObject("data") != null
                        ? retryRes.optJSONObject("data").optString("processToken", "") : "";
                if (!isBlank(retryToken)) {
                    pt = retryToken;
                    usedSdkHeaders = true;
                    usedSceneId = ID_V1_SCENE_ANDROID_SDK;
                } else if (retryRes.optInt("code", -1) == 101001) {
                    return needCaptchaResult(p, cap);
                } else {
                    PENDING_QR.remove(gameKey);
                    return QrPollResult.error("OPPO 扫码校验失败 [check]："
                            + extractV1Err(checkRes, "无 processToken"));
                }
            }
            processToken = pt;

            Map<String, String> valHeaders;
            if (usedSdkHeaders) {
                valHeaders = new LinkedHashMap<>(sdkHeaders);
                valHeaders.put("X-Validation-Method", "scan");
            } else {
                valHeaders = mapOf("X-Validation-Method", "scan");
            }
            JSONObject valRes = identityV1Post(p, "/identity/v1/authn/validate",
                    new JSONObject()
                            .put("validateParam", new JSONObject())
                            .put("processToken", processToken),
                    valHeaders);
            JSONObject valData = valRes.optInt("code", -1) == 200 ? valRes.optJSONObject("data") : null;
            ticket = valData == null ? "" : valData.optString("ticket", "");
            if (isBlank(ticket)) {
                if (valData != null && !isBlank(valData.optString("verificationUrl", ""))) {
                    p.confirmed = true;
                    p.processToken = processToken;
                    p.sceneId = usedSceneId;
                    p.usedSdkHeaders = usedSdkHeaders;
                    String verifyUrl = ID_V1_VERIFY_ORIGIN + "/identify-engine-web"
                            + "?sceneId=" + ChannelHttp.quoteStrict(usedSceneId)
                            + "&bizAppKey=" + ChannelHttp.quoteStrict(BIZ_APP_KEY)
                            + "&region=CN"
                            + "&processToken=" + ChannelHttp.quoteStrict(processToken);
                    return QrPollResult.needVerify(
                            verifyUrl,
                            ID_V1_VERIFY_ORIGIN,
                            "OPPO 触发二次安全校验，请在弹出的验证页中完成验证",
                            "验证通过后将自动登录，无需重新扫码");
                }
                PENDING_QR.remove(gameKey);
                if (valData != null) {
                    String acctStatus = valData.optString("accountStatus", "");
                    if (!isBlank(acctStatus) && !"NORMAL".equals(acctStatus)) {
                        return QrPollResult.error("OPPO 账号状态异常 (" + acctStatus
                                + ")，请改用「网页登录」查看");
                    }
                    if (valData.has("registered") && !valData.optBoolean("registered", true)) {
                        return QrPollResult.error("该 OPPO 账号未完成注册，请先在网页端登录");
                    }
                    return QrPollResult.error("OPPO 扫码确认失败 [validate]：无 ticket (keys="
                            + jsonKeysCsv(valData) + ")");
                }
                return QrPollResult.error("OPPO 扫码确认失败 [validate]："
                        + extractV1Err(valRes, "无 ticket"));
            }
        }

        JSONObject loginRes = identityV1Post(p, "/identity/v1/authn/login",
                new JSONObject()
                        .put("packages", new JSONArray().put(PKG_HOST))
                        .put("processToken", processToken)
                        .put("ticket", ticket),
                sdkHeaders);
        JSONObject lr = loginRes.optInt("code", -1) == 200 ? loginRes.optJSONObject("data") : null;
        if (lr == null) {
            PENDING_QR.remove(gameKey);
            return QrPollResult.error("OPPO 扫码换票失败 [login]："
                    + extractV1Err(loginRes, "无数据"));
        }
        JSONObject accToken = lr.optJSONObject("accountToken");
        boolean hasIdToken = accToken != null && !isBlank(accToken.optString("idToken", ""));
        JSONObject secMap = lr.optJSONObject("secondaryTokenMap");
        boolean hasSecMap = false;
        if (secMap != null) {
            Iterator<String> keys = secMap.keys();
            while (keys.hasNext()) {
                if (!isBlank(secMap.optString(keys.next(), ""))) {
                    hasSecMap = true;
                    break;
                }
            }
        }
        if (isBlank(lr.optString("ssoid", "")) || (!hasIdToken && !hasSecMap)) {
            PENDING_QR.remove(gameKey);
            return QrPollResult.error("OPPO 扫码返回字段异常: keys=" + jsonKeysCsv(lr));
        }
        String nick = completeWebLogin(context, gameKey, config, lr);
        PENDING_QR.remove(gameKey);
        return QrPollResult.success(nick);
    }

    public static void cancelQr(String gameKey) {
        PENDING_QR.remove(gameKey);
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // ── Public Lifecycle: Web Login -> Authorize -> Fetch Accounts ──────

    private static boolean isValidGameLogin(GameSdkLoginResp res) {
        return res != null && (res.code.isEmpty() || "200".equals(res.code)) && !isBlank(res.ticket);
    }

    private static final class EnsureGameLoginOutcome {
        final GameSdkLoginResp loginRes;
        final String secondaryToken;
        final OppoDeviceState dev;
        final String diag;
        final Throwable lastErr;

        EnsureGameLoginOutcome(GameSdkLoginResp loginRes, String secondaryToken,
                               OppoDeviceState dev, String diag, Throwable lastErr) {
            this.loginRes = loginRes;
            this.secondaryToken = secondaryToken;
            this.dev = dev;
            this.diag = diag;
            this.lastErr = lastErr;
        }
    }

    private static EnsureGameLoginOutcome ensureGameLogin(Context context, String gameKey, String pkgName,
                                                          JSONObject cred, OppoDeviceState dev, int sdkVer,
                                                          boolean allowRefresh) throws Exception {
        OppoDeviceState curDev = dev;
        String secondaryToken = pickSecondaryToken(cred);
        GameSdkLoginResp loginRes = null;
        Throwable lastErr = null;
        String diag = "cached";

        if (!isBlank(secondaryToken)) {
            try {
                loginRes = callGameSdkLogin(pkgName, secondaryToken, curDev, sdkVer);
            } catch (Throwable e) {
                lastErr = e;
            }
        }
        if (!isValidGameLogin(loginRes) && allowRefresh) {
            JSONObject loginResp = cred.optJSONObject("loginResp");
            JSONObject refreshResp = null;
            if (loginResp != null) {
                try {
                    refreshResp = refreshOpenAccount(curDev, loginResp);
                } catch (Throwable e) {
                    lastErr = e;
                }
            }
            if (refreshResp != null && refreshResp.optBoolean("success", false)) {
                JSONObject data = refreshResp.optJSONObject("data");
                if (data != null && loginResp != null) {
                    JSONObject secMap = data.optJSONObject("secondaryTokenMap");
                    if (secMap != null && secMap.length() > 0) {
                        cred.put("secondaryTokenMap", secMap);
                        JSONObject dst = loginResp.optJSONObject("secondaryTokenMap");
                        if (dst == null) {
                            dst = new JSONObject();
                            loginResp.put("secondaryTokenMap", dst);
                        }
                        Iterator<String> keys = secMap.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            dst.put(k, secMap.optString(k));
                        }
                    }
                    String newDevId = data.optString("deviceId", "");
                    if (!isBlank(newDevId)) {
                        loginResp.put("deviceId", newDevId);
                        curDev = ensureDevice(context, gameKey, newDevId);
                    }
                    secondaryToken = pickSecondaryToken(cred);
                    if (!isBlank(secondaryToken)) {
                        try {
                            loginRes = callGameSdkLogin(pkgName, secondaryToken, curDev, sdkVer);
                            lastErr = null;
                            diag = "rt_ok";
                        } catch (Throwable e) {
                            lastErr = e;
                        }
                    }
                }
            }
        }
        return new EnsureGameLoginOutcome(loginRes, secondaryToken, curDev, diag, lastErr);
    }

    public static String completeWebLogin(Context context, String gameKey, ChannelConfig config,
                                          JSONObject loginResp) throws Exception {
        JSONObject accountToken = loginResp.optJSONObject("accountToken");
        String idToken = accountToken == null ? "" : accountToken.optString("idToken", "");
        String ssoid = loginResp.optString("ssoid", "");
        if (isBlank(ssoid)) {
            throw new IllegalStateException("OPPO 登录响应缺少 ssoid");
        }
        OppoDeviceState dev = ensureDevice(context, gameKey, loginResp.optString("deviceId", ""));
        if (!isBlank(idToken)) {
            JSONObject authResp = authorizeOpenAccount(dev, idToken);
            if (!authResp.optBoolean("success", false)) {
                throw new IllegalStateException("OPPO OpenAccount 授权失败");
            }
            JSONObject authData = authResp.optJSONObject("data");
            String serverDevId = authData == null ? "" : authData.optString("deviceId", "");
            if (!isBlank(serverDevId)) {
                loginResp.put("deviceId", serverDevId);
                dev = ensureDevice(context, gameKey, serverDevId);
            }
        }

        JSONObject cred = new JSONObject();
        cred.put("loginResp", loginResp);
        cred.put("authorized", !isBlank(idToken));
        cred.put("updatedAt", System.currentTimeMillis());

        int sdkVer = sdkVer(config);
        String pkgName = config.get("packageName");
        String secondaryToken = pickSecondaryToken(cred);
        if (isBlank(idToken) && isBlank(secondaryToken)) {
            throw new IllegalStateException("OPPO 登录响应缺少 accountToken 与 secondaryTokenMap");
        }
        String displayNick = loginResp.optString("userName", "");
        if (isBlank(displayNick)) displayNick = loginResp.optString("accountName", "");
        if (isBlank(displayNick)) displayNick = ssoid;

        if (!isBlank(secondaryToken) && !isBlank(pkgName)) {
            EnsureGameLoginOutcome outcome = ensureGameLogin(
                    context, gameKey, pkgName, cred, dev, sdkVer, isBlank(idToken));
            dev = outcome.dev;
            secondaryToken = outcome.secondaryToken;
            GameSdkLoginResp loginRes = outcome.loginRes;
            if (isBlank(idToken) && !isValidGameLogin(loginRes)) {
                String detail;
                if (loginRes != null) {
                    detail = "code=" + loginRes.code + (!isBlank(loginRes.msg) ? " " + loginRes.msg : "");
                } else if (outcome.lastErr != null) {
                    detail = outcome.lastErr.getMessage() != null
                            ? outcome.lastErr.getMessage() : outcome.lastErr.getClass().getSimpleName();
                } else {
                    detail = "无返回";
                }
                throw new IllegalStateException("OPPO 游戏换票失败: " + detail);
            }
            if (loginRes != null) {
                if (!isBlank(loginRes.userName)) displayNick = loginRes.userName;
                try {
                    LatestRoleResp roleRes = callGameSdkLatestRole(pkgName, secondaryToken, dev, sdkVer);
                    if (!roleRes.accounts.isEmpty()) {
                        FormattedAccounts formatted = formatRoleAccounts(roleRes.accounts);
                        cred.put("accounts", formatted.array);
                        List<OppoRoleAccount> sorted = new ArrayList<OppoRoleAccount>(roleRes.accounts);
                        Collections.sort(sorted, new Comparator<OppoRoleAccount>() {
                            @Override
                            public int compare(OppoRoleAccount a, OppoRoleAccount b) {
                                return Long.compare(b.loginTime, a.loginTime);
                            }
                        });
                        OppoRoleAccount best = sorted.get(0);
                        cred.put("chosenAccountId", best.accountId);
                        String chosenLabel = formatted.labels.get(best.accountId);
                        if (!isBlank(chosenLabel)) displayNick = chosenLabel;
                    }
                } catch (Throwable ignored) {}
            }
        }

        cred.put("nick", displayNick);
        ChannelStore.saveCredJson(context, gameKey, ChannelType.OPPO, cred);
        return displayNick;
    }

    public static boolean selectSubAccount(Context context, String gameKey, String accountId)  throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.OPPO);
        if (cred == null) return false;
        JSONArray arr = cred.optJSONArray("accounts");
        if (arr == null) return false;
        String matchedLabel = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            if (accountId.equals(item.optString("accountId"))) {
                matchedLabel = item.optString("label");
                break;
            }
        }
        if (matchedLabel == null) return false;
        cred.put("chosenAccountId", accountId);
        cred.put("nick", matchedLabel);
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.OPPO, cred);
        return true;
    }

    public static ChannelSession prepareSession(Context context, String gameKey, ChannelConfig config) throws Exception {
        JSONObject cred = ChannelStore.loadCredJson(context, gameKey, ChannelType.OPPO);
        if (cred == null) return null;
        JSONObject loginResp = cred.optJSONObject("loginResp");
        if (loginResp == null) return null;
        String pkgName = config.get("packageName");
        if (isBlank(pkgName)) return null;

        int sdkVer = sdkVer(config);
        OppoDeviceState initDev = ensureDevice(context, gameKey, loginResp.optString("deviceId", ""));
        EnsureGameLoginOutcome outcome = ensureGameLogin(
                context, gameKey, pkgName, cred, initDev, sdkVer, true);
        OppoDeviceState dev = outcome.dev;
        String secondaryToken = outcome.secondaryToken;
        GameSdkLoginResp loginRes = outcome.loginRes;
        String diag = outcome.diag;
        if (!isValidGameLogin(loginRes) || loginRes == null) {
            return null;
        }

        LatestRoleResp roleRes = callGameSdkLatestRole(pkgName, secondaryToken, dev, sdkVer);
        if ((!roleRes.code.isEmpty() && !"200".equals(roleRes.code)) || roleRes.accounts.isEmpty()) {
            return null;
        }

        FormattedAccounts formatted = formatRoleAccounts(roleRes.accounts);
        cred.put("accounts", formatted.array);

        String preferredId = cred.optString("chosenAccountId");
        OppoRoleAccount chosen = null;
        for (OppoRoleAccount a : roleRes.accounts) {
            if (a.accountId.equals(preferredId)) { chosen = a; break; }
        }
        if (chosen == null) {
            for (OppoRoleAccount a : roleRes.accounts) {
                if (chosen == null || a.loginTime > chosen.loginTime) chosen = a;
            }
        }
        if (chosen == null) chosen = roleRes.accounts.get(0);

        cred.put("chosenAccountId", chosen.accountId);
        String label = formatted.labels.get(chosen.accountId);
        if (label == null) label = "";
        String nick = !isBlank(label) ? label
                : (!isBlank(loginRes.userName) ? loginRes.userName : chosen.accountId);
        cred.put("nick", nick);
        cred.put("updatedAt", System.currentTimeMillis());
        ChannelStore.saveCredJson(context, gameKey, ChannelType.OPPO, cred);

        JSONObject extraData = new JSONObject().put("adv_channel", "0").put("adid", "0");
        JSONObject realname = new JSONObject().put("realname_type", 0).put("age", loginRes.age);
        Map<String, String> extra = new LinkedHashMap<String, String>();
        extra.put("get_access_token", "1");
        extra.put("extra_data", extraData.toString());
        extra.put("realname", realname.toString());

        return new ChannelSession(ChannelType.OPPO,
                ChannelType.OPPO.loginChannel, ChannelType.OPPO.loginChannel,
                String.valueOf(sdkVer), chosen.accountId, loginRes.ticket, dev.udid, nick, extra, diag);
    }

    private static FormattedAccounts formatRoleAccounts(List<OppoRoleAccount> accounts)  throws Exception {
        JSONArray arr = new JSONArray();
        Map<String, String> map = new LinkedHashMap<String, String>();
        int guIndex = 0;
        for (OppoRoleAccount a : accounts) {
            String base;
            if (a.accountName.startsWith("GU")) {
                guIndex++;
                if (!isBlank(a.roleName)) base = "默认账号" + guIndex + " (" + a.roleName + ")";
                else base = "默认账号" + guIndex;
            } else if (!isBlank(a.accountName)) {
                base = a.accountName;
            } else if (!isBlank(a.roleName)) {
                base = a.roleName;
            } else {
                base = a.accountId;
            }
            String label = map.containsValue(base) ? base + " (" + a.accountId + ")" : base;
            map.put(a.accountId, label);
            arr.put(new JSONObject().put("accountId", a.accountId).put("label", label));
        }
        return new FormattedAccounts(arr, map);
    }

    // ── Minimal Protobuf Wire Decoder (Zero External Deps) ──────────────

    /** 对应 Kotlin private class ProtoReader。 */
    private static final class ProtoReader {
        private final byte[] data;
        private int pos;
        private final int end;

        ProtoReader(byte[] data) { this(data, 0, data.length); }

        ProtoReader(byte[] data, int pos, int end) {
            this.data = data;
            this.pos = pos;
            this.end = end;
        }

        boolean hasRemaining() { return pos < end; }

        long readVarint() {
            int shift = 0;
            long result = 0L;
            while (pos < end && shift < 64) {
                int b = data[pos++] & 0xFF;
                result |= ((long) (b & 0x7F)) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
            return result;
        }

        byte[] readBytes() {
            int len = (int) readVarint();
            len = Math.max(0, len);
            len = Math.min(len, end - pos);
            byte[] slice = Arrays.copyOfRange(data, pos, pos + len);
            pos += len;
            return slice;
        }

        String readString() { return new String(readBytes(), StandardCharsets.UTF_8); }

        void skip(int wireType) {
            if (wireType == 0) {
                readVarint();
            } else if (wireType == 1) {
                pos = Math.min(pos + 8, end);
            } else if (wireType == 2) {
                int len = Math.max(0, (int) readVarint());
                pos = Math.min(pos + len, end);
            } else if (wireType == 5) {
                pos = Math.min(pos + 4, end);
            } else {
                pos = end;
            }
        }
    }

    private static GameSdkLoginResp decodeGameAccountsDto(byte[] bytes) {
        String code = "";
        String msg = "";
        String ticket = "";
        String userName = "";
        int age = 0;
        ProtoReader reader = new ProtoReader(bytes);
        while (reader.hasRemaining()) {
            int tag = (int) reader.readVarint();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == 2) {
                code = reader.readString();
            } else if (field == 2 && wire == 2) {
                msg = reader.readString();
            } else if (field == 11 && wire == 2) {
                ProtoReader sub = new ProtoReader(reader.readBytes());
                while (sub.hasRemaining()) {
                    int sTag = (int) sub.readVarint();
                    int sField = sTag >>> 3;
                    int sWire = sTag & 7;
                    if (sField == 12 && sWire == 2) {
                        userName = sub.readString();
                    } else if (sField == 18 && sWire == 0) {
                        age = (int) sub.readVarint();
                    } else {
                        sub.skip(sWire);
                    }
                }
            } else if (field == 15 && wire == 2) {
                ticket = reader.readString();
            } else {
                reader.skip(wire);
            }
        }
        return new GameSdkLoginResp(code, msg, ticket, userName, age);
    }

    private static LatestRoleResp decodeLatestGameAccountsDto(byte[] bytes) {
        String code = "";
        String msg = "";
        List<OppoRoleAccount> accounts = new ArrayList<OppoRoleAccount>();
        ProtoReader reader = new ProtoReader(bytes);
        while (reader.hasRemaining()) {
            int tag = (int) reader.readVarint();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == 2) {
                code = reader.readString();
            } else if (field == 2 && wire == 2) {
                msg = reader.readString();
            } else if (field == 11 && wire == 2) {
                ProtoReader sub = new ProtoReader(reader.readBytes());
                String accountId = "";
                String roleName = "";
                String accountName = "";
                long loginTime = 0L;
                while (sub.hasRemaining()) {
                    int sTag = (int) sub.readVarint();
                    int sField = sTag >>> 3;
                    int sWire = sTag & 7;
                    if (sField == 12 && sWire == 2) {
                        accountId = sub.readString();
                    } else if (sField == 16 && sWire == 2) {
                        roleName = sub.readString();
                    } else if (sField == 17 && sWire == 0) {
                        loginTime = sub.readVarint();
                    } else if (sField == 19 && sWire == 2) {
                        accountName = sub.readString();
                    } else {
                        sub.skip(sWire);
                    }
                }
                if (!isBlank(accountId)) {
                    accounts.add(new OppoRoleAccount(accountId, accountName, roleName, loginTime));
                }
            } else {
                reader.skip(wire);
            }
        }
        return new LatestRoleResp(code, msg, accounts);
    }
}
