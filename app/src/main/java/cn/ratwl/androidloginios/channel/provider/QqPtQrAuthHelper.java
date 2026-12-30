package cn.ratwl.androidloginios.channel.provider;

import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.ratwl.androidloginios.channel.ChannelModels.QrStartResult;
import cn.ratwl.androidloginios.channel.net.ChannelHttp;
import cn.ratwl.androidloginios.channel.net.ChannelHttp.HttpRawResp;

/**
 * QQ 扫码 / 本机 QQ 一键授权公共流程（上游 v2.2.4 QqPtQrAuthHelper.kt 的 Java 移植）。
 * 供「iOS QQ」与「应用宝（QQ）」两个渠道共用。
 */
public final class QqPtQrAuthHelper {

    private QqPtQrAuthHelper() {}

    private static final String QQ_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final Pattern SRC_VAR_REGEX = Pattern.compile("var\\s+src\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PTUI_VER_REGEX = Pattern.compile(
            "ptui_version\\s*=\\s*encodeURIComponent\\([\"']([^\"']+)[\"']\\)");
    private static final Pattern PTUI_QRCODE_CB_REGEX = Pattern.compile("ptui_qrcode_CB\\s*\\(\\s*(\\{[\\s\\S]*?\\})\\s*\\)");
    private static final Pattern PTUI_CB_REGEX = Pattern.compile("ptuiCB\\s*\\(([\\s\\S]*?)\\)\\s*;?");
    private static final Pattern PTUI_CB_ARG_REGEX = Pattern.compile("'((?:\\\\.|[^'\\\\])*)'|\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern HEX_ESCAPE_REGEX = Pattern.compile("\\\\x([0-9a-fA-F]{2})");
    private static final Pattern UNI_ESCAPE_REGEX = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
    private static final Pattern CODE_CALLBACK_REGEX = Pattern.compile(
            "(?:auth|https?)://[^\\s\"'<>]*tauth\\.qq\\.com[^\\s\"'<>]*[?&]code=[^\\s\"'<>]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TOKEN_CALLBACK_REGEX = Pattern.compile(
            "(?:auth|https?)://[^\\s\"'<>]*tauth\\.qq\\.com[^\\s\"'<>]*[?#&]access_token=[^\\s\"'<>]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PROXY_HTM_REGEX = Pattern.compile(
            "https?://imgcache\\.qq\\.com/open/connect/widget/mobile/login/proxy\\.htm#[^\\s\"'<>]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SCHEME_PREFIX_REGEX = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:");
    private static final Pattern ORIGIN_REGEX = Pattern.compile("^(https?://[^/?#]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONNECT_HOME_REGEX = Pattern.compile("^https?://connect\\.qq\\.com(?:/|$|\\?)",
            Pattern.CASE_INSENSITIVE);
    private static final List<Pattern> HTML_REDIRECT_PATTERNS = new ArrayList<>();
    static {
        HTML_REDIRECT_PATTERNS.add(Pattern.compile(
                "(?:window\\.|top\\.|self\\.)?location(?:\\.href)?\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE));
        HTML_REDIRECT_PATTERNS.add(Pattern.compile(
                "(?:window\\.|top\\.|self\\.)?location\\.replace\\s*\\(\\s*[\"']([^\"']+)[\"']\\s*\\)", Pattern.CASE_INSENSITIVE));
        HTML_REDIRECT_PATTERNS.add(Pattern.compile(
                "<meta[^>]+http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]+url\\s*=\\s*([^\"' >\\s]+)", Pattern.CASE_INSENSITIVE));
    }
    private static final Pattern FORM_AUTHORIZE_REGEX = Pattern.compile(
            "<form[^>]+action\\s*=\\s*[\"']([^\"']*authorize[^\"']*)[\"'][^>]*>([\\s\\S]*?)</form>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INPUT_TAG_REGEX = Pattern.compile("<input[^>]+>", Pattern.CASE_INSENSITIVE);
    private static final Pattern INPUT_NAME_REGEX = Pattern.compile("name\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern INPUT_VALUE_REGEX = Pattern.compile("value\\s*=\\s*[\"']([^\"']*)[\"']");

    public static final class OAuthFlowResult {
        public final String kind; // CODE / IMPLICIT
        public final String code;
        public final String pf;
        public final String pfKey;
        public final String accessToken;
        public final String openid;
        public final String payToken;
        public final long expiresIn;

        private OAuthFlowResult(String kind, String code, String pf, String pfKey,
                                String accessToken, String openid, String payToken, long expiresIn) {
            this.kind = kind;
            this.code = code;
            this.pf = pf;
            this.pfKey = pfKey;
            this.accessToken = accessToken;
            this.openid = openid;
            this.payToken = payToken;
            this.expiresIn = expiresIn;
        }

        public static OAuthFlowResult code(String code, String pf, String pfKey) {
            return new OAuthFlowResult("CODE", code, pf, pfKey, "", "", "", 7200L);
        }

        public static OAuthFlowResult implicit(String at, String openid, String payToken, long expiresIn) {
            return new OAuthFlowResult("IMPLICIT", "", "", "", at, openid, payToken, expiresIn);
        }
    }

    public static final class PollOutcome {
        public final String kind; // PENDING / SCANNED / EXPIRED / ERROR / AUTHORIZED
        public final String message;
        public final OAuthFlowResult oauth;
        public final String callbackNick;

        private PollOutcome(String kind, String message, OAuthFlowResult oauth, String callbackNick) {
            this.kind = kind;
            this.message = message;
            this.oauth = oauth;
            this.callbackNick = callbackNick;
        }

        public static PollOutcome pending() { return new PollOutcome("PENDING", "", null, ""); }
        public static PollOutcome scanned() { return new PollOutcome("SCANNED", "", null, ""); }
        public static PollOutcome expired(String m) { return new PollOutcome("EXPIRED", m, null, ""); }
        public static PollOutcome error(String m) { return new PollOutcome("ERROR", m, null, ""); }
        public static PollOutcome authorized(OAuthFlowResult oauth, String nick) {
            return new PollOutcome("AUTHORIZED", "", oauth, nick);
        }
    }

    private static final class PendingQqQr {
        final String clientId;
        final String responseType;
        final String qrsig;
        final Map<String, String> cookies;
        final String xloginUrl;
        final String xloginQs;
        final String mAuthUrl;
        final String jsVer;

        PendingQqQr(String clientId, String responseType, String qrsig, Map<String, String> cookies,
                    String xloginUrl, String xloginQs, String mAuthUrl, String jsVer) {
            this.clientId = clientId;
            this.responseType = responseType;
            this.qrsig = qrsig;
            this.cookies = cookies;
            this.xloginUrl = xloginUrl;
            this.xloginQs = xloginQs;
            this.mAuthUrl = mAuthUrl;
            this.jsVer = jsVer;
        }
    }

    private static final Map<String, PendingQqQr> PENDING_SESSIONS = new ConcurrentHashMap<>();

    private static int hash33(String str) {
        int e = 0;
        for (int i = 0; i < str.length(); i++) {
            e = e + (e << 5) + str.charAt(i);
        }
        return e & 0x7FFFFFFF;
    }

    private static int gtk(String skey) {
        int h = 5381;
        for (int i = 0; i < skey.length(); i++) {
            h = h + (h << 5) + skey.charAt(i);
        }
        return h & 0x7FFFFFFF;
    }

    private static String decodeJsEscapes(String str) {
        Matcher hex = HEX_ESCAPE_REGEX.matcher(str);
        StringBuffer sb1 = new StringBuffer();
        while (hex.find()) {
            hex.appendReplacement(sb1, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(hex.group(1), 16))));
        }
        hex.appendTail(sb1);
        Matcher uni = UNI_ESCAPE_REGEX.matcher(sb1.toString());
        StringBuffer sb2 = new StringBuffer();
        while (uni.find()) {
            uni.appendReplacement(sb2, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(uni.group(1), 16))));
        }
        uni.appendTail(sb2);
        return sb2.toString().replace("\\/", "/");
    }

    private static String extractSetCookies(HttpRawResp resp) {
        if (resp == null || resp.headers == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, List<String>> e : resp.headers.entrySet()) {
            if (e.getKey() == null || !e.getKey().equalsIgnoreCase("set-cookie") || e.getValue() == null) continue;
            for (String v : e.getValue()) {
                if (sb.length() > 0) sb.append(';');
                sb.append(v);
            }
        }
        return sb.toString();
    }

    private static Map<String, String> mergeNonEmptyCookies(Map<String, String> jar, HttpRawResp resp) {
        Map<String, String> out = new LinkedHashMap<>(jar);
        String header = extractSetCookies(resp);
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (!name.isEmpty() && !value.isEmpty()) out.put(name, value);
        }
        return out;
    }

