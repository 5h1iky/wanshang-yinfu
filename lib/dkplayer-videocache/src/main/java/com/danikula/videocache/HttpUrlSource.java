package com.danikula.videocache;

import android.text.TextUtils;

import com.danikula.videocache.headers.EmptyHeadersInjector;
import com.danikula.videocache.headers.HeaderInjector;
import com.danikula.videocache.sourcestorage.SourceInfoStorage;
import com.danikula.videocache.sourcestorage.SourceInfoStorageFactory;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.Locale;
import java.util.Map;

import static com.danikula.videocache.Preconditions.checkNotNull;
import static com.danikula.videocache.ProxyCacheUtils.DEFAULT_BUFFER_SIZE;
import static java.net.HttpURLConnection.HTTP_MOVED_PERM;
import static java.net.HttpURLConnection.HTTP_MOVED_TEMP;
import static java.net.HttpURLConnection.HTTP_OK;
import static java.net.HttpURLConnection.HTTP_PARTIAL;
import static java.net.HttpURLConnection.HTTP_SEE_OTHER;

/**
 * {@link Source} that uses http resource as source for {@link ProxyCache}.
 *
 * @author Alexey Danilov (danikula@gmail.com).
 */
public class HttpUrlSource implements Source {

    private static final int MAX_REDIRECTS = 5;
    /** 播放路径有限超时，防止源站挂起导致缓存读取线程永久阻塞 */
    private static final int PLAYBACK_CONNECT_TIMEOUT_MS = 10_000;
    private static final int PLAYBACK_READ_TIMEOUT_MS = 15_000;
    private final SourceInfoStorage sourceInfoStorage;
    private final HeaderInjector headerInjector;
    private SourceInfo sourceInfo;
    private HttpURLConnection connection;
    private InputStream inputStream;

    public HttpUrlSource(String url) {
        this(url, SourceInfoStorageFactory.newEmptySourceInfoStorage());
    }

    public HttpUrlSource(String url, SourceInfoStorage sourceInfoStorage) {
        this(url, sourceInfoStorage, new EmptyHeadersInjector());
    }

    public HttpUrlSource(String url, SourceInfoStorage sourceInfoStorage, HeaderInjector headerInjector) {
        this.sourceInfoStorage = checkNotNull(sourceInfoStorage);
        this.headerInjector = checkNotNull(headerInjector);
        SourceInfo sourceInfo = sourceInfoStorage.get(url);
        this.sourceInfo = sourceInfo != null ? sourceInfo :
                new SourceInfo(url, Integer.MIN_VALUE, ProxyCacheUtils.getSupposablyMime(url));
    }

    public HttpUrlSource(HttpUrlSource source) {
        this.sourceInfo = source.sourceInfo;
        this.sourceInfoStorage = source.sourceInfoStorage;
        this.headerInjector = source.headerInjector;
    }

    @Override
    public synchronized long length() throws ProxyCacheException {
        if (sourceInfo.length == Integer.MIN_VALUE) {
            fetchContentInfo();
        }
        return sourceInfo.length;
    }

    @Override
    public void open(long offset) throws ProxyCacheException {
        try {
            connection = openConnection(offset, PLAYBACK_CONNECT_TIMEOUT_MS, PLAYBACK_READ_TIMEOUT_MS);
            int responseCode = connection.getResponseCode();
            String contentRange = connection.getHeaderField("Content-Range");
            // 源站忽略 Range 对非零偏移回 200 整包时必须拒绝，避免偏移缓存污染，交由上层回退直连
            if (!RangeResponseValidator.isAcceptable(responseCode, contentRange, offset)) {
                connection.disconnect();
                connection = null;
                throw new ProxyCacheException("Unexpected HTTP " + responseCode
                        + " for Range offset " + offset
                        + " (Content-Range: " + contentRange + ") from " + sourceInfo.url);
            }
            String mime = connection.getContentType();
            inputStream = new BufferedInputStream(connection.getInputStream(), DEFAULT_BUFFER_SIZE);
            long length = readSourceAvailableBytes(responseCode, contentRange, offset);
            this.sourceInfo = new SourceInfo(sourceInfo.url, length, mime);
            this.sourceInfoStorage.put(sourceInfo.url, sourceInfo);
        } catch (IOException e) {
            throw new ProxyCacheException("Error opening connection for " + sourceInfo.url + " with offset " + offset, e);
        }
    }

    private long readSourceAvailableBytes(int responseCode, String contentRange, long offset) {
        long contentLength = getContentLength(connection);
        if (responseCode == HTTP_OK) return contentLength;
        if (responseCode == HTTP_PARTIAL) {
            return RangeResponseValidator.resolveTotalLength(responseCode, contentRange, contentLength, offset);
        }
        return sourceInfo.length;
    }

