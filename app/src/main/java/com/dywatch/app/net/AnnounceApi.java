package com.dywatch.app.net;

import com.dywatch.app.util.AppLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 公告拉取与解析客户端。
 *
 * 按优先级依次尝试实时仓库 API、CDN 镜像与备用 Worker 端点；全部不可达时静默返回 null。
 * 仅发起匿名公开 GET 请求，不携带 Cookie 或任何设备/账号标识。
 */
public final class AnnounceApi {

    private static final int KIND_PLAIN = 0;
    private static final int KIND_GH_CONTENTS = 1;

    public static final class Endpoint {
        public final String name;
        public final String url;
        final int kind;
        final String accept;

        Endpoint(String name, String url, int kind, String accept) {
            this.name = name;
            this.url = url;
            this.kind = kind;
            this.accept = accept;
        }
    }

    /** 候选端点（按新鲜度与可达性排序） */
    public static final Endpoint[] ENDPOINTS = {
            new Endpoint("gh-api",
                    "https://api.github.com/repos/5h1iky/wanshang-yinfu/contents/announce.json",
                    KIND_GH_CONTENTS, "application/json"),
            new Endpoint("jsdelivr",
                    "https://cdn.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json",
                    KIND_PLAIN, "application/json"),
            new Endpoint("jsdelivr-fastly",
                    "https://fastly.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json",
                    KIND_PLAIN, "application/json"),
            new Endpoint("worker",
                    "https://dy-announce.sharkyline.workers.dev/announce",
                    KIND_PLAIN, "application/json"),
    };

    public static final String LEVEL_INFO = "info";
    public static final String LEVEL_WARN = "warn";
    public static final String LEVEL_DANGER = "danger";

    public static final class Announcement {
        public final String id;
        public final String level;
        public final String title;
        public final String text;
        public final String link;
        public final long showUntil;

        public Announcement(String id, String level, String title, String text,
                            String link, long showUntil) {
            this.id = id;
            this.level = level;
            this.title = title;
            this.text = text;
            this.link = link;
            this.showUntil = showUntil;
        }
    }

    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .build();

