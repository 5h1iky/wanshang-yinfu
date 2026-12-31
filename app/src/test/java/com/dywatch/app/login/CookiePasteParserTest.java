package com.dywatch.app.login;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CookiePasteParserTest {

    @Test
    public void parsesPlainCookieHeaderAndPrefix() {
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(
                "Cookie: ttwid=abc123; sessionid=sess_999; sid_tt=sid_1 ");
        assertTrue(r.ok);
        assertEquals(3, r.keyCount);
        assertTrue(r.hasSessionId);
        assertEquals("ttwid=abc123; sessionid=sess_999; sid_tt=sid_1", r.cookieHeader);
    }

    @Test
    public void extractsCookieLineFromRawHttpRequestHeaders() {
        String raw = "GET /aweme/v1/web/user/profile/self/ HTTP/1.1\r\n"
                + "Host: www.douyin.com\r\n"
                + "User-Agent: Mozilla/5.0\r\n"
                + "cookie: ttwid=t1; sessionid=s2; passport_csrf_token=p3\r\n"
                + "Referer: https://www.douyin.com/\r\n";
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(raw);
        assertTrue(r.ok);
        assertEquals(3, r.keyCount);
        assertEquals("ttwid=t1; sessionid=s2; passport_csrf_token=p3", r.cookieHeader);
    }

    @Test
    public void parsesCookieEditorJsonArrayAndFiltersNonDouyinDomains() {
        String json = "["
                + "{\"name\":\"sessionid\",\"value\":\"s_ok\",\"domain\":\".douyin.com\"},"
                + "{\"name\":\"ttwid\",\"value\":\"t_ok\",\"domain\":\"www.douyin.com\"},"
                + "{\"name\":\"other\",\"value\":\"ignored\",\"domain\":\".example.com\"}"
                + "]";
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(json);
        assertTrue(r.ok);
        assertEquals(2, r.keyCount);
        assertEquals("sessionid=s_ok; ttwid=t_ok", r.cookieHeader);
    }

    @Test
    public void parsesJsonObjectAndStripsControlChars() {
        String json = "{\"sessionid\":\"abc\\r\\nInjected:1\",\"ttwid\":\"t1\"}";
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(json);
        assertTrue(r.ok);
        assertFalse(r.cookieHeader.contains("\r"));
        assertFalse(r.cookieHeader.contains("\n"));
        assertTrue(r.cookieHeader.contains("sessionid=abcInjected:1"));
    }

    @Test
    public void skipsSetCookieMetadataAttributes() {
        String raw = "Set-Cookie: sessionid=s1; Path=/; Domain=.douyin.com; HttpOnly; Secure\n"
                + "Set-Cookie: ttwid=t2; Max-Age=3600; SameSite=None";
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(raw);
        assertTrue(r.ok);
        assertEquals(2, r.keyCount);
        assertEquals("sessionid=s1; ttwid=t2", r.cookieHeader);
    }

    @Test
    public void rejectsMissingSessionIdOrEmptyInput() {
        CookiePasteParser.ParseResult empty = CookiePasteParser.parse("   ");
        assertFalse(empty.ok);
        assertFalse(empty.errorMessage.isEmpty());

        CookiePasteParser.ParseResult noSid = CookiePasteParser.parse("ttwid=abc; msToken=xyz");
        assertFalse(noSid.ok);
        assertFalse(noSid.hasSessionId);
        assertTrue(noSid.errorMessage.contains("sessionid"));
    }

    @Test
    public void rejectsOversizedInputAndStripsNonAsciiValues() {
        StringBuilder huge = new StringBuilder("sessionid=ok; pad=");
        for (int i = 0; i < CookiePasteParser.MAX_RAW_LENGTH + 64; i++) huge.append('a');
        CookiePasteParser.ParseResult over = CookiePasteParser.parse(huge.toString());
        assertFalse(over.ok);

        CookiePasteParser.ParseResult nonAscii = CookiePasteParser.parse("sessionid=abc中文123; ttwid=t\u007f9");
        assertTrue(nonAscii.ok);
        assertEquals("sessionid=abc123; ttwid=t9", nonAscii.cookieHeader);
    }

    @Test
    public void parsesMultipleHttp2CookieHeaderLines() {
        String raw = "Host: www.douyin.com\n"
                + "cookie: ttwid=t1; msToken=m1\n"
                + "cookie: sessionid=s999; odin_tt=o1\n";
        CookiePasteParser.ParseResult r = CookiePasteParser.parse(raw);
        assertTrue(r.ok);
        assertTrue(r.hasSessionId);
        assertEquals(4, r.keyCount);
        assertTrue(r.cookieHeader.contains("sessionid=s999"));
        assertTrue(r.cookieHeader.contains("ttwid=t1"));
    }
}