    private static List<String> parsePtuiCb(String text) {
        Matcher m = PTUI_CB_REGEX.matcher(text);
        if (!m.find()) return null;
        String argsStr = m.group(1);
        List<String> args = new ArrayList<>();
        Matcher hits = PTUI_CB_ARG_REGEX.matcher(argsStr);
        while (hits.find()) {
            String raw = hits.group(1) != null ? hits.group(1) : hits.group(2);
            args.add(decodeJsEscapes(raw));
        }
        return args;
    }

    private static String resolveRelativeUrl(String baseUrl, String loc) {
        String target = loc.trim();
        if (target.isEmpty()) return "";
        if (SCHEME_PREFIX_REGEX.matcher(target).find()) return target;
        Matcher originM = ORIGIN_REGEX.matcher(baseUrl);
        String origin = originM.find() ? originM.group(1) : "";
        if (origin.isEmpty()) return target;
        if (target.startsWith("//")) {
            return (origin.toLowerCase().startsWith("https:") ? "https:" : "http:") + target;
        }
        if (target.startsWith("/")) return origin + target;
        String noQuery = baseUrl.split("[?#]", 2)[0];
        int slash = noQuery.lastIndexOf('/');
        String dir = (slash < 0 ? "" : noQuery.substring(0, slash + 1));
        return dir + target;
    }

