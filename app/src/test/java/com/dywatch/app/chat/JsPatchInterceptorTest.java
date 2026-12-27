package com.dywatch.app.chat;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** JsPatchInterceptor 目标域白名单与旧版 UA 版本提取单元测试。 */
public class JsPatchInterceptorTest {

    @Test
    public void isPatchTarget_onlyAllowsTrustedHttpsPcimScripts() {
        assertTrue(JsPatchInterceptor.isPatchTarget(
                "https://lf3-cdn-tos.bytegoofy.com/obj/goofy/ies/douyin_web/pcim/static/js/async/4187.js?v=1"));
        assertFalse(JsPatchInterceptor.isPatchTarget(
                "http://lf3-cdn-tos.bytegoofy.com/pcim/static/js/4187.js"));
        assertFalse(JsPatchInterceptor.isPatchTarget(
                "https://evil.example/pcim/static/js/4187.js"));
        assertFalse(JsPatchInterceptor.isPatchTarget(
                "https://lf3-cdn-tos.bytegoofy.com/pcim/static/js/4187.css"));
        assertFalse(JsPatchInterceptor.isPatchTarget(null));
    }

    @Test
    public void extractChromeVersionFromUa_parsesMajorAndBuild() {
        String ua = "Mozilla/5.0 (Linux; Android 5.1.1; NX541J) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Version/4.0 Chrome/83.0.4103.106 Mobile Safari/537.36";
        assertEquals("83.0.4103.106", JsPatchInterceptor.extractChromeVersionFromUa(ua));
        assertNull(JsPatchInterceptor.extractChromeVersionFromUa("Mozilla/5.0 AppleWebKit/537.36"));
        assertNull(JsPatchInterceptor.extractChromeVersionFromUa(null));
    }
}
