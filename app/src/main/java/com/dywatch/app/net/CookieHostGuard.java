package com.dywatch.app.net;

import com.dywatch.app.web.WebOriginPolicy;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

/**
 * OkHttp 出站 Cookie 域名守卫（网络拦截器）。
 *
 * OkHttp 重定向时会原样复制手工注入的请求头，包括 Cookie。
 * 本拦截器在每一跳校验目标主机，仅对受信任第一方域名保留 Cookie，站外重定向自动剥离。
 */
public final class CookieHostGuard implements Interceptor {

    private final String[] allowed;
    private final boolean requireHttps;

    public CookieHostGuard() {
        this.allowed = null;
        this.requireHttps = true;
    }

    /** 仅供单测注入自定义白名单（本地回环模拟 HTTP 跳转场景） */
    CookieHostGuard(String[] allowed) {
        this(allowed, false);
    }

    /** 仅供单测同时校验自定义白名单与 HTTPS 约束 */
    CookieHostGuard(String[] allowed, boolean requireHttps) {
        this.allowed = allowed;
        this.requireHttps = requireHttps;
    }

    @Override
    public Response intercept(Chain chain) throws java.io.IOException {
        Request req = chain.request();
        if (req.header("Cookie") != null) {
            boolean schemeOk = !requireHttps || req.isHttps();
            String host = req.url().host();
            boolean hostOk = (allowed == null)
                    ? WebOriginPolicy.isTrustedCookieHost(host)
                    : WebOriginPolicy.matchesHost(host, allowed);
            if (!schemeOk || !hostOk) {
                req = req.newBuilder().removeHeader("Cookie").build();
            }
        }
        return chain.proceed(req);
    }

    /** 判断主机是否属于受信任第一方域名 */
    public static boolean isAllowedHost(String host) {
        return WebOriginPolicy.isTrustedCookieHost(host);
    }

    static boolean matches(String host, String[] suffixes) {
        return WebOriginPolicy.matchesHost(host, suffixes);
    }

    /** 判断 URL 对应主机是否允许携带会话 Cookie */
    public static boolean isAllowedUrl(String url) {
        return WebOriginPolicy.isTrustedCookieUrl(url);
    }
}
