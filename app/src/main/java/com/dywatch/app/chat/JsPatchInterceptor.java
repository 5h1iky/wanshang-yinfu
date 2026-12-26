package com.dywatch.app.chat;

import android.content.Context;
import android.os.Build;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 旧版系统 WebView（Chromium &lt; 92）私信微前端 JS 语法兼容拦截器。
 *
 * 仅在检测到系统 WebView 内核过旧时启用，对 `/pcim/static/js/*.js` 执行词法改写并落盘缓存。
 */
final class JsPatchInterceptor {

    private static final String TAG = "engine";
    private static final long PATCH_CACHE_MAX_BYTES = 24L * 1024 * 1024;

    private final boolean mEnabled;
    private final JsPatchCache mCache;
    private volatile boolean mApplied;

    JsPatchInterceptor(Context ctx) {
        boolean enabled = false;
        JsPatchCache cache = null;
        try {
            String version = null;
            if (Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo pi = WebView.getCurrentWebViewPackage();
                if (pi != null) version = pi.versionName;
            }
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
        return url != null && url.contains("/pcim/static/js/") && url.endsWith(".js");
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
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", DouyinApi.UA);
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(20_000);
            if (conn.getResponseCode() != 200) return null;
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String tail(String url) {
        if (url == null) return "";
        int i = url.lastIndexOf('/');
        return i >= 0 ? url.substring(i + 1) : url;
    }
}