    private static String extractHtmlRedirectUrl(String body, String baseUrl) {
        String decoded = decodeJsEscapes(body).replace("&amp;", "&");
        for (Pattern pattern : HTML_REDIRECT_PATTERNS) {
            Matcher m = pattern.matcher(decoded);
            if (!m.find()) continue;
            String raw = m.group(1);
            if (raw.isEmpty()) continue;
            String resolved = resolveRelativeUrl(baseUrl, raw);
            if (!resolved.isEmpty() && !resolved.equals(baseUrl)) return resolved;
        }
        return "";
    }

    private static OAuthFlowResult extractOAuthResult(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String s = decodeJsEscapes(text).replace("&amp;", "&");
        Matcher codeM = CODE_CALLBACK_REGEX.matcher(s);
        if (codeM.find()) {
            String url = codeM.group();
            Map<String, String> q = ChannelHttp.parseQuery(after(url, '?').split("#", 2)[0]);
            String code = emptyTo(q.get("code"));
            if (!code.isEmpty()) return OAuthFlowResult.code(code, emptyTo(q.get("pf")), emptyTo(q.get("pfkey")));
        }
        Matcher tokenM = TOKEN_CALLBACK_REGEX.matcher(s);
        if (tokenM.find()) {
            String url = tokenM.group();
            Map<String, String> qMap = ChannelHttp.parseQuery(after(url, '?').split("#", 2)[0]);
            Map<String, String> fMap = ChannelHttp.parseQuery(after(url, '#'));
            String at = firstNonBlank(fMap.get("access_token"), qMap.get("access_token"));
            if (!at.isEmpty()) {
                return OAuthFlowResult.implicit(at,
                        firstNonBlank(fMap.get("openid"), qMap.get("openid")),
                        firstNonBlank(fMap.get("pay_token"), qMap.get("pay_token")),
                        parseLongOr(firstNonBlank(fMap.get("expires_in"), qMap.get("expires_in")), 7200L));
            }
        }
        Matcher proxyM = PROXY_HTM_REGEX.matcher(s);
        if (proxyM.find()) {
            Map<String, String> frag = ChannelHttp.parseQuery(after(proxyM.group(), '#'));
            String at = emptyTo(frag.get("access_token"));
            if (!at.isEmpty()) {
                return OAuthFlowResult.implicit(at, emptyTo(frag.get("openid")),
                        emptyTo(frag.get("pay_token")), parseLongOr(frag.get("expires_in"), 7200L));
            }
        }
        return null;
    }

    private static String after(String s, char ch) {
        int idx = s.indexOf(ch);
        return idx < 0 ? "" : s.substring(idx + 1);
    }

    private static String emptyTo(String s) { return s == null ? "" : s.trim(); }

    private static String firstNonBlank(String a, String b) {
        String x = emptyTo(a);
        return x.isEmpty() ? emptyTo(b) : x;
    }

    private static long parseLongOr(String v, long def) {
        if (v == null || v.trim().isEmpty()) return def;
        try { return Long.parseLong(v.trim()); } catch (Throwable t) { return def; }
    }

