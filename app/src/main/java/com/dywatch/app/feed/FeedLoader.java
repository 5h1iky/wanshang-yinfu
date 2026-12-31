package com.dywatch.app.feed;

import android.content.Context;
import android.os.SystemClock;

import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 刷视频页数据加载器。
 *
 * 统一管理内存列表、应用级热缓存、推荐流分页、外部来源（喜欢/收藏/搜索等）续拉以及单条详情换址。
 */
final class FeedLoader {

    interface SeenChecker {
        boolean isSeen(String awemeId);
    }

    interface Host {
        boolean isAlive();
        boolean isAlive(int generation);
        int captureGeneration();
        void runOnUi(Runnable r);
        void postDelayed(Runnable r, long delayMs);
        void onListChanged(boolean replayCurrent);
        void onDetailResolved(int position);
        void showHint(String text);
        void clearHint();
        void showLoading(boolean show);
    }

    private static final String TAG = "feed";
    private static final int MAX_EMPTY_PAGES = 5;
    private static final int MAX_CACHE_SIZE = 30;
    private static final long CACHE_TTL_MS = 30 * 60 * 1000L;

    /** 应用级最近播放列表缓存（上限 30 条，30 分钟过期），重新进入播放页时可直接衔接 */
    private static final List<FeedVideo> sCache = new ArrayList<>();
    private static long sCacheAt;

    private final Context mApp;
    private final Host mHost;
    private final List<FeedVideo> mVideoList = new ArrayList<>();
    private final Set<String> mDetailInFlight = new HashSet<>();

    private VideoSource mSource;
    private boolean mPresetMode;
    private DouyinApi mApi;
    private int mEmptyPages;
    private volatile boolean mLoading;

    FeedLoader(Context context, Host host) {
        mApp = context.getApplicationContext();
        mHost = host;
    }

    List<FeedVideo> items() {
        return mVideoList;
    }

    boolean canPaginate() {
        return !mPresetMode || mSource != null;
    }

    void setSource(VideoSource source) {
        mSource = source;
    }

    void initPreset(List<FeedVideo> preset) {
        mPresetMode = true;
        mVideoList.clear();
        mVideoList.addAll(preset);
        mHost.onListChanged(false);
    }

    void loadCacheOrEmpty() {
        long now = SystemClock.elapsedRealtime();
        if (!sCache.isEmpty() && sCacheAt > 0 && (now - sCacheAt) <= CACHE_TTL_MS) {
            mVideoList.clear();
            mVideoList.addAll(sCache);
            mHost.onListChanged(false);
            AppLog.i(TAG, "载入缓存 " + mVideoList.size() + " 条");
            return;
        }
        if (!sCache.isEmpty()) {
            sCache.clear();
            sCacheAt = 0L;
        }
        applyNewItems(new ArrayList<FeedVideo>(), false);
        mHost.showHint("正在连接网络，首次加载需要几秒…");
    }

    void loadInitialFeed() {
        mHost.showHint("正在拉取视频…");
        loadMore(true);
    }

