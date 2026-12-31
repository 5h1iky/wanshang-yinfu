package com.dywatch.app.login;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 手机 ↔ 手表局域网一键同步登录全链路单测（纯 JVM，不触外网）。
 */
public class LanSyncTest {

    @Test
    public void loginActivity_qrOverlayOnlyOnWatchOrPreview() {
        assertTrue(LoginActivity.shouldUseWatchQrOverlay(false, false));
        assertFalse(LoginActivity.shouldUseWatchQrOverlay(true, false));
        assertTrue(LoginActivity.shouldUseWatchQrOverlay(true, true));
    }

    @Test
    public void lanSyncClient_validatesPrivateLanIpv4Strictly() {
        assertTrue(LanSyncClient.isPrivateLanIpv4("192.168.1.23"));
        assertTrue(LanSyncClient.isPrivateLanIpv4("10.0.0.5"));
        assertTrue(LanSyncClient.isPrivateLanIpv4("172.16.0.1"));
        assertTrue(LanSyncClient.isPrivateLanIpv4("172.31.255.254"));
        assertTrue(LanSyncClient.isPrivateLanIpv4("127.0.0.1"));

        assertFalse(LanSyncClient.isPrivateLanIpv4("8.8.8.8"));
        assertFalse(LanSyncClient.isPrivateLanIpv4("172.15.0.1"));
        assertFalse(LanSyncClient.isPrivateLanIpv4("172.32.0.1"));
        assertFalse(LanSyncClient.isPrivateLanIpv4("192.168.1.256"));
        assertFalse(LanSyncClient.isPrivateLanIpv4("www.douyin.com"));
        assertFalse(LanSyncClient.isPrivateLanIpv4(""));
        assertFalse(LanSyncClient.isPrivateLanIpv4(null));
    }

    @Test
    public void lanSyncClient_parsesPairingQrSafely() {
        LanSyncClient.PairingTarget ok = LanSyncClient.parsePairingQr(
                "http://192.168.31.18:18492/?t=abcdef0123456789abcdef0123456789");
        assertNotNull(ok);
        assertEquals("192.168.31.18", ok.host);
        assertEquals(18492, ok.port);
        assertEquals("abcdef0123456789abcdef0123456789", ok.token);

        assertNull(LanSyncClient.parsePairingQr("http://8.8.8.8:8080/?t=abcdef0123456789"));
        assertNull(LanSyncClient.parsePairingQr("https://192.168.1.5:8080/?t=abcdef0123456789"));
        assertNull(LanSyncClient.parsePairingQr("http://user@192.168.1.5:8080/?t=abcdef0123456789"));
        assertNull(LanSyncClient.parsePairingQr("http://192.168.1.5:8080/?t=short"));
        assertNull(LanSyncClient.parsePairingQr("http://192.168.1.5:8080/evil?t=abcdef0123456789"));
    }

    @Test
    public void discoveryPayload_roundTripAndRejectsPublicIp() {
        byte[] pkt = LanPairDiscovery.buildReplyPayload("192.168.2.9", 23456, "Watch4");
        String text = new String(pkt);
        assertFalse(text.contains("token"));
        assertFalse(text.contains("pin"));
        LanPairDiscovery.DiscoveredWatch w = LanPairDiscovery.parseReplyPayload(pkt, pkt.length);
        assertNotNull(w);
        assertEquals("192.168.2.9", w.host);
        assertEquals(23456, w.port);
        assertEquals("Watch4", w.deviceName);

        byte[] bad = LanPairDiscovery.buildReplyPayload("1.2.3.4", 23456, "Evil");
        assertNull(LanPairDiscovery.parseReplyPayload(bad, bad.length));
    }

    @Test
    public void endToEnd_syncByTokenWithImCreds() throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> gotCookie = new AtomicReference<>();
        final AtomicReference<LanCookieServer.SyncedImCreds> gotCreds = new AtomicReference<>();
        String token = "0123456789abcdef0123456789abcdef";

