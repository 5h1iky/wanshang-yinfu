package com.dywatch.app.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WebOriginPolicyTest {

    @Test
    public void navigationAllowlistCoversFirstPartyNavHostsOnly() {
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://www.douyin.com/chat"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://SSO.DOUYIN.COM/get_qrcode/?a=1&b=中文"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://verify.snssdk.com/captcha"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://rmc.bytedance.com/check"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://aweme.amemv.com/path"));
        // ixigua.com 仅保留在出站 Cookie 域，不允许作为 WebView 主框架导航或桥注入域
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://www.ixigua.com/"));
    }

    @Test
    public void cookieAllowlistIsWiderThanNavigationAllowlist() {
        assertTrue(WebOriginPolicy.isTrustedCookieHost("www.douyin.com"));
        assertTrue(WebOriginPolicy.isTrustedCookieHost("www.ixigua.com"));
        assertTrue(WebOriginPolicy.isTrustedCookieUrl("https://www.ixigua.com/video/1"));
        assertFalse(WebOriginPolicy.isTrustedCookieHost("evil-ixigua.com"));
    }

    @Test
    public void bridgeInjectionAllowlistIsStrictlyMinimal() {
        assertTrue(WebOriginPolicy.isAllowedBridgeUrl("https://www.douyin.com/"));
        assertTrue(WebOriginPolicy.isAllowedBridgeUrl("https://sso.douyin.com/get_qrcode/"));
        // 允许导航的验证域与非主站域不得注入 JS 桥
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://verify.snssdk.com/captcha"));
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://rmc.bytedance.com/check"));
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://aweme.amemv.com/path"));
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://www.ixigua.com/"));

        // 自定义更窄范围（如凭证提取仅允许 www.douyin.com）
        String[] credOnly = new String[]{"www.douyin.com"};
        assertTrue(WebOriginPolicy.isAllowedBridgeUrl("https://www.douyin.com/", credOnly));
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://sso.douyin.com/", credOnly));
        // 自定义列表不可突破导航总白名单
        assertFalse(WebOriginPolicy.isAllowedBridgeUrl("https://evil.com/", new String[]{"evil.com"}));
    }

    @Test
    public void unsafeSchemesRejected() {
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("http://www.douyin.com/chat"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("javascript:alert(1)"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("file:///etc/hosts"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("content://com.dywatch.app/x"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("data:text/html,<h1>x</h1>"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("intent://www.douyin.com/#Intent;end"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("about:blank"));
    }

    @Test
    public void spoofedHostsAndUserInfoRejected() {
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://evil-douyin.com/chat"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://douyin.com.evil.net/chat"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://www.douyin.com@evil.com/chat"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://user@www.douyin.com/chat"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://evil.com/?next=https://www.douyin.com"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl("https://evil.com\\@www.douyin.com"));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl(""));
        assertFalse(WebOriginPolicy.isAllowedMainFrameUrl(null));
    }

    @Test
    public void safeHostStripsPathAndQuery() {
        assertEquals("www.douyin.com",
                WebOriginPolicy.safeHost("https://WWW.DOUYIN.COM/search/secret?keyword=private"));
        assertEquals("", WebOriginPolicy.safeHost("javascript:alert(1)"));
        assertEquals("", WebOriginPolicy.safeHost(null));
    }

    @Test
    public void aboutBlankRecognizedSeparately() {
        assertTrue(WebOriginPolicy.isAboutBlank("about:blank"));
        assertTrue(WebOriginPolicy.isAboutBlank("  ABOUT:BLANK "));
        assertFalse(WebOriginPolicy.isAboutBlank("about:blank?x=1"));
    }

    @Test
    public void trustedStaticJsAndImagePoliciesEnforceHttpsAndAllowlist() {
        assertFalse(WebOriginPolicy.isTrustedCookieUrl("http://www.douyin.com/x"));
        assertTrue(WebOriginPolicy.isTrustedStaticJsUrl("https://lf3-cdn-tos.bytegoofy.com/pcim/static/js/a.js"));
        assertFalse(WebOriginPolicy.isTrustedStaticJsUrl("http://lf3-cdn-tos.bytegoofy.com/pcim/static/js/a.js"));
        assertFalse(WebOriginPolicy.isTrustedStaticJsUrl("https://evil.com/pcim/static/js/a.js"));

        assertTrue(WebOriginPolicy.isTrustedImageUrl("https://p3-sign.douyinpic.com/img.jpeg"));
        assertFalse(WebOriginPolicy.isTrustedImageUrl("http://p3-sign.douyinpic.com/img.jpeg"));
        assertFalse(WebOriginPolicy.isTrustedImageUrl("https://evil.com/img.jpeg"));
        assertFalse(WebOriginPolicy.isTrustedImageUrl("https://user@p3-sign.douyinpic.com/img.jpeg"));
    }
}
