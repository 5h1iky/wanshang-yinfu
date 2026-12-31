package com.dywatch.app.net;

import com.dywatch.app.sign.Signer;
import com.dywatch.app.util.AppLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 抖音原生只读接口传输层。
 *
 * 负责 OkHttp 客户端、出站 Cookie 域守卫、ttwid 预热、通用设备参数构建、
 * a_bogus / webSign 签名拼装以及统一的响应与异常归一化。
 */
final class DouyinTransport {

    static final String VER_COMMON_CODE = "170400";
    static final String VER_COMMON_NAME = "17.4.0";
    /** aweme/post 接口要求使用独立版本号，使用通用版本会缺失统计字段 */
    static final String VER_POST_CODE = "290100";
    static final String VER_POST_NAME = "29.1.0";

    private final OkHttpClient mClient;
    private final Signer mSigner;
    private final Map<String, String> mCookies = new LinkedHashMap<>();
    private volatile String mSessionCookie = "";

    DouyinTransport(Signer signer) {
        mSigner = signer;
        mClient = NetClients.guardedHttp();
        String cached = NetClients.cachedTtwid();
        if (!cached.isEmpty()) {
            synchronized (mCookies) {
                mCookies.put("ttwid", cached);
            }
        }
    }

    Signer signer() {
        return mSigner;
    }

    /** 更新会话 Cookie；若会话发生变化则清空旧派生 Cookie，返回是否发生变更 */
    boolean setSessionCookie(String cookieHeader) {
        String next = cookieHeader == null ? "" : cookieHeader;
        synchronized (mCookies) {
            if (next.equals(mSessionCookie)) return false;
            mSessionCookie = next;
            mCookies.clear();
            String fromSession = extractCookieKey(next, "ttwid");
            if (!fromSession.isEmpty()) {
                mCookies.put("ttwid", fromSession);
            }
            return true;
        }
    }

    synchronized void ensureTtwid() throws IOException {
        synchronized (mCookies) {
            if (mCookies.containsKey("ttwid")) return;
            String fromSession = extractCookieKey(mSessionCookie, "ttwid");
            if (!fromSession.isEmpty()) {
                mCookies.put("ttwid", fromSession);
                NetClients.cacheTtwid(fromSession);
                return;
            }
            String cached = NetClients.cachedTtwid();
            if (!cached.isEmpty()) {
                mCookies.put("ttwid", cached);
                return;
            }
        }
        Request req = new Request.Builder()
                .url("https://live.douyin.com/646454278948")
                .header("User-Agent", DouyinApi.UA)
                .build();
        try (Response resp = mClient.newCall(req).execute()) {
            absorbCookies(resp);
        }
        String got;
        synchronized (mCookies) {
            got = mCookies.get("ttwid");
        }
        if (got == null || got.isEmpty()) {
            throw new IOException("ttwid 获取失败");
        }
        NetClients.cacheTtwid(got);
    }

