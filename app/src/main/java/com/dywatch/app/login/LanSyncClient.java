package com.dywatch.app.login;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * 手机端直连手表局域网配对服务的轻量 HTTP 客户端（纯 Java Socket）。
 *
 * 为什么使用原生 Socket 而非放开全站明文策略：
 * - 保持 {@code network_security_config.xml} 外部 HTTPS 强制约束不变；
 * - 在发起连接前严格校验目标必须是 RFC1918 私网 IPv4（或单测回环 127.0.0.1），
 *   绝不向公网域名或非私网地址发送任何会话 Cookie。
 */
public final class LanSyncClient {

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 18_000;
    private static final int MAX_RESP_BYTES = 16 * 1024;

    public static final class PairingTarget {
        public final String host;
        public final int port;
        public final String token;

        public PairingTarget(String host, int port, String token) {
            this.host = host;
            this.port = port;
            this.token = token;
        }
    }

    public static final class SyncResult {
        public final boolean ok;
        public final int httpCode;
        public final int keyCount;
        public final boolean syncedIm;
        public final String error;

        public SyncResult(boolean ok, int httpCode, int keyCount, boolean syncedIm, String error) {
            this.ok = ok;
            this.httpCode = httpCode;
            this.keyCount = keyCount;
            this.syncedIm = syncedIm;
            this.error = error == null ? "" : error;
        }
    }

    private LanSyncClient() {}

