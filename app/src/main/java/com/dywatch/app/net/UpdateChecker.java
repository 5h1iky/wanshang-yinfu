package com.dywatch.app.net;

// 更新检查：GitHub Releases API 拉取最新版本与本机比对。
// 纯解析逻辑可 JVM 单测；仅 GET 公开 API，不携带任何身份信息。

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class UpdateChecker {

    /** GitHub Releases 最新版本查询端点 */
    public static final String RELEASES_API =
            "https://api.github.com/repos/5h1iky/wanshang-yinfu/releases/latest";

    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final Pattern PATCH_FIX_PATTERN =
            Pattern.compile("^(\\d+)(?:[^\\d]*?(?:fix|hotfix|patch)[^\\d]*?(\\d+))?.*$",
                    Pattern.CASE_INSENSITIVE);

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    public static final class UpdateInfo {
        public final String version;   // 如 "0.9.5fix1"
        public final String notes;     // 更新说明（截断）
        public final String apkUrl;    // APK 下载地址（可空）
        public final String htmlUrl;   // 发布页（可空）

        public UpdateInfo(String version, String notes, String apkUrl, String htmlUrl) {
            this.version = version;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.htmlUrl = htmlUrl;
        }
    }

    /** 解析 GitHub Releases latest JSON（纯函数，对异常字段形状做容错兜底，非法输入返回 null） */
    public static UpdateInfo parseRelease(String json) {
        return parseRelease(json, null);
    }

    /**
     * 按构建变体选择 APK：同一个 Release 可能同时挂 webview / kernel 两个包，
     * 优先匹配文件名里带 "-&lt;flavor&gt;-" 的资产，找不到时退回第一个 .apk。
     */
    static UpdateInfo parseRelease(String json, String flavor) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (Exception e) {
            return null;
        }
        if (el == null || !el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        String tag = opt(o, "tag_name");
        if (tag.isEmpty()) return null;
        String version = tag.replaceFirst("^[vV]", "");
        String notes = opt(o, "body");
        if (notes.length() > 200) notes = notes.substring(0, 200) + "…";
        String apkUrl = "";
        try {
            JsonElement ae = o.get("assets");
            if (ae != null && ae.isJsonArray()) {
                String firstApk = "";
                String preferredApk = "";
                for (JsonElement a : ae.getAsJsonArray()) {
                    if (a == null || !a.isJsonObject()) continue;
                    JsonObject ao = a.getAsJsonObject();
                    String name = opt(ao, "name");
                    if (!name.endsWith(".apk")) continue;
                    String url = safeHttpsUrl(opt(ao, "browser_download_url"));
                    if (url.isEmpty()) continue;
                    if (firstApk.isEmpty()) firstApk = url;
                    if (flavor != null && !flavor.isEmpty()
                            && name.contains("-" + flavor + "-")) {
                        preferredApk = url;
                    }
                }
                apkUrl = preferredApk.isEmpty() ? firstApk : preferredApk;
            }
        } catch (Throwable ignored) {
            // assets 形状异常时视作无直链下载，保留发布页兜底
        }
        return new UpdateInfo(version, notes, apkUrl, safeHttpsUrl(opt(o, "html_url")));
    }

    /**
     * 版本比较：true = 远端更新。
     * 按四元组 [major, minor, patch, fix] 比较，确保 0.9.5 < 0.9.5fix1 < 0.9.5fix2 < 0.9.6。
     */
    public static boolean isNewer(String remote, String local) {
        int[] r = parseVersionTuple(remote);
        int[] l = parseVersionTuple(local);
        for (int i = 0; i < 4; i++) {
            if (r[i] != l[i]) return r[i] > l[i];
        }
        return false;
    }

    static int[] parseVersionTuple(String raw) {
        int[] out = new int[4];
        if (raw == null) return out;
        String s = raw.trim().replaceFirst("^[vV]", "");
        if (s.isEmpty()) return out;
        String[] parts = s.split("\\.", 3);
        if (parts.length >= 1) out[0] = parseLeadingInt(parts[0]);
        if (parts.length >= 2) out[1] = parseLeadingInt(parts[1]);
        if (parts.length >= 3) {
            Matcher m = PATCH_FIX_PATTERN.matcher(parts[2].trim());
            if (m.matches()) {
                out[2] = parseLeadingInt(m.group(1));
                if (m.group(2) != null) {
                    out[3] = parseLeadingInt(m.group(2));
                }
            } else {
                out[2] = parseLeadingInt(parts[2]);
            }
        }
        return out;
    }

    /** 校验是否为合法且不含 userinfo 的 https URL */
    static String safeHttpsUrl(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return "";
        try {
            URI u = new URI(trimmed);
            if (!"https".equalsIgnoreCase(u.getScheme())) return "";
            if (u.getRawUserInfo() != null) return "";
            String host = u.getHost();
            if (host == null || host.isEmpty()) return "";
            return trimmed;
        } catch (Exception e) {
            return "";
        }
    }

    /** 跳转浏览器下载前的官方域名白名单校验（仅放行 GitHub 官方下载域） */
    public static boolean isSafeOfficialUpdateUrl(String url) {
        String safe = safeHttpsUrl(url);
        if (safe.isEmpty()) return false;
        try {
            String host = new URI(safe).getHost().toLowerCase(Locale.US);
            return host.equals("github.com")
                    || host.endsWith(".github.com")
                    || host.equals("githubusercontent.com")
                    || host.endsWith(".githubusercontent.com");
        } catch (Exception e) {
            return false;
        }
    }

    /** 拉取 latest Release，不管本机是否已是最新；供“检查更新”页展示版本和下载地址。 */
    public UpdateInfo fetchLatest() {
        try {
            Request req = new Request.Builder()
                    .url(RELEASES_API)
                    .header("User-Agent", "wanshang-yinfu")
                    .header("Accept", "application/vnd.github+json")
                    .build();
            try (Response resp = CLIENT.newCall(req).execute()) {
                if (resp.body() == null || resp.code() != 200) return null;
                String body = readLimited(resp.body(), MAX_BODY_BYTES);
                return body == null ? null : parseRelease(body, com.dywatch.app.BuildConfig.FLAVOR);
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 联网检查；失败或已是最新返回 null（静默） */
    public UpdateInfo check(String currentVersion) {
        UpdateInfo info = fetchLatest();
        return info != null && isNewer(info.version, currentVersion) ? info : null;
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
        try {
            JsonElement e = o.get(key);
            return (e == null || e.isJsonNull() || !e.isJsonPrimitive()) ? "" : e.getAsString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static int parseLeadingInt(String s) {
        if (s == null) return 0;
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == 0) return 0;
        try {
            return Integer.parseInt(s.substring(0, i));
        } catch (Exception e) {
            return 0;
        }
    }
}
