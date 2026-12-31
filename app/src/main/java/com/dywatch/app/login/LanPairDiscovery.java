package com.dywatch.app.login;

import com.dywatch.app.util.AppLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 局域网手表配对自动发现（纯 Java UDP）。
 *
 * 安全设计：
 * - 广播与应答仅通告设备名、局域网 IP 和临时端口，绝不包含配对令牌或 6 位配对码；
 * - 手机发现手表后，用户仍须输入手表屏幕上的 6 位配对码（或直接扫码）才能提交会话。
 */
public final class LanPairDiscovery {

    private static final String TAG = "login";
    static final int DISCOVERY_PORT = 45873;
    static final String PROBE_MAGIC = "DYWATCH_PAIR_DISCOVER_V1";

    public static final class DiscoveredWatch {
        public final String host;
        public final int port;
        public final String deviceName;

        public DiscoveredWatch(String host, int port, String deviceName) {
            this.host = host;
            this.port = port;
            this.deviceName = (deviceName == null || deviceName.isEmpty()) ? "手表" : deviceName;
        }

        public String key() {
            return host + ":" + port;
        }
    }

    private LanPairDiscovery() {}

    static byte[] buildReplyPayload(String host, int port, String deviceName) {
        JsonObject o = new JsonObject();
        o.addProperty("app", "dywatch");
        o.addProperty("v", 1);
        o.addProperty("host", host == null ? "" : host);
        o.addProperty("port", port);
        String name = deviceName == null ? "" : deviceName.trim();
        if (name.length() > 36) name = name.substring(0, 36);
        o.addProperty("device", name);
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    static DiscoveredWatch parseReplyPayload(byte[] data, int len) {
        if (data == null || len <= 0 || len > 512) return null;
        try {
            String raw = new String(data, 0, len, StandardCharsets.UTF_8).trim();
            JsonElement el = JsonParser.parseString(raw);
            if (el == null || !el.isJsonObject()) return null;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("app") || !"dywatch".equals(o.get("app").getAsString())) return null;
            String host = o.has("host") ? o.get("host").getAsString() : "";
            int port = o.has("port") ? o.get("port").getAsInt() : 0;
            String dev = o.has("device") && !o.get("device").isJsonNull()
                    ? o.get("device").getAsString() : "";
            if (!LanSyncClient.isPrivateLanIpv4(host) || port <= 0 || port > 65535) return null;
            return new DiscoveredWatch(host, port, dev);
        } catch (Exception e) {
            return null;
        }
    }

    /** 手表侧 UDP 应答器：随 {@link LanCookieServer} 启停，失败静默不影响扫码配对 */
    public static final class WatchResponder {
        private final byte[] mReply;
        private final AtomicBoolean mRunning = new AtomicBoolean(false);
        private volatile DatagramSocket mSocket;

        public WatchResponder(String host, int httpPort, String deviceName) {
            mReply = buildReplyPayload(host, httpPort, deviceName);
        }

        public void start() {
            if (!mRunning.compareAndSet(false, true)) return;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    DatagramSocket sock = null;
                    try {
                        sock = new DatagramSocket(null);
                        sock.setReuseAddress(true);
                        sock.bind(new InetSocketAddress(DISCOVERY_PORT));
                        sock.setSoTimeout(1500);
                        mSocket = sock;
                        byte[] buf = new byte[128];
                        while (mRunning.get()) {
                            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                            try {
                                sock.receive(pkt);
                            } catch (SocketTimeoutException ignored) {
                                continue;
                            } catch (SocketException e) {
                                break;
                            }
                            String msg = new String(pkt.getData(), pkt.getOffset(),
                                    pkt.getLength(), StandardCharsets.UTF_8).trim();
                            if (PROBE_MAGIC.equals(msg)) {
                                DatagramPacket resp = new DatagramPacket(
                                        mReply, mReply.length, pkt.getAddress(), pkt.getPort());
                                try {
                                    sock.send(resp);
                                } catch (IOException ignored) {
                                }
                            }
                        }
                    } catch (Throwable e) {
                        AppLog.i(TAG, "局域网自动发现监听未启用: " + e.getClass().getSimpleName());
                    } finally {
                        mRunning.set(false);
                        mSocket = null;
                        if (sock != null) {
                            try { sock.close(); } catch (Throwable ignored) {}
                        }
                    }
                }
            }, "lan-pair-beacon");
            t.setDaemon(true);
            t.start();
        }

        public void stop() {
            mRunning.set(false);
            DatagramSocket s = mSocket;
            mSocket = null;
            if (s != null) {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
    }

    /** 手机侧局域网扫描：向本网段广播探针并收集正在等待登录的手表 */
    public static List<DiscoveredWatch> scan(int timeoutMs) {
        Map<String, DiscoveredWatch> found = new LinkedHashMap<>();
        int budget = Math.max(400, Math.min(timeoutMs, 3500));
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            sock.setSoTimeout(300);
            byte[] probe = PROBE_MAGIC.getBytes(StandardCharsets.UTF_8);
            List<InetAddress> targets = collectBroadcastTargets();
            for (InetAddress target : targets) {
                try {
                    sock.send(new DatagramPacket(probe, probe.length, target, DISCOVERY_PORT));
                } catch (IOException ignored) {
                }
            }
            long end = System.currentTimeMillis() + budget;
            byte[] buf = new byte[512];
            while (System.currentTimeMillis() < end) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    sock.receive(pkt);
                    DiscoveredWatch w = parseReplyPayload(pkt.getData(), pkt.getLength());
                    if (w != null) found.put(w.key(), w);
                } catch (SocketTimeoutException ignored) {
                    // 继续在预算内监听其他手表应答
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (Throwable ignored) {}
            }
        }
        return new ArrayList<>(found.values());
    }

    private static List<InetAddress> collectBroadcastTargets() {
        List<InetAddress> out = new ArrayList<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null || !nif.isUp() || nif.isLoopback()) continue;
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    if (ia == null) continue;
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast != null && !out.contains(bcast)) {
                        out.add(bcast);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }
}
