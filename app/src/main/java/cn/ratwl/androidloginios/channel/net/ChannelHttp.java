package cn.ratwl.androidloginios.channel.net;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 网络与加密工具（上游 Kotlin ChannelHttp.kt 的 Java 移植）。 */
public final class ChannelHttp {

    private ChannelHttp() {}

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    /** 记录一次 withIoRecorder 作用域内的 HTTP 响应与 IO 异常，用于凭证实网校验。 */
    public static final class IoRecorder {
        public int httpResponses;
        public int ioErrors;
        public String lastErrorMessage = "";
    }

    private static final ThreadLocal<IoRecorder> THREAD_IO_RECORDER = new ThreadLocal<>();

    public static <T> T withIoRecorder(IoCall<T> call) {
        IoRecorder prev = THREAD_IO_RECORDER.get();
        IoRecorder recorder = new IoRecorder();
        THREAD_IO_RECORDER.set(recorder);
        try {
            return call.run();
        } finally {
            if (prev == null) THREAD_IO_RECORDER.remove();
            else THREAD_IO_RECORDER.set(prev);
        }
    }

    public interface IoCall<T> {
        T run();
    }

    public static IoRecorder currentIoRecorder() {
        return THREAD_IO_RECORDER.get();
    }

    public static final class HttpResp {
        public final int statusCode;
        public final String body;
        public final List<String> setCookies;

        public HttpResp(int statusCode, String body, List<String> setCookies) {
            this.statusCode = statusCode;
            this.body = body;
            this.setCookies = setCookies;
        }
    }

    public static final class HttpRawResp {
        public final int statusCode;
        public final byte[] bodyBytes;
        public final Map<String, List<String>> headers;

        public HttpRawResp(int statusCode, byte[] bodyBytes, Map<String, List<String>> headers) {
            this.statusCode = statusCode;
            this.bodyBytes = bodyBytes;
            this.headers = headers;
        }

