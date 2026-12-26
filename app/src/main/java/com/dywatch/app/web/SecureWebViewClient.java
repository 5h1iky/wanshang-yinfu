package com.dywatch.app.web;

import android.annotation.TargetApi;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.dywatch.app.util.AppLog;

/**
 * 全站 WebView 统一安全客户端基类。
 *
 * 强制约束：
 * 1. API 21+ 与 API 24+ 双重载均按导航白名单拦截非受信任主框架跳转；
 * 2. 仅当页面同时通过导航白名单与更窄的桥注入白名单时才回调 {@link #onTrustedPageFinished(WebView, String)}，
 *    允许访问风控验证页的同时拒绝向非主站域名注入桥脚本；
 * 3. 统一兜底 {@link #onRenderProcessGone(WebView, RenderProcessGoneDetail)}，防止低内存回收直接拉崩宿主进程。
 */
public abstract class SecureWebViewClient extends WebViewClient {

    private final String mLogTag;
    private final String[] mBridgeHosts;

    protected SecureWebViewClient(String logTag) {
        this(logTag, null);
    }

    /** 可选传入比默认桥白名单更窄的主机列表（例如仅允许 www.douyin.com） */
    protected SecureWebViewClient(String logTag, String[] bridgeHosts) {
        mLogTag = logTag == null ? "web" : logTag;
        mBridgeHosts = (bridgeHosts == null || bridgeHosts.length == 0)
                ? null : bridgeHosts.clone();
    }

    @TargetApi(24)
    @Override
    public final boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        if (request == null) return false;
        if (!request.isForMainFrame()) return false;
        String url = request.getUrl() == null ? null : request.getUrl().toString();
        return blockIfOutside(url);
    }

    @Override
    @SuppressWarnings("deprecation")
    public final boolean shouldOverrideUrlLoading(WebView view, String url) {
        return blockIfOutside(url);
    }

    private boolean blockIfOutside(String url) {
        if (WebOriginPolicy.isAllowedMainFrameUrl(url) || WebOriginPolicy.isAboutBlank(url)) {
            return false;
        }
        AppLog.i(mLogTag, "拦截非白名单导航 host=" + WebOriginPolicy.safeHost(url));
        return true;
    }

    @Override
    public final void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (WebOriginPolicy.isAboutBlank(url)) return;
        if (!WebOriginPolicy.isAllowedMainFrameUrl(url)) {
            AppLog.i(mLogTag, "非白名单页面跳过脚本注入 host=" + WebOriginPolicy.safeHost(url));
            onUntrustedPageFinished(view, url);
            return;
        }
        if (!WebOriginPolicy.isAllowedBridgeUrl(url, mBridgeHosts)) {
            AppLog.i(mLogTag, "非桥注入域跳过脚本注入 host=" + WebOriginPolicy.safeHost(url));
            onNonBridgePageFinished(view, url);
            return;
        }
        onTrustedPageFinished(view, url);
    }

    /** 主框架页面通过桥注入白名单校验后触发，子类在此执行桥注入或页面适配 */
    protected abstract void onTrustedPageFinished(WebView view, String url);

    /** 页面允许导航但不在桥注入白名单内时触发（例如风控验证页，默认忽略） */
    protected void onNonBridgePageFinished(WebView view, String url) {}

    /** 非白名单页面加载结束时的可选钩子（默认忽略） */
    protected void onUntrustedPageFinished(WebView view, String url) {}

    @TargetApi(26)
    @Override
    public final boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        boolean didCrash = detail != null && detail.didCrash();
        AppLog.i(mLogTag, "WebView 渲染进程已退出 didCrash=" + didCrash);
        return onWebRenderProcessGone(view, didCrash);
    }

    /** 子类可覆写以重置状态并提示用户；默认销毁失效 WebView 并接管避免进程闪退 */
    protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
        WebViewBaseline.safeDestroy(view, mLogTag);
        return true;
    }
}
