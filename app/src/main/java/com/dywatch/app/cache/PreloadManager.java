package com.dywatch.app.cache;

import android.content.Context;

import com.danikula.videocache.HttpProxyCacheServer;
import com.dywatch.app.util.AppLog;

import java.io.File;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xyz.doikki.videoplayer.util.L;

/**
 * 抖音预加载工具，使用AndroidVideoCache实现
 */
public class PreloadManager {

    private static PreloadManager sPreloadManager;

    /**
     * 单线程池，按照添加顺序依次执行{@link PreloadTask}
     */
    private final ExecutorService mExecutorService = Executors.newSingleThreadExecutor();

    /** 预加载任务表容量上限，防止异常刷新长期累积 */
    private static final int MAX_PRELOAD_TASKS = 16;

    /** 保存正在预加载的 {@link PreloadTask}（所有读写统一在 mPreloadTasks 锁下同步） */
    private final LinkedHashMap<String, PreloadTask> mPreloadTasks = new LinkedHashMap<>();

    /**
     * 标识是否需要预加载
     */
    private boolean mIsStartPreload = true;

    /** 宿主页面是否处于后台；onPause 时暂停全部预加载任务，onResume 后恢复 */
    private boolean mHostPaused;

    private final HttpProxyCacheServer mHttpProxyCacheServer;

    /**
     * 预加载的大小，每个视频预加载1M，这个参数可根据实际情况调整
     */
    public static final int PRELOAD_LENGTH = 1024 * 1024;

    /**
     * 允许走本地代理播放的最低已缓存字节数（256KB）：
     * 与预加载目标大小（1MB）解耦，已缓存部分片段即可直接命中代理边播边下。
     */
    public static final int READY_LENGTH = 256 * 1024;

    private PreloadManager(Context context) {
        // 代理构造失败时 getProxy 返回 null（不再抛异常），下面所有使用点都按"没有代理"处理
        mHttpProxyCacheServer = ProxyVideoCacheManager.getProxy(context);
    }

    public static PreloadManager getInstance(Context context) {
        if (sPreloadManager == null) {
            synchronized (PreloadManager.class) {
                if (sPreloadManager == null) {
                    sPreloadManager = new PreloadManager(context.getApplicationContext());
                }
            }
        }
        return sPreloadManager;
    }

    /**
     * 开始预加载
     *
     * @param rawUrl 原始视频地址
     */
    public void addPreloadTask(String rawUrl, int position) {
        addPreloadTask(rawUrl, position, 0);
    }

    public void addPreloadTask(String rawUrl, int position, int ownerId) {
        if (mHttpProxyCacheServer == null || !ProxyVideoCacheManager.isProxyUsable()) return;
        if (rawUrl == null || rawUrl.isEmpty() || isPreloaded(rawUrl)) return;
        PreloadTask task = new PreloadTask();
        task.mRawUrl = rawUrl;
        task.mPosition = position;
        task.mOwnerId = ownerId;
        task.mCacheServer = mHttpProxyCacheServer;
        L.i("addPreloadTask: " + position);
        boolean startNow;
        synchronized (mPreloadTasks) {
            PreloadTask old = mPreloadTasks.put(rawUrl, task);
            if (old != null) old.cancel();
            while (mPreloadTasks.size() > MAX_PRELOAD_TASKS) {
                Iterator<Map.Entry<String, PreloadTask>> it = mPreloadTasks.entrySet().iterator();
                if (!it.hasNext()) break;
                Map.Entry<String, PreloadTask> oldest = it.next();
                oldest.getValue().cancel();
                it.remove();
            }
            startNow = mIsStartPreload && !mHostPaused;
        }
        if (startNow) {
            task.executeOn(mExecutorService);
        }
    }

    /**
     * 判断该播放地址是否已经预加载
     */
    private boolean isPreloaded(String rawUrl) {
        if (mHttpProxyCacheServer == null) return false;
        //先判断是否有缓存文件，如果已经存在缓存文件，并且其大小大于1KB，则表示已经预加载完成了
        File cacheFile = mHttpProxyCacheServer.getCacheFile(rawUrl);
        if (cacheFile.exists()) {
            if (cacheFile.length() >= 1024) {
                return true;
            } else {
                //这种情况一般是缓存出错，把缓存删掉，重新缓存
                cacheFile.delete();
                return false;
            }
        }
        //再判断是否有临时缓存文件，如果已经存在临时缓存文件，并且临时缓存文件超过了预加载大小，则表示已经预加载完成了
        File tempCacheFile = mHttpProxyCacheServer.getTempCacheFile(rawUrl);
        if (tempCacheFile.exists()) {
            return tempCacheFile.length() >= PRELOAD_LENGTH;
        }

        return false;
    }

