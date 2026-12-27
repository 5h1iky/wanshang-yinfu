package com.dywatch.app.login;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 局域网 IPv4 地址选择器（纯 Java，无需额外 Android 权限）。
 *
 * 优先选择 Wi-Fi、热点或以太网接口上的私网 IPv4 地址（192.168 / 10 / 172.16-31），
 * 自动过滤回环、链路本地、蜂窝数据与 VPN 隧道接口。
 */
public final class LanAddressPicker {

    public static final class Candidate {
        public final String ifaceName;
        public final InetAddress address;
        public final int score;

        public Candidate(String ifaceName, InetAddress address, int score) {
            this.ifaceName = ifaceName == null ? "" : ifaceName;
            this.address = address;
            this.score = score;
        }
    }

    private LanAddressPicker() {}

    /** 返回当前设备最适合用于局域网扫码配对的 IPv4 候选；无可用地址时返回 null */
    public static Candidate pickBest() {
        List<Candidate> all = listCandidates();
        return all.isEmpty() ? null : all.get(0);
    }

    /** 按优先级降序返回所有可用的局域网 IPv4 候选 */
    public static List<Candidate> listCandidates() {
        List<Candidate> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return out;
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null || !nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                String name = nif.getName() == null ? "" : nif.getName();
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address)) continue;
                    int s = score(
                            name,
                            addr.getAddress(),
                            addr.isLoopbackAddress(),
                            addr.isLinkLocalAddress(),
                            addr.isSiteLocalAddress(),
                            addr.isMulticastAddress());
                    if (s > 0) out.add(new Candidate(name, addr, s));
                }
            }
        } catch (Throwable ignored) {
            // 网络接口不可枚举时返回空列表，由上层提示检查 Wi-Fi
        }
        Collections.sort(out, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                return Integer.compare(b.score, a.score);
            }
        });
        return out;
    }

    /**
     * 对网卡与 IPv4 地址组合打分；返回 {@code <= 0} 表示不适合用于局域网配对。
     */
    static int score(String ifaceName, byte[] addrBytes, boolean isLoopback,
                     boolean isLinkLocal, boolean isSiteLocal, boolean isMulticast) {
        if (addrBytes == null || addrBytes.length != 4) return -1;
        if (isLoopback || isLinkLocal || isMulticast) return -1;
        String lower = ifaceName == null ? "" : ifaceName.toLowerCase(Locale.US);
        if (isExcludedInterface(lower)) return -1;

        int b0 = addrBytes[0] & 0xFF;
        int b1 = addrBytes[1] & 0xFF;
        if (b0 == 0 || b0 == 127 || (b0 == 169 && b1 == 254)) return -1;

        boolean is192 = (b0 == 192 && b1 == 168);
        boolean is172 = (b0 == 172 && b1 >= 16 && b1 <= 31);
        boolean is10 = (b0 == 10);
        if (!(isSiteLocal || is192 || is172 || is10)) return -1;

        int score = 10;
        if (lower.startsWith("wlan") || lower.startsWith("wifi") || lower.startsWith("wl")) {
            score += 50;
        } else if (lower.startsWith("ap") || lower.startsWith("swlan") || lower.startsWith("softap")) {
            score += 40;
        } else if (lower.startsWith("eth") || lower.startsWith("en")) {
            score += 30;
        } else if (lower.startsWith("rndis") || lower.startsWith("usb")) {
            score += 15;
        }

        if (is192) score += 20;
        else if (is172) score += 10;
        else if (is10) score += 5;
        return score;
    }

    private static boolean isExcludedInterface(String lower) {
        return lower.startsWith("rmnet")
                || lower.startsWith("ccmni")
                || lower.startsWith("seth")
                || lower.startsWith("wwan")
                || lower.startsWith("clat")
                || lower.startsWith("svnet")
                || lower.startsWith("pdp")
                || lower.startsWith("tun")
                || lower.startsWith("tap")
                || lower.startsWith("ppp")
                || lower.startsWith("dummy")
                || lower.startsWith("lo")
                || lower.startsWith("v4-");
    }
}
