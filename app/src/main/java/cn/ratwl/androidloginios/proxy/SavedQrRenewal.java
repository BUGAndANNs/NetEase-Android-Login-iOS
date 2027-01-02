package cn.ratwl.androidloginios.proxy;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelVerifyResult;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.ChannelStore.SavedQrStoredPayload;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpResp;
import cn.ratwl.androidloginios.proxy.AppManifestInspector.UniSdkGasConfig;

/**
 * 缓存第三方扫码会话的 30 天滚动续期与联网检测（上游 v2.2.5 SavedQrRenewal.kt 的 Java 移植）。
 *
 * 使用目标游戏自身 APK 里的 UniSDK 配置（运行时从 assets 读取，不内嵌）：
 * 1. 用 72h JWT SAUTH_JSON 向 `POST /<game>/sdk/uni_sauth` 换取 30 天 `oauth2.refresh_token`；
 * 2. 通过 `POST /<game>/sdk/iam/oauth2/refresh` 刷新 72h `access_token`，每次登录或手动检测滚动续期 30 天；
 * 3. 服务端明确返回 401 时标记缓存记录失效。
 */
public final class SavedQrRenewal {

    private SavedQrRenewal() {}

    private static final long ACCESS_REFRESH_WINDOW_MS = 12L * 3_600_000L;
    private static final long REFRESH_ROLL_INTERVAL_MS = 12L * 3_600_000L;
    private static final long EXPIRY_SAFETY_MARGIN_MS = 60_000L;

    private enum OutcomeKind { OK, UNAUTHORIZED, OTHER_ERROR, NETWORK_ERROR }

    private static final class GasCallOutcome {
        final OutcomeKind kind;
        final String token;
        final String accessToken;
        final int code;
        final String message;

        private GasCallOutcome(OutcomeKind kind, String token, String accessToken, int code, String message) {
            this.kind = kind;
            this.token = token == null ? "" : token;
            this.accessToken = accessToken == null ? "" : accessToken;
            this.code = code;
            this.message = message == null ? "" : message;
        }

        static GasCallOutcome ok(String token, String accessToken) {
            return new GasCallOutcome(OutcomeKind.OK, token, accessToken, 200, "");
        }
        static GasCallOutcome unauthorized(int code) {
            return new GasCallOutcome(OutcomeKind.UNAUTHORIZED, "", "", code, "");
        }
        static GasCallOutcome otherError(int code) {
            return new GasCallOutcome(OutcomeKind.OTHER_ERROR, "", "", code, "");
        }
        static GasCallOutcome networkError(String message) {
            return new GasCallOutcome(OutcomeKind.NETWORK_ERROR, "", "", -1, message);
        }
        public String toString() {
            return kind + "(" + code + (message.isEmpty() ? "" : ", " + message) + ")";
        }
    }

    private static JSONObject applyNewerAccessToken(JSONObject curUser, String candidateAccessToken) {
        String at = candidateAccessToken == null ? "" : candidateAccessToken.trim();
        if (at.isEmpty()) return null;
        long newExp = ChannelStore.decodeJwtExpMs(at);
        if (newExp <= 0L) return null;
        JSONObject curSauth = ChannelStore.extractSauthJson(curUser);
        String curAt = curSauth == null ? "" : curSauth.optString("access_token", "");
        long curExp = ChannelStore.decodeJwtExpMs(curAt);
        if (curExp > 0L && newExp <= curExp) return null;
        return ChannelStore.replaceSauthAccessToken(curUser, at);
    }

