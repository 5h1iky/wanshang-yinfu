package com.dywatch.app.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dywatch.app.chat.api.ImCreds;
import com.dywatch.app.chat.api.ImSend;

import org.junit.Test;

public class DouyinDiggTest {

    @Test
    public void parseDiggResponse_usesStatusCodeNotIsDigg() {
        // 服务端取消点赞时 is_digg 常为 1（操作前状态），必须只看 status_code == 0。
        DouyinApi.DiggResult ok = DouyinApi.parseDiggResponse(
                200, "{\"status_code\":0,\"is_digg\":1}", "");
        assertTrue(ok.ok);
        assertEquals(0, ok.statusCode);

        DouyinApi.DiggResult fail = DouyinApi.parseDiggResponse(
                200, "{\"status_code\":8,\"status_msg\":\"login required\"}", "");
        assertFalse(fail.ok);
        assertEquals(8, fail.statusCode);

        DouyinApi.DiggResult risk = DouyinApi.parseDiggResponse(
                200, "{\"status_code\":0}", "KICK");
        assertFalse(risk.ok);
        assertEquals("KICK", risk.decision);

        DouyinApi.DiggResult html = DouyinApi.parseDiggResponse(
                403, "<html>Forbidden</html>", "");
        assertFalse(html.ok);
    }

    @Test
    public void md5Hex_andReadonlyGuardHeadersSafety() {
        assertEquals("e10adc3949ba59abbe56e057f20f883e", DouyinApi.md5Hex("123456"));
        assertEquals("", DouyinApi.md5Hex(""));
        assertTrue(ImSend.buildReadonlyGuardHeaders(null).isEmpty());
        assertTrue(ImSend.buildReadonlyGuardHeaders(new ImCreds()).isEmpty());
    }

    @Test
    public void buildDiggQuery_appendsUidAfterABogus() {
        String base = DouyinApi.buildDiggBaseQuery("verify_x", "test_uifid", "ms_1");
        assertFalse("uid 不应参与 a_bogus 计算", base.contains("uid="));
        assertTrue(base.contains("uifid=test_uifid"));
        assertTrue(base.contains("verifyFp=verify_x"));
        String q = DouyinApi.appendDiggSignature(base, "ABOGUS_STUB", "abc123");
        assertTrue(q.endsWith("&a_bogus=ABOGUS_STUB&uid=abc123"));
    }
}
