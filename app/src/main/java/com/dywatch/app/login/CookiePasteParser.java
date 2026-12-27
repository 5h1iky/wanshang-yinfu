package com.dywatch.app.login;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 粘贴 Cookie 登录解析与清洗器（纯 Java，支持 JVM 单元测试）。
 *
 * 兼容三种常见来源：
 * 1. 浏览器 F12 Network 请求头（含或不含 "Cookie:" 前缀，也支持整段请求头中自动提取 Cookie 行）；
 * 2. Cookie-Editor / EditThisCookie 导出的 JSON 数组；
 * 3. 键值映射 JSON 对象或按行分隔的 key=value 文本。
 *
 * 严格剔除换行符与控制字符，杜绝 HTTP 请求头注入；永不输出敏感值到日志。
 */
public final class CookiePasteParser {

    static final int MAX_RAW_LENGTH = 64 * 1024;

    private static final Set<String> SET_COOKIE_ATTRS = new HashSet<>(Arrays.asList(
            "path", "domain", "expires", "max-age", "samesite", "secure", "httponly", "priority"
    ));

    public static final class ParseResult {
        public final boolean ok;
        public final String cookieHeader;
        public final int keyCount;
        public final boolean hasSessionId;
        public final String errorMessage;

        private ParseResult(boolean ok, String cookieHeader, int keyCount,
                            boolean hasSessionId, String errorMessage) {
            this.ok = ok;
            this.cookieHeader = cookieHeader == null ? "" : cookieHeader;
            this.keyCount = keyCount;
            this.hasSessionId = hasSessionId;
            this.errorMessage = errorMessage == null ? "" : errorMessage;
        }

        static ParseResult ok(String header, int count) {
            return new ParseResult(true, header, count, true, "");
        }

        static ParseResult fail(String msg, int count, boolean hasSessionId) {
            return new ParseResult(false, "", count, hasSessionId, msg);
        }
    }

    private CookiePasteParser() {}

    public static ParseResult parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return ParseResult.fail("请先粘贴 Cookie 内容", 0, false);
        }
        if (raw.length() > MAX_RAW_LENGTH) {
            return ParseResult.fail("粘贴内容过长（上限 64 KB），请仅复制 Cookie 字段", 0, false);
        }
        String text = raw.trim();
        // 剥离最外层误复制的成对引号
        if (text.length() >= 2 && ((text.startsWith("\"") && text.endsWith("\""))
                || (text.startsWith("'") && text.endsWith("'")))) {
            text = text.substring(1, text.length() - 1).trim();
        }

        Map<String, String> pairs = new LinkedHashMap<>();
        if (text.startsWith("[") || text.startsWith("{")) {
            parseJson(text, pairs);
        }
        if (pairs.isEmpty()) {
            parseHeaderOrLines(text, pairs);
        }

        if (pairs.isEmpty()) {
            return ParseResult.fail("未能识别到有效的 Cookie 键值对", 0, false);
        }
        boolean hasSession = pairs.containsKey("sessionid") && !pairs.get("sessionid").isEmpty();
        if (!hasSession) {
            return ParseResult.fail(
                    "缺少 sessionid（请从电脑浏览器 F12 网络请求头或 Cookie 插件复制，document.cookie 读不到 HttpOnly 字段）",
                    pairs.size(), false);
        }

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : pairs.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return ParseResult.ok(sb.toString(), pairs.size());
    }

    private static void parseJson(String text, Map<String, String> out) {
        try {
            JsonElement root = JsonParser.parseString(text);
            if (root.isJsonArray()) {
                JsonArray arr = root.getAsJsonArray();
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    JsonObject obj = el.getAsJsonObject();
                    String domain = optStr(obj, "domain").toLowerCase(Locale.US);
                    if (!domain.isEmpty() && !isDouyinDomain(domain)) continue;
                    String name = cleanKey(optStr(obj, "name"));
                    String value = cleanValue(optStr(obj, "value"));
                    if (!name.isEmpty()) out.put(name, value);
                }
            } else if (root.isJsonObject()) {
                JsonObject obj = root.getAsJsonObject();
                for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                    if (e.getValue() == null || !e.getValue().isJsonPrimitive()) continue;
                    String name = cleanKey(e.getKey());
                    String value = cleanValue(e.getValue().getAsString());
                    if (!name.isEmpty()) out.put(name, value);
                }
            }
        } catch (Exception ignored) {
            // 非合法 JSON 时静默回落到文本/请求头解析
        }
    }

    private static void parseHeaderOrLines(String text, Map<String, String> out) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        // 若用户复制了整段 HTTP 请求头，优先抓取 "cookie:" 那一行
        String[] lines = normalized.split("\n");
        String explicitCookieLine = null;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "cookie:", 0, 7)) {
                explicitCookieLine = trimmed.substring(7).trim();
                break;
            }
        }
        if (explicitCookieLine != null) {
            parseSemicolonList(explicitCookieLine, out);
            if (!out.isEmpty()) return;
        }
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.regionMatches(true, 0, "cookie:", 0, 7)) {
                trimmed = trimmed.substring(7).trim();
            } else if (trimmed.regionMatches(true, 0, "set-cookie:", 0, 11)) {
                trimmed = trimmed.substring(11).trim();
            }
            parseSemicolonList(trimmed, out);
        }
    }

    private static void parseSemicolonList(String line, Map<String, String> out) {
        for (String part : line.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String rawKey = part.substring(0, eq).trim();
            if (SET_COOKIE_ATTRS.contains(rawKey.toLowerCase(Locale.US))) continue;
            String key = cleanKey(rawKey);
            String val = cleanValue(part.substring(eq + 1).trim());
            if (!key.isEmpty()) out.put(key, val);
        }
    }

    private static boolean isDouyinDomain(String domain) {
        String d = domain.startsWith(".") ? domain.substring(1) : domain;
        return "douyin.com".equals(d) || d.endsWith(".douyin.com");
    }

    private static String cleanKey(String key) {
        if (key == null) return "";
        StringBuilder sb = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == ';' || c == ':' || c == '=' || c == '"' || c == '\'') {
                return "";
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String cleanValue(String val) {
        if (val == null) return "";
        StringBuilder sb = new StringBuilder(val.length());
        for (int i = 0; i < val.length(); i++) {
            char c = val.charAt(i);
            // OkHttp 要求请求头值仅含可见 ASCII（0x20..0x7E），过滤控制字符、分号及非 ASCII 字符
            if (c < 0x20 || c >= 0x7F || c == ';') continue;
            sb.append(c);
        }
        return sb.toString().trim();
    }

    private static String optStr(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) return "";
        try {
            return el.getAsString();
        } catch (Exception e) {
            return "";
        }
    }
}
