package com.dywatch.app.net;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.dywatch.app.util.AppLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 应用内 APK 下载与安装辅助器。
 *
 * 特点：
 * - 仅落盘至应用私有 cacheDir/updates/ 目录，无需外部存储权限；
 * - 支持 GitHub 直连与公共加速镜像线路切换；
 * - 流式写入 .part 临时文件并同步计算 SHA-256，校验 ZIP 魔数与摘要通过后再原子重命名；
 * - 校验失败自动清理损坏文件并向界面返回通俗提示。
 */
public final class ApkUpdater {

    private static final String TAG = "update";
    private static final String DIR_NAME = "updates";
    private static final long MAX_APK_BYTES = 150L * 1024L * 1024L;
    private static final int MAX_SUMS_BYTES = 32 * 1024;
    private static final int MAX_RESUME_RETRIES = 3;
    private static final long[] RETRY_BACKOFF_MS = { 1500L, 3000L, 5000L };
    private static final long WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static final int ROUTE_DIRECT = 0;
    public static final int ROUTE_MIRROR_1 = 1;
    public static final int ROUTE_MIRROR_2 = 2;
    public static final int ROUTE_COUNT = 3;

    private static final String[] ROUTE_LABELS = {
            "GitHub 直连",
            "镜像加速 1",
            "镜像加速 2"
    };

    private static final String[] MIRROR_PREFIXES = {
            "",
            "https://ghfast.top/",
            "https://gh-proxy.com/"
    };

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    public interface Callback {
        void onProgress(long downloadedBytes, long totalBytes);
        void onCompleted(File apkFile);
        void onCancelled();
        void onError(String message);
    }

    public static final class DownloadHandle {
        private final AtomicBoolean mCancelled = new AtomicBoolean(false);
        private volatile Call mCall;

        void attachCall(Call call) {
            mCall = call;
            if (mCancelled.get() && call != null) call.cancel();
        }

        public void cancel() {
            mCancelled.set(true);
            Call c = mCall;
            if (c != null) c.cancel();
        }

        public boolean isCancelled() {
            return mCancelled.get();
        }
    }

    private ApkUpdater() {}

    public static String routeLabel(int routeIndex) {
        int idx = normalizeRoute(routeIndex);
        return ROUTE_LABELS[idx];
    }

    public static int nextRoute(int routeIndex) {
        return (normalizeRoute(routeIndex) + 1) % ROUTE_COUNT;
    }

    static int normalizeRoute(int routeIndex) {
        if (routeIndex < 0 || routeIndex >= ROUTE_COUNT) return ROUTE_DIRECT;
        return routeIndex;
    }

    /** 按所选线路拼装下载地址（仅对 https://github.com/ 链接附加加速前缀） */
    public static String buildDownloadUrl(String rawUrl, int routeIndex) {
        if (rawUrl == null) return "";
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return "";
        int idx = normalizeRoute(routeIndex);
        if (idx == ROUTE_DIRECT) return trimmed;
        if (trimmed.startsWith("https://github.com/")) {
            return MIRROR_PREFIXES[idx] + trimmed;
        }
        return trimmed;
    }

    /** 生成安全的本地安装包文件名（消除路径穿越与非法字符） */
    public static String safeApkFileName(String version, String flavor) {
        String v = sanitizeToken(version, "latest");
        String f = sanitizeToken(flavor, "webview");
        return "dywatch-" + v + "-" + f + ".apk";
    }

