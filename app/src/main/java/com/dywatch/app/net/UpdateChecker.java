package com.dywatch.app.net;

// 更新检查：GitHub Releases API 拉取最新版本与本机比对。
// 纯解析逻辑可 JVM 单测；仅 GET 公开 API，不携带任何身份信息。

import com.dywatch.app.util.AppLog;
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

    private static final int KIND_MIRROR_JSON = 0;
    private static final int KIND_GH_RELEASES = 1;

    private static final class Endpoint {
        final String name;
        final String url;
        final int kind;
        final String accept;

        Endpoint(String name, String url, int kind, String accept) {
            this.name = name;
            this.url = url;
            this.kind = kind;
            this.accept = accept;
        }
    }

    /** 多源检查更新端点：优先国内可达的 jsDelivr CDN，依次回退 GitHub 官方 API 与 Worker 镜像 */
    private static final Endpoint[] ENDPOINTS = {
            new Endpoint("jsdelivr",
                    "https://cdn.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/version.json",
                    KIND_MIRROR_JSON, "application/json"),
            new Endpoint("jsdelivr-fastly",
                    "https://fastly.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/version.json",
                    KIND_MIRROR_JSON, "application/json"),
            new Endpoint("gh-api",
                    RELEASES_API,
                    KIND_GH_RELEASES, "application/vnd.github+json"),
            new Endpoint("worker",
                    "https://dy-announce.sharkyline.workers.dev/version",
                    KIND_MIRROR_JSON, "application/json"),
    };

    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final Pattern PATCH_FIX_PATTERN =
            Pattern.compile("^(\\d+)(?:[^\\d]*?(?:fix|hotfix|patch)[^\\d]*?(\\d+))?.*$",
                    Pattern.CASE_INSENSITIVE);

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    public static final class UpdateInfo {
        public final String version;     // 如 "0.9.6"
        public final String notes;       // 更新说明（截断）
        public final String apkUrl;      // APK 下载地址（可空）
        public final String htmlUrl;     // 发布页（可空）
        public final String apkName;     // 匹配到的 APK 文件名（可空）
        public final long apkSize;       // APK 字节数（未知为 0）
        public final String apkSha256;   // 期望 SHA-256 小写十六进制（可空）
        public final String sumsUrl;     // 同 Release 的 SHA256SUMS.txt 链接（可空）

        public UpdateInfo(String version, String notes, String apkUrl, String htmlUrl) {
            this(version, notes, apkUrl, htmlUrl, "", 0L, "", "");
        }

        public UpdateInfo(String version, String notes, String apkUrl, String htmlUrl,
                          String apkName, long apkSize, String apkSha256, String sumsUrl) {
            this.version = version;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.htmlUrl = htmlUrl;
            this.apkName = apkName == null ? "" : apkName;
            this.apkSize = Math.max(0L, apkSize);
            this.apkSha256 = apkSha256 == null ? "" : apkSha256;
            this.sumsUrl = sumsUrl == null ? "" : sumsUrl;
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
        String apkName = "";
        long apkSize = 0L;
        String apkSha256 = "";
        String sumsUrl = "";
        try {
            JsonElement ae = o.get("assets");
            if (ae != null && ae.isJsonArray()) {
                String firstApk = "", firstName = "", firstSha = "";
                long firstSize = 0L;
                String preferredApk = "", preferredName = "", preferredSha = "";
                long preferredSize = 0L;
                for (JsonElement a : ae.getAsJsonArray()) {
                    if (a == null || !a.isJsonObject()) continue;
                    JsonObject ao = a.getAsJsonObject();
                    String name = opt(ao, "name");
                    String url = safeHttpsUrl(opt(ao, "browser_download_url"));
                    if (url.isEmpty()) continue;
                    if ("SHA256SUMS.txt".equalsIgnoreCase(name)) {
                        sumsUrl = url;
                        continue;
                    }
                    if (!name.endsWith(".apk")) continue;
                    long size = optLong(ao, "size");
                    String sha = parseAssetDigest(opt(ao, "digest"));
                    if (firstApk.isEmpty()) {
                        firstApk = url;
                        firstName = name;
                        firstSize = size;
                        firstSha = sha;
                    }
                    if (flavor != null && !flavor.isEmpty()
                            && name.contains("-" + flavor + "-")) {
                        preferredApk = url;
                        preferredName = name;
                        preferredSize = size;
                        preferredSha = sha;
                    }
                }
                if (!preferredApk.isEmpty()) {
                    apkUrl = preferredApk;
                    apkName = preferredName;
                    apkSize = preferredSize;
                    apkSha256 = preferredSha;
                } else {
                    apkUrl = firstApk;
                    apkName = firstName;
                    apkSize = firstSize;
                    apkSha256 = firstSha;
                }
            }
        } catch (Throwable ignored) {
            // assets 形状异常时视作无直链下载，保留发布页兜底
        }
        return new UpdateInfo(version, notes, apkUrl, safeHttpsUrl(opt(o, "html_url")),
                apkName, apkSize, apkSha256, sumsUrl);
    }

    /** 从 GitHub Release asset 的 digest 字段（如 "sha256:xxxx"）中提取 64 位小写十六进制 */
    static String parseAssetDigest(String digest) {
        if (digest == null) return "";
        String s = digest.trim().toLowerCase(Locale.US);
        if (s.startsWith("sha256:")) s = s.substring(7).trim();
        return isHexSha256(s) ? s : "";
    }

    /** 从 GNU sha256sum 文本中解析目标文件名对应的 64 位 SHA-256 哈希 */
    public static String parseExpectedSha256(String sumsText, String fileName) {
        if (sumsText == null || sumsText.isEmpty() || fileName == null || fileName.isEmpty()) {
            return "";
        }
        String target = fileName.trim();
        for (String rawLine : sumsText.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int sp = line.indexOf(' ');
            if (sp <= 0) sp = line.indexOf('\t');
            if (sp <= 0) continue;
            String hash = line.substring(0, sp).trim().toLowerCase(Locale.US);
            String name = line.substring(sp + 1).trim();
            if (name.startsWith("*")) name = name.substring(1).trim();
            if (isHexSha256(hash) && target.equals(name)) {
                return hash;
            }
        }
        return "";
    }

    private static boolean isHexSha256(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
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

    /**
     * 解析镜像版本清单（仓库 version.json 或 Worker /version 响应）。
     * 所有下载地址与发布页链接均强制校验为 GitHub 官方域名，防止镜像被篡改导向非官方地址。
     */
    static UpdateInfo parseMirrorVersion(String json, String flavor) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (Exception e) {
            return null;
        }
        if (el == null || !el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();

        String rawVer = opt(o, "version");
        if (rawVer.isEmpty()) rawVer = opt(o, "tag");
        if (rawVer.isEmpty()) return null;
        String version = rawVer.replaceFirst("^[vV]", "");
        if (version.isEmpty()) return null;

        String notes = opt(o, "notes");
        if (notes.isEmpty()) notes = opt(o, "body");
        if (notes.length() > 200) notes = notes.substring(0, 200) + "…";

        String htmlUrl = officialUrlOrEmpty(opt(o, "htmlUrl"));
        String sumsUrl = officialUrlOrEmpty(opt(o, "sumsUrl"));

        String apkUrl = "";
        String apkName = "";
        long apkSize = 0L;
        String apkSha256 = "";

        String want = (flavor == null || flavor.isEmpty()) ? "webview" : flavor.toLowerCase(Locale.US);
        try {
            JsonElement ae = o.get("assets");
            if (ae != null && ae.isJsonObject()) {
                JsonObject assets = ae.getAsJsonObject();
                JsonObject picked = objOf(assets, want);
                if (picked == null) picked = objOf(assets, "webview");
                if (picked == null) picked = objOf(assets, "kernel");
                if (picked != null) {
                    apkUrl = officialUrlOrEmpty(opt(picked, "url"));
                    apkName = opt(picked, "name");
                    apkSize = optLong(picked, "size");
                    apkSha256 = parseAssetDigest(opt(picked, "sha256"));
                }
            }
        } catch (Throwable ignored) {
        }

        if (apkUrl.isEmpty()) {
            apkUrl = officialUrlOrEmpty(opt(o, "apkUrl"));
            if (apkName.isEmpty()) apkName = opt(o, "apkName");
        }

        return new UpdateInfo(version, notes, apkUrl, htmlUrl, apkName, apkSize, apkSha256, sumsUrl);
    }

    private static String officialUrlOrEmpty(String url) {
        return isSafeOfficialUpdateUrl(url) ? safeHttpsUrl(url) : "";
    }

    private static JsonObject objOf(JsonObject o, String key) {
        if (o == null || key == null) return null;
        JsonElement e = o.get(key);
        return (e != null && e.isJsonObject()) ? e.getAsJsonObject() : null;
    }

    /** 拉取 latest Release，不管本机是否已是最新；按国内优先顺序多源自动降级。 */
    public UpdateInfo fetchLatest() {
        String flavor = com.dywatch.app.BuildConfig.FLAVOR;
        for (Endpoint ep : ENDPOINTS) {
            String url = "worker".equals(ep.name)
                    ? (ep.url + "?flavor=" + flavor)
                    : ep.url;
            try {
                Request req = new Request.Builder()
                        .url(url)
                        .header("User-Agent", "wanshang-yinfu")
                        .header("Accept", ep.accept)
                        .build();
                try (Response resp = CLIENT.newCall(req).execute()) {
                    if (resp.body() == null || resp.code() != 200) {
                        AppLog.i("update", "检查更新源 " + ep.name + " 返回 HTTP " + resp.code());
                        continue;
                    }
                    String body = readLimited(resp.body(), MAX_BODY_BYTES);
                    if (body == null) {
                        AppLog.i("update", "检查更新源 " + ep.name + " 响应超限");
                        continue;
                    }
                    UpdateInfo info = (ep.kind == KIND_GH_RELEASES)
                            ? parseRelease(body, flavor)
                            : parseMirrorVersion(body, flavor);
                    if (info != null) {
                        AppLog.i("update", "检查更新成功 via " + ep.name + " v" + info.version);
                        return info;
                    }
                    AppLog.i("update", "检查更新源 " + ep.name + " 解析为空，尝试下一个");
                }
            } catch (Exception e) {
                AppLog.i("update", "检查更新源 " + ep.name + " 不可达: "
                        + e.getClass().getSimpleName());
            }
        }
        AppLog.i("update", "全部检查更新源均不可达");
        return null;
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

    private static long optLong(JsonObject o, String key) {
        try {
            JsonElement e = o.get(key);
            return (e == null || e.isJsonNull() || !e.isJsonPrimitive()) ? 0L : e.getAsLong();
        } catch (Throwable t) {
            return 0L;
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
