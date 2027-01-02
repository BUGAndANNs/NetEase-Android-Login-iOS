package cn.ratwl.androidloginios.channel;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 渠道数据模型（上游 Kotlin ChannelModels.kt 的 Java 移植）。 */
public final class ChannelModels {

    private ChannelModels() {}

    public enum ChannelAuthKind {
        WEBVIEW, QR_TEXT, QR_WEB, QR_IMAGE, SMS
    }

    public enum ChannelType {
        APPLE("apple", "netease", "Apple ID（iOS）", "Apple ID", "内置网页登录 Apple ID，游戏内扫码一步直进 iOS 官服，支持多账号切换", ChannelAuthKind.WEBVIEW),
        IOS_QQ("ios_qq", "netease", "iOS QQ", "iOS QQ", "支持扫码、拉起 QQ 一键授权或网页登录，直进 iOS 官服，支持多账号切换", ChannelAuthKind.QR_WEB),
        M4399("4399com", "4399com", "4399 渠道服", "4399", "内置网页完成 4399 授权并自动续期", ChannelAuthKind.WEBVIEW),
        BILIBILI("bilibili_sdk", "bilibili_sdk", "B 站渠道服", "B站", "哔哩哔哩 App 扫码登录并自动续期", ChannelAuthKind.QR_TEXT),
        HUAWEI("huawei", "huawei", "华为渠道服", "华为", "扫码或网页登录华为账号，实时签发登录凭据", ChannelAuthKind.QR_WEB),
        HONOR("honor_sdk", "honor_sdk", "荣耀渠道服", "荣耀", "扫码或网页登录荣耀账号并自动续期", ChannelAuthKind.QR_WEB),
        VIVO("nearme_vivo", "nearme_vivo", "VIVO 渠道服", "VIVO", "扫码或网页登录 VIVO 账号，支持小号切换", ChannelAuthKind.QR_WEB),
        OPPO("oppo", "oppo", "OPPO 渠道服", "OPPO", "扫码或网页登录 OPPO 欢太账号，支持角色小号切换", ChannelAuthKind.QR_WEB),
        MYAPP("myapp", "myapp", "应用宝（微信）", "微信", "微信扫码登录应用宝渠道并自动续期", ChannelAuthKind.QR_IMAGE),
        MYAPP_QQ("myapp_qq", "myapp", "应用宝（QQ）", "QQ", "支持扫码、拉起 QQ 一键授权或网页登录应用宝渠道", ChannelAuthKind.QR_WEB),
        UC("uc_platform", "uc_platform", "九游 / UC 渠道服", "九游", "手机号短信验证码登录，支持小号切换与自动续期", ChannelAuthKind.SMS);

        public final String id;
        public final String loginChannel;
        public final String displayName;
        public final String shortName;
        public final String description;
        public final ChannelAuthKind authKind;

        ChannelType(String id, String loginChannel, String displayName, String shortName,
                    String description, ChannelAuthKind authKind) {
            this.id = id;
            this.loginChannel = loginChannel;
            this.displayName = displayName;
            this.shortName = shortName;
            this.description = description;
            this.authKind = authKind;
        }

        public String catalogKey() {
            return this == MYAPP_QQ ? "myapp" : id;
        }

        public boolean isOfficialIosChannel() {
            return this == APPLE || this == IOS_QQ;
        }

        public static ChannelType fromId(String id) {
            if (id == null) return null;
            for (ChannelType t : values()) {
                if (t.id.equals(id)) return t;
            }
            return null;
        }
    }

    public static final class ChannelConfig {
        public final ChannelType channel;
        public final String sdkVersion;
        public final Map<String, String> params;
        public final boolean custom;

        public ChannelConfig(ChannelType channel, String sdkVersion, Map<String, String> params, boolean custom) {
            this.channel = channel;
            this.sdkVersion = sdkVersion;
            this.params = params;
            this.custom = custom;
        }

