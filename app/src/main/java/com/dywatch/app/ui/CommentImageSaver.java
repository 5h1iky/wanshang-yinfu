package com.dywatch.app.ui;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.WebOriginPolicy;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 评论图片与表情贴纸保存到系统相册工具（兼容 Android 5.0–16）。
 *
 * - Android 10+ 走 {@link MediaStore} 分区存储（Pictures/DyWatch），无需存储权限；
 * - Android 6–9 按需申请 {@code WRITE_EXTERNAL_STORAGE}（Android 5.x 安装即授权）；
 * - 仅允许受信任 HTTPS 图床下载并逐跳校验重定向与私网地址；
 * - 采用 8 KB 缓冲流式落盘，先验证文件魔数与 Content-Type 双重匹配，上限 20 MB，峰值堆内存 < 32 KB。
 */
public final class CommentImageSaver {

    private static final String TAG = "imgsave";
    private static final String ALBUM_DIR = "DyWatch";
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final int MAGIC_PEEK_BYTES = 16;
    private static final int REQ_WRITE_STORAGE = 4207;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .addNetworkInterceptor(new Interceptor() {
                @NonNull
                @Override
                public Response intercept(@NonNull Chain chain) throws IOException {
                    Request req = chain.request();
                    if (!req.isHttps() || !WebOriginPolicy.isTrustedImageHost(req.url().host())) {
                        throw new IOException("拦截非受信任图片下载跳转");
                    }
                    if (chain.connection() != null && chain.connection().socket() != null) {
                        InetAddress addr = chain.connection().socket().getInetAddress();
                        if (isPrivateOrLoopback(addr)) {
                            throw new IOException("拦截本地或私网地址下载");
                        }
                    }
                    return chain.proceed(req);
                }
            })
            .build();

    public interface Callback {
        void onSaved(String hint);
        void onError(String message);
    }

    static final class ImageFormat {
        final String mime;
        final String ext;

        ImageFormat(String mime, String ext) {
            this.mime = mime;
            this.ext = ext;
        }
    }

    private static final class PendingRequest {
        final WeakReference<Activity> activityRef;
        final String primaryUrl;
        final String fallbackUrl;
        final WeakReference<Callback> callbackRef;

        PendingRequest(Activity act, String primaryUrl, String fallbackUrl, Callback cb) {
            this.activityRef = new WeakReference<>(act);
            this.primaryUrl = primaryUrl;
            this.fallbackUrl = fallbackUrl;
            this.callbackRef = new WeakReference<>(cb);
        }
    }

    private static PendingRequest sPending;

    private CommentImageSaver() {}

    /** 保存图片至系统相册（必要时在 Android 6–9 触发运行时权限请求） */
    public static void save(@NonNull Activity act, @Nullable String primaryUrl,
                            @Nullable String fallbackUrl, @NonNull Callback cb) {
        if (act.isFinishing() || act.isDestroyed()) return;
        if (!isSafeDownloadUrl(primaryUrl) && !isSafeDownloadUrl(fallbackUrl)) {
            cb.onError("图片地址无效");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                && ContextCompat.checkSelfPermission(act, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            sPending = new PendingRequest(act, primaryUrl, fallbackUrl, cb);
            ActivityCompat.requestPermissions(
                    act,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_WRITE_STORAGE);
            return;
        }
        startDownloadAndSave(act, primaryUrl, fallbackUrl, cb);
    }

    /** 由 {@link UiActivity#onRequestPermissionsResult} 转发权限结果 */
    static void onRequestPermissionsResult(int requestCode, @NonNull int[] grantResults) {
        if (requestCode != REQ_WRITE_STORAGE) return;
        PendingRequest pending = sPending;
        sPending = null;
        if (pending == null) return;
        Activity act = pending.activityRef.get();
        Callback cb = pending.callbackRef.get();
        if (act == null || act.isFinishing() || act.isDestroyed() || cb == null) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            cb.onError("未授予存储权限，无法保存图片");
            return;
        }
        startDownloadAndSave(act, pending.primaryUrl, pending.fallbackUrl, cb);
    }

