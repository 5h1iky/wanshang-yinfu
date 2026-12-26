package com.dywatch.app.login;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 验证回写 Cookie 时自动补全 Domain=.douyin.com 与 Path=/，保证子域共享会话。 */
public class LoginManagerCookieTest {

    @Test
    public void 裸键值对会补上域与路径() {
        String out = LoginManager.withDouyinDomain("sessionid=abc123");
        assertTrue(out, out.startsWith("sessionid=abc123"));
        assertTrue("要带域 " + out, out.contains("Domain=.douyin.com"));
        assertTrue("要带路径 " + out, out.contains("Path=/"));
    }

    @Test
    public void 已有域的不重复追加() {
        String out = LoginManager.withDouyinDomain("sessionid=abc; Domain=.douyin.com; Path=/");
        assertEquals(1, countOf(out.toLowerCase(), "domain="));
        assertEquals(1, countOf(out.toLowerCase(), "path="));
    }

    @Test
    public void 只缺路径时只补路径() {
        String out = LoginManager.withDouyinDomain("sid_guard=xyz; Domain=.douyin.com");
        assertEquals(1, countOf(out.toLowerCase(), "domain="));
        assertEquals(1, countOf(out.toLowerCase(), "path="));
        assertTrue(out.contains("sid_guard=xyz"));
    }

    @Test
    public void 大小写不敏感_不会重复追加() {
        String out = LoginManager.withDouyinDomain("a=1; domain=.douyin.com; PATH=/");
        assertEquals(1, countOf(out.toLowerCase(), "domain="));
        assertEquals(1, countOf(out.toLowerCase(), "path="));
    }

    @Test
    public void 空值与null原样返回() {
        assertEquals("", LoginManager.withDouyinDomain(""));
        assertNull(LoginManager.withDouyinDomain(null));
    }

    @Test
    public void 值原样保留_不被改动() {
        String out = LoginManager.withDouyinDomain("sid_ucp_v1=AAHKZ8");
        assertTrue("原值要完整保留：" + out, out.startsWith("sid_ucp_v1=AAHKZ8"));
        assertTrue(out.contains("Domain=.douyin.com"));
    }

    private static int countOf(String s, String needle) {
        int n = 0, i = 0;
        while ((i = s.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }
}