        public String get(String key) { return get(key, ""); }

        public String get(String key, String def) {
            String v = params.get(key);
            return (v == null || v.trim().isEmpty()) ? def : v;
        }

        public int getInt(String key) { return getInt(key, 0); }

        public int getInt(String key, int def) {
            String v = params.get(key);
            if (v == null) return def;
            try { return Integer.parseInt(v.trim()); } catch (Throwable t) { return def; }
        }

        public boolean getBoolean(String key) { return getBoolean(key, false); }

        public boolean getBoolean(String key, boolean def) {
            String v = params.get(key);
            if (v == null) return def;
            String s = v.trim().toLowerCase();
            if (s.equals("true") || s.equals("1")) return true;
            if (s.equals("false") || s.equals("0")) return false;
            return def;
        }

        public String effectiveLoginChannel() {
            String override = get("login_channel");
            return override.isEmpty() ? channel.loginChannel : override;
        }

        public boolean isConfigured() {
            switch (channel) {
                case M4399: return !get("gameKey").isEmpty() && !get("bid").isEmpty();
                case BILIBILI: return !get("biliGameId").isEmpty() && !get("appKey").isEmpty();
                case HUAWEI: return !get("appId").isEmpty() && !get("cpId").isEmpty() && !get("packageName").isEmpty();
                case HONOR: return !get("appId").isEmpty() && !get("cpId").isEmpty() && !get("packageName").isEmpty();
                case VIVO: return !get("gamePackage").isEmpty();
                case OPPO: return !get("packageName").isEmpty();
                case MYAPP: return !get("wxAppId").isEmpty() && !get("offerId").isEmpty();
                case MYAPP_QQ: return !get("offerId").isEmpty();
                case UC: return getInt("ucGameId") > 0;
                case APPLE: return getBoolean("enabled", true) && !get("game_id").isEmpty();
                case IOS_QQ: return getBoolean("enabled", true) && !get("qq_app_id").isEmpty() && !get("game_id").isEmpty();
                default: return false;
            }
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("sdkVersion", sdkVersion);
                for (Map.Entry<String, String> e : params.entrySet()) {
                    obj.put(e.getKey(), e.getValue());
                }
            } catch (Throwable ignored) {}
            return obj;
        }