    private static OAuthFlowResult resolveOAuthFromRedirect(String sigUrl,
                                                             Map<String, String> initCookies,
                                                             PendingQqQr pending) throws Exception {
        Map<String, String> jar = new LinkedHashMap<>(initCookies);
        String curUrl = sigUrl.trim();
        String prevUrl = pending.xloginUrl.isEmpty() ? "https://xui.ptlogin2.qq.com/" : pending.xloginUrl;

        for (int hop = 0; hop < 6; hop++) {
            if (curUrl.isEmpty()) break;
            OAuthFlowResult direct = extractOAuthResult(curUrl);
            if (direct != null) return direct;
            boolean isHttp = curUrl.toLowerCase().startsWith("http://") || curUrl.toLowerCase().startsWith("https://");
            if (!isHttp) break;
            if ((!emptyTo(jar.get("p_skey")).isEmpty() || !emptyTo(jar.get("skey")).isEmpty())
                    && CONNECT_HOME_REGEX.matcher(curUrl).find()) {
                break;
            }
            HttpRawResp resp;
            try {
                resp = ChannelHttp.requestRaw(curUrl, "GET", mapOf(
                        "User-Agent", QQ_UA,
                        "Referer", prevUrl,
                        "Cookie", ChannelHttp.serializeCookies(jar)),
                        null, 15000, 20000, false);
            } catch (Exception err) {
                if (!emptyTo(jar.get("p_skey")).isEmpty() || !emptyTo(jar.get("skey")).isEmpty()) break;
                throw err;
            }
            jar = mergeNonEmptyCookies(jar, resp);
            String loc = emptyTo(resp.firstHeader("location"));
            if (!loc.isEmpty()) {
                String resolvedLoc = resolveRelativeUrl(curUrl, loc);
                OAuthFlowResult locOAuth = extractOAuthResult(resolvedLoc);
                if (locOAuth != null) return locOAuth;
                prevUrl = curUrl;
                curUrl = resolvedLoc;
                continue;
            }
            String body = new String(resp.bodyBytes, StandardCharsets.UTF_8);
            OAuthFlowResult bodyOAuth = extractOAuthResult(body);
            if (bodyOAuth != null) return bodyOAuth;

            String nextUrl = extractHtmlRedirectUrl(body, curUrl);
            if (!nextUrl.isEmpty()) {
                OAuthFlowResult nextOAuth = extractOAuthResult(nextUrl);
                if (nextOAuth != null) return nextOAuth;
                prevUrl = curUrl;
                curUrl = nextUrl;
                continue;
            }

            Matcher formMatch = FORM_AUTHORIZE_REGEX.matcher(body);
            if (formMatch.find()) {
                String actionUrl = resolveRelativeUrl(curUrl, formMatch.group(1).replace("&amp;", "&"));
                Map<String, String> fields = new LinkedHashMap<>();
                Matcher inp = INPUT_TAG_REGEX.matcher(formMatch.group(2));
                while (inp.find()) {
                    String tag = inp.group();
                    Matcher nm = INPUT_NAME_REGEX.matcher(tag);
                    Matcher vl = INPUT_VALUE_REGEX.matcher(tag);
                    if (nm.find()) {
                        String name = nm.group(1);
                        String value = vl.find() ? vl.group(1) : "";
                        fields.put(name, value);
                    }
                }
                String keyForGtk = firstNonBlank(jar.get("p_skey"), jar.get("skey"));
                if (emptyTo(fields.get("g_tk")).isEmpty() && !keyForGtk.isEmpty()) {
                    fields.put("g_tk", String.valueOf(gtk(keyForGtk)));
                }
                HttpRawResp postResp = ChannelHttp.requestRaw(actionUrl, "POST", mapOf(
                        "User-Agent", QQ_UA,
                        "Content-Type", "application/x-www-form-urlencoded",
                        "Referer", curUrl,
                        "Cookie", ChannelHttp.serializeCookies(jar)),
                        ChannelHttp.encodeForm(fields).getBytes(StandardCharsets.UTF_8), 15000, 20000, false);
                jar = mergeNonEmptyCookies(jar, postResp);
                String pLoc = emptyTo(postResp.firstHeader("location"));
                String pBody = new String(postResp.bodyBytes, StandardCharsets.UTF_8);
                OAuthFlowResult pLocOAuth = extractOAuthResult(pLoc);
                if (pLocOAuth != null) return pLocOAuth;
                OAuthFlowResult pBodyOAuth = extractOAuthResult(pBody);
                if (pBodyOAuth != null) return pBodyOAuth;
                if (pLoc.toLowerCase().startsWith("http://") || pLoc.toLowerCase().startsWith("https://")) {
                    prevUrl = actionUrl;
                    curUrl = pLoc;
                    continue;
                }
            }
            break;
        }

        String keyForGtk = firstNonBlank(jar.get("p_skey"), jar.get("skey"));
        if (!keyForGtk.isEmpty()) {
            String postBody = ChannelHttp.encodeForm(mapOf(
                    "response_type", pending.responseType,
                    "client_id", pending.clientId,
                    "redirect_uri", "auth://tauth.qq.com/",
                    "scope", "all",
                    "state", "",
                    "switch", "",
                    "from_ptlogin", "1",
                    "src", "1",
                    "update_auth", "1",
                    "g_tk", String.valueOf(gtk(keyForGtk)),
                    "auth_time", String.valueOf(System.currentTimeMillis()),
                    "ui", UUID.randomUUID().toString()));
            HttpRawResp postResp = ChannelHttp.requestRaw("https://graph.qq.com/oauth2.0/authorize", "POST",
                    mapOf("User-Agent", QQ_UA,
                            "Content-Type", "application/x-www-form-urlencoded",
                            "Referer", pending.mAuthUrl.isEmpty() ? "https://openmobile.qq.com/" : pending.mAuthUrl,
                            "Cookie", ChannelHttp.serializeCookies(jar)),
                    postBody.getBytes(StandardCharsets.UTF_8), 15000, 20000, false);
            String fLoc = emptyTo(postResp.firstHeader("location"));
            String fBody = new String(postResp.bodyBytes, StandardCharsets.UTF_8);
            OAuthFlowResult fLocOAuth = extractOAuthResult(fLoc);
            if (fLocOAuth != null) return fLocOAuth;
            return extractOAuthResult(fBody);
        }
        return null;
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    public static QrStartResult startQr(String sessionKey, String clientId, String responseType,
                                        String webFallbackUrl) throws Exception {
        String aid = clientId.trim();
        if (aid.isEmpty()) throw new IllegalArgumentException("缺少 QQ AppID 配置");
        String mAuthUrl = "https://openmobile.qq.com/oauth2.0/m_authorize"
                + "?client_id=" + ChannelHttp.quoteStrict(aid)
                + "&scope=all&redirect_uri=auth://tauth.qq.com/&style=qr&response_type=" + responseType;

        HttpRawResp r1 = ChannelHttp.requestRaw(mAuthUrl, "GET",
                mapOf("User-Agent", QQ_UA), null, 15000, 20000, false);
        Map<String, String> cookies = mergeNonEmptyCookies(new LinkedHashMap<String, String>(), r1);
        String loc1 = emptyTo(r1.firstHeader("location"));
        String body1 = new String(r1.bodyBytes, StandardCharsets.UTF_8);
        String xloginUrl = "";
        if (loc1.contains("xlogin")) {
            xloginUrl = resolveRelativeUrl(mAuthUrl, loc1);
        } else {
            Matcher srcM = SRC_VAR_REGEX.matcher(body1);
            if (srcM.find()) xloginUrl = decodeJsEscapes(srcM.group(1));
        }
        if (xloginUrl.isEmpty() || !xloginUrl.contains("?")) {
            throw new IllegalStateException("QQ 授权页初始化失败");
        }
        String xloginQs = after(xloginUrl, '?');

        HttpRawResp r2 = ChannelHttp.requestRaw(xloginUrl, "GET",
                mapOf("User-Agent", QQ_UA, "Referer", mAuthUrl,
                        "Cookie", ChannelHttp.serializeCookies(cookies)),
                null, 15000, 20000, false);
        cookies = mergeNonEmptyCookies(cookies, r2);
        String body2 = new String(r2.bodyBytes, StandardCharsets.UTF_8);
        Matcher verM = PTUI_VER_REGEX.matcher(body2);
        String jsVer = verM.find() ? verM.group(1) : "";

        String qrShowUrl = "https://ssl.ptlogin2.qq.com/ptqrshow?s=8&e=0&appid=716027609&type=1"
                + "&t=" + Math.random() + "&u1=http%3A%2F%2Fconnect.qq.com&daid=381"
                + "&pt_3rd_aid=" + ChannelHttp.quoteStrict(aid);
        HttpRawResp r3 = ChannelHttp.requestRaw(qrShowUrl, "GET",
                mapOf("User-Agent", QQ_UA, "Referer", xloginUrl,
                        "Cookie", ChannelHttp.serializeCookies(cookies)),
                null, 15000, 20000, false);
        cookies = mergeNonEmptyCookies(cookies, r3);
        String body3 = new String(r3.bodyBytes, StandardCharsets.UTF_8);
        Matcher cbM = PTUI_QRCODE_CB_REGEX.matcher(body3);
        String qrUrl = "";
        if (cbM.find()) {
            try { qrUrl = new JSONObject(cbM.group(1)).optString("qrcode", "").trim(); } catch (Throwable ignored) {}
        }
        String qrsig = emptyTo(cookies.get("qrsig"));
        if (qrUrl.isEmpty() || qrsig.isEmpty()) throw new IllegalStateException("获取 QQ 二维码失败");

        PENDING_SESSIONS.put(sessionKey, new PendingQqQr(aid, responseType, qrsig, cookies,
                xloginUrl, xloginQs, mAuthUrl, jsVer));

        String appAuthUrl = "wtloginmqq://ptlogin/qlogin?qrcode=" + ChannelHttp.quoteStrict(qrUrl)
                + "&schemacallback=" + ChannelHttp.quoteStrict("neteaseios://");
        return new QrStartResult(qrUrl, null, webFallbackUrl, appAuthUrl, "QQ 一键授权",
                "请使用 QQ 扫码，或点下方「QQ 一键授权」拉起本机 QQ，确认后切回本页即可");
    }

    public static PollOutcome pollQr(String sessionKey) throws Exception {
        PendingQqQr pending = PENDING_SESSIONS.get(sessionKey);
        if (pending == null) return PollOutcome.expired("二维码会话已过期，请刷新二维码");

        String openLoginData = pending.xloginQs + "&pt_flex=1";
        StringBuilder pollUrl = new StringBuilder();
        pollUrl.append("https://ssl.ptlogin2.qq.com/ptqrlogin?u1=http%3A%2F%2Fconnect.qq.com")
                .append("&from_ui=1&type=1&ptlang=2052")
                .append("&ptqrtoken=").append(hash33(pending.qrsig))
                .append("&daid=381&aid=716027609")
                .append("&pt_3rd_aid=").append(ChannelHttp.quoteStrict(pending.clientId))
                .append("&pt_openlogin_data=").append(ChannelHttp.quoteStrict(openLoginData))
                .append("&device=2&ptopt=1&pt_uistyle=35");
        if (!pending.jsVer.isEmpty()) pollUrl.append("&jsver=").append(ChannelHttp.quoteStrict(pending.jsVer));
        pollUrl.append("&r=").append(Math.random());

        HttpRawResp resp = ChannelHttp.requestRaw(pollUrl.toString(), "GET",
                mapOf("User-Agent", QQ_UA,
                        "Referer", pending.xloginUrl.isEmpty() ? "https://xui.ptlogin2.qq.com/" : pending.xloginUrl,
                        "Cookie", ChannelHttp.serializeCookies(pending.cookies)),
                null, 15000, 20000, false);
        Map<String, String> cookies = mergeNonEmptyCookies(pending.cookies, resp);
        String body = new String(resp.bodyBytes, StandardCharsets.UTF_8);
        List<String> cb = parsePtuiCb(body);
        if (cb == null) return PollOutcome.pending();
        String code = cb.isEmpty() ? "" : cb.get(0);
        if ("66".equals(code)) return PollOutcome.pending();
        if ("67".equals(code)) return PollOutcome.scanned();
        if ("65".equals(code) || "68".equals(code)) {
            PENDING_SESSIONS.remove(sessionKey);
            return PollOutcome.expired(cb.size() > 4 && !cb.get(4).isEmpty()
                    ? cb.get(4) : "二维码已失效，请重新获取");
        }
        if (!"0".equals(code)) {
            PENDING_SESSIONS.remove(sessionKey);
            return PollOutcome.error(cb.size() > 4 && !cb.get(4).isEmpty()
                    ? cb.get(4) : ("QQ 扫码失败 (code=" + code + ")"));
        }
        String sigUrl = cb.size() > 2 ? cb.get(2) : "";
        String cbNick = cb.size() > 5 ? cb.get(5).trim() : "";
        OAuthFlowResult oauth = resolveOAuthFromRedirect(sigUrl, cookies, pending);
        PENDING_SESSIONS.remove(sessionKey);
        if (oauth == null) return PollOutcome.error("QQ 授权回调解析失败，请重试");
        return PollOutcome.authorized(oauth, cbNick);
    }

    public static void cancelQr(String sessionKey) {
        PENDING_SESSIONS.remove(sessionKey);
    }
}
