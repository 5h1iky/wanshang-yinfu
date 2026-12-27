package com.dywatch.app.chat;

import android.content.Context;
import android.os.Build;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.WebOriginPolicy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 旧版系统 WebView（Chromium &lt; 92）私信微前端 JS 语法兼容拦截器。
 *
 * 仅在检测到系统 WebView 内核过旧时启用，对受信任第一方 HTTPS 域的
 * `/pcim/static/js/*.js` 执行词法改写并原子落盘缓存。
 */
public final class JsPatchInterceptor {

    private static final String TAG = "engine";
    private static final long PATCH_CACHE_MAX_BYTES = 24L * 1024 * 1024;
    private static final int MAX_JS_BYTES = 10 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;

    private final boolean mEnabled;
    private final JsPatchCache mCache;
    private volatile boolean mApplied;

    JsPatchInterceptor(Context ctx) {
        boolean enabled = false;
        JsPatchCache cache = null;
        try {
            String version = detectWebViewVersion(ctx);
            LegacyKernel.Kernel k = LegacyKernel.from(version, "");
            if (k.known() && !k.supportsIm()) {
                enabled = true;
                cache = new JsPatchCache(new File(ctx.getCacheDir(), "js_patch"));
                int pruned = cache.pruneStale(PATCH_CACHE_MAX_BYTES);
                AppLog.i(TAG, "检测到旧内核（Chromium " + k.major + " < "
                        + LegacyKernel.MIN_CHROME_FOR_IM + "），启用私信 JS 语法补丁"
                        + (pruned > 0 ? "（已清理过期缓存 " + pruned + " 个文件）" : ""));
            }
        } catch (Throwable t) {
            AppLog.i(TAG, "JS 补丁初始化失败，保持默认放行: " + t.getClass().getSimpleName());
        }
        mEnabled = enabled;
        mCache = cache;
    }

    /** 兼容 API 21–25：getCurrentWebViewPackage 不可用时从默认 UA 提取 Chrome 主版本号 */
    public static String detectWebViewVersion(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                android.content.pm.PackageInfo pi = WebView.getCurrentWebViewPackage();
                if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                    return pi.versionName;
                }
            } catch (Throwable ignored) {}
        }
        try {
            String ua = WebSettings.getDefaultUserAgent(ctx);
            return extractChromeVersionFromUa(ua);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String extractChromeVersionFromUa(String ua) {
        if (ua == null || ua.isEmpty()) return null;
        int idx = ua.indexOf("Chrome/");
        if (idx < 0) return null;
        int start = idx + "Chrome/".length();
        int end = start;
        while (end < ua.length()) {
            char c = ua.charAt(end);
            if ((c >= '0' && c <= '9') || c == '.') end++;
            else break;
        }
        return end > start ? ua.substring(start, end) : null;
    }

    /** 补丁是否已实际改写或命中缓存 */
    boolean isApplied() {
        return mApplied;
    }

    /** 拦截私信模块脚本并返回改写后的响应；不命中或失败时返回 null 交由系统加载 */
    WebResourceResponse intercept(WebResourceRequest req) {
        if (!mEnabled || req == null) return null;
        String url = req.getUrl() == null ? null : req.getUrl().toString();
        if (url == null || !isPatchTarget(url)) return null;
        try {
            String js = readPatched(url);
            if (js == null) return null;
            return new WebResourceResponse(
                    "application/javascript",
                    "UTF-8",
                    new ByteArrayInputStream(js.getBytes("UTF-8")));
        } catch (Throwable t) {
            AppLog.i(TAG, "JS 补丁处理失败，放行原始请求: " + t.getClass().getSimpleName());
            return null;
        }
    }

    static boolean isPatchTarget(String url) {
        if (url == null || !WebOriginPolicy.isTrustedStaticJsUrl(url)) return false;
        String clean = url;
        int q = clean.indexOf('?');
        if (q >= 0) clean = clean.substring(0, q);
        int h = clean.indexOf('#');
        if (h >= 0) clean = clean.substring(0, h);
        return clean.contains("/pcim/static/js/") && clean.endsWith(".js");
    }

    private String readPatched(String url) throws Exception {
        if (mCache != null) {
            String cached = mCache.load(url);
            if (cached != null) {
                AppLog.i(TAG, "JS 补丁命中缓存: " + tail(url));
                mApplied = true;
                return cached;
            }
        }
        String raw = download(url);
        if (raw == null || raw.isEmpty()) {
            AppLog.i(TAG, "JS 补丁下载为空: " + tail(url));
            return null;
        }
        JsSyntaxPatch.Result r = JsSyntaxPatch.patch(raw);
        if (r.changed) mApplied = true;
        AppLog.i(TAG, "JS 补丁改写 " + tail(url) + ": 私有 " + r.privateId
                + " / ??= " + r.logical + " / 类字段 " + r.classField);
        if (mCache != null) mCache.save(url, r.js);
        return r.js;
    }

    private static String download(String url) throws Exception {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!WebOriginPolicy.isTrustedStaticJsUrl(current)) return null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", DouyinApi.UA);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(20_000);
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER
                        || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return null;
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200) return null;
                try (InputStream is = conn.getInputStream()) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream(16 * 1024);
                    byte[] buf = new byte[8192];
                    int total = 0;
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_JS_BYTES) throw new IOException("JS 响应超限");
                        bos.write(buf, 0, n);
                    }
                    return new String(bos.toByteArray(), "UTF-8");
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private static String tail(String url) {
        if (url == null) return "";
        int i = url.lastIndexOf('/');
        return i >= 0 ? url.substring(i + 1) : url;
    }
}
