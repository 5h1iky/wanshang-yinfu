package com.danikula.videocache;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** 本地视频代理安全边界单元测试：SSRF 源地址校验与请求头长度上限。 */
public class ProxySecurityTest {

    @Test
    public void isAllowedSourceUrl_blocksCleartextUserinfoAndPrivateAddresses() {
        assertTrue(HttpUrlSource.isAllowedSourceUrl("https://v26-web.douyinvod.com/video/tos/a.mp4"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("http://v26-web.douyinvod.com/video/tos/a.mp4"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://user@v26-web.douyinvod.com/a.mp4"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://127.0.0.1/secret"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://192.168.1.1/admin"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://10.0.0.1/internal"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://169.254.169.254/latest/meta-data/"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("https://localhost/test"));
        assertFalse(HttpUrlSource.isAllowedSourceUrl("file:///etc/passwd"));
    }

    @Test
    public void getRequest_rejectsOversizedHeaders() {
        StringBuilder sb = new StringBuilder("GET /tok/url HTTP/1.1\r\n");
        for (int i = 0; i < 80; i++) {
            sb.append("X-Pad-").append(i).append(": value\r\n");
        }
        sb.append("\r\n");
        try {
            GetRequest.read(new ByteArrayInputStream(sb.toString().getBytes(StandardCharsets.UTF_8)));
            fail("超过请求头行数上限应抛 IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("limit"));
        }
    }
}