    /** 解析公告 JSON；非法、禁用、缺关键字段或已过期时返回 null */
    public static Announcement parse(String json, long now) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (Exception e) {
            return null;
        }
        if (el == null || !el.isJsonObject()) return null;
        return parseObject(el.getAsJsonObject(), now);
    }

    /** 解析 GitHub Contents API 响应（{"content":"<base64>"}），并兼容直接 JSON 响应 */
    public static Announcement parseGithubContents(String json, long now) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (Exception e) {
            return null;
        }
        if (el == null || !el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        String b64 = opt(o, "content");
        if (b64.isEmpty()) {
            return parseObject(o, now);
        }
        String decoded;
        try {
            decoded = new String(decodeBase64(b64), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
        return parse(decoded, now);
    }

    /** 纯 Java Base64 解码（兼容 minSdk 21 且可直接跑在 JVM 单元测试中） */
    static byte[] decodeBase64(String s) {
        final String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        int[] map = new int[128];
        Arrays.fill(map, -1);
        for (int i = 0; i < alpha.length(); i++) map[alpha.charAt(i)] = i;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            if (c >= 128) continue;
            int v = map[c];
            if (v < 0) continue;
            buffer = (buffer << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    private static Announcement parseObject(JsonObject o, long now) {
        JsonElement enabled = o.get("enabled");
        if (enabled != null && !enabled.isJsonNull() && enabled.isJsonPrimitive()
                && enabled.getAsJsonPrimitive().isBoolean() && !enabled.getAsBoolean()) {
            return null;
        }

        String id = opt(o, "id");
        String title = opt(o, "title");
        if (id.isEmpty() || title.isEmpty()) return null;

        long showUntil = 0L;
        JsonElement su = o.get("showUntil");
        if (su != null && !su.isJsonNull() && su.isJsonPrimitive()) {
            try {
                showUntil = su.getAsLong();
            } catch (Exception ignored) {}
        }
        if (showUntil > 0 && now > showUntil) return null;

        String level = opt(o, "level");
        if (!LEVEL_WARN.equals(level) && !LEVEL_DANGER.equals(level)) level = LEVEL_INFO;

        String text = opt(o, "text");
        if (text.length() > 300) text = text.substring(0, 300) + "…";

        return new Announcement(id, level, title, text, safeLink(opt(o, "link")), showUntil);
    }

    /** 公告跳转外链白名单：仅放行不含 userinfo 的 https github.com 域名 */
    static String safeLink(String link) {
        if (link == null || link.isEmpty()) return "";
        try {
            URI u = new URI(link.trim());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null || u.getRawUserInfo() != null) return "";
            if (!"https".equalsIgnoreCase(scheme)) return "";
            host = host.toLowerCase(Locale.US);
            if (host.equals("github.com") || host.endsWith(".github.com")) return link.trim();
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean shouldShow(Announcement a, String lastReadId, long now) {
        if (a == null) return false;
        if (a.id.equals(lastReadId)) return false;
        if (a.showUntil > 0 && now > a.showUntil) return false;
        return true;
    }

    public static final class FetchResult {
        public static final int STATUS_OK = 0;
        public static final int STATUS_EMPTY = 1;
        public static final int STATUS_FAILED = 2;

        public final int status;
        public final Announcement announcement;

        private FetchResult(int status, Announcement announcement) {
            this.status = status;
            this.announcement = announcement;
        }

        public static FetchResult ok(Announcement a) {
            return new FetchResult(STATUS_OK, a);
        }

        public static FetchResult empty() {
            return new FetchResult(STATUS_EMPTY, null);
        }

        public static FetchResult failed() {
            return new FetchResult(STATUS_FAILED, null);
        }
    }

    /** 区分「拉到有效公告」「权威无公告（204/404/禁用/过期）」「网络或响应异常」三态 */
    public FetchResult fetchResult() {
        long now = System.currentTimeMillis();
        for (Endpoint ep : ENDPOINTS) {
            try {
                Request req = new Request.Builder()
                        .url(ep.url)
                        .header("User-Agent", "wanshang-yinfu")
                        .header("Accept", ep.accept)
                        .build();
                try (Response resp = CLIENT.newCall(req).execute()) {
                    if (resp.code() == 204) {
                        AppLog.i("announce", "无公告（204）via " + ep.name);
                        return FetchResult.empty();
                    }
                    if (resp.code() == 404 && ep.kind == KIND_GH_CONTENTS) {
                        AppLog.i("announce", "无公告（404）via " + ep.name);
                        return FetchResult.empty();
                    }
                    if (resp.code() != 200 || resp.body() == null) {
                        AppLog.i("announce", "端点 " + ep.name + " 返回 " + resp.code() + "，尝试下一个");
                        continue;
                    }
                    String body = readLimited(resp.body(), MAX_BODY_BYTES);
                    if (body == null) {
                        AppLog.i("announce", "端点 " + ep.name + " 响应超限，尝试下一个");
                        continue;
                    }
                    String payloadJson = extractPayloadJson(body, ep.kind);
                    if (payloadJson == null) {
                        AppLog.i("announce", "端点 " + ep.name + " 返回非预期内容，尝试下一个");
                        continue;
                    }
                    Announcement a = parse(payloadJson, now);
                    if (a != null) {
                        AppLog.i("announce", "拉取到公告 id=" + a.id + " via " + ep.name);
                        return FetchResult.ok(a);
                    }
                    if (isValidJsonObject(payloadJson)) {
                        AppLog.i("announce", "无有效公告 via " + ep.name);
                        return FetchResult.empty();
                    }
                    AppLog.i("announce", "端点 " + ep.name + " 内容格式异常，尝试下一个");
                }
            } catch (IOException e) {
                AppLog.i("announce", "端点不可达 via " + ep.name
                        + " (" + e.getClass().getSimpleName() + ")");
            }
        }
        AppLog.i("announce", "全部公告端点不可达，静默跳过");
        return FetchResult.failed();
    }

    private static String extractPayloadJson(String body, int kind) {
        if (body == null || body.trim().isEmpty()) return null;
        if (kind != KIND_GH_CONTENTS) {
            return isValidJsonObject(body) ? body : null;
        }
        try {
            JsonElement el = JsonParser.parseString(body);
            if (el == null || !el.isJsonObject()) return null;
            JsonObject o = el.getAsJsonObject();
            String b64 = opt(o, "content");
            if (b64.isEmpty()) return body;
            String decoded = new String(decodeBase64(b64), StandardCharsets.UTF_8);
            return isValidJsonObject(decoded) ? decoded : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isValidJsonObject(String json) {
        try {
            JsonElement el = JsonParser.parseString(json);
            return el != null && el.isJsonObject();
        } catch (Exception e) {
            return false;
        }
    }

    public Announcement fetch() {
        return fetchResult().announcement;
    }

    private static String readLimited(ResponseBody body, int maxBytes) throws IOException {
        try (InputStream in = body.byteStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String opt(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) return "";
        try {
            return e.getAsString();
        } catch (Exception ex) {
            return "";
        }
    }
}