        LanCookieServer server = new LanCookieServer(
                InetAddress.getByName("127.0.0.1"),
                "127.0.0.1",
                token,
                "654321",
                new LanCookieServer.SyncListener() {
                    @Override public void onClientOpenedPage() {}
                    @Override public void onVerifying(int keyCount) {}
                    @Override public void onVerifyFailed(String errorMessage) {}
                    @Override public void onVerified(String cookieHeader, int keyCount) {}
                    @Override public void onStopped(String reason) {}
                    @Override
                    public void onVerifiedWithCreds(String cookieHeader, int keyCount,
                                                    LanCookieServer.SyncedImCreds imCreds) {
                        gotCookie.set(cookieHeader);
                        gotCreds.set(imCreds);
                        latch.countDown();
                    }
                },
                new LanCookieServer.CookieVerifier() {
                    @Override
                    public LanCookieServer.VerifyOutcome verify(CookiePasteParser.ParseResult parsed) {
                        return LanCookieServer.VerifyOutcome.success();
                    }
                });
        server.start();
        try {
            LanCookieServer.SyncedImCreds creds = new LanCookieServer.SyncedImCreds(
                    "-----BEGIN PRIVATE KEY-----\nTEST\n-----END PRIVATE KEY-----",
                    "ticket-123",
                    "ts.2.sig",
                    "pub.cert",
                    "-----BEGIN CERTIFICATE-----\nSRV\n-----END CERTIFICATE-----");
            LanSyncClient.SyncResult res = LanSyncClient.syncByToken(
                    "127.0.0.1", server.getPort(), token,
                    "sessionid=abc1234567890; ttwid=xyz987654321", creds);
            assertTrue("syncByToken 应成功: " + res.error, res.ok);
            assertTrue(res.syncedIm);
            assertTrue(latch.await(3, TimeUnit.SECONDS));
            assertTrue(gotCookie.get().contains("sessionid=abc1234567890"));
            assertNotNull(gotCreds.get());
            assertEquals("ticket-123", gotCreds.get().ticket);
        } finally {
            server.stop("test");
        }
    }

    @Test
    public void endToEnd_syncByPinAndBruteForceLockout() throws Exception {
        LanCookieServer server = new LanCookieServer(
                InetAddress.getByName("127.0.0.1"),
                "127.0.0.1",
                "fedcba9876543210fedcba9876543210",
                "135790",
                null,
                new LanCookieServer.CookieVerifier() {
                    @Override
                    public LanCookieServer.VerifyOutcome verify(CookiePasteParser.ParseResult parsed) {
                        return LanCookieServer.VerifyOutcome.success();
                    }
                });
        server.start();
        try {
            assertEquals("135 790", server.getFormattedPin());
            // 错误配对码 4 次被拒，第 5 次自动关闭服务
            for (int i = 0; i < LanCookieServer.MAX_BAD_PIN_ATTEMPTS; i++) {
                LanSyncClient.SyncResult bad = LanSyncClient.syncByPin(
                        "127.0.0.1", server.getPort(), "000000", "sessionid=abc1234567890", null);
                assertFalse(bad.ok);
                assertEquals(403, bad.httpCode);
            }
            assertFalse("5 次错误配对码后服务必须立即关闭", server.isRunning());
        } finally {
            server.stop("test");
        }

        // 正确 6 位配对码应一次成功
        LanCookieServer server2 = new LanCookieServer(
                InetAddress.getByName("127.0.0.1"),
                "127.0.0.1",
                "fedcba9876543210fedcba9876543210",
                "246810",
                null,
                new LanCookieServer.CookieVerifier() {
                    @Override
                    public LanCookieServer.VerifyOutcome verify(CookiePasteParser.ParseResult parsed) {
                        return LanCookieServer.VerifyOutcome.success();
                    }
                });
        server2.start();
        try {
            LanSyncClient.SyncResult ok = LanSyncClient.syncByPin(
                    "127.0.0.1", server2.getPort(), "246 810", "sessionid=abc1234567890", null);
            assertTrue("正确配对码应同步成功: " + ok.error, ok.ok);
            assertFalse(ok.syncedIm);
        } finally {
            server2.stop("test");
        }
    }
}
