package com.dywatch.app.web;

import java.net.URI;
import java.util.Locale;

/**
 * 受信任域名与导航安全策略（单一真源）。
 *
 * 供 OkHttp 出站 Cookie 守卫、全部 WebView 导航白名单及 GeckoView 导航拦截共用。
 */
public final class WebOriginPolicy {

    /** 受信任的第一方域名后缀（主站、登录 SSO 与同族接口/风控域） */
    private static final String[] TRUSTED_HOSTS = {
            "douyin.com",
            "snssdk.com",
            "bytedance.com",
            "amemv.com",
            "ixigua.com",
    };

    private WebOriginPolicy() {}

    /** 判断主机名是否属于受信任第一方域名（整段后缀匹配，不区分大小写） */
    public static boolean isTrustedHost(String host) {
        return matchesHost(host, TRUSTED_HOSTS);
    }

    /** 使用指定后缀表判断主机名是否合法 */
    public static boolean matchesHost(String host, String[] suffixes) {
        if (host == null || host.isEmpty() || suffixes == null) return false;
        String h = host.toLowerCase(Locale.US);
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (c <= 0x20 || c == '@' || c == '/' || c == '\\') return false;
        }
        for (String suffix : suffixes) {
            if (suffix == null || suffix.isEmpty()) continue;
            String s = suffix.toLowerCase(Locale.US);
            if (h.equals(s) || h.endsWith("." + s)) return true;
        }
        return false;
    }

    /**
     * 主框架导航白名单校验：仅允许无 userinfo 的 https 受信任域名。
     *
     * 显式拒绝 http/file/content/javascript/data/intent 等协议及 userinfo 伪装。
     */
    public static boolean isAllowedMainFrameUrl(String url) {
        ParsedOrigin origin = parseOrigin(url);
        if (origin == null) return false;
        if (!"https".equals(origin.scheme)) return false;
        if (origin.hasUserInfo) return false;
        return isTrustedHost(origin.host);
    }

    /** 判断是否为受信任的空白清理地址（仅用于销毁/重置 WebView） */
    public static boolean isAboutBlank(String url) {
        return url != null && "about:blank".equalsIgnoreCase(url.trim());
    }

    /** 供 Cookie 守卫校验 URL 对应的主机是否受信任 */
    public static boolean isTrustedCookieUrl(String url) {
        ParsedOrigin origin = parseOrigin(url);
        if (origin == null || origin.hasUserInfo) return false;
        if (!"https".equals(origin.scheme) && !"http".equals(origin.scheme)) return false;
        return isTrustedHost(origin.host);
    }

    /** 提取小写主机名用于脱敏日志（绝不返回路径或查询参数） */
    public static String safeHost(String url) {
        ParsedOrigin origin = parseOrigin(url);
        return origin == null ? "" : origin.host;
    }

    private static ParsedOrigin parseOrigin(String url) {
        if (url == null) return null;
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) < 0x20) return null;
        }
        int schemeEnd = trimmed.indexOf("://");
        if (schemeEnd <= 0) return null;
        String scheme = trimmed.substring(0, schemeEnd).toLowerCase(Locale.US);
        int authStart = schemeEnd + 3;
        int authEnd = trimmed.length();
        for (int i = authStart; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '/' || c == '?' || c == '#' || c == '\\') {
                authEnd = i;
                break;
            }
        }
        if (authEnd <= authStart) return null;
        String authority = trimmed.substring(authStart, authEnd);
        boolean hasUserInfo = authority.indexOf('@') >= 0;
        try {
            URI uri = new URI(scheme + "://" + authority);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;
            if (uri.getRawUserInfo() != null) hasUserInfo = true;
            return new ParsedOrigin(scheme, host.toLowerCase(Locale.US), hasUserInfo);
        } catch (Exception e) {
            return null;
        }
    }

    private static final class ParsedOrigin {
        final String scheme;
        final String host;
        final boolean hasUserInfo;

        ParsedOrigin(String scheme, String host, boolean hasUserInfo) {
            this.scheme = scheme;
            this.host = host;
            this.hasUserInfo = hasUserInfo;
        }
    }
}
