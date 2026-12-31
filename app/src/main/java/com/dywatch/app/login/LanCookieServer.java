package com.dywatch.app.login;

import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 临时局域网 Cookie 配对接收服务（纯 Java {@link ServerSocket}）。
 *
 * 安全约束：
 * - 仅绑定指定局域网网卡的临时端口，单次验证成功后立即关闭；
 * - GET 校验 128-bit 随机令牌，POST /submit 强制校验 X-Pair-Token 请求头（拒绝查询参数回退）；
 * - 请求体上限 64 KB、单请求总时限 15 秒与有界连接池，停服时主动关闭全部活跃连接；
 * - 日志仅记录状态与字段计数，绝不输出令牌、完整 URL 或 Cookie 原文。
 */
public final class LanCookieServer {

    private static final String TAG = "login";
    static final int MAX_HEADER_BYTES = 8 * 1024;
    static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 5_000;
    private static final long REQUEST_DEADLINE_MS = 15_000L;
    private static final int MAX_BAD_TOKEN_ATTEMPTS = 30;
    static final int MAX_BAD_PIN_ATTEMPTS = 5;
    private static final SecureRandom PIN_RNG = new SecureRandom();

    /** 可选随会话一同同步的原生私信发送凭证（纯 Java 模型，便于单测） */
    public static final class SyncedImCreds {
        public final String ecPrivateKey;
        public final String ticket;
        public final String tsSign;
        public final String clientCert;
        public final String serverCert;

        public SyncedImCreds(String ecPrivateKey, String ticket, String tsSign,
                             String clientCert, String serverCert) {
            this.ecPrivateKey = ecPrivateKey == null ? "" : ecPrivateKey;
            this.ticket = ticket == null ? "" : ticket;
            this.tsSign = tsSign == null ? "" : tsSign;
            this.clientCert = clientCert == null ? "" : clientCert;
            this.serverCert = serverCert == null ? "" : serverCert;
        }

        public boolean complete() {
            return !ecPrivateKey.isEmpty() && !ticket.isEmpty()
                    && !tsSign.isEmpty() && !serverCert.isEmpty();
        }
    }

    public static final class VerifyOutcome {
        public final boolean ok;
        public final String errorMessage;

        private VerifyOutcome(boolean ok, String errorMessage) {
            this.ok = ok;
            this.errorMessage = errorMessage == null ? "" : errorMessage;
        }

        public static VerifyOutcome success() {
            return new VerifyOutcome(true, "");
        }

        public static VerifyOutcome failure(String msg) {
            return new VerifyOutcome(false, msg == null || msg.isEmpty() ? "会话验证失败" : msg);
        }
    }

    public interface CookieVerifier {
        VerifyOutcome verify(CookiePasteParser.ParseResult parsed);
    }

    public interface Listener {
        void onClientOpenedPage();
        void onVerifying(int keyCount);
        void onVerifyFailed(String errorMessage);
        void onVerified(String cookieHeader, int keyCount);
        void onStopped(String reason);
    }

    /** 扩展监听：额外接收手机端同步过来的 IM 发送凭证 */
    public interface SyncListener extends Listener {
        void onVerifiedWithCreds(String cookieHeader, int keyCount, SyncedImCreds imCreds);
    }

    private final InetAddress mBindAddress;
    private final String mDisplayHost;
    private final String mToken;
    private final String mPin;
    private final Listener mListener;
    private final CookieVerifier mVerifier;

    private final AtomicBoolean mRunning = new AtomicBoolean(false);
    private final AtomicBoolean mStoppedNotified = new AtomicBoolean(false);
    private final AtomicBoolean mVerifying = new AtomicBoolean(false);
    private final AtomicBoolean mCompleted = new AtomicBoolean(false);
    private final AtomicInteger mBadAttempts = new AtomicInteger(0);
    private final AtomicInteger mBadPinAttempts = new AtomicInteger(0);
    private final Set<Socket> mActiveSockets = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    private volatile ServerSocket mServerSocket;
    private volatile int mPort;
    private ExecutorService mPool;
    private Thread mAcceptThread;