    public static void bootstrapRefreshTokenAsync(final Context context, final String packageName,
                                                  final String gameKey, final String recordId) {
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ensureFreshUserJson(appCtx, packageName, gameKey, recordId, true);
                } catch (Throwable ignored) {}
            }
        }, "saved-qr-rt-bootstrap");
        t.setDaemon(true);
        t.start();
    }

    public static JSONObject ensureFreshUserJson(Context context, String packageName, String gameKey,
                                                String recordId, boolean bootstrapOnly) {
        Context appCtx = context.getApplicationContext();
        SavedQrStoredPayload stored = ChannelStore.loadSavedQrEntry(appCtx, gameKey, recordId);
        if (stored == null) return null;
        UniSdkGasConfig gasCfg = AppManifestInspector.inspectUniSdkGasConfig(appCtx, packageName);
        if (gasCfg == null) return stored.userObj;

        JSONObject curUser = stored.userObj;
        String curRt = stored.refreshToken;
        long accessExp = stored.account.expiresAt;
        long refExp = stored.account.refreshExpiresAt;
        long nowMs = System.currentTimeMillis();
        boolean mutated = false;

        boolean rtValid = !curRt.trim().isEmpty()
                && (refExp == 0L || nowMs < refExp - EXPIRY_SAFETY_MARGIN_MS);
        boolean accessValid = accessExp == 0L || nowMs < accessExp - EXPIRY_SAFETY_MARGIN_MS;
        boolean accessNeedsRefresh = accessExp == 0L || nowMs >= accessExp - ACCESS_REFRESH_WINDOW_MS;

        if (!bootstrapOnly && rtValid && accessNeedsRefresh) {
            GasCallOutcome refreshOutcome = callOauth2Refresh(gasCfg, curRt);
            if (refreshOutcome.kind == OutcomeKind.OK) {
                JSONObject patchedUser = ChannelStore.replaceSauthAccessToken(curUser, refreshOutcome.token);
                if (patchedUser != null) {
                    curUser = patchedUser;
                    accessExp = ChannelStore.decodeJwtExpMs(refreshOutcome.token);
                    ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, curUser, null);
                    mutated = true;
                    ProxyLog.add("<< [扫码续期] 已用长效凭证刷新 72h 票据 (ch="
                            + stored.account.loginChannel + ")");

                    GasCallOutcome sauthOutcome = callUniSauthForRefreshToken(gasCfg, curUser);
                    if (sauthOutcome.kind == OutcomeKind.OK) {
                        JSONObject newerUser = applyNewerAccessToken(curUser, sauthOutcome.accessToken);
                        if (newerUser != null) curUser = newerUser;
                        if (!sauthOutcome.token.trim().isEmpty() || newerUser != null) {
                            ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, newerUser,
                                    sauthOutcome.token.trim().isEmpty() ? null : sauthOutcome.token);
                            ProxyLog.add("<< [扫码续期] 已滚动续期 30 天长效凭证 (ch="
                                    + stored.account.loginChannel + ")");
                        }
                    }
                }
            } else if (refreshOutcome.kind == OutcomeKind.UNAUTHORIZED) {
                ChannelStore.markSavedQrInvalidated(appCtx, gameKey, recordId, true, !accessValid);
                mutated = true;
                ProxyLog.add("!! [扫码续期] 长效凭证已失效 (401, ch=" + stored.account.loginChannel + ")");
            }
        } else if (curRt.trim().isEmpty() && accessValid) {
            GasCallOutcome sauthOutcome = callUniSauthForRefreshToken(gasCfg, curUser);
            if (sauthOutcome.kind == OutcomeKind.OK) {
                JSONObject newerUser = applyNewerAccessToken(curUser, sauthOutcome.accessToken);
                if (newerUser != null) curUser = newerUser;
                if (!sauthOutcome.token.trim().isEmpty() || newerUser != null) {
                    ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, newerUser,
                            sauthOutcome.token.trim().isEmpty() ? null : sauthOutcome.token);
                    mutated = true;
                    ProxyLog.add("<< [扫码续期] 已获取 30 天滚动续期凭证 (ch="
                            + stored.account.loginChannel + ")");
                }
            } else if (sauthOutcome.kind == OutcomeKind.UNAUTHORIZED) {
                ChannelStore.markSavedQrInvalidated(appCtx, gameKey, recordId, true, true);
                mutated = true;
                ProxyLog.add("!! [扫码续期] 扫码凭证已失效 (401, ch=" + stored.account.loginChannel + ")");
            }
        } else if (!bootstrapOnly && rtValid && accessValid
                && nowMs - stored.account.savedAt >= REFRESH_ROLL_INTERVAL_MS) {
            final JSONObject userSnapshot = curUser;
            final String chName = stored.account.loginChannel;
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    GasCallOutcome rolled = callUniSauthForRefreshToken(gasCfg, userSnapshot);
                    if (rolled.kind == OutcomeKind.OK) {
                        JSONObject newerUser = applyNewerAccessToken(userSnapshot, rolled.accessToken);
                        if (!rolled.token.trim().isEmpty() || newerUser != null) {
                            ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, newerUser,
                                    rolled.token.trim().isEmpty() ? null : rolled.token);
                            ProxyLog.add("<< [扫码续期] 已后台滚动续期 30 天凭证 (ch=" + chName + ")");
                            MpayProxyService.notifyAccountStoreChanged(appCtx);
                        }
                    } else if (rolled.kind == OutcomeKind.UNAUTHORIZED) {
                        GasCallOutcome fallback = callOauth2Refresh(gasCfg, curRt);
                        if (fallback.kind == OutcomeKind.OK) {
                            JSONObject patched = ChannelStore.replaceSauthAccessToken(userSnapshot, fallback.token);
                            if (patched != null) {
                                GasCallOutcome nextSauth = callUniSauthForRefreshToken(gasCfg, patched);
                                String nextRt = nextSauth.kind == OutcomeKind.OK ? nextSauth.token : null;
                                ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, patched, nextRt);
                                MpayProxyService.notifyAccountStoreChanged(appCtx);
                            }
                        } else if (fallback.kind == OutcomeKind.UNAUTHORIZED) {
                            ChannelStore.markSavedQrInvalidated(appCtx, gameKey, recordId, true, true);
                            MpayProxyService.notifyAccountStoreChanged(appCtx);
                        }
                    }
                }
            }, "saved-qr-rt-roll");
            t.setDaemon(true);
            t.start();
        }

        if (mutated) {
            MpayProxyService.notifyAccountStoreChanged(appCtx);
        }
        return curUser;
    }

    public static ChannelVerifyResult verifyAndRefresh(Context context, String packageName,
                                                       String gameKey, String recordId) {
        Context appCtx = context.getApplicationContext();
        SavedQrStoredPayload stored = ChannelStore.loadSavedQrEntry(appCtx, gameKey, recordId);
        if (stored == null) return ChannelVerifyResult.expired("该扫码缓存不存在或已被移除");
        UniSdkGasConfig gasCfg = AppManifestInspector.inspectUniSdkGasConfig(appCtx, packageName);
        if (gasCfg == null) return ChannelVerifyResult.networkError("当前游戏暂不支持联网检测，请进游戏实测");

        JSONObject curUser = stored.userObj;
        boolean rtCleared = false;

        // 1. 有 30 天 refresh_token 时先走 /iam/oauth2/refresh
        if (!stored.refreshToken.trim().isEmpty()) {
            GasCallOutcome refreshOutcome = callOauth2Refresh(gasCfg, stored.refreshToken);
            if (refreshOutcome.kind == OutcomeKind.OK) {
                JSONObject patched = ChannelStore.replaceSauthAccessToken(curUser, refreshOutcome.token);
                if (patched != null) curUser = patched;
                GasCallOutcome rolled = callUniSauthForRefreshToken(gasCfg, curUser);
                String rolledRt = rolled.kind == OutcomeKind.OK && !rolled.token.trim().isEmpty()
                        ? rolled.token.trim() : null;
                JSONObject newerUser = rolled.kind == OutcomeKind.OK
                        ? applyNewerAccessToken(curUser, rolled.accessToken) : null;
                if (newerUser == null) newerUser = curUser;
                ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, newerUser, rolledRt);
                MpayProxyService.notifyAccountStoreChanged(appCtx);
                return ChannelVerifyResult.valid(stored.account.displayLabel);
            } else if (refreshOutcome.kind == OutcomeKind.UNAUTHORIZED) {
                ChannelStore.markSavedQrInvalidated(appCtx, gameKey, recordId, true, false);
                rtCleared = true;
            } else if (refreshOutcome.kind == OutcomeKind.NETWORK_ERROR) {
                return ChannelVerifyResult.networkError("网络连接异常，请检查网络后重试");
            }
        }

        // 2. 直接用当前 72h access_token 调 /uni_sauth 验证，并补/滚动 30 天 refresh_token
        GasCallOutcome sauthOutcome = callUniSauthForRefreshToken(gasCfg, curUser);
        if (sauthOutcome.kind == OutcomeKind.OK) {
            JSONObject newerUser = applyNewerAccessToken(curUser, sauthOutcome.accessToken);
            if (newerUser == null) newerUser = curUser;
            ChannelStore.updateSavedQrTokens(appCtx, gameKey, recordId, newerUser,
                    sauthOutcome.token.trim().isEmpty() ? null : sauthOutcome.token);
            MpayProxyService.notifyAccountStoreChanged(appCtx);
            return ChannelVerifyResult.valid(stored.account.displayLabel);
        } else if (sauthOutcome.kind == OutcomeKind.UNAUTHORIZED) {
            ChannelStore.markSavedQrInvalidated(appCtx, gameKey, recordId, true, true);
            MpayProxyService.notifyAccountStoreChanged(appCtx);
            return ChannelVerifyResult.expired("凭证已失效，请切回官服重新扫码");
        } else if (sauthOutcome.kind == OutcomeKind.NETWORK_ERROR) {
            if (rtCleared) MpayProxyService.notifyAccountStoreChanged(appCtx);
            return ChannelVerifyResult.networkError("网络连接异常，请检查网络后重试");
        } else {
            if (rtCleared) MpayProxyService.notifyAccountStoreChanged(appCtx);
            return ChannelVerifyResult.networkError("服务端返回状态 " + sauthOutcome.code + "，请进游戏实测或重扫");
        }
    }

    private static GasCallOutcome callOauth2Refresh(UniSdkGasConfig gasCfg, String refreshToken) {
        String url = gasCfg.gas3BaseUrl + "iam/oauth2/refresh";
        String path = rawPath(url);
        if (path.isEmpty()) return GasCallOutcome.otherError(-1);
        String body;
        try {
            body = new JSONObject().put("refresh_token", refreshToken).toString();
        } catch (Throwable t) {
            return GasCallOutcome.otherError(-1);
        }
        HttpResp resp;
        try {
            resp = signedGasPost(gasCfg, url, path, body);
        } catch (IOException e) {
            return GasCallOutcome.networkError(e.getMessage() == null ? "" : e.getMessage());
        }
        JSONObject d = null;
        try { d = new JSONObject(resp.body); } catch (Throwable ignored) {}
        int jsonCode = d == null ? -1 : d.optInt("code", -1);
        if (resp.statusCode == 401 || resp.statusCode == 403
                || jsonCode == 400 || jsonCode == 401 || jsonCode == 403) {
            int code = (jsonCode == 400 || jsonCode == 401 || jsonCode == 403) ? jsonCode : resp.statusCode;
            return GasCallOutcome.unauthorized(code);
        }
        if (resp.statusCode != 200) return GasCallOutcome.otherError(resp.statusCode);
        boolean codeOk = d != null && (jsonCode == 200 || "200".equals(d.optString("code", "")));
        if (!codeOk) return GasCallOutcome.otherError(jsonCode);
        String token = d.optString("access_token", "").trim();
        if (token.isEmpty()) {
            JSONObject data = d.optJSONObject("data");
            if (data != null) token = data.optString("access_token", "").trim();
        }
        if (token.isEmpty()) {
            JSONObject oauth2 = d.optJSONObject("oauth2");
            if (oauth2 != null) token = oauth2.optString("access_token", "").trim();
        }
        return token.isEmpty() ? GasCallOutcome.otherError(jsonCode) : GasCallOutcome.ok(token, "");
    }

    private static GasCallOutcome callUniSauthForRefreshToken(UniSdkGasConfig gasCfg, JSONObject userObj) {
        JSONObject sauthObj = ChannelStore.extractSauthJson(userObj);
        if (sauthObj == null) return GasCallOutcome.otherError(-1);
        JSONObject pcExt = userObj.optJSONObject("pc_ext_info");
        String loginChannel = sauthObj.optString("login_channel", "").trim();
        if (loginChannel.isEmpty()) loginChannel = userObj.optString("login_channel", "").trim();
        if (loginChannel.isEmpty() || "netease".equals(loginChannel)
                || "external_netease".equals(loginChannel)) {
            return GasCallOutcome.otherError(-1);
        }
        String appChannel = sauthObj.optString("app_channel", "").trim();
        if (appChannel.isEmpty() && pcExt != null) appChannel = pcExt.optString("src_app_channel", "").trim();
        if (appChannel.isEmpty()) appChannel = loginChannel;
        String uid = sauthObj.optString("sdkuid", "").trim();
        if (uid.isEmpty()) uid = userObj.optString("id", "").trim();
        String sessionId = sauthObj.optString("sessionid", "").trim();
        if (sessionId.isEmpty()) {
            String rawTok = userObj.optString("token", "").trim();
            sessionId = decodeBase64AsciiIfApplicable(rawTok);
        }
        if (uid.isEmpty() || sessionId.isEmpty()) return GasCallOutcome.otherError(-1);

        String sdkVersion = sauthObj.optString("sdk_version", "").trim();
        if (sdkVersion.isEmpty() && pcExt != null) sdkVersion = pcExt.optString("src_sdk_version", "").trim();
        String udid = sauthObj.optString("udid", "").trim();
        if (udid.isEmpty() && pcExt != null) udid = pcExt.optString("src_udid", "").trim();
        if (udid.isEmpty()) udid = ChannelHttp.randomHex(32);
        String deviceId = sauthObj.optString("deviceid", "").trim();
        if (deviceId.isEmpty() && pcExt != null) deviceId = pcExt.optString("src_device_id", "").trim();
        if (deviceId.isEmpty()) deviceId = udid;

        try {
            JSONObject payload = new JSONObject();
            Iterator<String> keys = sauthObj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if ("channel_gameid".equals(k) || "sdklog".equals(k)) continue;
                payload.put(k, sauthObj.get(k));
            }
            payload.put("gameid", gasCfg.gameId);
            payload.put("platform", "ad");
            payload.put("source_platform", "ad");
            payload.put("login_channel", loginChannel);
            payload.put("app_channel", appChannel);
            payload.put("source_app_channel", appChannel);
            payload.put("sdkuid", uid);
            payload.put("sessionid", sessionId);
            if (!sdkVersion.isEmpty()) payload.put("sdk_version", sdkVersion);
            payload.put("udid", udid);
            payload.put("deviceid", deviceId);
            payload.put("ip", "127.0.0.1");
            payload.put("hostid", 0);
            payload.put("client_login_sn", UUID.randomUUID().toString().replace("-", ""));
            if (payload.optString("aim_info", "").trim().isEmpty()) {
                payload.put("aim_info",
                        "{\"aim\":\"127.0.0.1\",\"country\":\"CN\",\"tz\":\"+0800\",\"tzid\":\"Asia/Shanghai\"}");
            }

            String url = gasCfg.gas3BaseUrl + "uni_sauth";
            String path = rawPath(url);
            if (path.isEmpty()) return GasCallOutcome.otherError(-1);
            String body = payload.toString();
            HttpResp resp;
            try {
                resp = signedGasPost(gasCfg, url, path, body);
            } catch (IOException e) {
                return GasCallOutcome.networkError(e.getMessage() == null ? "" : e.getMessage());
            }
            JSONObject respObj = null;
            try { respObj = new JSONObject(resp.body); } catch (Throwable ignored) {}
            int jsonCode = respObj == null ? -1 : respObj.optInt("code", -1);
            if (resp.statusCode == 401 || jsonCode == 401) return GasCallOutcome.unauthorized(401);
            if (resp.statusCode != 200) return GasCallOutcome.otherError(resp.statusCode);
            boolean codeOk = respObj != null
                    && (jsonCode == 200 || "200".equals(respObj.optString("code", "")));
            if (!codeOk) return GasCallOutcome.otherError(jsonCode);
            String loginB64 = respObj.optString("unisdk_login_json", "").trim();
            JSONObject oauth2 = null;
            if (!loginB64.isEmpty()) {
                try {
                    String loginJsonStr = new String(Base64.decode(loginB64, Base64.DEFAULT),
                            StandardCharsets.UTF_8);
                    JSONObject loginJson = new JSONObject(loginJsonStr);
                    oauth2 = loginJson.optJSONObject("oauth2");
                } catch (Throwable ignored) {}
            }
            String rt = oauth2 == null ? "" : oauth2.optString("refresh_token", "").trim();
            String at = oauth2 == null ? "" : oauth2.optString("access_token", "").trim();
            return GasCallOutcome.ok(rt, at);
        } catch (Throwable t) {
            return GasCallOutcome.otherError(-1);
        }
    }

    private static HttpResp signedGasPost(UniSdkGasConfig gasCfg, String url, String path, String body)
            throws IOException {
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = ChannelHttp.randomHex(32).toUpperCase(Locale.US);
        String sign = ChannelHttp.hmacSha256Hex(gasCfg.signKey,
                "POST" + path + body + "\n" + ts + "\n" + nonce);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        headers.put("X-Gas-Timestamp", ts);
        headers.put("X-Gas-Nonce", nonce);
        headers.put("X-Client-Sign", sign);
        headers.put("X-Common-SDK", "android=2.9.3");
        return ChannelHttp.request(url, "POST", headers, body, 10000, 12000);
    }

    private static String rawPath(String url) {
        try {
            URI uri = new URI(url);
            String p = uri.getRawPath();
            return p == null ? "" : p;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String decodeBase64AsciiIfApplicable(String raw) {
        if (raw == null || raw.length() < 16) return raw == null ? "" : raw;
        String dec;
        try {
            dec = new String(Base64.decode(raw, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return raw;
        }
        if (dec.isEmpty()) return raw;
        for (int i = 0; i < dec.length(); i++) {
            char c = dec.charAt(i);
            if (c < 0x20 || c > 0x7E) return raw;
        }
        return dec;
    }
}
