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

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 播放页无水印视频保存到系统相册工具（兼容 Android 5.0–16）。
 *
 * 采用 8 KB 缓冲流式写临时文件后转存至 Movies/DyWatch，峰值堆内存低，适配 32 位低内存手表；
 * 仅放行外部 HTTP/HTTPS 地址并阻断回环与私网 IP。
 */
public final class VideoSaver {

    private static final String TAG = "vidsave";
    private static final String ALBUM_DIR = "DyWatch";
    private static final long MAX_VIDEO_BYTES = 200L * 1024L * 1024L;
    private static final int REQ_WRITE_STORAGE = 4208;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addNetworkInterceptor(new Interceptor() {
                @NonNull
                @Override
                public Response intercept(@NonNull Chain chain) throws IOException {
                    if (chain.connection() != null && chain.connection().socket() != null) {
                        InetAddress addr = chain.connection().socket().getInetAddress();
                        if (isPrivateOrLoopback(addr)) {
                            throw new IOException("拦截本地或私网视频地址");
                        }
                    }
                    return chain.proceed(chain.request());
                }
            })
            .build();

    public interface Callback {
        void onProgress(int percent);
        void onSaved(String hint);
        void onError(String message);
    }

    private static final class PendingRequest {
        final WeakReference<Activity> activityRef;
        final String videoUrl;
        final String awemeId;
        final WeakReference<Callback> callbackRef;

        PendingRequest(Activity act, String videoUrl, String awemeId, Callback cb) {
            this.activityRef = new WeakReference<>(act);
            this.videoUrl = videoUrl;
            this.awemeId = awemeId;
            this.callbackRef = new WeakReference<>(cb);
        }
    }

    private static PendingRequest sPending;

    private VideoSaver() {}

    public static void save(@NonNull Activity act, @Nullable String videoUrl,
                            @Nullable String awemeId, @NonNull Callback cb) {
        if (act.isFinishing() || act.isDestroyed()) return;
        if (!isSafeVideoUrl(videoUrl)) {
            cb.onError("视频地址无效");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                && ContextCompat.checkSelfPermission(act, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            sPending = new PendingRequest(act, videoUrl, awemeId, cb);
            ActivityCompat.requestPermissions(
                    act,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_WRITE_STORAGE);
            return;
        }
        startDownload(act, videoUrl, awemeId, cb);
    }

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
            cb.onError("未授予存储权限，无法保存视频");
            return;
        }
        startDownload(act, pending.videoUrl, pending.awemeId, cb);
    }

    private static void startDownload(final Activity act, final String videoUrl,
                                      final String awemeId, final Callback cb) {
        final Context appCtx = act.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File tmp = null;
                try {
                    tmp = File.createTempFile("dyvid_", ".mp4", appCtx.getCacheDir());
                    Request.Builder rb = new Request.Builder().url(videoUrl.trim());
                    for (Map.Entry<String, String> h : DouyinApi.playHeaders().entrySet()) {
                        rb.header(h.getKey(), h.getValue());
                    }
                    long totalBytes;
                    try (Response resp = HTTP.newCall(rb.build()).execute()) {
                        if (!resp.isSuccessful()) {
                            postError(act, cb, "下载失败（HTTP " + resp.code() + "）");
                            return;
                        }
                        ResponseBody body = resp.body();
                        if (body == null) {
                            postError(act, cb, "视频响应为空");
                            return;
                        }
                        long contentLength = body.contentLength();
                        if (contentLength > MAX_VIDEO_BYTES) {
                            postError(act, cb, "视频体积过大，无法保存");
                            return;
                        }
                        byte[] buf = new byte[8192];
                        long read = 0L;
                        int lastPct = -1;
                        try (InputStream in = body.byteStream();
                             FileOutputStream fos = new FileOutputStream(tmp)) {
                            int n;
                            while ((n = in.read(buf)) >= 0) {
                                read += n;
                                if (read > MAX_VIDEO_BYTES) {
                                    postError(act, cb, "视频超出保存大小上限");
                                    return;
                                }
                                fos.write(buf, 0, n);
                                if (contentLength > 0) {
                                    int pct = (int) Math.min(99L, read * 100L / contentLength);
                                    if (pct >= lastPct + 10) {
                                        lastPct = pct;
                                        postProgress(act, cb, pct);
                                    }
                                }
                            }
                            fos.flush();
                        }
                        totalBytes = read;
                    }
                    if (totalBytes < 1024L) {
                        postError(act, cb, "视频内容无效");
                        return;
                    }
                    String hint = writeVideoToGallery(appCtx, tmp, awemeId);
                    AppLog.i(TAG, "保存视频成功 bytes=" + totalBytes);
                    postSaved(act, cb, hint);
                } catch (Throwable e) {
                    AppLog.i(TAG, "保存视频失败: " + e.getClass().getSimpleName());
                    postError(act, cb, "保存失败，请稍后重试");
                } finally {
                    if (tmp != null) {
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    }
                }
            }
        }, "video-save").start();
    }

    private static String writeVideoToGallery(Context ctx, File src, @Nullable String awemeId)
            throws IOException {
        String suffix = (awemeId != null && awemeId.matches("[0-9A-Za-z_-]{4,32}"))
                ? awemeId : String.valueOf(System.currentTimeMillis());
        String name = "dywatch_" + suffix + ".mp4";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/" + ALBUM_DIR);
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("创建视频条目失败");
            boolean ok = false;
            try {
                try (InputStream is = new FileInputStream(src);
                     OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) throw new IOException("无法打开写入流");
                    copyStream(is, os);
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Video.Media.IS_PENDING, 0);
                cr.update(uri, done, null, null);
                ok = true;
                return "视频已保存到相册（Movies/" + ALBUM_DIR + "）";
            } finally {
                if (!ok) {
                    try { cr.delete(uri, null, null); } catch (Throwable ignored) {}
                }
            }
        }
        File dir = new File(getLegacyMoviesDir(), ALBUM_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建保存目录");
        }
        File target = new File(dir, name);
        boolean ok = false;
        try {
            try (InputStream is = new FileInputStream(src);
                 FileOutputStream fos = new FileOutputStream(target)) {
                copyStream(is, fos);
            }
            ok = true;
        } finally {
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
        MediaScannerConnection.scanFile(
                ctx, new String[]{target.getAbsolutePath()}, new String[]{"video/mp4"}, null);
        return "视频已保存到相册（Movies/" + ALBUM_DIR + "）";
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
    private static File getLegacyMoviesDir() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
    }

    static boolean isSafeVideoUrl(@Nullable String url) {
        if (url == null) return false;
        String u = url.trim();
        return u.length() > 10 && (u.startsWith("https://") || u.startsWith("http://"));
    }

    private static boolean isPrivateOrLoopback(@Nullable InetAddress addr) {
        if (addr == null) return false;
        return addr.isLoopbackAddress()
                || addr.isSiteLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isAnyLocalAddress()
                || addr.isMulticastAddress();
    }

    private static void postProgress(final Activity act, final Callback cb, final int pct) {
        act.runOnUiThread(() -> {
            if (!act.isFinishing() && !act.isDestroyed()) cb.onProgress(pct);
        });
    }

    private static void postSaved(final Activity act, final Callback cb, final String hint) {
        act.runOnUiThread(() -> {
            if (!act.isFinishing() && !act.isDestroyed()) cb.onSaved(hint);
        });
    }

    private static void postError(final Activity act, final Callback cb, final String msg) {
        act.runOnUiThread(() -> {
            if (!act.isFinishing() && !act.isDestroyed()) cb.onError(msg);
        });
    }
}