    void loadMore(final boolean first) {
        if (mPresetMode) {
            loadMoreFromSource(0);
            return;
        }
        if (!mHost.isAlive() || mLoading) return;
        mLoading = true;
        final int generation = mHost.captureGeneration();
        if (first) mHost.showLoading(true);
        AppLog.i(TAG, "拉取下一页（已 " + mVideoList.size() + " 条）");
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!mHost.isAlive(generation)) return;
                try {
                    DouyinApi api = ensureApi();
                    final List<FeedVideo> list = api.fetchFeed(10);
                    mApp.getSharedPreferences("feed_state", Context.MODE_PRIVATE).edit()
                            .putInt("refresh_index", api.getRefreshIndex()).apply();
                    AppLog.i(TAG, "本页拿到 " + list.size() + " 条（游标="
                            + api.getRefreshIndex() + " 登录态=" + LoginManager.hasSession(mApp) + "）");
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mLoading = false;
                            boolean hasStale = false;
                            for (FeedVideo v : mVideoList) {
                                if (v.awemeId == null || v.awemeId.isEmpty()) {
                                    hasStale = true;
                                    break;
                                }
                            }
                            boolean replace = first || hasStale;
                            int added = applyNewItems(list, replace);
                            AppLog.i(TAG, "新增 " + added + "/" + list.size()
                                    + " 条（共 " + mVideoList.size() + "）");
                            // 仅在首屏/整批替换生效时重新起播当前项，避免后台预翻页打断正在播放的视频
                            if (replace && added > 0) {
                                mHost.onListChanged(true);
                            }
                            if (list.isEmpty()) {
                                mEmptyPages = 0;
                                mHost.showHint("没有更多了");
                                mHost.showLoading(false);
                            } else if (added == 0) {
                                mEmptyPages++;
                                AppLog.i(TAG, "本页均已看过，自动补拉（第 "
                                        + mEmptyPages + "/" + MAX_EMPTY_PAGES + " 页）");
                                if (mEmptyPages >= MAX_EMPTY_PAGES) {
                                    AppLog.i(TAG, "连续 " + MAX_EMPTY_PAGES + " 页均已看过，停止补拉");
                                    mHost.showHint("这一批都看过了，稍后再来");
                                    mHost.showLoading(false);
                                } else {
                                    mHost.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (!mHost.isAlive(generation)) return;
                                            loadMore(false);
                                        }
                                    }, 300);
                                }
                            } else {
                                mEmptyPages = 0;
                                mHost.clearHint();
                                mHost.showLoading(false);
                            }
                        }
                    });
                } catch (Exception e) {
                    AppLog.i(TAG, "网络加载失败: " + e.getClass().getSimpleName());
                    final String err = DouyinApi.friendlyMessage(e);
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mLoading = false;
                            mEmptyPages = 0;
                            mHost.showLoading(false);
                            if (first) loadCacheOrEmpty();
                            mHost.showHint((first ? "网络加载失败：" : "翻页失败：") + err);
                        }
                    });
                }
            }
        }, "feed-load").start();
    }

    private void loadMoreFromSource(final int emptyPages) {
        if (mSource == null || !mSource.hasMore || mLoading || !mHost.isAlive()) return;
        mLoading = true;
        final int generation = mHost.captureGeneration();
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!mHost.isAlive(generation)) return;
                try {
                    final int sizeBefore = mVideoList.size();
                    final List<FeedVideo> page = mSource.next(ensureApi());
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mLoading = false;
                            List<FeedVideo> fresh = new ArrayList<>();
                            for (FeedVideo v : page) {
                                boolean duplicate = false;
                                for (FeedVideo old : mVideoList) {
                                    if (old.awemeId != null && old.awemeId.equals(v.awemeId)) {
                                        duplicate = true;
                                        break;
                                    }
                                }
                                if (!duplicate) fresh.add(v);
                            }
                            mVideoList.addAll(fresh);
                            mHost.onListChanged(false);
                            AppLog.i(TAG, "来源流续拉 +" + fresh.size() + "（本页 " + page.size()
                                    + " 条），共 " + mVideoList.size() + "，hasMore=" + mSource.hasMore);
                            if (!fresh.isEmpty()) {
                                mEmptyPages = 0;
                                mHost.clearHint();
                                return;
                            }
                            if (!mSource.hasMore) {
                                mHost.showHint("没有更多了");
                                return;
                            }
                            boolean cursorStuck = mVideoList.size() == sizeBefore
                                    && page.isEmpty() && emptyPages >= 1;
                            if (cursorStuck || emptyPages + 1 >= MAX_EMPTY_PAGES) {
                                mHost.showHint("没有更多了");
                                AppLog.i(TAG, "来源流连续 " + (emptyPages + 1) + " 页无新内容，停止续拉");
                                return;
                            }
                            mHost.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (!mHost.isAlive(generation)) return;
                                    loadMoreFromSource(emptyPages + 1);
                                }
                            }, 600);
                        }
                    });
                } catch (Exception e) {
                    AppLog.i(TAG, "来源流翻页失败: " + e.getClass().getSimpleName());
                    final String msg = DouyinApi.friendlyMessage(e);
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mLoading = false;
                            mHost.showHint(msg);
                        }
                    });
                }
            }
        }, "source-feed-load").start();
    }

    /** 历史/通知条目仅有 aweme_id 时按需单条换取可播地址 */
    void resolveDetail(final int position, final String awemeId) {
        if (!mDetailInFlight.add(awemeId)) return;
        final int generation = mHost.captureGeneration();
        mHost.showHint("正在取回播放地址…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!mHost.isAlive(generation)) return;
                try {
                    final FeedVideo full = ensureApi().fetchDetail(awemeId);
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mDetailInFlight.remove(awemeId);
                            for (int i = 0; i < mVideoList.size(); i++) {
                                if (awemeId.equals(mVideoList.get(i).awemeId)) {
                                    mVideoList.set(i, full);
                                    break;
                                }
                            }
                            mHost.onListChanged(false);
                            mHost.clearHint();
                            mHost.onDetailResolved(position);
                        }
                    });
                } catch (Exception e) {
                    AppLog.i(TAG, "详情换址失败: " + e.getClass().getSimpleName());
                    final String msg = DouyinApi.friendlyMessage(e);
                    mHost.runOnUi(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive(generation)) return;
                            mDetailInFlight.remove(awemeId);
                            mHost.showHint(msg);
                        }
                    });
                }
            }
        }, "detail-resolve").start();
    }

    private int applyNewItems(List<FeedVideo> incoming, boolean replace) {
        List<FeedVideo> accepted = filterIncoming(mVideoList, incoming, replace, new SeenChecker() {
            @Override
            public boolean isSeen(String awemeId) {
                return SeenStore.isSeen(mApp, awemeId);
            }
        });
        if (replace && accepted.isEmpty()) {
            AppLog.i(TAG, "整批均为已看过内容，保持现状待补拉");
            return 0;
        }
        if (replace) mVideoList.clear();
        mVideoList.addAll(accepted);
        if (!mVideoList.isEmpty()) {
            sCache.clear();
            int start = Math.max(0, mVideoList.size() - MAX_CACHE_SIZE);
            sCache.addAll(mVideoList.subList(start, mVideoList.size()));
            sCacheAt = SystemClock.elapsedRealtime();
        }
        mHost.onListChanged(false);
        return accepted.size();
    }

    /** 纯函数过滤：剔除已看过条目与重复 awemeId，保证批量替换前具备原子判断条件 */
    static List<FeedVideo> filterIncoming(List<FeedVideo> existing, List<FeedVideo> incoming,
                                          boolean replace, SeenChecker seenChecker) {
        List<FeedVideo> accepted = new ArrayList<>();
        if (incoming == null) return accepted;
        for (FeedVideo v : incoming) {
            if (v == null) continue;
            if (seenChecker != null && seenChecker.isSeen(v.awemeId)) continue;
            boolean dup = false;
            if (!replace && existing != null) {
                for (FeedVideo old : existing) {
                    if (old.awemeId != null && old.awemeId.equals(v.awemeId)) {
                        dup = true;
                        break;
                    }
                }
            }
            if (!dup) {
                for (FeedVideo a : accepted) {
                    if (a.awemeId != null && a.awemeId.equals(v.awemeId)) {
                        dup = true;
                        break;
                    }
                }
            }
            if (!dup) accepted.add(v);
        }
        return accepted;
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi != null) return mApi;
        mApi = NetClients.createDouyinApi(mApp);
        DouyinApi.sQuality = Settings.qualityMode(mApp);
        mApi.setRefreshIndex(
                mApp.getSharedPreferences("feed_state", Context.MODE_PRIVATE)
                        .getInt("refresh_index", 0));
        return mApi;
    }
}
