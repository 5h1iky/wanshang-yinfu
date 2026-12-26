package com.dywatch.app.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * JS 桥防伪随机令牌工具。
 *
 * 使用密码学安全随机数生成 128-bit 十六进制令牌，并以常量时间校验，
 * 防止页面内第三方 iframe 伪造原生桥回调。
 */
public final class BridgeToken {

    private static final SecureRandom RNG = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private BridgeToken() {}

    /** 生成 32 位十六进制随机令牌 */
    public static String generate() {
        byte[] bytes = new byte[16];
        RNG.nextBytes(bytes);
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    /** 常量时间比对令牌；任一侧为空均返回 false */
    public static boolean matches(String expected, String actual) {
        if (expected == null || expected.isEmpty() || actual == null || actual.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
