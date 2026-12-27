package com.dywatch.app.login;

import com.dywatch.app.web.BridgeToken;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LanCookieServerTest {

    private LanCookieServer mServer;

    @After
    public void tearDown() {
        if (mServer != null) {
            mServer.stop("test");
            mServer = null;
        }
    }

    @Test
    public void fullPairingLifecycle_validatesTokenErrorsAndAutoStopsOnSuccess() throws Exception {
        final String token = BridgeToken.generate();
        final AtomicBoolean pageOpened = new AtomicBoolean(false);
        final AtomicBoolean shouldPassVerify = new AtomicBoolean(false);
        final AtomicReference<String> verifiedCookie = new AtomicReference<>("");
        final AtomicInteger verifiedCount = new AtomicInteger(0);
        final CountDownLatch verifiedLatch = new CountDownLatch(1);
        final CountDownLatch stoppedLatch = new CountDownLatch(1);

        mServer = new LanCookieServer(
                InetAddress.getByName("127.0.0.1"),
                "127.0.0.1",
                token,
                new LanCookieServer.Listener() {
                    @Override public void onClientOpenedPage() { pageOpened.set(true); }
                    @Override public void onVerifying(int keyCount) {}
                    @Override public void onVerifyFailed(String errorMessage) {}
                    @Override public void onVerified(String cookieHeader, int keyCount) {
                        verifiedCookie.set(cookieHeader);
                        verifiedCount.set(keyCount);
                        verifiedLatch.countDown();
                    }
                    @Override public void onStopped(String reason) { stoppedLatch.countDown(); }
                },
                new LanCookieServer.CookieVerifier() {
                    @Override public LanCookieServer.VerifyOutcome verify(CookiePasteParser.ParseResult parsed) {
                        return shouldPassVerify.get()
                                ? LanCookieServer.VerifyOutcome.success()
                                : LanCookieServer.VerifyOutcome.failure("会话已过期");
                    }
                });
        mServer.start();
        String base = "http://127.0.0.1:" + mServer.getPort();

        // 缺失或错误令牌 -> 403
        HttpResp rNoTok = request("GET", base + "/", null, null);
        assertEquals(403, rNoTok.code);
        HttpResp rBadTok = request("GET", base + "/?t=wrong", null, null);
        assertEquals(403, rBadTok.code);

        // 合法令牌打开配对页 -> 200 HTML 且禁缓存、带 CSP
        HttpResp rPage = request("GET", base + "/?t=" + token, null, null);
        assertEquals(200, rPage.code);
        assertTrue(pageOpened.get());
        assertTrue(rPage.body.contains("发送到手表并验证"));
        assertEquals("no-store", rPage.cacheControl);
        assertTrue(rPage.csp != null && rPage.csp.contains("default-src 'none'"));

        // 未知路径 -> 404
        HttpResp r404 = request("GET", base + "/nope?t=" + token, null, null);
        assertEquals(404, r404.code);

        // POST /submit 仅带 query 参数而不带 X-Pair-Token 请求头 -> 403（防简单跨站表单 CSRF）
        HttpResp rQueryOnlyPost = request("POST", base + "/submit?t=" + token, null,
                "sessionid=csrf_attempt");
        assertEquals(403, rQueryOnlyPost.code);
        assertTrue(mServer.isRunning());

        // 缺少 sessionid -> 400 且服务保持存活
        HttpResp rMissingSid = request("POST", base + "/submit", token, "ttwid=abc");
        assertEquals(400, rMissingSid.code);
        assertTrue(mServer.isRunning());

        // 超大请求体 -> 413 且服务保持存活
        StringBuilder huge = new StringBuilder("sessionid=ok; x=");
        for (int i = 0; i < LanCookieServer.MAX_BODY_BYTES + 128; i++) huge.append('a');
        HttpResp rHuge = request("POST", base + "/submit", token, huge.toString());
        assertEquals(413, rHuge.code);
        assertTrue(mServer.isRunning());

        // 联网验真失败 -> 422 且允许修正重试
        HttpResp rFailVerify = request("POST", base + "/submit", token, "Cookie: sessionid=old; ttwid=1");
        assertEquals(422, rFailVerify.code);
        assertTrue(rFailVerify.body.contains("会话已过期"));
        assertTrue(mServer.isRunning());

        // 验真通过 -> 200 + 回调写入 + 自动关闭监听
        shouldPassVerify.set(true);
        HttpResp rOk = request("POST", base + "/submit", token, "Cookie: sessionid=valid123; ttwid=xyz");
        assertEquals(200, rOk.code);
        assertTrue(rOk.body.contains("\"ok\":true"));
        assertTrue(verifiedLatch.await(3, TimeUnit.SECONDS));
        assertEquals("sessionid=valid123; ttwid=xyz", verifiedCookie.get());
        assertEquals(2, verifiedCount.get());
        assertTrue(stoppedLatch.await(3, TimeUnit.SECONDS));
        assertFalse(mServer.isRunning());
    }

    private static HttpResp request(String method, String urlStr, String headerToken, String body)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(3000);
        if (headerToken != null) {
            conn.setRequestProperty("X-Pair-Token", headerToken);
        }
        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String respBody = readAll(in);
        String cc = conn.getHeaderField("Cache-Control");
        String csp = conn.getHeaderField("Content-Security-Policy");
        conn.disconnect();
        return new HttpResp(code, respBody, cc, csp);
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) >= 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static final class HttpResp {
        final int code;
        final String body;
        final String cacheControl;
        final String csp;

        HttpResp(int code, String body, String cacheControl, String csp) {
            this.code = code;
            this.body = body;
            this.cacheControl = cacheControl;
            this.csp = csp;
        }
    }
}
