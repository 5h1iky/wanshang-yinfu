package com.dywatch.app.web;

import android.annotation.SuppressLint;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.dywatch.app.util.AppLog;

/**
 * 全站 WebView 统一安全基线配置与安全销毁工具。
 */
public final class WebViewBaseline {

    private WebViewBaseline() {}

    /**
     * 对 WebView 应用统一最小权限设置：
     * 关闭文件/内容访问、跨源文件访问、地理定位、弹窗与混合内容，
     * 仅保留抖音网页运行必需的 JS 与 DOM 存储。
     */
    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    public static void hardenSettings(WebSettings settings) {
        if (settings == null) return;
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setGeolocationEnabled(false);
        settings.setSavePassword(false);
        settings.setSaveFormData(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    }

    /** 统一安全销毁 WebView：停加载、摘桥接口、重置客户端并释放内核资源 */
    public static void safeDestroy(WebView view, String tag, String... bridgeNames) {
        if (view == null) return;
        try {
            view.stopLoading();
            view.setWebViewClient(new WebViewClient());
            if (bridgeNames != null) {
                for (String name : bridgeNames) {
                    if (name != null && !name.isEmpty()) {
                        view.removeJavascriptInterface(name);
                    }
                }
            }
            view.loadUrl("about:blank");
            view.destroy();
        } catch (Throwable t) {
            AppLog.i(tag == null ? "web" : tag, "销毁 WebView 失败: " + t.getClass().getSimpleName());
        }
    }
}