        public String firstHeader(String name) {
            if (headers == null) return null;
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                    if (e.getValue() != null && !e.getValue().isEmpty()) return e.getValue().get(0);
                }
            }
            return null;
        }
    }

    public static HttpRawResp requestRaw(String urlStr, String method, Map<String, String> headers,
                                         byte[] body, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        return requestRaw(urlStr, method, headers, body, connectTimeoutMs, readTimeoutMs, true);
    }

    public static HttpRawResp requestRaw(String urlStr, String method, Map<String, String> headers,
                                         byte[] body, boolean followRedirects) throws IOException {
        return requestRaw(urlStr, method, headers, body, 15000, 20000, followRedirects);
    }

    public static HttpRawResp requestRaw(String urlStr, String method, Map<String, String> headers,
                                         byte[] body, int connectTimeoutMs, int readTimeoutMs,
                                         boolean followRedirects) throws IOException {
        IoRecorder recorder = THREAD_IO_RECORDER.get();
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(followRedirects);
            conn.setRequestMethod(method);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            if (!hasHeader(headers, "Accept-Encoding")) {
                conn.setRequestProperty("Accept-Encoding", "gzip");
            }
            if (body != null && ("POST".equals(method) || "PUT".equals(method))) {
                conn.setDoOutput(true);
                OutputStream os = conn.getOutputStream();
                try { os.write(body); } finally { os.close(); }
            }
            int code = conn.getResponseCode();
            InputStream rawStream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] bytes;
            if (rawStream != null) {
                String enc = nullToEmpty(conn.getContentEncoding()).toLowerCase(Locale.US);
                InputStream stream = enc.contains("gzip") ? new GZIPInputStream(rawStream) : rawStream;
                bytes = readAllBytes(stream);
            } else {
                bytes = new byte[0];
            }
            Map<String, List<String>> hdrs = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() != null && e.getValue() != null) hdrs.put(e.getKey(), e.getValue());
            }
            if (recorder != null) recorder.httpResponses++;
            return new HttpRawResp(code, bytes, hdrs);
        } catch (IOException e) {
            if (recorder != null) {
                recorder.ioErrors++;
                recorder.lastErrorMessage = e.getMessage() == null ? "" : e.getMessage();
            }
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    public static HttpResp request(String urlStr) throws IOException {
        return request(urlStr, "GET", new LinkedHashMap<String, String>(), null, 15000, 20000);
    }

    public static HttpResp request(String urlStr, String method) throws IOException {
        return request(urlStr, method, new LinkedHashMap<String, String>(), null, 15000, 20000);
    }

    public static HttpResp request(String urlStr, String method, Map<String, String> headers,
                                   String body, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        byte[] bodyBytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
        HttpRawResp raw = requestRaw(urlStr, method, headers, bodyBytes, connectTimeoutMs, readTimeoutMs, true);
        List<String> setCookies = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : raw.headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie") && e.getValue() != null) {
                setCookies.addAll(e.getValue());
            }
        }
        return new HttpResp(raw.statusCode, new String(raw.bodyBytes, StandardCharsets.UTF_8), setCookies);
    }

    private static boolean hasHeader(Map<String, String> headers, String name) {
        for (String k : headers.keySet()) {
            if (k.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static byte[] readAllBytes(InputStream input) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = input.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }

    public static String quoteStrict(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int c = b & 0xFF;
            boolean unreserved = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~';
            if (unreserved) {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(HEX_CHARS[(c >>> 4) & 0x0F]));
                sb.append(Character.toUpperCase(HEX_CHARS[c & 0x0F]));
            }
        }
        return sb.toString();
    }

    public static String encodeForm(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(quoteStrict(e.getKey())).append('=').append(quoteStrict(e.getValue()));
        }
        return sb.toString();
    }

    public static Map<String, String> parseQuery(String query) {
        Map<String, String> result = new LinkedHashMap<>();
        if (query == null || query.trim().isEmpty()) return result;
        for (String part : query.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String rawKey = eq >= 0 ? part.substring(0, eq) : part;
            String rawVal = eq >= 0 ? part.substring(eq + 1) : "";
            String key;
            String value;
            try { key = URLDecoder.decode(rawKey, "UTF-8"); } catch (Throwable t) { key = rawKey; }
            try { value = URLDecoder.decode(rawVal, "UTF-8"); } catch (Throwable t) { value = rawVal; }
            result.put(key, value);
        }
        return result;
    }

    public static Map<String, String> parseCookieString(String cookieStr) {
        Map<String, String> map = new LinkedHashMap<>();
        if (cookieStr == null || cookieStr.trim().isEmpty()) return map;
        for (String part : cookieStr.split(";")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0) map.put(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim());
        }
        return map;
    }

    public static Map<String, String> mergeSetCookies(Map<String, String> existing, List<String> setCookies) {
        Map<String, String> merged = new LinkedHashMap<>(existing);
        for (String header : setCookies) {
            String firstPart;
            int semi = header.indexOf(';');
            firstPart = (semi >= 0 ? header.substring(0, semi) : header).trim();
            int eq = firstPart.indexOf('=');
            if (eq > 0) {
                String name = firstPart.substring(0, eq).trim();
                String value = firstPart.substring(eq + 1).trim();
                if (!name.isEmpty()) merged.put(name, value);
            }
        }
        return merged;
    }

    public static String serializeCookies(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (!first) sb.append("; ");
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    public static JSONObject cookiesToJson(Map<String, String> cookies) {
        JSONObject obj = new JSONObject();
        try {
            for (Map.Entry<String, String> e : cookies.entrySet()) obj.put(e.getKey(), e.getValue());
        } catch (Throwable ignored) {}
        return obj;
    }

    public static Map<String, String> jsonToCookies(JSONObject obj) {
        Map<String, String> map = new LinkedHashMap<>();
        if (obj == null) return map;
        java.util.Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            map.put(k, obj.optString(k, ""));
        }
        return map;
    }

    public static String parseXmlTag(String xml, String tag) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "<" + java.util.regex.Pattern.quote(tag) + "(?:\\s[^>]*)?>([\\s\\S]*?)</"
                        + java.util.regex.Pattern.quote(tag) + ">",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher m = p.matcher(xml);
        if (!m.find()) return "";
        return m.group(1).trim()
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    public static String escapeXml(String input) {
        return input.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    public static String md5Hex(String input) { return digestHex("MD5", input.getBytes(StandardCharsets.UTF_8)); }

    public static String sha256Hex(String input) { return digestHex("SHA-256", input.getBytes(StandardCharsets.UTF_8)); }

    private static String digestHex(String algo, byte[] bytes) {
        try {
            return bytesToHex(MessageDigest.getInstance(algo).digest(bytes));
        } catch (Throwable t) {
            return "";
        }
    }

    public static String hmacSha256Base64(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 上游 v2.2.5 ChannelCrypto.hmacSha256Hex（GAS 请求签名）。 */
    public static String hmacSha256Hex(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return bytesToHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable t) {
            return "";
        }
    }

    public static byte[] aes128CbcEncrypt(byte[] plain, byte[] key, byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(plain);
    }

    public static byte[] aes128CbcDecrypt(byte[] cipherBytes, byte[] key, byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(cipherBytes);
    }

    public static byte[] aes128CtrCrypt(byte[] input, byte[] key, byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(input);
    }

    public static String hmacSha1Base64(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    public static byte[] rsaPkcs1v15Encrypt(byte[] data, String spkiBase64) throws Exception {
        byte[] der = Base64.decode(spkiBase64, Base64.DEFAULT);
        java.security.PublicKey pubKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, pubKey);
        return cipher.doFinal(data);
    }

    public static byte[] rsaOaepSha1Encrypt(byte[] data, String spkiBase64) throws Exception {
        byte[] der = Base64.decode(spkiBase64, Base64.DEFAULT);
        java.security.PublicKey pubKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, pubKey);
        return cipher.doFinal(data);
    }

    public static byte[] randomBytes(int count) {
        byte[] b = new byte[count];
        SECURE_RANDOM.nextBytes(b);
        return b;
    }

    public static String randomHex(int charsCount) {
        return bytesToHex(randomBytes((charsCount + 1) / 2)).substring(0, charsCount);
    }

    public static String randomDigits(int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) sb.append(SECURE_RANDOM.nextInt(10));
        return sb.toString();
    }

    public static String bytesToHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_CHARS[v >>> 4];
            out[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }
}
