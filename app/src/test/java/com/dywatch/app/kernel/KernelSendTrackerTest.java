package com.dywatch.app.kernel;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * {@link KernelSendTracker} 单测：验证内核发送回调的单飞 reqId 匹配、迟到事件忽略、超时与清理，
 * 以及审计 H3 日志脱敏函数。
 */
public class KernelSendTrackerTest {

    @Test
    public void completeMatchesCurrentReqIdOnce() {
        KernelSendTracker t = new KernelSendTracker();
        AtomicInteger calls = new AtomicInteger();
        String id = t.begin("你好", (ok, detail, text) -> calls.incrementAndGet());
        assertTrue(t.isInFlight());
        assertEquals(id, t.currentReqId());

        KernelSendTracker.Delivery d = t.complete(id, true, "已发送");
        assertNotNull(d);
        assertTrue(d.ok);
        assertEquals("已发送", d.detail);
        assertEquals("你好", d.text);
        assertFalse(t.isInFlight());

        // 重复回包必须被丢弃
        assertNull(t.complete(id, true, "重复"));
        d.callback.onResult(d.ok, d.detail, d.text);
        assertEquals(1, calls.get());
    }

    @Test
    public void staleReqIdDoesNotAffectNewSend() {
        KernelSendTracker t = new KernelSendTracker();
        String id1 = t.begin("第一条", (ok, detail, text) -> {});
        String id2 = t.begin("第二条", (ok, detail, text) -> {});
        assertNotEquals(id1, id2);

        // 旧 reqId 迟到回报或超时都不得影响第二条
        assertNull(t.complete(id1, false, "迟到失败"));
        assertNull(t.timeout(id1, "迟到超时"));
        assertTrue(t.isInFlight());
        assertEquals(id2, t.currentReqId());

        KernelSendTracker.Delivery d2 = t.complete(id2, true, "已发送");
        assertNotNull(d2);
        assertEquals("第二条", d2.text);
        assertFalse(t.isInFlight());
    }

    @Test
    public void timeoutAndClearPreventLateDelivery() {
        KernelSendTracker t = new KernelSendTracker();
        String id = t.begin("测试", (ok, detail, text) -> {});

        KernelSendTracker.Delivery td = t.timeout(id, "超时");
        assertNotNull(td);
        assertFalse(td.ok);
        assertEquals("超时", td.detail);
        assertEquals("测试", td.text);
        assertNull(t.complete(id, true, "超时后才到"));

        String id2 = t.begin("另一条", (ok, detail, text) -> {});
        t.clear();
        assertFalse(t.isInFlight());
        assertNull(t.complete(id2, true, "销毁后到达"));
    }

    @Test
    public void emptyOrUnknownReqIdIgnored() {
        KernelSendTracker t = new KernelSendTracker();
        t.begin("消息", (ok, detail, text) -> {});
        assertNull(t.complete(null, false, "空"));
        assertNull(t.complete("", false, "空"));
        assertNull(t.complete("ks999", false, "未知"));
        assertTrue(t.isInFlight());
    }

    @Test
    public void sanitizeUrlStripsQueryAndFragment() {
        assertEquals("https://www.douyin.com/chat",
                KernelSendTracker.sanitizeUrl("https://www.douyin.com/chat?token=secret#top"));
        assertEquals("https://www.douyin.com/video/123",
                KernelSendTracker.sanitizeUrl("https://www.douyin.com/video/123#anchor?x=1"));
        assertEquals("https://www.douyin.com/",
                KernelSendTracker.sanitizeUrl("https://www.douyin.com/"));
        assertEquals("", KernelSendTracker.sanitizeUrl(null));
    }

    @Test
    public void classifyResponseHeadNeverLeaksArbitraryText() {
        assertEquals("未登录", KernelSendTracker.classifyResponseHead("{\"status_msg\":\"用户未登录\"}"));
        assertEquals("blocked", KernelSendTracker.classifyResponseHead("blocked by argus"));
        assertEquals("网络错误", KernelSendTracker.classifyResponseHead("TypeError: NetworkError"));
        assertEquals("ok", KernelSendTracker.classifyResponseHead("{\"status_code\":0,\"user\":\"secret\"}"));
        assertEquals("other", KernelSendTracker.classifyResponseHead("包含用户昵称与私信正文的任意响应内容"));
        assertEquals("", KernelSendTracker.classifyResponseHead(""));
    }
}
