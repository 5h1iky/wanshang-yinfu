package com.dywatch.app.cache;

import android.content.Context;

import com.danikula.videocache.HttpProxyCacheServer;
import com.danikula.videocache.headers.HeaderInjector;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;

import java.io.File;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class ProxyVideoCacheManager {

    /** 视频缓存上限（128MB，兼顾手表存储空间与预加载命中率） */
    private static final long MAX_CACHE_BYTES = 128L * 1024 * 1024;

    /** 连续代理播放失败达到该阈值后，当前进程自动降级为直连播放 */
    private static final int PROXY_FAILURE_LIMIT = 2;

    /** 代理实例；构造失败时为 null。 */
    private static volatile HttpProxyCacheServer sharedProxy;

    /** 代理是否已被判定不可用（进程内）。置位后不再回头，用户冷启动会重新尝试。 */
    private static volatile boolean sProxyBroken;

    /** 「连续失败」计数：一次代理播放成功就清零。 */
    private static final AtomicInteger sProxyFailureStreak = new AtomicInteger();

    private ProxyVideoCacheManager() {
    }

    /**
     * 获取本地视频缓存代理实例；构造失败时标记不可用并返回 null，调用方自动降级为直连。
     */
    public static synchronized HttpProxyCacheServer getProxy(Context context) {
        if (sharedProxy == null && !sProxyBroken) {
            try {
                sharedProxy = newProxy(context);
            } catch (Throwable t) {
                markProxyBroken("构造失败: " + t.getClass().getSimpleName() + " " + t.getMessage());
            }
        }
        return sharedProxy;
    }

    private static HttpProxyCacheServer newProxy(Context context) {
        File privateCacheDir = new File(context.getApplicationContext().getCacheDir(), "video-cache");
        return new HttpProxyCacheServer.Builder(context.getApplicationContext())
                .cacheDirectory(privateCacheDir)
                .maxCacheSize(MAX_CACHE_BYTES)
                .headerInjector(new HeaderInjector() {
                    @Override
                    public Map<String, String> addHeaders(String url) {
                        return DouyinApi.playHeaders();
                    }
                })
                .build();
    }

    /** 播放/预加载是否还能走代理 */
    public static boolean isProxyUsable() {
        return !sProxyBroken;
    }

    /**
     * 把代理标记为不可用。之后播放与预加载一律直连；
     * 缓存容量统计、清缓存、删单条缓存仍然可用（它们不经过代理播放）。
     */
    public static void markProxyBroken(String why) {
        if (!sProxyBroken) {
            sProxyBroken = true;
            AppLog.i("cache", "代理判定不可用，后续直连：" + why);
        }
    }

    /**
     * 记录一次"走代理播放失败"（由 FeedActivity 在删坏缓存、改直连时调用）。
     * 连续达到 {@link #PROXY_FAILURE_LIMIT} 条才全局关闭代理，避免一条坏缓存误伤整个缓存。
     */
    public static void noteProxyPlaybackFailure() {
        int n = sProxyFailureStreak.incrementAndGet();
        AppLog.i("cache", "代理播放失败计数 " + n + "/" + PROXY_FAILURE_LIMIT);
        if (n >= PROXY_FAILURE_LIMIT) {
            markProxyBroken("连续 " + n + " 条代理播放失败");
        }
    }

    /** 记录一次"走代理播放成功"：失败计数清零。 */
    public static void noteProxyPlaybackSuccess() {
        sProxyFailureStreak.set(0);
    }

    /**
     * 删掉某一条的缓存（正式文件 + 临时文件）。
     *
     * 用于「代理播放失败 → 直连重播」：既然播不出来，这份缓存就是坏的 ——
     * 不删掉的话，下次 {@code getPlayUrl} 看到它已过可播门槛，还会把播放送回代理。
     */
    public static void evict(Context context, String rawUrl) {
        try {
            HttpProxyCacheServer proxy = getProxy(context);
            if (proxy == null) return;
            File f = proxy.getCacheFile(rawUrl);
            if (f.exists()) f.delete();
            File t = proxy.getTempCacheFile(rawUrl);
            if (t.exists()) t.delete();
            proxy.evictSourceInfo(rawUrl);
        } catch (Throwable ignored) {
            // 删不掉不致命：最坏是这次重播仍走代理、仍失败，用户滑一下就好
        }
    }

    /** 人类可读容量（设置页那行用；手表上看到"128.0 MB"比"134217728"有用） */
    public static String formatSize(long bytes) {
        if (bytes < 0) return "0 MB";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    /** 当前视频缓存占用（字节）。库里没有这个 API，只能自己遍历缓存目录求和 */
    public static long cacheSize(Context context) {
        try {
            HttpProxyCacheServer proxy = getProxy(context);
            if (proxy == null) return 0;
            File[] files = proxy.getCacheRoot().listFiles();
            if (files == null) return 0;
            long total = 0;
            for (File f : files) {
                if (f.isFile()) total += f.length();
            }
            return total;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 清空缓存目录下的全部视频文件（含 .download 预加载临时文件）。
     * 正在播放中的下载流依赖已打开的文件描述符继续运行，不受 unlink 影响。
     */
    public static boolean clearAllCache(Context context) {
        try {
            HttpProxyCacheServer proxy = getProxy(context);
            if (proxy == null) return true;
            File root = proxy.getCacheRoot();
            File[] files = root.listFiles();
            if (files == null) return true;
            boolean allOk = true;
            for (File f : files) {
                if (!f.isFile()) continue;
                if (!f.delete()) allOk = false;
            }
            proxy.clearAllSourceInfo();
            return allOk;
        } catch (Throwable t) {
            return false;
        }
    }
}