        public static List<Pair> editableKeysFor(ChannelType channel) {
            List<Pair> list = new ArrayList<>();
            switch (channel) {
                case APPLE:
                    list.add(new Pair("enabled", "是否启用 (true / false)"));
                    list.add(new Pair("game_id", "网易 Game ID (如 ma75 / h55)"));
                    list.add(new Pair("jf_game_id", "短 Game ID (可选)"));
                    break;
                case IOS_QQ:
                    list.add(new Pair("qq_app_id", "iOS QQ AppID (如 1106654694)"));
                    list.add(new Pair("game_id", "网易 Game ID (如 aecfscj3iyaaaajx-g-g78)"));
                    list.add(new Pair("jf_game_id", "短 Game ID (可选)"));
                    list.add(new Pair("enabled", "是否启用 (true / false)"));
                    break;
                case M4399:
                    list.add(new Pair("gameKey", "Game Key (如 114816)"));
                    list.add(new Pair("bid", "渠道包名 (如 com.netease.sky.m4399)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 3.16.0)"));
                    break;
                case BILIBILI:
                    list.add(new Pair("biliGameId", "B站 Game ID (如 833)"));
                    list.add(new Pair("appKey", "App Key"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 5.9.6)"));
                    break;
                case HUAWEI:
                    list.add(new Pair("appId", "华为 App ID"));
                    list.add(new Pair("cpId", "华为 CP ID"));
                    list.add(new Pair("packageName", "渠道包名 (如 com.netease.sky.huawei)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 6.1.0.301)"));
                    break;
                case HONOR:
                    list.add(new Pair("appId", "荣耀 App ID"));
                    list.add(new Pair("cpId", "荣耀 CP ID"));
                    list.add(new Pair("packageName", "渠道包名 (如 com.netease.sky.honor)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 2.0.17.301)"));
                    break;
                case VIVO:
                    list.add(new Pair("gamePackage", "VIVO 渠道包名 (如 com.netease.sky.vivo)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 4.7.2.0)"));
                    break;
                case OPPO:
                    list.add(new Pair("packageName", "OPPO 渠道包名 (如 com.netease.sky.nearme.gamecenter)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 6070105)"));
                    break;
                case MYAPP:
                    list.add(new Pair("wxAppId", "微信 AppID (wx...)"));
                    list.add(new Pair("offerId", "应用宝 Offer ID"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 2.2.2)"));
                    break;
                case MYAPP_QQ:
                    list.add(new Pair("offerId", "QQ AppID / Offer ID"));
                    list.add(new Pair("wxAppId", "微信 AppID (可选)"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 2.2.2)"));
                    break;
                case UC:
                    list.add(new Pair("ucGameId", "九游 Game ID (数字)"));
                    list.add(new Pair("versionCode", "渠道 Version Code"));
                    list.add(new Pair("versionName", "渠道 Version Name"));
                    list.add(new Pair("sdkVersion", "SDK 版本 (默认 9.7.12.0)"));
                    break;
            }
            return list;
        }

        public static String defaultSdkVersion(ChannelType channel) {
            switch (channel) {
                case M4399: return "3.16.0";
                case BILIBILI: return "5.9.6";
                case HUAWEI: return "6.1.0.301";
                case HONOR: return "2.0.17.301";
                case VIVO: return "4.7.2.0";
                case OPPO: return "6070105";
                case MYAPP: case MYAPP_QQ: return "2.2.2";
                case UC: return "9.7.12.0";
                case APPLE: case IOS_QQ: return "5.19.2";
                default: return "";
            }
        }

        /**
         * 上游 v2.1.0 起渠道目录字段全改成 snake_case，这里映射回项目内部的驼峰名，
         * Provider 和 isConfigured() 都不用动。老的驼峰配置（内置目录、用户自定义）照样认。
         */
        private static final Map<String, String> SNAKE_TO_CAMEL = new LinkedHashMap<>();
        static {
            SNAKE_TO_CAMEL.put("sdk_version", "sdkVersion");
            SNAKE_TO_CAMEL.put("game_key", "gameKey");
            SNAKE_TO_CAMEL.put("game_version", "gameVersion");
            SNAKE_TO_CAMEL.put("game_version_code", "gameVersionCode");
            SNAKE_TO_CAMEL.put("bili_game_id", "biliGameId");
            SNAKE_TO_CAMEL.put("app_key", "appKey");
            SNAKE_TO_CAMEL.put("app_id", "appId");
            SNAKE_TO_CAMEL.put("cp_id", "cpId");
            SNAKE_TO_CAMEL.put("wx_app_id", "wxAppId");
            SNAKE_TO_CAMEL.put("offer_id", "offerId");
            SNAKE_TO_CAMEL.put("uc_game_id", "ucGameId");
            SNAKE_TO_CAMEL.put("version_code", "versionCode");
            SNAKE_TO_CAMEL.put("version_name", "versionName");
            SNAKE_TO_CAMEL.put("openid_auth", "openidAuth");
            SNAKE_TO_CAMEL.put("extra_sdk_info", "extraSdkInfo");
        }

        private static String normalizeChannelKey(String raw, ChannelType channel) {
            if (raw == null) return "";
            // 上游把 vivo 的 gamePackage、4399 的 bid、其他渠道的 packageName 统一改成 package_name，
            // 这里按渠道还原成项目内各自期望的字段名，避免 vivo / 4399 读不到包名。
            if (raw.equals("package_name")) {
                if (channel == ChannelType.VIVO) return "gamePackage";
                if (channel == ChannelType.M4399) return "bid";
                return "packageName";
            }
            String camel = SNAKE_TO_CAMEL.get(raw);
            return camel != null ? camel : raw;
        }

        public static ChannelConfig fromJson(ChannelType channel, JSONObject obj, boolean isCustom) {
            Map<String, String> map = new LinkedHashMap<>();
            java.util.Iterator<String> iter = obj.keys();
            while (iter.hasNext()) {
                String rawKey = iter.next();
                String key = normalizeChannelKey(rawKey, channel);
                if (key.equals("sdkVersion")) continue;
                Object value = obj.opt(rawKey);
                if (value != null && value != JSONObject.NULL) {
                    map.put(key, value.toString());
                }
            }
            String sdkVer = obj.optString("sdkVersion", "");
            if (sdkVer.trim().isEmpty()) sdkVer = obj.optString("sdk_version", "");
            if (sdkVer.trim().isEmpty()) sdkVer = defaultSdkVersion(channel);
            return new ChannelConfig(channel, sdkVer, map, isCustom);
        }
    }

    public static final class Pair {
        public final String first;
        public final String second;
        public Pair(String first, String second) {
            this.first = first;
            this.second = second;
        }
    }

    public static final class ChannelSession {
        public final ChannelType channel;
        public final String loginChannel;
        public final String appChannel;
        public final String sdkVersion;
        public final String uid;
        public final String session;
        public final String udid;
        public final String nick;
        public final Map<String, String> extraSauth;
        public final String diag;

        public ChannelSession(ChannelType channel, String loginChannel, String appChannel, String sdkVersion,
                              String uid, String session, String udid, String nick) {
            this(channel, loginChannel, appChannel, sdkVersion, uid, session, udid, nick,
                    Collections.<String, String>emptyMap(), "");
        }

        public ChannelSession(ChannelType channel, String loginChannel, String appChannel, String sdkVersion,
                              String uid, String session, String udid, String nick,
                              Map<String, String> extraSauth, String diag) {
            this.channel = channel;
            this.loginChannel = loginChannel;
            this.appChannel = appChannel;
            this.sdkVersion = sdkVersion;
            this.uid = uid;
            this.session = session;
            this.udid = udid;
            this.nick = nick;
            this.extraSauth = extraSauth;
            this.diag = diag;
        }
    }

    public static final class ChannelSubAccount {
        public final String id;
        public final String label;
        public ChannelSubAccount(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    public static final class UcAccountChoice {
        public final String accountId;
        public final String label;
        public UcAccountChoice(String accountId, String label) {
            this.accountId = accountId;
            this.label = label;
        }
    }

    /** 多账号模式下的单个已保存渠道账号条目。 */
    public static final class ChannelAccountEntry {
        public final String key;
        public final String nick;
        public final String uid;
        public final long updatedAt;

        public ChannelAccountEntry(String key, String nick, String uid, long updatedAt) {
            this.key = key;
            this.nick = nick;
            this.uid = uid;
            this.updatedAt = updatedAt;
        }
    }

    public static final class ChannelAccountSummary {
        public final ChannelType channel;
        public final boolean loggedIn;
        public final String nick;
        public final String uid;
        public final long updatedAt;
        public final List<ChannelSubAccount> subAccounts;
        public final String selectedSubId;
        /** 该渠道已保存的全部账号（多账号模式）；首个/activeKey 指向当前生效账号。 */
        public final List<ChannelAccountEntry> accounts;
        public final String activeKey;

        public ChannelAccountSummary(ChannelType channel, boolean loggedIn) {
            this(channel, loggedIn, "", "", 0L, Collections.<ChannelSubAccount>emptyList(), "");
        }

        public ChannelAccountSummary(ChannelType channel, boolean loggedIn, String nick, String uid,
                                      long updatedAt, List<ChannelSubAccount> subAccounts, String selectedSubId) {
            this(channel, loggedIn, nick, uid, updatedAt, subAccounts, selectedSubId,
                    Collections.<ChannelAccountEntry>emptyList(), "");
        }

        public ChannelAccountSummary(ChannelType channel, boolean loggedIn, String nick, String uid,
                                      long updatedAt, List<ChannelSubAccount> subAccounts, String selectedSubId,
                                      List<ChannelAccountEntry> accounts, String activeKey) {
            this.channel = channel;
            this.loggedIn = loggedIn;
            this.nick = nick;
            this.uid = uid;
            this.updatedAt = updatedAt;
            this.subAccounts = subAccounts;
            this.selectedSubId = selectedSubId;
            this.accounts = accounts;
            this.activeKey = activeKey;
        }
    }

    public static final class QrStartResult {
        public final String qrText;
        public final String qrImageBase64;
        public final String webUrl;
        public final String appAuthUrl;
        public final String appAuthLabel;
        public final String tip;

        public QrStartResult(String qrText, String qrImageBase64, String webUrl, String tip) {
            this(qrText, qrImageBase64, webUrl, "", "", tip);
        }

        public QrStartResult(String qrText, String qrImageBase64, String webUrl,
                             String appAuthUrl, String appAuthLabel, String tip) {
            this.qrText = qrText;
            this.qrImageBase64 = qrImageBase64;
            this.webUrl = webUrl;
            this.appAuthUrl = appAuthUrl;
            this.appAuthLabel = appAuthLabel;
            this.tip = tip;
        }
    }

    /** 扫码缓存里的第三方渠道账号（上游 v2.2.5 SavedQrChannelAccount）。 */
    public static final class SavedQrChannelAccount {
        public final String id;
        public final String loginChannel;
        public final String uid;
        public final String displayLabel;
        public final int srcClientType;
        public final long savedAt;
        public final long expiresAt;
        public final long refreshExpiresAt;
        public final boolean hasRefreshToken;
        public final boolean invalidated;

        public SavedQrChannelAccount(String id, String loginChannel, String uid, String displayLabel,
                                     int srcClientType, long savedAt, long expiresAt,
                                     long refreshExpiresAt, boolean hasRefreshToken,
                                     boolean invalidated) {
            this.id = id;
            this.loginChannel = loginChannel;
            this.uid = uid;
            this.displayLabel = displayLabel;
            this.srcClientType = srcClientType;
            this.savedAt = savedAt;
            this.expiresAt = expiresAt;
            this.refreshExpiresAt = refreshExpiresAt;
            this.hasRefreshToken = hasRefreshToken;
            this.invalidated = invalidated;
        }
    }

    /** 二维码轮询结果（sealed interface → 静态工厂 + kind）。 */
    public static final class QrPollResult {
        public enum Kind { PENDING, SCANNED, NEED_GRANT, NEED_CAPTCHA, NEED_VERIFY, SUCCESS, EXPIRED, ERROR }
        public final Kind kind;
        public final String message;
        public final String tip;
        public final String captchaDomain;
        public final String captchaAppId;
        public final String verifyUrl;
        public final String verifyOrigin;

        private QrPollResult(Kind kind, String message, String tip, String captchaDomain,
                             String captchaAppId, String verifyUrl, String verifyOrigin) {
            this.kind = kind;
            this.message = message;
            this.tip = tip;
            this.captchaDomain = captchaDomain;
            this.captchaAppId = captchaAppId;
            this.verifyUrl = verifyUrl;
            this.verifyOrigin = verifyOrigin;
        }
        public static QrPollResult pending(String m) { return new QrPollResult(Kind.PENDING, m, "", "", "", "", ""); }
        public static QrPollResult scanned(String m) { return new QrPollResult(Kind.SCANNED, m, "", "", "", "", ""); }
        public static QrPollResult needGrant(String m, String tip) { return new QrPollResult(Kind.NEED_GRANT, m, tip, "", "", "", ""); }
        public static QrPollResult needCaptcha(String domain, String appId, String m, String tip) {
            return new QrPollResult(Kind.NEED_CAPTCHA, m, tip, domain, appId, "", "");
        }
        public static QrPollResult needVerify(String url, String origin, String m, String tip) {
            return new QrPollResult(Kind.NEED_VERIFY, m, tip, "", "", url, origin);
        }
        public static QrPollResult success(String m) { return new QrPollResult(Kind.SUCCESS, m, "", "", "", "", ""); }
        public static QrPollResult expired(String m) { return new QrPollResult(Kind.EXPIRED, m, "", "", "", "", ""); }
        public static QrPollResult error(String m) { return new QrPollResult(Kind.ERROR, m, "", "", "", "", ""); }
        public boolean isSuccess() { return kind == Kind.SUCCESS; }
    }

    /** 短信发送结果（上游 v2.2.5 SmsSendResult，UC 用）。 */
    public static final class SmsSendResult {
        public enum Kind { SENT, NEED_RECHECK, ERROR }
        public final Kind kind;
        public final String authUrl;
        public final String message;

        private SmsSendResult(Kind kind, String authUrl, String message) {
            this.kind = kind;
            this.authUrl = authUrl;
            this.message = message;
        }
        public static SmsSendResult sent() { return new SmsSendResult(Kind.SENT, "", ""); }
        public static SmsSendResult needRecheck(String authUrl, String message) {
            return new SmsSendResult(Kind.NEED_RECHECK, authUrl, message);
        }
        public static SmsSendResult error(String message) { return new SmsSendResult(Kind.ERROR, "", message); }
        public boolean isSent() { return kind == Kind.SENT; }
    }

    /** 渠道凭证实网检测结果（上游 ChannelVerifyResult）。 */
    public static final class ChannelVerifyResult {
        public enum Kind { VALID, EXPIRED, NETWORK_ERROR }
        public final Kind kind;
        public final String message;
        public final String nick;

        private ChannelVerifyResult(Kind kind, String message, String nick) {
            this.kind = kind;
            this.message = message;
            this.nick = nick;
        }
        public static ChannelVerifyResult valid(String nick) { return new ChannelVerifyResult(Kind.VALID, "", nick); }
        public static ChannelVerifyResult expired(String message) { return new ChannelVerifyResult(Kind.EXPIRED, message, ""); }
        public static ChannelVerifyResult networkError(String message) { return new ChannelVerifyResult(Kind.NETWORK_ERROR, message, ""); }
    }

    /** UC 登录结果。 */
    public static final class UcLoginResult {
        public enum Kind { SUCCESS, NEED_SELECT_ACCOUNT, NEED_RECHECK, ERROR }
        public final Kind kind;
        public final String nick;
        public final String mobile;
        public final String serviceTicket;
        public final List<UcAccountChoice> accounts;
        public final String message;
        public final String authUrl;

        private UcLoginResult(Kind kind, String nick, String mobile, String serviceTicket,
                              List<UcAccountChoice> accounts, String message, String authUrl) {
            this.kind = kind;
            this.nick = nick;
            this.mobile = mobile;
            this.serviceTicket = serviceTicket;
            this.accounts = accounts;
            this.message = message;
            this.authUrl = authUrl;
        }
        public static UcLoginResult success(String nick) {
            return new UcLoginResult(Kind.SUCCESS, nick, null, null, null, null, null);
        }
        public static UcLoginResult needSelectAccount(String mobile, String serviceTicket, List<UcAccountChoice> accounts) {
            return new UcLoginResult(Kind.NEED_SELECT_ACCOUNT, null, mobile, serviceTicket, accounts, null, null);
        }
        public static UcLoginResult needRecheck(String authUrl, String message) {
            return new UcLoginResult(Kind.NEED_RECHECK, null, null, null, null, message, authUrl);
        }
        public static UcLoginResult error(String message) {
            return new UcLoginResult(Kind.ERROR, null, null, null, null, message, null);
        }
    }
}
