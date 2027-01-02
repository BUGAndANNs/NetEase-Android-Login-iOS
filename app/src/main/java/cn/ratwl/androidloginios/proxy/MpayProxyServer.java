package cn.ratwl.androidloginios.proxy;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

import cn.ratwl.androidloginios.channel.ChannelModels.ChannelSession;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelType;
import cn.ratwl.androidloginios.channel.ChannelModels.SavedQrChannelAccount;
import cn.ratwl.androidloginios.channel.ChannelSessionManager;
import cn.ratwl.androidloginios.channel.ChannelStore;
import cn.ratwl.androidloginios.channel.GameChannelCatalog;
import cn.ratwl.androidloginios.channel.ChannelModels.ChannelConfig;
import cn.ratwl.androidloginios.proxy.ProxyModes.ActiveProxyTarget;
import cn.ratwl.androidloginios.proxy.ProxyModes.ProxyTargetMode;

/** 本地 MPay 代理服务器（上游 Kotlin MpayProxyServer.kt 的 Java 移植）。 */
public class MpayProxyServer {

    private static final String UPSTREAM_ORIGIN = "https://service.mkey.163.com";
    private static final String MPAY_QR_CV = "c3.15.0";
    private static final String DEFAULT_IOS_MPAY_CV = "i5.19.2";
    private static final String IOS_APP_CHANNEL = "app_store";
    private static final Pattern UA_CV_PATTERN =
            Pattern.compile("NeteaseMobileGame/([aAiIcC]?\\d+(?:\\.\\d+)*)");
    private static final int MAX_HEADER_LINE_BYTES = 8 * 1024;
    private static final int MAX_REQ_BODY_BYTES = 512 * 1024;

    private final Context appContext;
    private final byte[] qrPlaceholderPng;

    private volatile ServerSocket serverSocket;
    private volatile boolean running;
    private volatile int port = -1;
    private volatile ActiveProxyTarget activeTarget;
    private ExecutorService pool;

    public MpayProxyServer(Context context) {
        this.appContext = context.getApplicationContext();
        this.qrPlaceholderPng = buildPlaceholderPng();
    }

    public void updateTarget(ActiveProxyTarget target) {
        activeTarget = target;
        if (target != null) {
            ProxyLog.add("代理目标已更新: " + target.mode.displayName() + " (" + target.packageName + ")");
        }
    }

    public ActiveProxyTarget getActiveTarget() { return activeTarget; }

