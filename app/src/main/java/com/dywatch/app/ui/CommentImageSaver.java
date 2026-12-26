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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 评论图片与表情贴纸保存到系统相册工具（兼容 Android 5.0–16）。
 *
 * - Android 10+ 走 {@link MediaStore} 分区存储（Pictures/DyWatch），无需存储权限；
 * - Android 6–9 按需申请 {@code WRITE_EXTERNAL_STORAGE}（Android 5.x 安装即授权）；
 * - 仅允许 HTTPS 图床下载，校验证书类型/魔数并限制单张上限 20 MB，日志不记录带签名的完整 URL。
 */
public final class CommentImageSaver {

    private static final String TAG = "imgsave";
    private static final String ALBUM_DIR = "DyWatch";
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final int REQ_WRITE_STORAGE = 4207;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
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
        final Callback callback;

        PendingRequest(Activity act, String primaryUrl, String fallbackUrl, Callback cb) {
            this.activityRef = new WeakReference<>(act);
            this.primaryUrl = primaryUrl;
            this.fallbackUrl = fallbackUrl;
            this.callback = cb;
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
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            pending.callback.onError("未授予存储权限，无法保存图片");
            return;
        }
        startDownloadAndSave(act, pending.primaryUrl, pending.fallbackUrl, pending.callback);
    }

    private static void startDownloadAndSave(final Activity act,
                                             final String primaryUrl,
                                             final String fallbackUrl,
                                             final Callback cb) {
        final Context appCtx = act.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                DownloadedImage img = null;
                Exception lastErr = null;
                String[] candidates = {primaryUrl, fallbackUrl};
                for (String url : candidates) {
                    if (!isSafeDownloadUrl(url)) continue;
                    try {
                        img = downloadImage(url);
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
                    String savedHint = writeToGallery(appCtx, img.bytes, img.format);
                    AppLog.i(TAG, "保存图片成功 ext=" + img.format.ext + " bytes=" + img.bytes.length);
                    postSaved(act, cb, savedHint);
                } catch (Exception e) {
                    AppLog.i(TAG, "写入相册失败: " + e.getClass().getSimpleName());
                    postError(act, cb, "写入相册失败：" + e.getClass().getSimpleName());
                }
            }
        }, "comment-img-save").start();
    }

    private static DownloadedImage downloadImage(String url) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .header("Referer", "https://www.douyin.com/")
                .header("User-Agent", DouyinApi.UA)
                .build();
        try (Response resp = HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("响应为空");
            String contentType = resp.header("Content-Type", "");
            byte[] bytes = readLimited(body.byteStream(), MAX_IMAGE_BYTES);
            ImageFormat fmt = detectFormat(contentType, url, bytes);
            if (fmt == null) {
                throw new IOException("非有效图片格式");
            }
            return new DownloadedImage(bytes, fmt);
        }
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("图片超过大小上限");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String writeToGallery(Context ctx, byte[] data, ImageFormat fmt)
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
            try {
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) throw new IOException("无法打开写入流");
                    os.write(data);
                    os.flush();
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(uri, done, null, null);
                return "已保存到相册（Pictures/" + ALBUM_DIR + "）";
            } catch (IOException | RuntimeException e) {
                try { cr.delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
        }

        File dir = new File(getLegacyPicturesDir(), ALBUM_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建保存目录");
        }
        File target = new File(dir, name);
        try (FileOutputStream fos = new FileOutputStream(target)) {
            fos.write(data);
            fos.flush();
        }
        MediaScannerConnection.scanFile(
                ctx, new String[]{target.getAbsolutePath()}, new String[]{fmt.mime}, null);
        return "已保存到相册（Pictures/" + ALBUM_DIR + "）";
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

    /** 仅允许 HTTPS 下载地址，拒绝明文或本地文件协议 */
    static boolean isSafeDownloadUrl(@Nullable String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        return trimmed.length() > 10 && trimmed.startsWith("https://");
    }

    /** 按魔数、响应头 Content-Type 与 URL 后缀识别图片格式；非有效图片返回 null */
    @Nullable
    static ImageFormat detectFormat(@Nullable String contentType,
                                    @Nullable String url,
                                    @Nullable byte[] bytes) {
        if (bytes == null || bytes.length < 12) return null;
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
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.US);
        if (ct.startsWith("image/jpeg") || ct.startsWith("image/jpg")) {
            return new ImageFormat("image/jpeg", "jpg");
        }
        if (ct.startsWith("image/png")) return new ImageFormat("image/png", "png");
        if (ct.startsWith("image/webp")) return new ImageFormat("image/webp", "webp");
        if (ct.startsWith("image/gif")) return new ImageFormat("image/gif", "gif");
        if (url != null && !url.isEmpty()) {
            int q = url.indexOf('?');
            String path = (q >= 0 ? url.substring(0, q) : url).toLowerCase(Locale.US);
            if (ct.startsWith("image/") && (path.endsWith(".jpg") || path.endsWith(".jpeg"))) {
                return new ImageFormat("image/jpeg", "jpg");
            }
            if (ct.startsWith("image/") && path.endsWith(".png")) {
                return new ImageFormat("image/png", "png");
            }
            if (ct.startsWith("image/") && path.endsWith(".webp")) {
                return new ImageFormat("image/webp", "webp");
            }
            if (ct.startsWith("image/") && path.endsWith(".gif")) {
                return new ImageFormat("image/gif", "gif");
            }
        }
        return null;
    }

    private static final class DownloadedImage {
        final byte[] bytes;
        final ImageFormat format;

        DownloadedImage(byte[] bytes, ImageFormat format) {
            this.bytes = bytes;
            this.format = format;
        }
    }
}
