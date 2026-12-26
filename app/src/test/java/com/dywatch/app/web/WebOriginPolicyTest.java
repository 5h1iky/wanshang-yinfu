package com.dywatch.app.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WebOriginPolicyTest {

    @Test
    public void trustedHttpsUrlsAllowed() {
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://www.douyin.com/chat"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://SSO.DOUYIN.COM/get_qrcode/?a=1&b=中文"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://verify.snssdk.com/captcha"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://rmc.bytedance.com/check"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://aweme.amemv.com/path"));
        assertTrue(WebOriginPolicy.isAllowedMainFrameUrl("https://www.ixigua.com/"));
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
}