    /**
     * 该地址**能不能直接走代理播放**（门槛比预加载低，见 {@link #READY_LENGTH}）。
     *
     * 完整缓存文件存在就算 ready —— 此时 getProxyUrl 会直接返回 file:// URI，
     * 哪怕是不到 256KB 的短视频也不该被永远打回直连。
     * 只有临时文件才按 256KB 门槛判断。
     */
    private boolean isReadyForPlayback(String rawUrl) {
        if (mHttpProxyCacheServer == null) return false;
        File cacheFile = mHttpProxyCacheServer.getCacheFile(rawUrl);
        if (cacheFile.exists()) return true;
        File tempCacheFile = mHttpProxyCacheServer.getTempCacheFile(rawUrl);
        return tempCacheFile.exists() && tempCacheFile.length() >= READY_LENGTH;
    }

    /**
     * 暂停预加载
     * 根据是否反向滑动取消在position之下或之上的PreloadTask
     *
     * @param position 当前滑到的位置
     * @param isReverseScroll 列表是否反向滑动
     */
    public void pausePreload(int position, boolean isReverseScroll) {
        L.d("pausePreload：" + position + " isReverseScroll: " + isReverseScroll);
        synchronized (mPreloadTasks) {
            mIsStartPreload = false;
            for (Map.Entry<String, PreloadTask> next : mPreloadTasks.entrySet()) {
                PreloadTask task = next.getValue();
                if (isReverseScroll) {
                    if (task.mPosition >= position) task.cancel();
                } else {
                    if (task.mPosition <= position) task.cancel();
                }
            }
        }
    }

    public void resumePreload(int position, boolean isReverseScroll) {
        L.d("resumePreload：" + position + " isReverseScroll: " + isReverseScroll);
        if (mHostPaused) return;
        if (mHttpProxyCacheServer == null || !ProxyVideoCacheManager.isProxyUsable()) return;
        synchronized (mPreloadTasks) {
            mIsStartPreload = true;
            for (Map.Entry<String, PreloadTask> next : mPreloadTasks.entrySet()) {
                PreloadTask task = next.getValue();
                if (isReverseScroll) {
                    if (task.mPosition < position && !isPreloaded(task.mRawUrl)) {
                        task.executeOn(mExecutorService);
                    }
                } else {
                    if (task.mPosition > position && !isPreloaded(task.mRawUrl)) {
                        task.executeOn(mExecutorService);
                    }
                }
            }
        }
    }

    public void removePreloadTask(String rawUrl) {
        synchronized (mPreloadTasks) {
            PreloadTask task = mPreloadTasks.remove(rawUrl);
            if (task != null) task.cancel();
        }
    }

    public void removePreloadTasksForOwner(int ownerId) {
        if (ownerId == 0) {
            removeAllPreloadTask();
            return;
        }
        synchronized (mPreloadTasks) {
            Iterator<Map.Entry<String, PreloadTask>> iterator = mPreloadTasks.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, PreloadTask> next = iterator.next();
                if (next.getValue().mOwnerId == ownerId) {
                    next.getValue().cancel();
                    iterator.remove();
                }
            }
        }
    }

    public void removeAllPreloadTask() {
        synchronized (mPreloadTasks) {
            Iterator<Map.Entry<String, PreloadTask>> iterator = mPreloadTasks.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, PreloadTask> next = iterator.next();
                next.getValue().cancel();
                iterator.remove();
            }
        }
    }

    public void pauseAll() {
        synchronized (mPreloadTasks) {
            mHostPaused = true;
            mIsStartPreload = false;
            for (Map.Entry<String, PreloadTask> next : mPreloadTasks.entrySet()) {
                next.getValue().cancel();
            }
        }
    }

    public void resumeAll() {
        synchronized (mPreloadTasks) {
            mHostPaused = false;
            mIsStartPreload = true;
            if (mHttpProxyCacheServer == null || !ProxyVideoCacheManager.isProxyUsable()) return;
            for (Map.Entry<String, PreloadTask> next : mPreloadTasks.entrySet()) {
                PreloadTask task = next.getValue();
                if (!isPreloaded(task.mRawUrl)) task.executeOn(mExecutorService);
            }
        }
    }

    public String getPlayUrl(String rawUrl) {
        if (mHttpProxyCacheServer == null || !ProxyVideoCacheManager.isProxyUsable()) {
            return rawUrl;
        }
        // 播放器即将接管该视频：先取消同 URL 的预加载任务，避免双客户端争抢同一 .download 文件
        synchronized (mPreloadTasks) {
            PreloadTask task = mPreloadTasks.get(rawUrl);
            if (task != null) task.cancel();
        }
        if (!isReadyForPlayback(rawUrl)) {
            AppLog.i("cache", "缓存未达可播门槛（<256KB），本条直连");
            return rawUrl;
        }
        try {
            return mHttpProxyCacheServer.getProxyUrl(rawUrl);
        } catch (Throwable e) {
            ProxyVideoCacheManager.markProxyBroken("取代理地址失败: "
                    + e.getClass().getSimpleName());
            return rawUrl;
        }
    }
}