    private long getContentLength(HttpURLConnection connection) {
        String contentLengthValue = connection.getHeaderField("Content-Length");
        if (contentLengthValue == null) return -1;
        try {
            return Long.parseLong(contentLengthValue);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public void close() throws ProxyCacheException {
        if (connection != null) {
            try {
                connection.disconnect();
            } catch (NullPointerException | IllegalArgumentException e) {
                String message = "Wait... but why? WTF!? " +
                        "Really shouldn't happen any more after fixing https://github.com/danikula/AndroidVideoCache/issues/43. " +
                        "If you read it on your device log, please, notify me danikula@gmail.com or create issue here " +
                        "https://github.com/danikula/AndroidVideoCache/issues.";
                throw new RuntimeException(message, e);
            } catch (ArrayIndexOutOfBoundsException e) {
                Logger.error("Error closing connection correctly. Should happen only on Android L. " +
                        "If anybody know how to fix it, please visit https://github.com/danikula/AndroidVideoCache/issues/88. " +
                        "Until good solution is not know, just ignore this issue.");
            }
        }
    }

    @Override
    public int read(byte[] buffer) throws ProxyCacheException {
        if (inputStream == null) {
            throw new ProxyCacheException("Error reading data from " + sourceInfo.url + ": connection is absent!");
        }
        try {
            return inputStream.read(buffer, 0, buffer.length);
        } catch (InterruptedIOException e) {
            throw new InterruptedProxyCacheException("Reading source " + sourceInfo.url + " is interrupted", e);
        } catch (IOException e) {
            throw new ProxyCacheException("Error reading data from " + sourceInfo.url, e);
        }
    }

    private void fetchContentInfo() throws ProxyCacheException {
        Logger.debug("Read content info from " + sourceInfo.url);
        HttpURLConnection urlConnection = null;
        InputStream inputStream = null;
        try {
            urlConnection = openConnection(0, PLAYBACK_CONNECT_TIMEOUT_MS, PLAYBACK_READ_TIMEOUT_MS);
            long length = getContentLength(urlConnection);
            String mime = urlConnection.getContentType();
            inputStream = urlConnection.getInputStream();
            this.sourceInfo = new SourceInfo(sourceInfo.url, length, mime);
            this.sourceInfoStorage.put(sourceInfo.url, sourceInfo);
            Logger.debug("Source info fetched: " + sourceInfo);
        } catch (IOException e) {
            Logger.error("Error fetching info from " + sourceInfo.url);
        } finally {
            ProxyCacheUtils.close(inputStream);
            if (urlConnection != null) {
                urlConnection.disconnect();
            }
        }
    }

    /** 校验上游源地址为合法外部 HTTP/HTTPS 地址（拒绝本地文件协议、userinfo 伪装与本地/私网主机） */
    static boolean isAllowedSourceUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return false;
        try {
            URL u = new URL(rawUrl);
            String proto = u.getProtocol();
            if (!"https".equalsIgnoreCase(proto) && !"http".equalsIgnoreCase(proto)) return false;
            if (u.getUserInfo() != null) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            String lower = host.toLowerCase(Locale.US);
            if ("localhost".equals(lower) || lower.endsWith(".local")) return false;
            if (lower.startsWith("127.") || lower.startsWith("10.")
                    || lower.startsWith("192.168.") || lower.startsWith("169.254.")
                    || lower.equals("0.0.0.0") || lower.equals("::1") || lower.equals("[::1]")) {
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void verifyResolvedAddressSafe(String host) throws ProxyCacheException {
        try {
            InetAddress[] addrs = InetAddress.getAllByName(host);
            for (InetAddress a : addrs) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress()
                        || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                        || a.isMulticastAddress()) {
                    throw new ProxyCacheException("Blocked private or loopback upstream address");
                }
            }
        } catch (ProxyCacheException e) {
            throw e;
        } catch (Exception ignored) {
            // 交由后续 connect 阶段处理 DNS 错误
        }
    }

    private HttpURLConnection openConnection(long offset, int connectTimeoutMs, int readTimeoutMs)
            throws IOException, ProxyCacheException {
        HttpURLConnection connection;
        boolean redirected;
        int redirectCount = 0;
        String url = this.sourceInfo.url;
        do {
            if (!isAllowedSourceUrl(url)) {
                throw new ProxyCacheException("Blocked disallowed upstream URL");
            }
            URL parsed = new URL(url);
            verifyResolvedAddressSafe(parsed.getHost());
            Logger.debug("Open connection " + (offset > 0 ? " with offset " + offset : ""));
            connection = (HttpURLConnection) parsed.openConnection();
            connection.setInstanceFollowRedirects(false);
            injectCustomHeaders(connection, url);
            if (offset > 0) {
                connection.setRequestProperty("Range", "bytes=" + offset + "-");
            }
            if (connectTimeoutMs > 0) {
                connection.setConnectTimeout(connectTimeoutMs);
            }
            if (readTimeoutMs > 0) {
                connection.setReadTimeout(readTimeoutMs);
            }
            int code = connection.getResponseCode();
            redirected = code == HTTP_MOVED_PERM || code == HTTP_MOVED_TEMP
                    || code == HTTP_SEE_OTHER || code == 307 || code == 308;
            if (redirected) {
                String loc = connection.getHeaderField("Location");
                connection.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new ProxyCacheException("Empty redirect location");
                }
                url = new URL(parsed, loc).toString();
                redirectCount++;
            }
            if (redirectCount > MAX_REDIRECTS) {
                throw new ProxyCacheException("Too many redirects: " + redirectCount);
            }
        } while (redirected);
        return connection;
    }

    private void injectCustomHeaders(HttpURLConnection connection, String url) {
        Map<String, String> extraHeaders = headerInjector.addHeaders(url);
        for (Map.Entry<String, String> header : extraHeaders.entrySet()) {
            connection.setRequestProperty(header.getKey(), header.getValue());
        }
    }

    public synchronized String getMime() throws ProxyCacheException {
        if (TextUtils.isEmpty(sourceInfo.mime)) {
            fetchContentInfo();
        }
        return sourceInfo.mime;
    }

    public String getUrl() {
        return sourceInfo.url;
    }

    @Override
    public String toString() {
        return "HttpUrlSource{sourceInfo='" + sourceInfo + "}";
    }
}