    public LanCookieServer(InetAddress bindAddress, String displayHost, String token,
                           Listener listener, CookieVerifier verifier) {
        this(bindAddress, displayHost, token, generatePin(), listener, verifier);
    }

    public LanCookieServer(InetAddress bindAddress, String displayHost, String token, String pin,
                           Listener listener, CookieVerifier verifier) {
        if (bindAddress == null || displayHost == null || displayHost.isEmpty()) {
            throw new IllegalArgumentException("绑定地址为空");
        }
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("配对令牌为空");
        }
        if (verifier == null) {
            throw new IllegalArgumentException("缺少会话验证器");
        }
        mBindAddress = bindAddress;
        mDisplayHost = displayHost;
        mToken = token;
        mPin = (pin == null || pin.trim().isEmpty()) ? generatePin() : pin.trim();
        mListener = listener;
        mVerifier = verifier;
    }

    public static String generatePin() {
        return String.format(Locale.US, "%06d", PIN_RNG.nextInt(1_000_000));
    }

    public String getPin() {
        return mPin;
    }

    public String getFormattedPin() {
        return mPin.length() == 6 ? (mPin.substring(0, 3) + " " + mPin.substring(3)) : mPin;
    }

    public void start() throws IOException {
        if (!mRunning.compareAndSet(false, true)) return;
        ServerSocket ss = new ServerSocket();
        try {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(mBindAddress, 0), 8);
            mServerSocket = ss;
            mPort = ss.getLocalPort();
        } catch (IOException e) {
            mRunning.set(false);
            try { ss.close(); } catch (IOException ignored) {}
            throw e;
        }
        mPool = new ThreadPoolExecutor(
                3, 3, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(8));
        mAcceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "lan-cookie-accept");
        mAcceptThread.setDaemon(true);
        mAcceptThread.start();
        AppLog.i(TAG, "局域网配对服务已启动 port=" + mPort);
    }

    public int getPort() {
        return mPort;
    }

    public String getHostPort() {
        return mDisplayHost + ":" + mPort;
    }

    public String getPairingUrl() {
        return "http://" + mDisplayHost + ":" + mPort + "/?t=" + mToken;
    }

    public boolean isRunning() {
        return mRunning.get();
    }

    public void stop(String reason) {
        stopExcept(reason, null);
    }

    private void stopExcept(String reason, Socket keepCurrent) {
        boolean wasRunning = mRunning.getAndSet(false);
        ServerSocket ss = mServerSocket;
        mServerSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) {}
        }
        ExecutorService pool = mPool;
        mPool = null;
        if (pool != null) {
            if (keepCurrent == null) pool.shutdownNow();
            else pool.shutdown();
        }
        for (Socket s : mActiveSockets) {
            if (s != keepCurrent) {
                closeQuietly(s);
            }
        }
        mActiveSockets.clear();
        if (wasRunning) {
            AppLog.i(TAG, "局域网配对服务已关闭");
        }
        if (mListener != null && mStoppedNotified.compareAndSet(false, true)) {
            mListener.onStopped(reason == null ? "" : reason);
        }
    }

    private void acceptLoop() {
        while (mRunning.get()) {
            final Socket socket;
            try {
                ServerSocket ss = mServerSocket;
                if (ss == null) break;
                socket = ss.accept();
            } catch (SocketException e) {
                break;
            } catch (IOException e) {
                if (!mRunning.get()) break;
                continue;
            }
            ExecutorService pool = mPool;
            if (pool == null || pool.isShutdown()) {
                closeQuietly(socket);
                break;
            }
            try {
                mActiveSockets.add(socket);
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(socket);
                    }
                });
            } catch (RuntimeException e) {
                mActiveSockets.remove(socket);
                closeQuietly(socket);
            }
        }
    }

    private void handleClient(Socket socket) {
        try {
            long deadlineNs = System.nanoTime() + REQUEST_DEADLINE_MS * 1_000_000L;
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            HttpRequest req = readRequestHeaders(in, deadlineNs);
            if (req == null) {
                sendJson(out, 400, errorJson("请求格式无效"));
                return;
            }

            if ("/favicon.ico".equals(req.path)) {
                sendEmpty(out, 204);
                return;
            }

            if ("POST".equals(req.method) && "/api/sync".equals(req.path)) {
                handleAppSync(socket, in, out, req, deadlineNs);
                return;
            }

            if (!checkToken(req)) {
                int bad = mBadAttempts.incrementAndGet();
                sendText(out, 403, "text/plain; charset=utf-8", "配对令牌无效或已过期，请重新扫码");
                if (bad >= MAX_BAD_TOKEN_ATTEMPTS) {
                    stopExcept("异常请求过多，已自动关闭", socket);
                }
                return;
            }

            if ("GET".equals(req.method) && ("/".equals(req.path) || "/pair".equals(req.path))) {
                if (mListener != null) mListener.onClientOpenedPage();
                sendText(out, 200, "text/html; charset=utf-8", buildPairingHtml());
                return;
            }

            if ("POST".equals(req.method) && "/submit".equals(req.path)) {
                handleSubmit(in, out, req, deadlineNs);
                return;
            }

            sendJson(out, 404, errorJson("未找到该路径"));
        } catch (PayloadTooLargeException e) {
            try {
                sendJson(socket.getOutputStream(), 413, errorJson("内容过大（上限 64 KB）"));
            } catch (IOException ignored) {}
        } catch (IOException ignored) {
            // 客户端超时或提前断开连接，静默忽略
        } finally {
            drainBeforeClose(socket);
            mActiveSockets.remove(socket);
            closeQuietly(socket);
        }
    }

    /** 发送早退错误响应后先半关闭写端并短暂排空少量残留输入，避免内核发送 TCP RST 导致客户端误报断连 */
    private static void drainBeforeClose(Socket socket) {
        if (socket == null || socket.isClosed()) return;
        try {
            if (!socket.isOutputShutdown()) socket.shutdownOutput();
            socket.setSoTimeout(120);
            InputStream in = socket.getInputStream();
            byte[] trash = new byte[2048];
            int drained = 0;
            while (drained < MAX_BODY_BYTES) {
                int n = in.read(trash);
                if (n < 0) break;
                drained += n;
            }
        } catch (IOException ignored) {
        }
    }

    private void handleSubmit(InputStream in, OutputStream out, HttpRequest req, long deadlineNs)
            throws IOException {
        if (mCompleted.get()) {
            sendJson(out, 409, errorJson("本次配对已完成，请返回手表查看"));
            return;
        }
        String clHeader = req.headers.get("content-length");
        int contentLength;
        try {
            contentLength = clHeader == null ? -1 : Integer.parseInt(clHeader.trim());
        } catch (NumberFormatException e) {
            contentLength = -1;
        }
        if (contentLength <= 0) {
            sendJson(out, 400, errorJson("请先粘贴 Cookie 内容"));
            return;
        }
        if (contentLength > MAX_BODY_BYTES) {
            throw new PayloadTooLargeException();
        }
        byte[] bodyBytes = readExact(in, contentLength, deadlineNs);
        if (bodyBytes == null) {
            sendJson(out, 400, errorJson("读取内容不完整，请重试"));
            return;
        }
        String raw = new String(bodyBytes, StandardCharsets.UTF_8);
        CookiePasteParser.ParseResult parsed = CookiePasteParser.parse(raw);
        if (!parsed.ok) {
            sendJson(out, 400, errorJson(parsed.errorMessage));
            return;
        }
        if (!mVerifying.compareAndSet(false, true)) {
            sendJson(out, 409, errorJson("手表正在验证上一条提交，请稍候"));
            return;
        }
        try {
            AppLog.i(TAG, "局域网收到 Cookie 提交 字段数=" + parsed.keyCount);
            if (mListener != null) mListener.onVerifying(parsed.keyCount);
            VerifyOutcome outcome;
            try {
                outcome = mVerifier.verify(parsed);
            } catch (Throwable t) {
                outcome = VerifyOutcome.failure("验证出错: " + t.getClass().getSimpleName());
            }
            if (outcome == null || !outcome.ok) {
                String msg = outcome == null ? "会话无效或已过期" : outcome.errorMessage;
                if (mListener != null) mListener.onVerifyFailed(msg);
                sendJson(out, 422, errorJson(msg));
                return;
            }
            if (mCompleted.compareAndSet(false, true)) {
                JsonObject okJson = new JsonObject();
                okJson.addProperty("ok", true);
                okJson.addProperty("keyCount", parsed.keyCount);
                sendJson(out, 200, okJson);
                if (mListener != null) mListener.onVerified(parsed.cookieHeader, parsed.keyCount);
                // 延迟关闭监听，确保手机浏览器完整接收响应报文
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                        stop("已完成");
                    }
                }, "lan-cookie-close").start();
            } else {
                sendJson(out, 409, errorJson("本次配对已完成"));
            }
        } finally {
            mVerifying.set(false);
        }
    }

    /** 手机端「腕上音符」直连同步接口：支持二维码 Token 或 6 位配对码（严格 5 次错误锁定） */
    private void handleAppSync(Socket socket, InputStream in, OutputStream out,
                               HttpRequest req, long deadlineNs)
            throws IOException {
        String headerToken = req.headers.get("x-pair-token");
        String headerPin = req.headers.get("x-pair-pin");
        if (headerToken != null && !headerToken.trim().isEmpty()) {
            if (!BridgeToken.matches(mToken, headerToken.trim())) {
                int bad = mBadAttempts.incrementAndGet();
                sendJson(out, 403, errorJson("配对二维码已失效，请在手表刷新后重扫"));
                if (bad >= MAX_BAD_TOKEN_ATTEMPTS) {
                    stopExcept("异常请求过多，已自动关闭", socket);
                }
                return;
            }
        } else if (headerPin != null && !headerPin.trim().isEmpty()) {
            String normalizedPin = headerPin.replaceAll("\\s+", "");
            if (!BridgeToken.matches(mPin, normalizedPin)) {
                int badPin = mBadPinAttempts.incrementAndGet();
                int left = Math.max(0, MAX_BAD_PIN_ATTEMPTS - badPin);
                if (left == 0) {
                    sendJson(out, 403, errorJson("配对码错误次数过多，手表已关闭配对通道"));
                    stopExcept("配对码错误次数过多，已自动关闭", socket);
                } else {
                    sendJson(out, 403, errorJson("配对码不正确（还剩 " + left + " 次机会）"));
                }
                return;
            }
        } else {
            sendJson(out, 403, errorJson("缺少配对凭据"));
            return;
        }

        if (mCompleted.get()) {
            sendJson(out, 409, errorJson("本次配对已完成，请查看手表"));
            return;
        }
        String clHeader = req.headers.get("content-length");
        int contentLength;
        try {
            contentLength = clHeader == null ? -1 : Integer.parseInt(clHeader.trim());
        } catch (NumberFormatException e) {
            contentLength = -1;
        }
        if (contentLength <= 0) {
            sendJson(out, 400, errorJson("同步内容为空"));
            return;
        }
        if (contentLength > MAX_BODY_BYTES) {
            throw new PayloadTooLargeException();
        }
        byte[] bodyBytes = readExact(in, contentLength, deadlineNs);
        if (bodyBytes == null) {
            sendJson(out, 400, errorJson("读取同步内容不完整，请重试"));
            return;
        }
        String raw = new String(bodyBytes, StandardCharsets.UTF_8);
        String cookieRaw = raw;
        SyncedImCreds syncedCreds = null;
        try {
            JsonElement el = JsonParser.parseString(raw);
            if (el != null && el.isJsonObject()) {
                JsonObject obj = el.getAsJsonObject();
                if (obj.has("cookie") && obj.get("cookie").isJsonPrimitive()) {
                    cookieRaw = obj.get("cookie").getAsString();
                }
                if (obj.has("imCreds") && obj.get("imCreds").isJsonObject()) {
                    JsonObject c = obj.getAsJsonObject("imCreds");
                    SyncedImCreds cand = new SyncedImCreds(
                            optJsonStr(c, "ecPrivateKey"),
                            optJsonStr(c, "ticket"),
                            optJsonStr(c, "tsSign"),
                            optJsonStr(c, "clientCert"),
                            optJsonStr(c, "serverCert"));
                    if (cand.complete()) syncedCreds = cand;
                }
            }
        } catch (Exception ignored) {
            // 兼容纯文本 Cookie 载荷
        }

        CookiePasteParser.ParseResult parsed = CookiePasteParser.parse(cookieRaw);
        if (!parsed.ok) {
            sendJson(out, 400, errorJson(parsed.errorMessage));
            return;
        }
        if (!mVerifying.compareAndSet(false, true)) {
            sendJson(out, 409, errorJson("手表正在验证上一条同步请求，请稍候"));
            return;
        }
        try {
            AppLog.i(TAG, "收到手机端同步登录请求 字段数=" + parsed.keyCount
                    + " 含IM凭证=" + (syncedCreds != null));
            if (mListener != null) mListener.onVerifying(parsed.keyCount);
            VerifyOutcome outcome;
            try {
                outcome = mVerifier.verify(parsed);
            } catch (Throwable t) {
                outcome = VerifyOutcome.failure("验证出错: " + t.getClass().getSimpleName());
            }
            if (outcome == null || !outcome.ok) {
                String msg = outcome == null ? "会话无效或已过期" : outcome.errorMessage;
                if (mListener != null) mListener.onVerifyFailed(msg);
                sendJson(out, 422, errorJson(msg));
                return;
            }
            if (mCompleted.compareAndSet(false, true)) {
                JsonObject okJson = new JsonObject();
                okJson.addProperty("ok", true);
                okJson.addProperty("keyCount", parsed.keyCount);
                okJson.addProperty("syncedIm", syncedCreds != null);
                sendJson(out, 200, okJson);
                if (mListener instanceof SyncListener) {
                    ((SyncListener) mListener).onVerifiedWithCreds(
                            parsed.cookieHeader, parsed.keyCount, syncedCreds);
                } else if (mListener != null) {
                    mListener.onVerified(parsed.cookieHeader, parsed.keyCount);
                }
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                        stop("已完成");
                    }
                }, "lan-sync-close").start();
            } else {
                sendJson(out, 409, errorJson("本次配对已完成"));
            }
        } finally {
            mVerifying.set(false);
        }
    }

    private static String optJsonStr(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return "";
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean checkToken(HttpRequest req) {
        String headerToken = req.headers.get("x-pair-token");
        if ("POST".equals(req.method)) {
            // 写操作端点强制校验自定义请求头，阻止跨站简单表单提交与 URL 令牌透传
            return headerToken != null && BridgeToken.matches(mToken, headerToken.trim());
        }
        if (headerToken != null && !headerToken.trim().isEmpty()) {
            return BridgeToken.matches(mToken, headerToken.trim());
        }
        String queryToken = queryParam(req.query, "t");
        return BridgeToken.matches(mToken, queryToken);
    }

    private static HttpRequest readRequestHeaders(InputStream in, long deadlineNs) throws IOException {
        ByteArrayOutputStream headerBuf = new ByteArrayOutputStream(512);
        int state = 0;
        while (headerBuf.size() < MAX_HEADER_BYTES) {
            if (System.nanoTime() > deadlineNs) throw new IOException("请求超时");
            int b = in.read();
            if (b == -1) return null;
            headerBuf.write(b);
            if ((state == 0 || state == 2) && b == '\r') state++;
            else if ((state == 1 || state == 3) && b == '\n') state++;
            else state = (b == '\r') ? 1 : 0;
            if (state == 4) break;
        }
        if (state != 4) return null;

        String text = new String(headerBuf.toByteArray(), StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r\n");
        if (lines.length == 0 || lines[0].length() > 2048) return null;
        String[] reqLine = lines[0].split(" ");
        if (reqLine.length < 2) return null;

        String method = reqLine[0].trim().toUpperCase(Locale.US);
        String target = reqLine[1].trim();
        String path = target;
        String query = "";
        int q = target.indexOf('?');
        if (q >= 0) {
            path = target.substring(0, q);
            query = target.substring(q + 1);
        }
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String k = line.substring(0, colon).trim().toLowerCase(Locale.US);
            String v = line.substring(colon + 1).trim();
            headers.put(k, v);
        }
        return new HttpRequest(method, path, query, headers);
    }

    private static byte[] readExact(InputStream in, int length, long deadlineNs) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            if (System.nanoTime() > deadlineNs) throw new IOException("请求体读取超时");
            int n = in.read(buf, offset, length - offset);
            if (n < 0) return null;
            offset += n;
        }
        return buf;
    }

    private static String queryParam(String query, String key) {
        if (query == null || query.isEmpty()) return "";
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String k = part.substring(0, eq);
            if (!key.equals(k)) continue;
            try {
                return URLDecoder.decode(part.substring(eq + 1), "UTF-8");
            } catch (Exception e) {
                return part.substring(eq + 1);
            }
        }
        return "";
    }

    private static JsonObject errorJson(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", message == null ? "请求失败" : message);
        return o;
    }

    private static void sendJson(OutputStream out, int code, JsonObject obj) throws IOException {
        sendText(out, code, "application/json; charset=utf-8", obj.toString());
    }

    private static void sendEmpty(OutputStream out, int code) throws IOException {
        String header = "HTTP/1.1 " + code + " " + reasonPhrase(code) + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static void sendText(OutputStream out, int code, String contentType, String body)
            throws IOException {
        byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + code + " " + reasonPhrase(code) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Pragma: no-cache\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; "
                + "script-src 'unsafe-inline'; connect-src 'self'; form-action 'self'\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        if (bytes.length > 0) out.write(bytes);
        out.flush();
    }

    private static String reasonPhrase(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            case 422: return "Unprocessable Entity";
            default: return "Error";
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private String buildPairingHtml() {
        String safeToken = mToken.replace("\\", "").replace("\"", "").replace("'", "");
        return "<!doctype html><html lang='zh-CN'><head>"
                + "<meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
                + "<title>腕上音符 · 导入登录会话</title>"
                + "<style>"
                + "*{box-sizing:border-box}"
                + "body{margin:0;padding:20px 16px 32px;background:#0E0E12;color:#F5F5F7;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'PingFang SC',sans-serif}"
                + ".card{max-width:520px;margin:0 auto;background:#191922;border:1px solid #2A2A38;"
                + "border-radius:16px;padding:18px}"
                + "h1{margin:0 0 6px;font-size:19px}"
                + ".sub{margin:0 0 14px;color:#9CA3AF;font-size:13px;line-height:1.5}"
                + ".tips{margin:0 0 14px;padding:10px 12px;background:#12121A;border-radius:10px;"
                + "font-size:12px;color:#C4C7D0;line-height:1.65}"
                + ".row{display:flex;gap:8px;margin-bottom:10px}"
                + "textarea{width:100%;min-height:150px;resize:vertical;border-radius:12px;"
                + "border:1px solid #323244;background:#0B0B10;color:#F5F5F7;padding:12px;"
                + "font-size:13px;line-height:1.45;outline:none}"
                + "textarea:focus{border-color:#FE2C55}"
                + "button{border:0;border-radius:12px;padding:11px 14px;font-size:14px;font-weight:600;cursor:pointer}"
                + ".btn-ghost{background:#262634;color:#F5F5F7;flex:1}"
                + ".btn-clear{background:#262634;color:#9CA3AF;padding:11px 16px}"
                + ".btn-send{width:100%;margin-top:12px;background:#FE2C55;color:#fff;padding:13px;font-size:15px}"
                + "button:disabled{opacity:.55}"
                + "#status{margin-top:12px;font-size:13px;line-height:1.5;min-height:20px;color:#9CA3AF}"
                + ".ok{color:#34D399!important}.err{color:#FB7185!important}"
                + ".foot{margin-top:14px;font-size:11px;color:#71717A;text-align:center}"
                + "</style></head><body><div class='card'>"
                + "<h1>腕上音符 · 局域网登录</h1>"
                + "<p class='sub'>仅在当前局域网内直连手表传输，验证成功后自动关闭通道。</p>"
                + "<div class='tips'>1. 在浏览器登录 <b>www.douyin.com</b><br>"
                + "2. 复制含 <b>sessionid</b> 的完整 Cookie（请求头文本或 Cookie-Editor JSON）<br>"
                + "3. 粘贴到下方并点击「发送到手表」</div>"
                + "<div class='row'>"
                + "<button type='button' class='btn-ghost' id='pasteBtn'>尝试读取剪贴板</button>"
                + "<button type='button' class='btn-clear' id='clearBtn'>清空</button>"
                + "</div>"
                + "<textarea id='cookie' placeholder='在此长按粘贴 Cookie 或 JSON…' autocapitalize='off' autocomplete='off' spellcheck='false'></textarea>"
                + "<button type='button' class='btn-send' id='sendBtn'>发送到手表并验证</button>"
                + "<div id='status'></div>"
                + "<div class='foot'>凭证仅写入手表本机存储，不经过任何第三方服务器</div>"
                + "</div><script>"
                + "var TOKEN='" + safeToken + "';"
                + "var ta=document.getElementById('cookie'),st=document.getElementById('status'),"
                + "sb=document.getElementById('sendBtn'),pb=document.getElementById('pasteBtn'),cb=document.getElementById('clearBtn');"
                + "function tip(m,c){st.textContent=m;st.className=c||'';}"
                + "pb.onclick=function(){"
                + "if(navigator.clipboard&&navigator.clipboard.readText){"
                + "navigator.clipboard.readText().then(function(t){"
                + "if(!t){tip('剪贴板为空，请长按输入框粘贴','err');return;}"
                + "ta.value=t;tip('已填入剪贴板内容，请点击发送');},function(){"
                + "ta.focus();tip('浏览器限制局域网读取剪贴板，请长按上方输入框粘贴');});"
                + "}else{ta.focus();tip('请长按上方输入框粘贴 Cookie');}};"
                + "cb.onclick=function(){ta.value='';tip('');ta.focus();};"
                + "sb.onclick=function(){"
                + "var v=(ta.value||'').trim();"
                + "if(!v){tip('请先粘贴 Cookie 内容','err');ta.focus();return;}"
                + "sb.disabled=true;tip('正在发送并由手表联网验证…');"
                + "fetch('/submit',{method:'POST',headers:{'Content-Type':'text/plain; charset=utf-8','X-Pair-Token':TOKEN},body:v})"
                + ".then(function(r){return r.json().then(function(d){return {s:r.status,d:d};});})"
                + ".then(function(x){"
                + "if(x.d&&x.d.ok){tip('登录成功！已导入 '+(x.d.keyCount||0)+' 个字段，手表已关闭配对通道，可关闭此页。','ok');"
                + "ta.value='';ta.disabled=true;pb.disabled=true;cb.disabled=true;}"
                + "else{sb.disabled=false;tip((x.d&&x.d.error)||('提交失败 ('+x.s+')'),'err');}})"
                + ".catch(function(){sb.disabled=false;tip('连接手表失败，请确认手机与手表在同一 Wi-Fi 且手表弹窗未关闭','err');});};"
                + "</script></body></html>";
    }

    private static final class HttpRequest {
        final String method;
        final String path;
        final String query;
        final Map<String, String> headers;

        HttpRequest(String method, String path, String query, Map<String, String> headers) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
        }
    }

    private static final class PayloadTooLargeException extends IOException {}
}
