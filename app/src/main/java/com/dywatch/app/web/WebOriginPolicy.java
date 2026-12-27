package com.dywatch.app.web;

import java.net.URI;
import java.util.Locale;

/**
 * 域名与导航安全策略（按安全边界分级管理）。
 *
 * 将三个不同信任等级的域名口径显式拆分，避免最小权限边界被放宽：
 * 1. {@link #COOKIE_HOSTS}：OkHttp 出站 Cookie 守卫白名单（含同族接口与视频域）；
 * 2. {@link #NAV_HOSTS}：WebView / GeckoView 主框架导航白名单（允许登录与风控验证跳转）；
 * 3. {@link #BRIDGE_HOSTS}：JS 桥默认注入白名单（仅主站与登录域，拒绝向验证/第三方子域注入桥脚本）。
 */
public final class WebOriginPolicy {

    /** 边界 1：OkHttp 出站 Cookie 允许携带的第一方域名后缀 */
    private static final String[] COOKIE_HOSTS = {
            "douyin.com",
            "snssdk.com",
            "bytedance.com",
            "amemv.com",
            "ixigua.com",
    };

    /** 边界 2：WebView / GeckoView 主框架允许导航的第一方域名后缀 */
    private static final String[] NAV_HOSTS = {
            "douyin.com",
            "snssdk.com",
            "bytedance.com",
            "amemv.com",
    };

    /** 边界 3：允许向主框架页面注入 JS 桥的默认最小域名后缀 */
    private static final String[] BRIDGE_HOSTS = {
            "douyin.com",
    };

    /** 边界 4：受信任第一方静态 JS 资源域名后缀（用于旧内核语法补丁拦截） */
    private static final String[] STATIC_JS_HOSTS = {
            "douyin.com",
            "douyinstatic.com",
            "bytescm.com",
            "bytegoofy.com",
            "ibytedtos.com",
            "bytedance.com",
            "snssdk.com",
    };

    /** 边界 5：受信任第一方图片与贴纸 CDN 域名后缀（用于相册保存与私信媒体过滤） */
    private static final String[] IMAGE_CDN_HOSTS = {
            "douyinpic.com",
            "byteimg.com",
            "ibytedtos.com",
            "douyinstatic.com",
            "bytescm.com",
            "bytegoofy.com",
            "pstatp.com",
            "toutiaoimg.com",
            "bytedance.com",
            "douyin.com",
            "snssdk.com",
            "amemv.com",
            "ixigua.com",
    };

    private WebOriginPolicy() {}

    /** 判断主机名是否属于出站 Cookie 白名单（整段后缀匹配，不区分大小写） */
    public static boolean isTrustedCookieHost(String host) {
        return matchesHost(host, COOKIE_HOSTS);
    }

    /** 兼容入口：等同于 {@link #isTrustedCookieHost(String)} */
    public static boolean isTrustedHost(String host) {
        return isTrustedCookieHost(host);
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
     * 主框架导航白名单校验：仅允许无 userinfo 的 https 导航域名（{@link #NAV_HOSTS}）。
     *
     * 显式拒绝 http/file/content/javascript/data/intent 等协议、userinfo 伪装以及非导航域。
     */
    public static boolean isAllowedMainFrameUrl(String url) {
        return isAllowedHttpsUrl(url, NAV_HOSTS);
    }

    /** 默认桥脚本注入白名单校验：仅允许无 userinfo 的 https 主站域（{@link #BRIDGE_HOSTS}） */
    public static boolean isAllowedBridgeUrl(String url) {
        return isAllowedHttpsUrl(url, BRIDGE_HOSTS);
    }

    /**
     * 自定义桥脚本注入白名单校验（按需进一步收敛到更窄的主机集，如仅 www.douyin.com）。
     * 自定义主机集仍必须是 {@link #NAV_HOSTS} 的子集，防止意外放宽。
     */
    public static boolean isAllowedBridgeUrl(String url, String[] customHosts) {
        if (customHosts == null || customHosts.length == 0) {
            return isAllowedBridgeUrl(url);
        }
        return isAllowedHttpsUrl(url, NAV_HOSTS) && isAllowedHttpsUrl(url, customHosts);
    }

    /** 判断是否为受信任的空白清理地址（仅用于销毁/重置 WebView） */
    public static boolean isAboutBlank(String url) {
        return url != null && "about:blank".equalsIgnoreCase(url.trim());
    }

    /** 供 Cookie 守卫校验 URL 对应的主机是否属于受信任 HTTPS 域（{@link #COOKIE_HOSTS}） */
    public static boolean isTrustedCookieUrl(String url) {
        return isAllowedHttpsUrl(url, COOKIE_HOSTS);
    }

    /** 校验静态脚本 URL 是否为无 userinfo 的受信任 HTTPS 字节/抖音静态资源域 */
    public static boolean isTrustedStaticJsUrl(String url) {
        return isAllowedHttpsUrl(url, STATIC_JS_HOSTS);
    }

    /** 校验图片/贴纸 URL 是否为无 userinfo 的受信任 HTTPS 字节/抖音图床域 */
    public static boolean isTrustedImageUrl(String url) {
        return isAllowedHttpsUrl(url, IMAGE_CDN_HOSTS);
    }

    /** 判断主机名是否属于受信任第一方图片 CDN 域 */
    public static boolean isTrustedImageHost(String host) {
        return matchesHost(host, IMAGE_CDN_HOSTS);
    }

    /** 提取小写主机名用于脱敏日志（绝不返回路径或查询参数） */
    public static String safeHost(String url) {
        ParsedOrigin origin = parseOrigin(url);
        return origin == null ? "" : origin.host;
    }

    private static boolean isAllowedHttpsUrl(String url, String[] suffixes) {
        ParsedOrigin origin = parseOrigin(url);
        if (origin == null) return false;
        if (!"https".equals(origin.scheme)) return false;
        if (origin.hasUserInfo) return false;
        return matchesHost(origin.host, suffixes);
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