    public synchronized int start(int preferredPort) throws IOException {
        if (running && serverSocket != null && !serverSocket.isClosed()) return port;
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        ServerSocket ss;
        try {
            ss = new ServerSocket(preferredPort, 32, loopback);
        } catch (IOException e) {
            ss = new ServerSocket(0, 32, loopback);
        }
        serverSocket = ss;
        port = ss.getLocalPort();
        running = true;
        pool = Executors.newCachedThreadPool();
        new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "mpay-proxy-accept").start();
        ProxyLog.add("本地 MPay 代理已监听: http://127.0.0.1:" + port);
        return port;
    }

    public synchronized void stop() {
        running = false;
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (Throwable ignored) {}
        }
        if (pool != null) pool.shutdownNow();
        pool = null;
        port = -1;
        ProxyLog.add("本地 MPay 代理已停止");
    }

    public boolean isRunning() { return running && port > 0; }

    public int getPort() { return port; }

    private void acceptLoop() {
        while (running) {
            try {
                ServerSocket ss = serverSocket;
                if (ss == null) break;
                final Socket client = ss.accept();
                ExecutorService exec = pool;
                if (exec != null && !exec.isShutdown()) {
                    exec.submit(new Runnable() {
                        @Override public void run() { handleClient(client); }
                    });
                } else {
                    client.close();
                }
            } catch (IOException e) {
                if (running) ProxyLog.add("accept 异常: " + e.getMessage());
                break;
            }
        }
    }

    private void handleClient(Socket socket) {
        try {
            if (!socket.getInetAddress().isLoopbackAddress()) return;
            socket.setSoTimeout(20000);
            InputStream input = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(input);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeJson(out, 400, "{\"error\":\"bad_request\"}");
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];
            if (target.startsWith("http://") || target.startsWith("https://")) {
                URL u = new URL(target);
                target = u.getPath() + (u.getQuery() != null ? "?" + u.getQuery() : "");
            }

            Map<String, String> headers = new LinkedHashMap<>();
            int contentLength = 0;
            boolean chunked = false;
            int headerCount = 0;
            while (headerCount < 128) {
                String line = readLine(input);
                if (line == null || line.isEmpty()) break;
                headerCount++;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String k = line.substring(0, colon).trim();
                    String v = line.substring(colon + 1).trim();
                    headers.put(k, v);
                    if (k.equalsIgnoreCase("content-length")) {
                        try { contentLength = Math.min(Integer.parseInt(v), MAX_REQ_BODY_BYTES); }
                        catch (Throwable t) { contentLength = 0; }
                    } else if (k.equalsIgnoreCase("transfer-encoding") && v.toLowerCase(Locale.US).contains("chunked")) {
                        chunked = true;
                    }
                }
            }

            byte[] reqBody;
            if (chunked) reqBody = readChunked(input);
            else if (contentLength > 0) reqBody = readExact(input, contentLength);
            else reqBody = new byte[0];

            int qIdx = target.indexOf('?');
            String path = qIdx >= 0 ? target.substring(0, qIdx) : target;
            String query = qIdx >= 0 ? target.substring(qIdx + 1) : "";

            dispatch(method, target, path, query, headers, reqBody, out);
        } catch (Throwable e) {
            ProxyLog.add("请求处理异常: " + e.getMessage());
        } finally {
            try { socket.close(); } catch (Throwable ignored) {}
        }
    }

    private void dispatch(String method, String target, String path, String query,
                          Map<String, String> headers, byte[] reqBody, OutputStream out)  throws Exception {
        if (path.equals("/health")) {
            String modeId = activeTarget != null && activeTarget.mode != null ? activeTarget.mode.id() : "idle";
            writeJson(out, 200, "{\"ok\":true,\"port\":" + port + ",\"mode\":\"" + modeId + "\"}");
            return;
        }

        ActiveProxyTarget current = activeTarget;
        ProxyTargetMode mode = current != null && current.mode != null ? current.mode : ProxyTargetMode.OFFICIAL_ANDROID;

        ChannelType channel = null;
        if (mode.isChannel()) channel = ((ProxyTargetMode.Channel) mode).channelType;
        ChannelConfig config = null;
        if (current != null && channel != null) {
            config = GameChannelCatalog.resolveConfig(appContext, current.packageName,
                    current.detectedGameId, channel);
        }
        final boolean channelArmed = current != null && channel != null && config != null
                && config.isConfigured()
                && ChannelStore.summarizeAccount(appContext, current.gameKey, channel).loggedIn;
        final SavedQrChannelAccount savedQr = (current != null && mode.isSavedQr())
                ? ChannelStore.findSavedQrAccount(appContext, current.gameKey,
                        ((ProxyTargetMode.SavedQr) mode).recordId)
                : null;
        final boolean qrBridgeArmed = channelArmed || savedQr != null;

        // ── 已武装第三方渠道 / 扫码缓存：二维码自动登录桥 ──
        if (qrBridgeArmed) {
            final ChannelType armedChannel = channel;
            final ActiveProxyTarget armedCurrent = current;
            final SavedQrChannelAccount armedSavedQr = savedQr;
            if (path.endsWith("/api/qrcode/create_login")) {
                String idTag = armedSavedQr != null ? armedSavedQr.loginChannel : armedChannel.id;
                String displayLabel = armedSavedQr != null
                        ? armedSavedQr.displayLabel : armedChannel.displayName;
                String safeTag = safeBridgeTag(idTag);
                String uuid = "bridge_" + safeTag + "_"
                        + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
                JSONObject resp = new JSONObject();
                resp.put("uuid", uuid);
                resp.put("qrcode_icon_url", "");
                resp.put("query_interval", 1);
                resp.put("scanner_guide_text", "正在自动注入 " + displayLabel + "，无需扫码...");
                ProxyLog.add("<< 拦截 create_login " + (armedSavedQr != null
                        ? "(扫码缓存秒登: ch=" + armedSavedQr.loginChannel + ")"
                        : "(" + armedChannel.shortName + " 自动秒登)"));
                writeJson(out, 200, resp.toString());
                return;
            }
            if (path.endsWith("/api/qrcode/image")) {
                ProxyLog.add("<< 拦截 qrcode/image (占位图)");
                writeResponse(out, 200, "image/png", qrPlaceholderPng, null);
                return;
            }
            if (path.endsWith("/api/qrcode/query")) {
                String uuid = getQueryParam(query, "uuid");
                if (armedSavedQr != null) {
                    String effectiveLoginChannel = armedSavedQr.loginChannel;
                    int srcClientType = armedSavedQr.srcClientType;
                    if (uuid == null || uuid.isEmpty()) uuid = "bridge_" + safeBridgeTag(effectiveLoginChannel);
                    JSONObject qrcode = new JSONObject();
                    qrcode.put("status", 2);
                    qrcode.put("uuid", uuid);
                    qrcode.put("valid", 1);
                    JSONObject loginInfo = new JSONObject();
                    loginInfo.put("login_channel", effectiveLoginChannel);
                    loginInfo.put("src_client_type", srcClientType);
                    loginInfo.put("code", "bridge_" + effectiveLoginChannel + "_" + uuid);
                    JSONObject resp = new JSONObject();
                    resp.put("qrcode", qrcode);
                    resp.put("login_info", loginInfo);
                    ProxyLog.add("<< 拦截 qrcode/query -> status=2 (扫码缓存 "
                            + effectiveLoginChannel + ", src=" + srcClientType + ")");
                    writeJson(out, 200, resp.toString());
                    return;
                }
                if (uuid == null || uuid.isEmpty()) uuid = "bridge_" + armedChannel.id;
                JSONObject qrcode = new JSONObject();
                qrcode.put("status", 2);
                qrcode.put("uuid", uuid);
                qrcode.put("valid", 1);
                String effectiveLoginChannel = config.effectiveLoginChannel();
                int srcClientType = armedChannel.isOfficialIosChannel() ? 2 : 1;
                JSONObject loginInfo = new JSONObject();
                loginInfo.put("login_channel", effectiveLoginChannel);
                loginInfo.put("src_client_type", srcClientType);
                loginInfo.put("code", "bridge_" + effectiveLoginChannel + "_" + uuid);
                JSONObject resp = new JSONObject();
                resp.put("qrcode", qrcode);
                resp.put("login_info", loginInfo);
                ProxyLog.add("<< 拦截 qrcode/query -> status=2 (" + effectiveLoginChannel
                        + ", src=" + srcClientType + ")");
                writeJson(out, 200, resp.toString());
                return;
            }
            if (path.endsWith("/api/users/login/qrcode/exchange_token")) {
                if (armedSavedQr != null) {
                    JSONObject userObj = null;
                    try {
                        userObj = SavedQrRenewal.ensureFreshUserJson(appContext,
                                armedCurrent.packageName, armedCurrent.gameKey, armedSavedQr.id, false);
                    } catch (Throwable ignored) {}
                    if (userObj == null) {
                        userObj = ChannelStore.loadSavedQrUserJson(appContext,
                                armedCurrent.gameKey, armedSavedQr.id);
                    }
                    if (userObj == null) {
                        ProxyLog.add("!! 扫码缓存已失效或不存在 (ch=" + armedSavedQr.loginChannel
                                + ")，请重新扫码");
                        writeJson(out, 500, "{\"code\":1001,\"reason\":\"channel_session_expired\"}");
                        return;
                    }
                    JSONObject payload = new JSONObject();
                    payload.put("user", userObj);
                    ProxyLog.add("<< 回放扫码缓存凭据成功: ch=" + armedSavedQr.loginChannel);
                    writeJson(out, 200, payload.toString());
                    return;
                }
                ProxyLog.add(">> 拦截 exchange_token，刷新 " + armedChannel.shortName + " 会话...");
                ChannelSession session = null;
                try {
                    session = ChannelSessionManager.prepareSession(appContext, armedCurrent.gameKey, config);
                } catch (Throwable err) {
                    ProxyLog.add("!! " + armedChannel.shortName + " 刷新会话异常: " + err.getMessage());
                }
                if (session == null) {
                    ProxyLog.add("!! " + armedChannel.shortName + " 会话已失效，请回本工具重新登录该渠道");
                    writeJson(out, 500, "{\"code\":1001,\"reason\":\"channel_session_expired\"}");
                    return;
                }
                String legacyCv = extractRequestCv(method, query, headers, reqBody);
                boolean legacyMpay = isLegacyMpayVersion(legacyCv);
                String userJson = armedChannel.isOfficialIosChannel()
                        ? buildOfficialIosExchangeUserJson(session, armedCurrent.persistQrLogin,
                                legacyMpay && armedCurrent.persistQrLogin)
                        : buildChannelExchangeUserJson(session);
                ProxyLog.add("<< 注入" + armedChannel.shortName + "凭据成功: ch="
                        + session.loginChannel + " (" + session.diag + ")");
                writeJson(out, 200, userJson);
                return;
            }
        }

        // ── 转发到真实服务 service.mkey.163.com ──
        String forwardTarget = target;
        byte[] forwardBody = reqBody;
        String rewriteNote = "";
        if (path.endsWith("/api/qrcode/create_login")) {
            boolean isFormPost = "POST".equalsIgnoreCase(method)
                    && reqBody != null && reqBody.length > 0
                    && headerValue(headers, "content-type").toLowerCase(Locale.US)
                            .contains("application/x-www-form-urlencoded");
            String rawBodyStr = isFormPost ? new String(reqBody, StandardCharsets.UTF_8) : "";
            String reqGameId = current != null && current.detectedGameId != null
                    && !current.detectedGameId.trim().isEmpty()
                    ? current.detectedGameId : getQueryParam(query, "game_id");
            if ((reqGameId == null || reqGameId.isEmpty()) && !rawBodyStr.isEmpty()) {
                reqGameId = getQueryParam(rawBodyStr, "game_id");
            }
            Map<String, String> customParams = GameChannelCatalog.resolveQrCreateParams(
                    appContext, current == null ? "" : current.packageName, reqGameId);
            Map<String, String> paramsToApply = customParams.isEmpty()
                    ? java.util.Collections.singletonMap("cv", MPAY_QR_CV) : customParams;
            if (isFormPost) {
                String bodyStr = rawBodyStr;
                for (Map.Entry<String, String> e : paramsToApply.entrySet()) {
                    bodyStr = replaceFormParam(bodyStr, e.getKey(), e.getValue());
                }
                forwardBody = bodyStr.getBytes(StandardCharsets.UTF_8);
            }
            if (!isFormPost || (query != null && !query.isEmpty())) {
                for (Map.Entry<String, String> e : paramsToApply.entrySet()) {
                    forwardTarget = replaceQueryParam(forwardTarget, e.getKey(), e.getValue());
                }
            }
            StringBuilder note = new StringBuilder(" [");
            boolean first = true;
            for (Map.Entry<String, String> e : paramsToApply.entrySet()) {
                if (!first) note.append(", ");
                note.append(e.getKey()).append('=').append(e.getValue());
                first = false;
            }
            rewriteNote = note.append(']').toString();
        } else if (mode == ProxyTargetMode.OFFICIAL_IOS && matchesMobileIosBridgePath(path)) {
            boolean isFormPost = "POST".equalsIgnoreCase(method)
                    && reqBody != null && reqBody.length > 0
                    && headerValue(headers, "content-type").toLowerCase(Locale.US)
                            .contains("application/x-www-form-urlencoded");
            String rawBodyStr = isFormPost ? new String(reqBody, StandardCharsets.UTF_8) : "";
            String origCv = getQueryParam(rawBodyStr, "cv");
            if (origCv == null) origCv = getQueryParam(query, "cv");
            String iosCv = toIosClientVersion(origCv);
            if (isFormPost) {
                String bodyStr = replaceFormParam(rawBodyStr, "cv", iosCv);
                bodyStr = replaceFormParam(bodyStr, "app_channel", IOS_APP_CHANNEL);
                forwardBody = bodyStr.getBytes(StandardCharsets.UTF_8);
            }
            if (!isFormPost || getQueryParam(query, "cv") != null) {
                forwardTarget = replaceQueryParam(forwardTarget, "cv", iosCv);
            }
            if (!isFormPost || getQueryParam(query, "app_channel") != null) {
                forwardTarget = replaceQueryParam(forwardTarget, "app_channel", IOS_APP_CHANNEL);
            }
            rewriteNote = " [iOS登录: cv=" + iosCv + ", app_channel=" + IOS_APP_CHANNEL + "]";
        }
        long t0 = System.currentTimeMillis();
        String modeTag = mode.displayName();
        ProxyLog.add(">> [" + modeTag + "] " + method + " " + path + rewriteNote);
        UpstreamResult up = forwardToUpstream(method, forwardTarget, headers, forwardBody);
        long dt = System.currentTimeMillis() - t0;
        String errHint = "";
        if (up.statusCode >= 400 && up.body.length > 0 && path.contains("/qrcode/")) {
            try {
                JSONObject obj = new JSONObject(new String(up.body, StandardCharsets.UTF_8));
                String c = obj.opt("code") != null ? obj.opt("code").toString() : "";
                String r = obj.optString("reason");
                if (r.isEmpty()) r = obj.optString("msg");
                if (!c.isEmpty() || !r.isEmpty()) errHint = " [code=" + c + " " + r + "]";
            } catch (Throwable ignored) {}
        }
        ProxyLog.add("[" + modeTag + "] " + method + " " + path + rewriteNote + " -> HTTP "
                + up.statusCode + " (" + up.body.length + "B, " + dt + "ms)" + errHint);

        boolean isIosTarget = mode == ProxyTargetMode.OFFICIAL_IOS
                || (channel != null && channel.isOfficialIosChannel());
        String requestCv = extractRequestCv(method, query, headers, reqBody);
        boolean legacyMpay = isLegacyMpayVersion(requestCv);
        if (up.statusCode == 200 && matchesConfigPath(path)) {
            writeResponse(out, up.statusCode, "application/json; charset=utf-8",
                    patchConfig(up.body, legacyMpay, legacyMpay && isIosTarget), null);
            return;
        }
        if (up.statusCode == 200 && matchesLoginMethodsPath(path)) {
            writeResponse(out, up.statusCode, "application/json; charset=utf-8",
                    patchLoginMethods(up.body, qrBridgeArmed, mode == ProxyTargetMode.OFFICIAL_IOS), null);
            return;
        }

        if ((isIosTarget || mode == ProxyTargetMode.OFFICIAL_ANDROID)
                && (up.statusCode == 200 || up.statusCode == 201) && up.body.length > 0) {
            int targetClientType = isIosTarget ? 2 : 1;
            String tag = isIosTarget ? "iOS" : "安卓";
            // 扫码兑换 token 时只有开启「记住账号」才写入 is_from_ticket_login（上游 v2.0.2）
            boolean isQrExchange = path.endsWith("/api/users/login/qrcode/exchange_token");
            boolean persistAccount = !isQrExchange || (current != null && current.persistQrLogin);
            final ActiveProxyTarget patchCurrent = current;
            byte[] maybePatched = patchOfficialPlatformIfPresent(
                    up.body, path, targetClientType, tag, persistAccount, legacyMpay, isQrExchange,
                    new OfficialUserHook() {
                        @Override public void onThirdPartyQrExchange(JSONObject user) {
                            if (patchCurrent == null) return;
                            SavedQrChannelAccount saved = ChannelStore.saveScannedQrAccount(
                                    appContext, patchCurrent.gameKey, user);
                            if (saved != null) {
                                ProxyLog.add("<< [扫码记住] 已缓存第三方扫码账号: ch=" + saved.loginChannel);
                                MpayProxyService.notifyAccountStoreChanged(appContext);
                                SavedQrRenewal.bootstrapRefreshTokenAsync(appContext,
                                        patchCurrent.packageName, patchCurrent.gameKey, saved.id);
                            }
                        }
                    });
            writeResponse(out, up.statusCode, sanitizeContentType(up.contentType), maybePatched, up.location);
            return;
        }

        writeResponse(out, up.statusCode, sanitizeContentType(up.contentType), up.body, up.location);
    }

    private static boolean matchesConfigPath(String path) {
        int s = path.indexOf("/mpay/games/");
        if (s != 0) return false;
        return path.endsWith("/config") && path.length() > "/mpay/games//config".length();
    }

    private static boolean matchesLoginMethodsPath(String path) {
        int s = path.indexOf("/mpay/games/");
        if (s != 0) return false;
        return path.endsWith("/login_methods") && path.length() > "/mpay/games//login_methods".length();
    }

    private interface OfficialUserHook {
        void onThirdPartyQrExchange(JSONObject user);
    }

    private byte[] patchOfficialPlatformIfPresent(byte[] origBytes, String path, int srcClientType,
                                                  String tag, boolean persistAccount,
                                                  boolean skipOfficialPcExtInfo,
                                                  boolean isQrExchange, OfficialUserHook hook) {
        try {
            String text = new String(origBytes, StandardCharsets.UTF_8).trim();
            if (!text.startsWith("{")) return origBytes;
            JSONObject root = new JSONObject(text);
            JSONObject user = root.optJSONObject("user");
            if (user == null) return origBytes;
            boolean hasId = !user.optString("id").isEmpty();
            String loginCh = user.optString("login_channel");
            int loginType = user.optInt("login_type", -1);
            if (!hasId && loginCh.isEmpty() && loginType < 0) return origBytes;
            if (!loginCh.isEmpty() && !loginCh.equals("netease") && !loginCh.equals("external_netease")) {
                // 正版第三方渠道扫码：上游 exchange_token 会漏掉 login_type / realname_status / 昵称等字段，
                // 仅补齐缺失字段，不覆盖任何已有渠道凭据（上游 v2.2.1），并可选缓存完整凭据（v2.2.5）。
                JSONObject existingPcExt = user.optJSONObject("pc_ext_info");
                if (isQrExchange) {
                    boolean patched = backfillThirdPartyQrUser(user, existingPcExt,
                            root.optJSONObject("ext_info"), loginType);
                    if (persistAccount && hook != null) {
                        try { hook.onThirdPartyQrExchange(user); } catch (Throwable ignored) {}
                    }
                    if (patched) {
                        ProxyLog.add("<< [扫码兼容] 已补齐第三方扫码字段: ch=" + loginCh);
                        return root.toString().getBytes(StandardCharsets.UTF_8);
                    }
                }
                return origBytes;
            }
            // 旧版 MPay（< 5.10）不识别经 pc_ext_info 注入的 is_from_ticket_login / src_client_type；
            // 注入 is_remember=false 会让 LoginStore 清理把账号变成 type=17，旧版切端改走 /config。
            if (skipOfficialPcExtInfo) {
                JSONObject existingPcExt = user.optJSONObject("pc_ext_info");
                if (persistAccount && existingPcExt != null) {
                    user.remove("pc_ext_info");
                    ProxyLog.add("<< [" + tag + "] 已移除 " + path + " 旧版临时标记 (留号)");
                    return root.toString().getBytes(StandardCharsets.UTF_8);
                }
                return origBytes;
            }
            JSONObject pcExt = user.optJSONObject("pc_ext_info");
            if (pcExt == null) {
                pcExt = new JSONObject();
                user.put("pc_ext_info", pcExt);
            }
            pcExt.put("src_client_type", srcClientType);
            if (persistAccount) {
                pcExt.put("is_from_ticket_login", true);
            } else {
                pcExt.remove("is_from_ticket_login");
            }
            pcExt.put("is_remember", false);
            ProxyLog.add("<< [" + tag + "] 已注入 " + path + " -> src_client_type=" + srcClientType
                    + (persistAccount ? " (留号)" : " (不留号)"));
            return root.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return origBytes;
        }
    }

    /** 补齐正版第三方渠道扫码 exchange_token 响应中缺失的字段（上游 v2.2.5 backfillThirdPartyQrUser）。 */
    private static boolean backfillThirdPartyQrUser(JSONObject user, JSONObject pcExt,
                                                    JSONObject topExt, int loginType) {
        boolean patched = false;
        try {
            if (loginType <= 0) {
                user.put("login_type", 17);
                patched = true;
            }
            String fallbackName = user.optString("nickname");
            if (fallbackName.isEmpty()) fallbackName = user.optString("display_username");
            if (fallbackName.isEmpty()) fallbackName = user.optString("client_username");
            if (fallbackName.isEmpty()) fallbackName = user.optString("id");
            if (user.optString("client_username").isEmpty() && !fallbackName.isEmpty()) {
                user.put("client_username", fallbackName);
                patched = true;
            }
            if (user.optString("display_username").isEmpty() && !fallbackName.isEmpty()) {
                user.put("display_username", fallbackName);
                patched = true;
            }
            if (user.optString("nickname").isEmpty() && !fallbackName.isEmpty()) {
                user.put("nickname", fallbackName);
                patched = true;
            }
            if (!user.has("need_mask")) { user.put("need_mask", false); patched = true; }
            if (!user.has("realname_status")) { user.put("realname_status", 2); patched = true; }
            if (!user.has("realname_verify_status")) { user.put("realname_verify_status", 2); patched = true; }
            if (!user.has("need_aas")) { user.put("need_aas", false); patched = true; }
            if (!user.has("mobile_bind_status")) { user.put("mobile_bind_status", 0); patched = true; }
            if (!user.has("force_realname")) { user.put("force_realname", 0); patched = true; }
            if (pcExt != null) {
                String srcUdid = pcExt.optString("src_udid");
                if (pcExt.optString("src_device_id").isEmpty() && !srcUdid.isEmpty()) {
                    pcExt.put("src_device_id", srcUdid);
                    patched = true;
                }
                if (pcExt.optString("extra_unisdk_data").trim().isEmpty() && topExt != null) {
                    String topExtra = topExt.optString("extra_unisdk_data", "");
                    if (!topExtra.trim().isEmpty()) {
                        pcExt.put("extra_unisdk_data", topExtra);
                        patched = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return patched;
    }

    /** 官方 iOS 渠道（Apple ID / iOS QQ）换票专用 user JSON（上游 v2.2.5 buildOfficialIosExchangeUserJson）。 */
    private String buildOfficialIosExchangeUserJson(ChannelSession session, boolean persistAccount,
                                                    boolean omitPcExtInfo) throws Exception {
        int loginType = session.channel == ChannelType.IOS_QQ ? 10 : 22;
        JSONObject user = new JSONObject();
        user.put("id", session.uid);
        user.put("token", session.session);
        user.put("login_channel", "netease");
        user.put("login_type", loginType);
        user.put("client_username", session.nick);
        user.put("display_username", session.nick);
        user.put("nickname", session.nick);
        user.put("need_mask", false);
        user.put("realname_status", parseIntOr(session.extraSauth.get("realname_status"), 1));
        user.put("realname_verify_status", parseIntOr(session.extraSauth.get("realname_verify_status"), 2));
        user.put("need_aas", false);
        user.put("mobile_bind_status", parseIntOr(session.extraSauth.get("mobile_bind_status"), 0));
        user.put("related_login_status", parseIntOr(session.extraSauth.get("related_login_status"), 0));
        user.put("force_realname", 0);
        if (!omitPcExtInfo) {
            JSONObject pcExt = new JSONObject();
            pcExt.put("src_client_type", 2);
            pcExt.put("is_remember", false);
            if (persistAccount) pcExt.put("is_from_ticket_login", true);
            user.put("pc_ext_info", pcExt);
        }
        return new JSONObject().put("user", user).toString();
    }

    private static int parseIntOr(String raw, int fallback) {
        if (raw == null) return fallback;
        try { return Integer.parseInt(raw.trim()); } catch (Throwable t) { return fallback; }
    }

    private String buildChannelExchangeUserJson(ChannelSession session)  throws Exception {
        JSONObject extraSauth = new JSONObject();
        for (Map.Entry<String, String> e : session.extraSauth.entrySet()) extraSauth.put(e.getKey(), e.getValue());
        String extraSauthB64 = Base64.encodeToString(
                extraSauth.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        JSONObject extraUnisdkData = new JSONObject();
        extraUnisdkData.put("SAUTH_JSON", extraSauthB64);

        JSONObject pcExt = new JSONObject();
        pcExt.put("src_client_type", 1);
        pcExt.put("src_app_channel", session.appChannel);
        pcExt.put("src_pay_channel", session.appChannel);
        pcExt.put("src_sdk_version", session.sdkVersion);
        pcExt.put("src_udid", session.udid);
        pcExt.put("src_device_id", session.udid);
        pcExt.put("extra_unisdk_data", extraUnisdkData.toString());

        String tokenB64 = Base64.encodeToString(session.session.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

        JSONObject user = new JSONObject();
        user.put("id", session.uid);
        user.put("token", tokenB64);
        user.put("login_channel", session.loginChannel);
        user.put("login_type", 17);
        user.put("client_username", session.nick);
        user.put("display_username", session.nick);
        user.put("nickname", session.nick);
        user.put("need_mask", false);
        user.put("realname_status", 2);
        user.put("realname_verify_status", 2);
        user.put("need_aas", false);
        user.put("mobile_bind_status", 0);
        user.put("force_realname", 0);
        user.put("pc_ext_info", pcExt);
        return new JSONObject().put("user", user).toString();
    }

    private byte[] patchConfig(byte[] origBytes, boolean legacyMpayAdPlatform,
                               boolean legacyForceIosPlatform) {
        try {
            JSONObject root = new JSONObject(new String(origBytes, StandardCharsets.UTF_8));
            JSONObject cfg = root.optJSONObject("game");
            if (cfg != null) cfg = cfg.optJSONObject("config");
            if (cfg != null) {
                cfg.put("expire_time", 0);
                cfg.put("qrcode_login_allow_third_party_channel", true);
                JSONObject modules = cfg.optJSONObject("modules");
                if (modules == null) {
                    modules = new JSONObject();
                    cfg.put("modules", modules);
                }
                JSONObject flatQr = modules.optJSONObject("login.qrcode");
                JSONObject nestedLogin = modules.optJSONObject("login");
                JSONObject nestedQr = nestedLogin != null ? nestedLogin.optJSONObject("qrcode") : null;
                if (flatQr != null) patchQrObj(flatQr);
                if (nestedQr != null) patchQrObj(nestedQr);
                if (flatQr == null && nestedQr == null) {
                    JSONObject created = new JSONObject();
                    patchQrObj(created);
                    modules.put("login.qrcode", created);
                }
                // 旧版 MPay（< 5.10，如 5.0.1 / 5.6.0）不支持 login.qrcode.allow_mobile，
                // 且把 type=17 扫码登录锁在 ad_platform_list 含 ro.build.id 后面，所有模式都要注入；
                // iOS 还依赖 modules.login.force_use_platform=2，非 iOS 模式重置为 -1。
                // 新版 MPay（>= 5.10）不注入，否则会被判成模拟器而关闭运营商一键登录。
                if (legacyMpayAdPlatform) {
                    JSONObject adPlatformList = cfg.optJSONObject("ad_platform_list");
                    if (adPlatformList == null) {
                        adPlatformList = new JSONObject();
                        cfg.put("ad_platform_list", adPlatformList);
                    }
                    String buildId = Build.ID == null ? "" : Build.ID.trim();
                    if (!buildId.isEmpty()) adPlatformList.put(buildId, "MuMu");
                    String propBuildId = readSystemProperty("ro.build.id");
                    if (!propBuildId.isEmpty()) adPlatformList.put(propBuildId, "MuMu");
                    adPlatformList.put("unknown", "MuMu");

                    JSONObject loginModule = modules.optJSONObject("login");
                    if (loginModule == null) {
                        loginModule = new JSONObject();
                        modules.put("login", loginModule);
                    }
                    loginModule.put("force_use_platform", legacyForceIosPlatform ? 2 : -1);
                }
            }
            ProxyLog.add(legacyForceIosPlatform
                    ? "<< 常驻扫码已启用 (/config, 含旧版 iOS 平台兼容)"
                    : legacyMpayAdPlatform
                        ? "<< 常驻扫码已启用 (/config, 含旧版扫码入口兼容)"
                        : "<< 常驻扫码已启用 (/config)");
            return root.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            ProxyLog.add("patchConfig 失败，原样透传: " + t.getMessage());
            return origBytes;
        }
    }

    private static String safeBridgeTag(String idTag) {
        String cleaned = idTag == null ? "" : idTag.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (cleaned.length() > 24) cleaned = cleaned.substring(0, 24);
        return cleaned.isEmpty() ? "qr" : cleaned;
    }

    /** 取请求 cv：查询参数优先，其次表单体，再退回 UA（上游 v2.2.5 extractRequestCv）。 */
    private static String extractRequestCv(String method, String query, Map<String, String> headers,
                                           byte[] reqBody) {
        String cv = getQueryParam(query, "cv");
        if (cv != null && !cv.trim().isEmpty()) return cv;
        if ("POST".equalsIgnoreCase(method) && reqBody != null && reqBody.length > 0
                && headerValue(headers, "content-type").toLowerCase(Locale.US)
                        .contains("application/x-www-form-urlencoded")) {
            cv = getQueryParam(new String(reqBody, StandardCharsets.UTF_8), "cv");
            if (cv != null && !cv.trim().isEmpty()) return cv;
        }
        return extractCvFromUserAgent(headerValue(headers, "user-agent"));
    }

    private static String readSystemProperty(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = cls.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, "");
            return value instanceof String ? ((String) value).trim() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static void patchQrObj(JSONObject qr)  throws Exception {
        qr.put("enabled", true);
        qr.put("allow_mobile", 1);
        qr.put("allow_third_party_channel", true);
        qr.put("allow_scan_mobile_qrcode", true);
        qr.put("only_allow_ios_scan", false);
        if (!qr.has("reason")) qr.put("reason", "");
    }

    private byte[] patchLoginMethods(byte[] origBytes, boolean channelBridgeActive, boolean enableAppleWebLogin) {
        try {
            JSONObject root = new JSONObject(new String(origBytes, StandardCharsets.UTF_8));
            root.put("expire_time", 0);

            JSONArray entrance = root.optJSONArray("entrance");
            if (entrance == null) {
                entrance = new JSONArray();
                root.put("entrance", entrance);
            }
            boolean hasAppleMethod = false;
            for (int g = 0; g < entrance.length() && !hasAppleMethod; g++) {
                JSONArray grp = entrance.optJSONArray(g);
                if (grp == null) continue;
                for (int i = 0; i < grp.length(); i++) {
                    JSONObject item = grp.optJSONObject(i);
                    if (item != null && item.optInt("type", -1) == 22) {
                        hasAppleMethod = true;
                        break;
                    }
                }
            }
            JSONArray firstGroup = entrance.length() > 0 ? entrance.optJSONArray(0) : null;
            JSONObject existingQr = null;
            JSONArray others = new JSONArray();
            if (firstGroup != null) {
                for (int i = 0; i < firstGroup.length(); i++) {
                    JSONObject item = firstGroup.optJSONObject(i);
                    if (item != null && item.optInt("type", -1) == 17) existingQr = item;
                    else others.put(firstGroup.opt(i));
                }
            }

            JSONObject qrMethod = existingQr != null ? existingQr : new JSONObject();
            if (!qrMethod.has("login_url")) qrMethod.put("login_url", "");
            qrMethod.put("name", channelBridgeActive ? "渠道服秒登(扫码)" : "扫码登录");
            if (!qrMethod.has("icon_url")) qrMethod.put("icon_url", "");
            if (!qrMethod.has("text_color")) qrMethod.put("text_color", "");
            qrMethod.put("hot", channelBridgeActive);
            qrMethod.put("type", 17);
            if (!qrMethod.has("icon_url_large")) qrMethod.put("icon_url_large", "");

            JSONArray rebuilt = new JSONArray();
            if (channelBridgeActive) rebuilt.put(qrMethod);
            for (int i = 0; i < others.length(); i++) rebuilt.put(others.opt(i));
            if (!channelBridgeActive) rebuilt.put(qrMethod);
            if (enableAppleWebLogin && !hasAppleMethod) {
                JSONObject appleMethod = new JSONObject();
                appleMethod.put("login_url", "");
                appleMethod.put("name", "通过Apple登录");
                appleMethod.put("icon_url", "");
                appleMethod.put("text_color", "");
                appleMethod.put("hot", false);
                appleMethod.put("type", 22);
                appleMethod.put("icon_url_large", "");
                rebuilt.put(appleMethod);
            }
            entrance.put(0, rebuilt);

            JSONObject config = root.optJSONObject("config");
            if (config == null) {
                config = new JSONObject();
                root.put("config", config);
            }
            if (!config.has("17")) {
                JSONObject c17 = new JSONObject();
                c17.put("persistent", false);
                c17.put("permission_confirm", false);
                c17.put("binding", false);
                config.put("17", c17);
            }
            if (enableAppleWebLogin && !config.has("22")) {
                JSONObject c22 = new JSONObject();
                c22.put("bind_guest", false);
                c22.put("binding", false);
                c22.put("select_platforms", new JSONArray());
                c22.put("user_icon_url", "");
                c22.put("mobile_related_login", false);
                c22.put("welcome_icon_url", "");
                config.put("22", c22);
            }
            ProxyLog.add(channelBridgeActive
                    ? "<< 常驻扫码已置顶 (/login_methods: 渠道服秒登)"
                    : enableAppleWebLogin
                        ? "<< 常驻扫码+Apple登录已注入 (/login_methods)"
                        : "<< 常驻扫码已注入 (/login_methods: 扫码登录)");
            return root.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            ProxyLog.add("patchLoginMethods 失败，原样透传: " + t.getMessage());
            return origBytes;
        }
    }

    private static final class UpstreamResult {
        final int statusCode;
        final String contentType;
        final String location;
        final byte[] body;

        UpstreamResult(int statusCode, String contentType, String location, byte[] body) {
            this.statusCode = statusCode;
            this.contentType = contentType;
            this.location = location;
            this.body = body;
        }
    }

    private UpstreamResult forwardToUpstream(String method, String target,
                                             Map<String, String> headers, byte[] reqBody) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(UPSTREAM_ORIGIN + target).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey();
                if (k.equalsIgnoreCase("host") || k.equalsIgnoreCase("connection")
                        || k.equalsIgnoreCase("content-length") || k.equalsIgnoreCase("accept-encoding")
                        || k.equalsIgnoreCase("transfer-encoding")) continue;
                conn.setRequestProperty(k, e.getValue());
            }
            conn.setRequestProperty("Accept-Encoding", "identity");
            if ("POST".equals(method) || "PUT".equals(method)) {
                conn.setDoOutput(true);
                OutputStream os = conn.getOutputStream();
                try { os.write(reqBody); } finally { os.close(); }
            }
            int code = conn.getResponseCode();
            InputStream raw = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] body;
            if (raw != null) {
                String enc = nullToEmpty(conn.getContentEncoding()).toLowerCase(Locale.US);
                InputStream stream = enc.contains("gzip") ? new GZIPInputStream(raw) : raw;
                body = readAllBytes(stream);
            } else {
                body = new byte[0];
            }
            return new UpstreamResult(code, conn.getContentType(), conn.getHeaderField("Location"), body);
        } catch (Throwable t) {
            ProxyLog.add("转发异常: " + t.getMessage());
            return new UpstreamResult(502, "application/json", null, "{\"error\":\"upstream_failed\"}".getBytes(StandardCharsets.UTF_8));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }

    private static byte[] readAllBytes(InputStream input) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = input.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static String sanitizeContentType(String ct) {
        String clean = ct == null ? "" : ct.replace("\r", "").replace("\n", "").trim();
        return clean.isEmpty() ? "application/json; charset=utf-8" : clean;
    }

    private static void writeJson(OutputStream out, int code, String json) {
        try {
            writeResponse(out, code, "application/json; charset=utf-8",
                    json.getBytes(StandardCharsets.UTF_8), null);
        } catch (Throwable ignored) {}
    }

    private static void writeResponse(OutputStream out, int code, String contentType,
                                      byte[] body, String location) throws IOException {
        String reason;
        switch (code) {
            case 200: reason = "OK"; break;
            case 201: reason = "Created"; break;
            case 301: reason = "Moved Permanently"; break;
            case 302: reason = "Found"; break;
            case 400: reason = "Bad Request"; break;
            default: reason = "Error";
        }
        String cleanLocation = location == null ? "" : location.replace("\r", "").replace("\n", "").trim();
        String locationHeader = cleanLocation.isEmpty() ? "" : "Location: " + cleanLocation + "\r\n";
        String header = "HTTP/1.1 " + code + " " + reason + "\r\n" + locationHeader
                + "Content-Type: " + sanitizeContentType(contentType) + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        byte[] headerBytes = header.getBytes(StandardCharsets.US_ASCII);
        byte[] packet = new byte[headerBytes.length + body.length];
        System.arraycopy(headerBytes, 0, packet, 0, headerBytes.length);
        System.arraycopy(body, 0, packet, headerBytes.length, body.length);
        out.write(packet);
        out.flush();
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int b;
        int count = 0;
        while (true) {
            b = input.read();
            if (b == -1 || b == '\n') break;
            if (b != '\r') {
                bos.write(b);
                if (++count > MAX_HEADER_LINE_BYTES) break;
            }
        }
        if (b == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readExact(InputStream input, int len) throws IOException {
        byte[] out = new byte[len];
        int off = 0;
        while (off < len) {
            int n = input.read(out, off, len - off);
            if (n == -1) break;
            off += n;
        }
        if (off == len) return out;
        byte[] trimmed = new byte[off];
        System.arraycopy(out, 0, trimmed, 0, off);
        return trimmed;
    }

    private byte[] readChunked(InputStream input) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        while (bos.size() < MAX_REQ_BODY_BYTES) {
            String sizeLine = readLine(input);
            if (sizeLine == null) break;
            String sizeHex;
            int semi = sizeLine.indexOf(';');
            sizeHex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            int size;
            try { size = Integer.parseInt(sizeHex, 16); } catch (Throwable t) { break; }
            if (size <= 0) {
                readLine(input);
                break;
            }
            int safeSize = Math.min(size, MAX_REQ_BODY_BYTES - bos.size());
            bos.write(readExact(input, safeSize));
            readLine(input);
        }
        return bos.toByteArray();
    }

    /** 大小写不敏感读取请求头（上游 v2.1.5 findHeader）。 */
    private static String headerValue(Map<String, String> headers, String name) {
        if (headers == null) return "";
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue() == null ? "" : e.getValue();
            }
        }
        return "";
    }

    private static boolean matchesMobileIosBridgePath(String path) {
        return "/mpay/api/users/login/mobile/verify_sms".equals(path)
                || "/mpay/api/users/login/mobile/verify_one_click".equals(path)
                || "/mpay/api/users/login/mobile/finish".equals(path)
                || "/mpay/api/users/login/apple/auth".equals(path);
    }

    private static String extractCvFromUserAgent(String userAgent) {
        if (userAgent == null || userAgent.trim().isEmpty()) return null;
        Matcher m = UA_CV_PATTERN.matcher(userAgent);
        return m.find() ? m.group(1) : null;
    }

    private static boolean isLegacyMpayVersion(String rawCv) {
        String s = rawCv == null ? "" : rawCv.trim();
        int i = 0;
        while (i < s.length() && !Character.isDigit(s.charAt(i))) i++;
        String clean = s.substring(i);
        if (clean.isEmpty()) return false;
        String[] parts = clean.split("\\.");
        int major;
        try {
            major = Integer.parseInt(parts[0]);
        } catch (NumberFormatException e) {
            return false;
        }
        int minor = 0;
        if (parts.length > 1) {
            try { minor = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
        }
        return major < 5 || (major == 5 && minor < 10);
    }

    private static String toIosClientVersion(String rawCv) {
        String trimmed = rawCv == null ? "" : rawCv.trim();
        if (trimmed.isEmpty()) return DEFAULT_IOS_MPAY_CV;
        char first = Character.toLowerCase(trimmed.charAt(0));
        if (first == 'i' || first == 'a') return "i" + trimmed.substring(1);
        return DEFAULT_IOS_MPAY_CV;
    }

    private static String replaceFormParam(String rawParams, String key, String value) {
        String encodedValue = Uri.encode(value);
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (rawParams != null && !rawParams.isEmpty()) {
            java.util.Collections.addAll(parts, rawParams.split("&"));
        }
        boolean replaced = false;
        for (int i = 0; i < parts.size(); i++) {
            int eq = parts.get(i).indexOf('=');
            String k = eq >= 0 ? parts.get(i).substring(0, eq) : parts.get(i);
            if (k.equals(key)) {
                parts.set(i, key + "=" + encodedValue);
                replaced = true;
            }
        }
        if (!replaced) parts.add(key + "=" + encodedValue);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append('&');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String replaceQueryParam(String target, String key, String value) {
        int qIdx = target.indexOf('?');
        if (qIdx < 0) return target + "?" + key + "=" + Uri.encode(value);
        String base = target.substring(0, qIdx);
        String rawQuery = target.substring(qIdx + 1);
        return base + "?" + replaceFormParam(rawQuery, key, value);
    }

    private static String getQueryParam(String query, String key) {
        if (query == null || query.trim().isEmpty()) return null;
        return Uri.parse("http://localhost/?" + query).getQueryParameter(key);
    }

    private static byte[] buildPlaceholderPng() {
        Bitmap bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint();
        paint.setColor(Color.parseColor("#1D4ED8"));
        canvas.drawRect(16f, 16f, 112f, 112f, paint);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
        bmp.recycle();
        return bos.toByteArray();
    }
}