    private static String sanitizeToken(String raw, String fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_') {
                sb.append(c);
            }
        }
        String cleaned = sb.toString().replace("..", "");
        while (cleaned.startsWith(".") || cleaned.startsWith("-")) {
            cleaned = cleaned.substring(1);
        }
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    public static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb);
        double kb = bytes / 1024.0;
        return String.format(Locale.US, "%.0f KB", Math.max(1.0, kb));
    }

    public static File updatesDir(Context ctx) {
        Context app = ctx.getApplicationContext();
        File base = null;
        // API 21-23 通过 file:// 调起系统安装器，需放在外部缓存目录避免私有目录 EACCES
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            base = app.getExternalCacheDir();
        }
        if (base == null) {
            base = app.getCacheDir();
        }
        File dir = new File(base, DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /** 清理过期安装包与残余临时文件，保留目标版本安装包及其断点续传 .part 文件 */
    public static void cleanupOldApks(Context ctx, @Nullable String keepFileName) {
        try {
            File dir = updatesDir(ctx);
            File[] files = dir.listFiles();
            if (files == null) return;
            String keepPart = (keepFileName == null || keepFileName.isEmpty())
                    ? null : (keepFileName + ".part");
            for (File f : files) {
                if (!f.isFile()) continue;
                String name = f.getName();
                if (keepFileName != null && keepFileName.equals(name)) continue;
                if (keepPart != null && keepPart.equals(name)) continue;
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {}
    }

    /** 返回当前版本已缓存的有效断点续传字节数（供 UI 显示「继续下载」） */
    public static long partialDownloadedBytes(Context ctx, UpdateChecker.UpdateInfo info, String flavor) {
        if (info == null || info.version == null || info.version.isEmpty()) return 0L;
        File part = new File(updatesDir(ctx), safeApkFileName(info.version, flavor) + ".part");
        if (!part.isFile()) return 0L;
        long len = part.length();
        if (len < 4L || len > MAX_APK_BYTES) return 0L;
        if (info.apkSize > 0 && len >= info.apkSize) return 0L;
        return hasZipMagic(part) ? len : 0L;
    }

    /** 解析 HTTP 206 Content-Range 起始偏移（如 "bytes 1024-2047/4096" -> 1024，非法返回 -1） */
    static long parseContentRangeStart(@Nullable String header) {
        if (header == null) return -1L;
        String s = header.trim();
        if (!s.regionMatches(true, 0, "bytes ", 0, 6)) return -1L;
        int dash = s.indexOf('-', 6);
        if (dash <= 6) return -1L;
        try {
            long start = Long.parseLong(s.substring(6, dash).trim());
            return start >= 0L ? start : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** 解析 HTTP 206 Content-Range 总字节数（如 "bytes 1024-2047/4096" -> 4096，未知返回 -1） */
    static long parseContentRangeTotal(@Nullable String header) {
        if (header == null) return -1L;
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= header.length()) return -1L;
        String tail = header.substring(slash + 1).trim();
        if ("*".equals(tail)) return -1L;
        try {
            long total = Long.parseLong(tail);
            return total > 0L ? total : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** 检查是否已存在完整的同版本缓存安装包（避免重复消耗流量） */
    @Nullable
    public static File findValidCachedApk(Context ctx, UpdateChecker.UpdateInfo info, String flavor) {
        if (info == null || info.version == null || info.version.isEmpty()) return null;
        File target = new File(updatesDir(ctx), safeApkFileName(info.version, flavor));
        if (!target.isFile() || target.length() < 64 * 1024L) return null;
        if (info.apkSize > 0 && target.length() != info.apkSize) return null;
        if (!hasZipMagic(target)) return null;
        if (info.apkSha256 != null && !info.apkSha256.isEmpty()) {
            String actual = computeFileSha256(target);
            if (!info.apkSha256.equalsIgnoreCase(actual)) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                return null;
            }
        }
        return target;
    }

    /** 启动后台流式下载任务，返回可随时取消的句柄 */
    public static DownloadHandle download(final Context ctx,
                                          final UpdateChecker.UpdateInfo info,
                                          final String flavor,
                                          final int routeIndex,
                                          final Callback callback) {
        final DownloadHandle handle = new DownloadHandle();
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                runDownload(app, info, flavor, routeIndex, handle, callback);
            }
        }, "apk-updater").start();
        return handle;
    }

    private static void runDownload(Context app,
                                    UpdateChecker.UpdateInfo info,
                                    String flavor,
                                    int routeIndex,
                                    DownloadHandle handle,
                                    Callback cb) {
        if (info == null || info.apkUrl == null || info.apkUrl.isEmpty()) {
            cb.onError("未找到可用的安装包地址");
            return;
        }
        PowerManager.WakeLock wakeLock = acquireDownloadWakeLock(app);
        String fileName = safeApkFileName(info.version, flavor);
        File dir = updatesDir(app);
        File target = new File(dir, fileName);
        File part = new File(dir, fileName + ".part");
        boolean deletePartOnExit = false;

        try {
            String expectedSha = info.apkSha256 == null ? "" : info.apkSha256.trim().toLowerCase(Locale.US);
            if (expectedSha.isEmpty() && info.sumsUrl != null && !info.sumsUrl.isEmpty()
                    && info.apkName != null && !info.apkName.isEmpty()) {
                expectedSha = fetchSha256FromSums(info.sumsUrl, info.apkName, routeIndex, handle);
                if (handle.isCancelled()) {
                    deletePartOnExit = true;
                    cb.onCancelled();
                    return;
                }
            }

            String url = buildDownloadUrl(info.apkUrl, routeIndex);
            AppLog.i(TAG, "开始应用内下载 route=" + routeLabel(routeIndex) + " file=" + fileName);

            long downloaded = 0L;
            long total = info.apkSize;
            boolean streamCompleted = false;

            for (int attempt = 0; attempt <= MAX_RESUME_RETRIES; attempt++) {
                if (handle.isCancelled()) {
                    deletePartOnExit = true;
                    cb.onCancelled();
                    return;
                }
                long resumeFrom = 0L;
                if (part.isFile() && part.length() >= 4L && part.length() <= MAX_APK_BYTES
                        && hasZipMagic(part)
                        && (info.apkSize <= 0 || part.length() < info.apkSize)) {
                    resumeFrom = part.length();
                } else if (part.exists()) {
                    // 清理损坏或不可续传的残留片段
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                }

                Request.Builder rb = new Request.Builder()
                        .url(url)
                        .header("User-Agent", "wanshang-yinfu");
                if (resumeFrom > 0L) {
                    rb.header("Range", "bytes=" + resumeFrom + "-");
                    AppLog.i(TAG, "断点续传 attempt=" + attempt + " from=" + resumeFrom);
                }
                Call call = CLIENT.newCall(rb.build());
                handle.attachCall(call);

                try (Response resp = call.execute()) {
                    if (handle.isCancelled()) {
                        deletePartOnExit = true;
                        cb.onCancelled();
                        return;
                    }
                    int code = resp.code();
                    if (code == 416) {
                        if (info.apkSize > 0 && resumeFrom == info.apkSize) {
                            downloaded = resumeFrom;
                            total = info.apkSize;
                            streamCompleted = true;
                            break;
                        }
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        continue;
                    }
                    if (code != 200 && code != 206) {
                        if (code >= 500 && attempt < MAX_RESUME_RETRIES) {
                            if (!sleepCancelable(handle, RETRY_BACKOFF_MS[attempt])) {
                                deletePartOnExit = true;
                                cb.onCancelled();
                                return;
                            }
                            continue;
                        }
                        cb.onError("下载失败（HTTP " + code + "），可切换线路重试");
                        return;
                    }
                    ResponseBody body = resp.body();
                    if (body == null) {
                        cb.onError("下载响应为空，请稍后重试");
                        return;
                    }

                    boolean append = false;
                    if (code == 206 && resumeFrom > 0L) {
                        long rangeStart = parseContentRangeStart(resp.header("Content-Range"));
                        long rangeTotal = parseContentRangeTotal(resp.header("Content-Range"));
                        if (rangeStart == resumeFrom) {
                            append = true;
                            downloaded = resumeFrom;
                            if (rangeTotal > 0L) total = rangeTotal;
                            else if (body.contentLength() > 0L) total = resumeFrom + body.contentLength();
                        }
                    }
                    if (!append) {
                        downloaded = 0L;
                        long cl = body.contentLength();
                        if (cl > 0L) total = cl;
                        else if (info.apkSize > 0L) total = info.apkSize;
                    }
                    if (total > MAX_APK_BYTES) {
                        deletePartOnExit = true;
                        cb.onError("安装包体积异常，已中止下载");
                        return;
                    }

                    byte[] buf = new byte[16 * 1024];
                    byte[] headerBuf = new byte[4];
                    int headerLen = 0;
                    boolean checkedHeader = append;
                    long lastReportMs = 0L;
                    if (append) {
                        cb.onProgress(downloaded, total);
                    }

                    try (InputStream in = body.byteStream();
                         FileOutputStream fos = new FileOutputStream(part, append)) {
                        int n;
                        while ((n = in.read(buf)) >= 0) {
                            if (handle.isCancelled()) {
                                deletePartOnExit = true;
                                cb.onCancelled();
                                return;
                            }
                            if (!checkedHeader) {
                                int take = Math.min(4 - headerLen, n);
                                System.arraycopy(buf, 0, headerBuf, headerLen, take);
                                headerLen += take;
                                if (headerLen == 4) {
                                    checkedHeader = true;
                                    if (headerBuf[0] != 0x50 || headerBuf[1] != 0x4B
                                            || headerBuf[2] != 0x03 || headerBuf[3] != 0x04) {
                                        deletePartOnExit = true;
                                        cb.onError("下载到的文件格式无效，请切换线路重试");
                                        return;
                                    }
                                }
                            }
                            downloaded += n;
                            if (downloaded > MAX_APK_BYTES) {
                                deletePartOnExit = true;
                                cb.onError("安装包超出大小上限，已中止下载");
                                return;
                            }
                            fos.write(buf, 0, n);
                            long now = System.currentTimeMillis();
                            if (now - lastReportMs >= 150L) {
                                lastReportMs = now;
                                cb.onProgress(downloaded, total);
                            }
                        }
                        fos.flush();
                    }

                    if (handle.isCancelled()) {
                        deletePartOnExit = true;
                        cb.onCancelled();
                        return;
                    }
                    if (!checkedHeader) {
                        deletePartOnExit = true;
                        cb.onError("下载到的文件格式无效，请切换线路重试");
                        return;
                    }
                    if (total > 0L && downloaded < total && attempt < MAX_RESUME_RETRIES) {
                        AppLog.i(TAG, "流提前结束（" + downloaded + "/" + total + "），准备自动续传");
                        if (!sleepCancelable(handle, RETRY_BACKOFF_MS[attempt])) {
                            deletePartOnExit = true;
                            cb.onCancelled();
                            return;
                        }
                        continue;
                    }
                    streamCompleted = true;
                    break;
                } catch (IOException e) {
                    if (handle.isCancelled()) {
                        deletePartOnExit = true;
                        cb.onCancelled();
                        return;
                    }
                    AppLog.i(TAG, "应用内下载中断 attempt=" + attempt + ": "
                            + e.getClass().getSimpleName());
                    if (attempt < MAX_RESUME_RETRIES) {
                        if (!sleepCancelable(handle, RETRY_BACKOFF_MS[attempt])) {
                            deletePartOnExit = true;
                            cb.onCancelled();
                            return;
                        }
                        continue;
                    }
                    cb.onError("网络连接中断（已保留下载进度，可点击重试继续）");
                    return;
                }
            }

            if (!streamCompleted) {
                cb.onError("网络连接中断（已保留下载进度，可点击重试继续）");
                return;
            }

            cb.onProgress(downloaded, total > 0 ? total : downloaded);

            if (downloaded < 64 * 1024L || (info.apkSize > 0 && downloaded != info.apkSize)
                    || !hasZipMagic(part)) {
                deletePartOnExit = true;
                cb.onError("安装包不完整，请重试");
                return;
            }
            if (!expectedSha.isEmpty()) {
                String actualSha = computeFileSha256(part);
                if (!expectedSha.equalsIgnoreCase(actualSha)) {
                    AppLog.i(TAG, "安装包完整性校验不匹配，已删除临时文件");
                    deletePartOnExit = true;
                    cb.onError("安装包不完整，请切换线路重试");
                    return;
                }
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!part.renameTo(target)) {
                deletePartOnExit = true;
                cb.onError("保存安装包失败，请检查可用空间");
                return;
            }
            cleanupOldApks(app, fileName);
            AppLog.i(TAG, "应用内更新下载完成 bytes=" + downloaded);
            cb.onCompleted(target);
        } catch (Exception e) {
            if (handle.isCancelled()) {
                deletePartOnExit = true;
                cb.onCancelled();
                return;
            }
            AppLog.i(TAG, "应用内下载异常: " + e.getClass().getSimpleName());
            cb.onError("下载异常，可切换线路后重试");
        } finally {
            if (deletePartOnExit) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            releaseWakeLockQuietly(wakeLock);
        }
    }

    @Nullable
    private static PowerManager.WakeLock acquireDownloadWakeLock(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return null;
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "dywatch:apk_download");
            wl.setReferenceCounted(false);
            wl.acquire(WAKE_LOCK_TIMEOUT_MS);
            return wl;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void releaseWakeLockQuietly(@Nullable PowerManager.WakeLock wl) {
        if (wl == null) return;
        try {
            if (wl.isHeld()) wl.release();
        } catch (Throwable ignored) {}
    }

    private static boolean sleepCancelable(DownloadHandle handle, long ms) {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (handle.isCancelled()) return false;
            try {
                Thread.sleep(Math.min(200L, Math.max(10L, deadline - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                return !handle.isCancelled();
            }
        }
        return !handle.isCancelled();
    }

    private static String fetchSha256FromSums(String sumsUrl, String apkName,
                                              int routeIndex, DownloadHandle handle) {
        try {
            Request req = new Request.Builder()
                    .url(buildDownloadUrl(sumsUrl, routeIndex))
                    .header("User-Agent", "wanshang-yinfu")
                    .build();
            Call call = CLIENT.newCall(req);
            handle.attachCall(call);
            if (handle.isCancelled()) return "";
            try (Response resp = call.execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return "";
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int total = 0;
                try (InputStream in = resp.body().byteStream()) {
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (handle.isCancelled()) return "";
                        total += n;
                        if (total > MAX_SUMS_BYTES) return "";
                        out.write(buf, 0, n);
                    }
                }
                return UpdateChecker.parseExpectedSha256(
                        new String(out.toByteArray(), "UTF-8"), apkName);
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 构造拉起系统安装器的 Intent（API 24+ 走 FileProvider，API 21–23 走 file URI） */
    public static Intent buildInstallIntent(@NonNull Context ctx, @NonNull File apkFile) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Uri uri;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            uri = FileProvider.getUriForFile(
                    ctx, ctx.getPackageName() + ".fileprovider", apkFile);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            uri = Uri.fromFile(apkFile);
        }
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        return intent;
    }

    private static boolean hasZipMagic(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] b = new byte[4];
            return fis.read(b) == 4
                    && b[0] == 0x50 && b[1] == 0x4B
                    && b[2] == 0x03 && b[3] == 0x04;
        } catch (IOException e) {
            return false;
        }
    }

    private static String computeFileSha256(File file) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            try (FileInputStream fis = new FileInputStream(file)) {
                int n;
                while ((n = fis.read(buf)) >= 0) {
                    md.update(buf, 0, n);
                }
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