    private static void startDownloadAndSave(final Activity act,
                                             final String primaryUrl,
                                             final String fallbackUrl,
                                             final Callback cb) {
        final Context appCtx = act.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                TempImage img = null;
                Exception lastErr = null;
                String[] candidates = {primaryUrl, fallbackUrl};
                for (String url : candidates) {
                    if (!isSafeDownloadUrl(url)) continue;
                    try {
                        img = downloadToTempFile(appCtx, url);
                        break;
                    } catch (Exception e) {
                        lastErr = e;
                    }
                }
                if (img == null) {
                    AppLog.i(TAG, "下载图片失败: "
                            + (lastErr == null ? "no_url" : lastErr.getClass().getSimpleName()));
                    postError(act, cb, "下载失败，请稍后重试");
                    return;
                }
                try {
                    String savedHint = writeToGallery(appCtx, img.file, img.format);
                    AppLog.i(TAG, "保存图片成功 ext=" + img.format.ext + " bytes=" + img.bytes);
                    postSaved(act, cb, savedHint);
                } catch (Throwable e) {
                    AppLog.i(TAG, "写入相册失败: " + e.getClass().getSimpleName());
                    postError(act, cb, "写入相册失败：" + e.getClass().getSimpleName());
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    img.file.delete();
                }
            }
        }, "comment-img-save").start();
    }

    private static TempImage downloadToTempFile(Context ctx, String url) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .header("Referer", "https://www.douyin.com/")
                .header("User-Agent", DouyinApi.UA)
                .build();
        File tmp = File.createTempFile("dyimg_", ".tmp", ctx.getCacheDir());
        boolean ok = false;
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("响应为空");
            String contentType = resp.header("Content-Type", "");
            BufferedInputStream in = new BufferedInputStream(body.byteStream(), 8192);
            in.mark(MAGIC_PEEK_BYTES);
            byte[] header = new byte[MAGIC_PEEK_BYTES];
            int headerRead = readAtMost(in, header, MAGIC_PEEK_BYTES);
            if (headerRead < 12) {
                throw new IOException("图片数据过短");
            }
            byte[] sample = new byte[headerRead];
            System.arraycopy(header, 0, sample, 0, headerRead);
            ImageFormat fmt = detectFormat(contentType, url, sample);
            if (fmt == null) {
                throw new IOException("非有效图片格式");
            }
            in.reset();

            long total = 0;
            byte[] buf = new byte[8192];
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    total += n;
                    if (total > MAX_IMAGE_BYTES) {
                        throw new IOException("图片超过大小上限");
                    }
                    fos.write(buf, 0, n);
                }
                fos.flush();
            }
            ok = true;
            return new TempImage(tmp, fmt, total);
        } finally {
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static int readAtMost(InputStream in, byte[] buf, int maxLen) throws IOException {
        int offset = 0;
        while (offset < maxLen) {
            int n = in.read(buf, offset, maxLen - offset);
            if (n < 0) break;
            offset += n;
        }
        return offset;
    }

    private static String writeToGallery(Context ctx, File sourceFile, ImageFormat fmt)
            throws IOException {
        String name = "dywatch_" + System.currentTimeMillis() + "." + fmt.ext;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, fmt.mime);
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + ALBUM_DIR);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("创建相册条目失败");
            boolean completed = false;
            try {
                try (InputStream is = new FileInputStream(sourceFile);
                     OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) throw new IOException("无法打开写入流");
                    copyStream(is, os);
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(uri, done, null, null);
                completed = true;
                return "已保存到相册（Pictures/" + ALBUM_DIR + "）";
            } finally {
                if (!completed) {
                    try { cr.delete(uri, null, null); } catch (Throwable ignored) {}
                }
            }
        }

        File dir = new File(getLegacyPicturesDir(), ALBUM_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建保存目录");
        }
        File target = new File(dir, name);
        boolean completed = false;
        try {
            try (InputStream is = new FileInputStream(sourceFile);
                 FileOutputStream fos = new FileOutputStream(target)) {
                copyStream(is, fos);
            }
            completed = true;
        } finally {
            if (!completed) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
        MediaScannerConnection.scanFile(
                ctx, new String[]{target.getAbsolutePath()}, new String[]{fmt.mime}, null);
        return "已保存到相册（Pictures/" + ALBUM_DIR + "）";
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    @SuppressWarnings("deprecation")
    private static File getLegacyPicturesDir() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
    }

    private static void postSaved(final Activity act, final Callback cb, final String hint) {
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!act.isFinishing() && !act.isDestroyed()) cb.onSaved(hint);
            }
        });
    }

    private static void postError(final Activity act, final Callback cb, final String msg) {
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!act.isFinishing() && !act.isDestroyed()) cb.onError(msg);
            }
        });
    }

    /** 仅允许无 userinfo 的受信任 HTTPS 图床地址，拒绝明文、本地文件及非第一方域 */
    static boolean isSafeDownloadUrl(@Nullable String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        return trimmed.length() > 10 && WebOriginPolicy.isTrustedImageUrl(trimmed);
    }

    private static boolean isPrivateOrLoopback(@Nullable InetAddress addr) {
        if (addr == null) return false;
        return addr.isLoopbackAddress()
                || addr.isSiteLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isAnyLocalAddress()
                || addr.isMulticastAddress();
    }

    /**
     * 文件魔数与 Content-Type 双重校验：
     * 1. 文件头部魔数必须明确命中 JPEG/PNG/GIF/WEBP 之一（拒绝伪装成图片的 HTML/脚本/杂乱字节）；
     * 2. 若响应返回了非空 Content-Type，则必须为 image/* 或通用二进制流（application/octet-stream），
     *    显式拒绝 text/html、application/javascript 等非图片类型（防止多义文件）。
     */
    @Nullable
    static ImageFormat detectFormat(@Nullable String contentType,
                                    @Nullable String url,
                                    @Nullable byte[] bytes) {
        if (bytes == null || bytes.length < 12) return null;
        if (!isCompatibleContentType(contentType)) return null;
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return new ImageFormat("image/jpeg", "jpg");
        }
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return new ImageFormat("image/png", "png");
        }
        if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8') {
            return new ImageFormat("image/gif", "gif");
        }
        if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return new ImageFormat("image/webp", "webp");
        }
        return null;
    }

    private static boolean isCompatibleContentType(@Nullable String contentType) {
        if (contentType == null) return true;
        String ct = contentType.trim().toLowerCase(Locale.US);
        if (ct.isEmpty()) return true;
        int semi = ct.indexOf(';');
        if (semi >= 0) ct = ct.substring(0, semi).trim();
        return ct.startsWith("image/")
                || "application/octet-stream".equals(ct)
                || "binary/octet-stream".equals(ct);
    }

    private static final class TempImage {
        final File file;
        final ImageFormat format;
        final long bytes;

        TempImage(File file, ImageFormat format, long bytes) {
            this.file = file;
            this.format = format;
            this.bytes = bytes;
        }
    }
}
