package com.dywatch.app.cache;

import com.danikula.videocache.HttpProxyCacheServer;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;

import xyz.doikki.videoplayer.util.L;

/**
 * 原理：主动去请求VideoCache生成的代理地址，触发VideoCache缓存机制
 * 缓存到 PreloadManager.PRELOAD_LENGTH 的数据之后停止请求，完成预加载
 * 播放器去播放VideoCache生成的代理地址的时候，VideoCache会直接返回缓存数据，
 * 从而提升播放速度
 */
public class PreloadTask implements Runnable {

    /**
     * 原始地址
     */
    public String mRawUrl;

    /**
     * 列表中的位置
     */
    public int mPosition;

    /**
     * VideoCache服务器
     */
    public HttpProxyCacheServer mCacheServer;

    /** 任务所属宿主页面标识，避免嵌套播放页销毁时误清外层页面的预加载队列 */
    public int mOwnerId;

    /** 是否已取消（主线程写、预加载线程读，需保证内存可见性） */
    private volatile boolean mIsCanceled;

    /** 是否已提交队列或正在执行 */
    private volatile boolean mIsExecuted;

    /** 是否已进入 start() 执行阶段（与仅排队区分，支持恢复排队中任务） */
    private volatile boolean mIsRunning;

    /** 预加载失败地址的有界黑名单，防止同一失效链接反复重试且避免进程级无限增长 */
    private final static List<String> blackList = new ArrayList<>();
    private static final int BLACKLIST_MAX = 300;

    @Override
    public void run() {
        try {
            if (!mIsCanceled) {
                mIsRunning = true;
                start();
            }
        } finally {
            mIsRunning = false;
            mIsExecuted = false;
            mIsCanceled = false;
        }
    }

    /**
     * 开始预加载
     */
    private void start() {
        // 如果在小黑屋里不加载
        synchronized (blackList) {
            if (blackList.contains(mRawUrl)) return;
        }
        // 已完整缓存到本地则无需再起连接，同时避免 getProxyUrl 返回 file:// 触发强转异常
        if (mCacheServer == null || mCacheServer.isCached(mRawUrl)) return;
        // 记录预加载起止与失败原因，便于排查本地视频缓存代理状态
        com.dywatch.app.util.AppLog.i("cache", "预加载开始 #" + mPosition + " " + tail(mRawUrl));
        L.i("预加载开始：" + mPosition);
        HttpURLConnection connection = null;
        InputStream in = null;
        try {
            // 始终请求 HTTP 本地代理地址（allowCachedFileUri=false）
            String proxyUrl = mCacheServer.getProxyUrl(mRawUrl, false);
            URL url = new URL(proxyUrl);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(5_000);
            in = new BufferedInputStream(connection.getInputStream());
            int length;
            int read = 0;
            byte[] bytes = new byte[8 * 1024];
            while ((length = in.read(bytes)) != -1) {
                read += length;
                //预加载完成或者取消预加载
                if (mIsCanceled || read >= PreloadManager.PRELOAD_LENGTH) {
                    if (mIsCanceled) {
                        com.dywatch.app.util.AppLog.i("cache", "预加载取消 #" + mPosition + " 已读 " + read + "B");
                        L.i("预加载取消：" + mPosition + " 读取数据：" + read + " Byte");
                    } else {
                        com.dywatch.app.util.AppLog.i("cache", "预加载完成 #" + mPosition + " 已读 " + read + "B");
                        L.i("预加载成功：" + mPosition + " 读取数据：" + read + " Byte");
                    }
                    break;
                }
            }
        } catch (Exception e) {
            com.dywatch.app.util.AppLog.i("cache", "预加载失败 #" + mPosition + "："
                    + e.getClass().getSimpleName());
            L.i("预加载异常：" + mPosition + " 异常信息：" + e.getClass().getSimpleName());
            synchronized (blackList) {
                if (!blackList.contains(mRawUrl)) {
                    if (blackList.size() >= BLACKLIST_MAX) blackList.remove(0);
                    blackList.add(mRawUrl);
                }
            }
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
            if (connection != null) {
                connection.disconnect();
            }
            L.i("预加载结束: " + mPosition);
        }
    }

    /**
     * 将预加载任务提交到线程池，准备执行
     */
    public void executeOn(ExecutorService executorService) {
        if (mIsExecuted) {
            // 若任务仍在单线程队列等待且此前被滚动暂禁，清除取消标志即可恢复执行
            if (!mIsRunning) {
                mIsCanceled = false;
            }
            return;
        }
        mIsCanceled = false;
        mIsExecuted = true;
        executorService.submit(this);
    }

    /** 日志里只留 URL 尾部（域名+路径，不带那一长串签名参数；与 feed 其它日志同一口径） */
    private static String tail(String url) {
        if (url == null) return "";
        try {
            java.net.URL u = new java.net.URL(url);
            String path = u.getPath() == null ? "" : u.getPath();
            return u.getHost() + (path.length() > 24 ? path.substring(0, 24) + "…" : path);
        } catch (Throwable t) {
            return url.length() > 32 ? url.substring(0, 32) + "…" : url;
        }
    }

    /**
     * 取消预加载任务
     */
    public void cancel() {
        if (mIsExecuted) {
            mIsCanceled = true;
        }
    }
}