    private static String extractCookieKey(String cookieHeader, String key) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return "";
        for (String part : cookieHeader.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).trim().equalsIgnoreCase(key)) {
                return part.substring(eq + 1).trim();
            }
        }
        return "";
    }

    String fullCookie() {
        String session = mSessionCookie;
        String base = cookieHeader();
        if (session.isEmpty()) return base;
        if (base.isEmpty()) return session;
        return session + "; " + base;
    }

    String cookieValue(String name) {
        for (String part : fullCookie().split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).trim().equalsIgnoreCase(name)) {
                return part.substring(eq + 1).trim();
            }
        }
        return "";
    }

    String cookieValueAny(String... names) {
        for (String name : names) {
            String value = cookieValue(name);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    JsonObject getJson(String path, String query, String referer, String label) throws IOException {
        return getJson(path, query, referer, label, Collections.<String, String>emptyMap());
    }

    JsonObject getJson(String path, String query, String referer, String label,
                       Map<String, String> extraHeaders) throws IOException {
        ensureTtwid();
        String host = path.startsWith("/webcast/")
                ? "https://live.douyin.com" : "https://www.douyin.com";
        Request.Builder builder = new Request.Builder()
                .url(host + path + "?" + query)
                .header("User-Agent", DouyinApi.UA)
                .header("Referer", referer)
                .header("Accept", "application/json")
                .header("Cookie", fullCookie());
        applyHeaders(builder, extraHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            if (resp.body() == null) throw new IOException(label + "暂时不可用，请稍后重试");
            int http = resp.code();
            String body = resp.body().string();
            String trimmed = body.trim();
            AppLog.i("api", label + " HTTP " + http + " 响应长度=" + body.length());
            if (trimmed.isEmpty()) {
                throw new IOException(label + "暂时没有返回内容，请稍后再试");
            }
            if (!trimmed.startsWith("{")) {
                if (http == 403 || trimmed.contains("ArgusSecurityPlugin")) {
                    throw new IOException(label + "暂时被接口拦截，请稍后再试");
                }
                throw new IOException(label + "返回异常（HTTP " + http + "），请稍后重试");
            }
            JsonElement el = JsonParser.parseString(trimmed);
            if (!el.isJsonObject()) throw new IOException(label + "返回格式异常");
            JsonObject root = el.getAsJsonObject();
            int status = DouyinJson.optInt(root, "status_code");
            if (status != 0) {
                AppLog.i("api", label + " status=" + status);
                throw new IOException(status == 8 || status == 2154
                        ? "登录状态已失效，请重新扫码登录" : label + "暂时不可用，请稍后重试");
            }
            return root;
        }
    }

    String getRaw(String url, String referer, Map<String, String> extraHeaders) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", DouyinApi.UA)
                .header("Referer", referer)
                .header("Cookie", fullCookie());
        applyHeaders(builder, extraHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            if (resp.body() == null) throw new IOException("空响应");
            return resp.body().string();
        }
    }

    String getRawWithWebSign(String baseUrl, String query, String referer, String logLabel,
                             boolean webSign) throws IOException {
        String finalQuery = query;
        Map<String, String> signedHeaders = Collections.emptyMap();
        if (webSign) {
            SecSdkWebSigner.Result signed = SecSdkWebSigner.sign(query, fullCookie());
            finalQuery = signed.query;
            signedHeaders = signed.headers;
        }
        Request.Builder builder = new Request.Builder()
                .url(baseUrl + "?" + finalQuery)
                .header("User-Agent", DouyinApi.UA)
                .header("Referer", referer)
                .header("Accept", "application/json")
                .header("Cookie", fullCookie());
        applyHeaders(builder, signedHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            if (resp.body() == null) throw new IOException(logLabel + "暂时不可用（空响应），稍后再试");
            int httpCode = resp.code();
            String body = resp.body().string();
            AppLog.i("api", logLabel + " HTTP " + httpCode + " len=" + body.length()
                    + " webSign=" + webSign);
            if (!resp.isSuccessful()) throw new IOException(logLabel + " HTTP " + httpCode);
            return body;
        }
    }

    String postEmpty(String url, String referer, Map<String, String> extraHeaders, String label)
            throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", DouyinApi.UA)
                .header("Referer", referer)
                .header("Cookie", fullCookie())
                .post(RequestBody.create(new byte[0], null));
        applyHeaders(builder, extraHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            if (resp.body() == null) throw new IOException(label + "暂时不可用，请稍后重试");
            return resp.body().string();
        }
    }

    static final class HttpResult {
        final int code;
        final String body;
        final String decision;

        HttpResult(int code, String body, String decision) {
            this.code = code;
            this.body = body == null ? "" : body;
            this.decision = decision == null ? "" : decision;
        }
    }

    HttpResult postForm(String url, String formBody, String referer,
                        Map<String, String> extraHeaders, String label) throws IOException {
        RequestBody body = RequestBody.create(
                formBody == null ? "" : formBody,
                okhttp3.MediaType.parse("application/x-www-form-urlencoded"));
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", DouyinApi.UA)
                .header("Referer", referer)
                .header("Cookie", fullCookie())
                .post(body);
        applyHeaders(builder, extraHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            absorbCookies(resp);
            String text = resp.body() == null ? "" : resp.body().string();
            String decision = resp.header("x-tt-verify-passport-decision", "");
            return new HttpResult(resp.code(), text, decision);
        }
    }

    String headHeader(String url, String referer, Map<String, String> extraHeaders,
                      String headerName) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("Referer", referer)
                .header("User-Agent", DouyinApi.UA)
                .header("Cookie", fullCookie())
                .head();
        applyHeaders(builder, extraHeaders);
        try (Response resp = mClient.newCall(builder.build()).execute()) {
            absorbCookies(resp);
            String value = resp.header(headerName, "");
            return value == null ? "" : value;
        }
    }

    String joinAndSign(Map<String, String> p) {
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (q.length() > 0) q.append('&');
            q.append(e.getKey()).append('=').append(escapeQueryValue(e.getValue()));
        }
        return q + "&a_bogus=" + urlEncode(mSigner.makeABogus(q.toString()));
    }

    static Map<String, String> baseDeviceParams(String versionCode, String versionName) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("device_platform", "webapp");
        p.put("aid", "6383");
        p.put("channel", "channel_pc_web");
        p.put("update_version_code", versionCode);
        p.put("pc_client_type", "1");
        p.put("pc_libra_divert", "Windows");
        p.put("support_h265", "1");
        p.put("support_dash", "1");
        p.put("version_code", versionCode);
        p.put("version_name", versionName);
        p.put("cookie_enabled", "true");
        p.put("screen_width", "2560");
        p.put("screen_height", "1440");
        p.put("browser_language", "zh-CN");
        p.put("browser_platform", "Win32");
        p.put("browser_name", "Chrome");
        p.put("browser_version", "135.0.0.0");
        p.put("browser_online", "true");
        p.put("engine_name", "Blink");
        p.put("engine_version", "135.0.0.0");
        p.put("os_name", "Windows");
        p.put("os_version", "10");
        p.put("cpu_core_num", "20");
        p.put("device_memory", "8");
        p.put("platform", "PC");
        p.put("downlink", "0.55");
        p.put("effective_type", "3g");
        p.put("round_trip_time", "0");
        return p;
    }

    static String joinQuery(Map<String, String> p) {
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (q.length() > 0) q.append('&');
            q.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue()));
        }
        return q.toString();
    }

    /**
     * 仅转义会破坏 query 结构的 5 个字符（& # + % 空格），
     * 保留 JSON 类参数中的结构符号以保持 a_bogus 签名输入兼容。
     */
    static String escapeQueryValue(String v) {
        if (v == null || v.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '&': sb.append("%26"); break;
                case '#': sb.append("%23"); break;
                case '+': sb.append("%2B"); break;
                case '%': sb.append("%25"); break;
                case ' ': sb.append("%20"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new RuntimeException(e);
        }
    }

    static String headOf(String s, int n) {
        if (s == null) return "";
        String one = s.replace('\n', ' ').replace('\r', ' ').trim();
        return one.length() <= n ? one : one.substring(0, n) + "…";
    }

    static String favoriteFailureMessage(int httpCode, String body) {
        String b = body == null ? "" : body;
        if (b.contains("ArgusSecurityPlugin") || b.contains("Uifid") || httpCode == 403) {
            return "喜欢列表暂不可用（接口被风控拦截），稍后再试";
        }
        if (!b.trim().startsWith("{") && !b.trim().startsWith("[")) {
            return "喜欢列表暂不可用（接口返回异常），稍后再试";
        }
        if (httpCode != 200) {
            return "喜欢列表暂不可用（HTTP " + httpCode + "），稍后再试";
        }
        return "喜欢列表暂不可用，稍后再试";
    }

    static String friendlyMessage(Throwable t) {
        if (t == null) return "加载失败，请稍后重试";
        String m = t.getMessage();
        if (m != null && !m.isEmpty() && hasChinese(m)) return m;
        String all = (m == null ? "" : m) + " " + t.getClass().getSimpleName();
        if (all.contains("timeout") || all.contains("Timeout") || all.contains("timed out")) {
            return "网络超时，请稍后重试";
        }
        if (all.contains("UnknownHost") || all.contains("Unable to resolve host")) {
            return "网络不可用，请检查连接后重试";
        }
        if (all.contains("MalformedJson") || all.contains("JsonSyntax") || all.contains("JSON")) {
            return "接口返回格式异常，请稍后重试";
        }
        if (all.contains("Socket") || all.contains("Connect") || all.contains("IOException")) {
            return "网络异常，请稍后重试";
        }
        return "加载失败，请稍后重试";
    }

    static boolean hasChinese(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    private static void applyHeaders(Request.Builder builder, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return;
        for (Map.Entry<String, String> h : headers.entrySet()) {
            builder.header(h.getKey(), h.getValue());
        }
    }

    private void absorbCookies(Response resp) {
        synchronized (mCookies) {
            for (String c : resp.headers("Set-Cookie")) {
                String kv = c.split(";")[0];
                int i = kv.indexOf('=');
                if (i > 0) mCookies.put(kv.substring(0, i).trim(), kv.substring(i + 1).trim());
            }
        }
    }

    private String cookieHeader() {
        StringBuilder sb = new StringBuilder();
        synchronized (mCookies) {
            for (Map.Entry<String, String> e : mCookies.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
        }
        return sb.toString();
    }
}