    /** 校验目标主机是否为合法私网 IPv4（192.168/16、10/8、172.16-31/12）或本地回环 127.0.0.1 */
    public static boolean isPrivateLanIpv4(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.trim();
        String[] parts = h.split("\\.", -1);
        if (parts.length != 4) return false;
        int[] b = new int[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3) return false;
            for (int j = 0; j < parts[i].length(); j++) {
                char c = parts[i].charAt(j);
                if (c < '0' || c > '9') return false;
            }
            int v = Integer.parseInt(parts[i]);
            if (v < 0 || v > 255) return false;
            b[i] = v;
        }
        if (b[0] == 192 && b[1] == 168) return true;
        if (b[0] == 10) return true;
        if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return true;
        return b[0] == 127 && b[1] == 0 && b[2] == 0 && b[3] == 1;
    }

    /** 解析手表展示的配对二维码链接（http://<lan-ip>:<port>/?t=<token>） */
    public static PairingTarget parsePairingQr(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (!s.startsWith("http://")) return null;
        try {
            URI uri = new URI(s);
            if (!"http".equalsIgnoreCase(uri.getScheme())) return null;
            if (uri.getRawUserInfo() != null) return null;
            String host = uri.getHost();
            int port = uri.getPort();
            if (!isPrivateLanIpv4(host) || port <= 0 || port > 65535) return null;
            String path = uri.getPath();
            if (path != null && !path.isEmpty() && !"/".equals(path) && !"/pair".equals(path)) {
                return null;
            }
            String token = extractQueryParam(uri.getRawQuery(), "t");
            if (token.length() < 16 || token.length() > 128) return null;
            return new PairingTarget(host, port, token);
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析手动输入的「IP:端口」字符串 */
    public static InetSocketAddress parseHostPort(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.startsWith("http://")) s = s.substring(7);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        int colon = s.lastIndexOf(':');
        if (colon <= 0 || colon >= s.length() - 1) return null;
        String host = s.substring(0, colon).trim();
        if (!isPrivateLanIpv4(host)) return null;
        try {
            int port = Integer.parseInt(s.substring(colon + 1).trim());
            if (port <= 0 || port > 65535) return null;
            return InetSocketAddress.createUnresolved(host, port);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 使用扫码得到的随机令牌向手表同步会话 */
    public static SyncResult syncByToken(String host, int port, String token,
                                         String cookieHeader,
                                         LanCookieServer.SyncedImCreds imCreds) {
        if (token == null || token.trim().isEmpty()) {
            return new SyncResult(false, 0, 0, false, "配对令牌为空");
        }
        return postSync(host, port, "X-Pair-Token", token.trim(), cookieHeader, imCreds);
    }

    /** 使用手表屏幕显示的 6 位配对码向手表同步会话 */
    public static SyncResult syncByPin(String host, int port, String pin,
                                       String cookieHeader,
                                       LanCookieServer.SyncedImCreds imCreds) {
        String clean = pin == null ? "" : pin.replaceAll("\\s+", "");
        if (clean.length() != 6) {
            return new SyncResult(false, 0, 0, false, "请输入手表上的 6 位数字配对码");
        }
        return postSync(host, port, "X-Pair-Pin", clean, cookieHeader, imCreds);
    }

    private static SyncResult postSync(String host, int port, String authHeader, String authValue,
                                       String cookieHeader,
                                       LanCookieServer.SyncedImCreds imCreds) {
        if (!isPrivateLanIpv4(host) || port <= 0 || port > 65535) {
            return new SyncResult(false, 0, 0, false, "仅支持局域网内手表地址");
        }
        if (cookieHeader == null || cookieHeader.trim().isEmpty()) {
            return new SyncResult(false, 0, 0, false, "手机端尚未登录抖音");
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("cookie", cookieHeader);
        if (imCreds != null && imCreds.complete()) {
            JsonObject c = new JsonObject();
            c.addProperty("ecPrivateKey", imCreds.ecPrivateKey);
            c.addProperty("ticket", imCreds.ticket);
            c.addProperty("tsSign", imCreds.tsSign);
            c.addProperty("clientCert", imCreds.clientCert);
            c.addProperty("serverCert", imCreds.serverCert);
            payload.add("imCreds", c);
        }
        byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);

        Socket socket = new Socket();
        ByteArrayOutputStream respBuf = new ByteArrayOutputStream(512);
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);

            String reqHead = "POST /api/sync HTTP/1.1\r\n"
                    + "Host: " + host + ":" + port + "\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + authHeader + ": " + sanitizeHeader(authValue) + "\r\n"
                    + "Content-Length: " + bodyBytes.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(reqHead.getBytes(StandardCharsets.ISO_8859_1));
            out.write(bodyBytes);
            out.flush();

            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            byte[] chunk = new byte[1024];
            int n;
            while ((n = in.read(chunk)) >= 0) {
                if (respBuf.size() + n > MAX_RESP_BYTES) break;
                respBuf.write(chunk, 0, n);
            }
            return parseResponse(new String(respBuf.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            if (respBuf.size() > 0) {
                SyncResult partial = parseResponse(
                        new String(respBuf.toByteArray(), StandardCharsets.UTF_8));
                if (partial.httpCode > 0) return partial;
            }
            return new SyncResult(false, 0, 0, false,
                    "连不上手表，请确认手机和手表在同一 Wi-Fi 且手表配对页未关闭");
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private static SyncResult parseResponse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new SyncResult(false, 0, 0, false, "手表未返回响应");
        }
        int sep = raw.indexOf("\r\n\r\n");
        String head = sep >= 0 ? raw.substring(0, sep) : raw;
        String body = sep >= 0 ? raw.substring(sep + 4).trim() : "";
        int status = 0;
        String firstLine = head.split("\r\n")[0];
        String[] parts = firstLine.split(" ");
        if (parts.length >= 2) {
            try { status = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
        }
        try {
            JsonElement el = JsonParser.parseString(body);
            if (el != null && el.isJsonObject()) {
                JsonObject obj = el.getAsJsonObject();
                boolean ok = obj.has("ok") && obj.get("ok").getAsBoolean();
                int keys = obj.has("keyCount") ? obj.get("keyCount").getAsInt() : 0;
                boolean syncedIm = obj.has("syncedIm") && obj.get("syncedIm").getAsBoolean();
                String err = obj.has("error") && !obj.get("error").isJsonNull()
                        ? obj.get("error").getAsString() : "";
                return new SyncResult(ok && status == 200, status, keys, syncedIm, err);
            }
        } catch (Exception ignored) {
        }
        return new SyncResult(false, status, 0, false,
                status == 0 ? "手表响应异常" : ("同步失败（HTTP " + status + "）"));
    }

    private static String extractQueryParam(String query, String key) {
        if (query == null || query.isEmpty()) return "";
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            if (!key.equals(part.substring(0, eq))) continue;
            try {
                return URLDecoder.decode(part.substring(eq + 1), "UTF-8");
            } catch (Exception e) {
                return part.substring(eq + 1);
            }
        }
        return "";
    }

    private static String sanitizeHeader(String v) {
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= 0x21 && c <= 0x7E) sb.append(c);
        }
        return sb.toString();
    }
}
