package com.dywatch.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.feed.VideoSource;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.login.LoginMethodDialog;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.net.PageResult;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 首页「刷视频」选片页。
 *
 * 顶栏维持紧凑 4 格（内容源胶囊 ▾ / 搜索 / 直播 / ▶ 连播）：
 * 点击首位胶囊展开 2 列大磁贴抽屉，可在「综合推荐 / 关注动态 / 各频道分区」间无缝切换。
 */
public class BrowseActivity extends UiActivity {

    private static final int MODE_RECOMMEND = 0;
    private static final int MODE_FOLLOW = 1;
    private static final int MODE_CHANNEL = 2;

    private final List<FeedVideo> mVideos = new ArrayList<>();
    private MediaRowAdapter mAdapter;
    private RecyclerView mList;
    private TextView mHint;
    private TextView mSourceBtn;
    private DouyinApi mApi;
    private boolean mLoading, mHasMore = true;
    private int mGeneration;
    private int mAutoFillPages;
    private int mMode = MODE_RECOMMEND;
    private long mFollowCursor;
    private String mChannelTagId = "";
    private String mChannelName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browse);
        setPageTitle("刷视频");

        mList = findViewById(R.id.rv_browse);
        mHint = findViewById(R.id.tv_browse_hint);
        mSourceBtn = findViewById(R.id.btn_browse_recommend);
        mList.setLayoutManager(new LinearLayoutManager(this));
        mList.setHasFixedSize(true);
        mList.setItemViewCacheSize(8);
        mList.setItemAnimator(null);
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof Integer) openAt((Integer) payload);
        });
        mList.setAdapter(mAdapter);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        PressScale.attach(mSourceBtn);
        mSourceBtn.setOnClickListener(v -> openSourcePicker());
        findViewById(R.id.btn_browse_search).setOnClickListener(v -> {
            Intent it = new Intent(this, SearchActivity.class);
            it.putExtra(SearchActivity.EXTRA_INITIAL_TAB, SearchActivity.VIDEO);
            startActivity(it);
        });
        findViewById(R.id.btn_browse_live).setOnClickListener(v -> {
            Intent it = new Intent(this, SearchActivity.class);
            it.putExtra(SearchActivity.EXTRA_INITIAL_TAB, SearchActivity.LIVE);
            startActivity(it);
        });
        View btnPlay = findViewById(R.id.btn_browse_play);
        if (btnPlay != null) {
            PressScale.attach(btnPlay);
            btnPlay.setOnClickListener(v -> {
                if (!mVideos.isEmpty()) {
                    openAt(0);
                } else {
                    startActivity(new Intent(this, FeedActivity.class));
                }
            });
        }
        CollapsibleSubHeader.attach(mList, findViewById(R.id.browse_sub_header));

        mList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || !mHasMore || mLoading) return;
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm != null && lm.findLastVisibleItemPosition() >= mAdapter.getItemCount() - 3) {
                    load(false);
                }
            }
        });

        load(true);
    }

    private String currentSourceKey() {
        if (mMode == MODE_FOLLOW) return "follow";
        if (mMode == MODE_CHANNEL) return "channel:" + mChannelTagId;
        return "recommend";
    }

    private String currentSourceLabel() {
        if (mMode == MODE_FOLLOW) return "关注";
        if (mMode == MODE_CHANNEL && !mChannelName.isEmpty()) return mChannelName;
        return "推荐";
    }

    private void openSourcePicker() {
        FeedSourceDialog.show(this, currentSourceKey(), new FeedSourceDialog.Listener() {
            @Override
            public void onPickRecommend() {
                switchSource(MODE_RECOMMEND, "", "");
            }

            @Override
            public void onPickFollow() {
                if (!LoginManager.hasSession(BrowseActivity.this)) {
                    DyDialog.show(BrowseActivity.this, new DyDialog.Opt()
                            .title("查看关注动态")
                            .body("登录后即可直接浏览已关注博主的最新作品。")
                            .positive("去登录", () -> LoginMethodDialog.show(BrowseActivity.this,
                                    () -> switchSource(MODE_FOLLOW, "", "")))
                            .negative("取消", null));
                    return;
                }
                switchSource(MODE_FOLLOW, "", "");
            }

            @Override
            public void onPickChannel(DouyinApi.ChannelOption channel) {
                switchSource(MODE_CHANNEL, channel.tagId, channel.name);
            }

            @Override
            public void onRefreshCurrent() {
                refreshCurrent();
            }
        });
    }

    private void switchSource(int mode, String tagId, String channelName) {
        mMode = mode;
        mChannelTagId = tagId == null ? "" : tagId;
        mChannelName = channelName == null ? "" : channelName;
        mSourceBtn.setText(currentSourceLabel() + "▾");
        refreshCurrent();
    }

    private void refreshCurrent() {
        mGeneration++;
        mLoading = false;
        mVideos.clear();
        mAdapter.clear();
        mHasMore = true;
        mFollowCursor = 0L;
        mAutoFillPages = 0;
        mList.scrollToPosition(0);
        load(true);
    }

    private void load(final boolean first) {
        if (mLoading || !mHasMore || isFinishing() || isDestroyed()) return;
        mLoading = true;
        final int generation = mGeneration;
        final int mode = mMode;
        final long followCursor = mFollowCursor;
        final String tagId = mChannelTagId;
        final String label = currentSourceLabel();
        hint(first ? "正在拉取" + label + "…" : "正在加载更多…");
        if (first) Loading.show(this, true);
        new Thread(() -> {
            try {
                final DouyinApi api = ensureApi();
                final List<FeedVideo> page;
                final boolean more;
                final long nextCursor;
                if (mode == MODE_FOLLOW) {
                    PageResult<FeedVideo> res = api.fetchFollowFeed(followCursor);
                    page = res.items();
                    more = res.hasMore();
                    nextCursor = res.cursor();
                } else if (mode == MODE_CHANNEL) {
                    page = api.fetchChannelFeed(tagId, 10);
                    more = !page.isEmpty();
                    nextCursor = 0L;
                } else {
                    page = api.fetchFeed(10);
                    getSharedPreferences("feed_state", MODE_PRIVATE).edit()
                            .putInt("refresh_index", api.getRefreshIndex()).apply();
                    more = !page.isEmpty();
                    nextCursor = 0L;
                }
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    if (mode == MODE_FOLLOW) mFollowCursor = nextCursor;
                    int before = mVideos.size();
                    List<MediaRowAdapter.Item> rows = new ArrayList<>();
                    for (FeedVideo v : page) {
                        if (contains(v.awemeId)) continue;
                        int index = mVideos.size();
                        mVideos.add(v);
                        rows.add(VideoRows.of(v, index));
                    }
                    mAdapter.append(rows);
                    mHasMore = more;
                    Loading.show(BrowseActivity.this, false);
                    if (mVideos.isEmpty()) {
                        hintRetry(mode == MODE_FOLLOW
                                ? "暂时没有关注动态" : "暂时没有拉到" + label + "视频");
                    } else if (!mHasMore) {
                        hint("已经到底了");
                    } else {
                        clearHint();
                    }
                    AppLog.i("browse", label + " 本页 " + page.size() + " 条，新增 "
                            + (mVideos.size() - before) + "，共 " + mVideos.size() + " 条");
                    if (first && mVideos.size() < 8 && mHasMore && mAutoFillPages < 1) {
                        mAutoFillPages++;
                        mList.postDelayed(() -> load(false), 300);
                    }
                });
            } catch (Exception e) {
                AppLog.i("browse", label + "读取失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    Loading.show(BrowseActivity.this, false);
                    hintRetry(DouyinApi.friendlyMessage(e));
                });
            }
        }, "browse-load").start();
    }

    private boolean contains(String awemeId) {
        if (awemeId == null || awemeId.isEmpty()) return false;
        for (FeedVideo video : mVideos) {
            if (awemeId.equals(video.awemeId)) return true;
        }
        return false;
    }

    private void openAt(int index) {
        if (index < 0 || index >= mVideos.size()) return;
        Intent it = new Intent(this, FeedActivity.class);
        it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, FeedListTransfer.put(mVideos));
        it.putExtra(FeedActivity.EXTRA_START_INDEX, index);
        VideoSource source;
        if (mMode == MODE_FOLLOW) {
            source = VideoSource.follow(mFollowCursor, mHasMore);
        } else if (mMode == MODE_CHANNEL) {
            source = VideoSource.channel(mChannelTagId, mChannelName, mHasMore);
        } else {
            source = VideoSource.recommend(mApi == null ? 0 : mApi.getRefreshIndex(), mHasMore);
        }
        it.putExtra(FeedActivity.EXTRA_VIDEO_SOURCE, source);
        startActivity(it);
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            mApi = NetClients.createDouyinApi(this);
            mApi.setRefreshIndex(getSharedPreferences("feed_state", MODE_PRIVATE)
                    .getInt("refresh_index", 0));
        } else {
            mApi.setSessionCookie(LoginManager.getCookies(getApplicationContext()));
        }
        return mApi;
    }

    private void hint(String text) {
        mHint.setText(text);
        mHint.setOnClickListener(null);
        mHint.setClickable(false);
        mHint.setVisibility(View.VISIBLE);
    }

    private void hintRetry(String text) {
        mHint.setText(text + " · 点此重试");
        mHint.setClickable(true);
        mHint.setOnClickListener(v -> {
            mHasMore = true;
            load(mVideos.isEmpty());
        });
        mHint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        mHint.setOnClickListener(null);
        mHint.setClickable(false);
        mHint.setVisibility(View.GONE);
    }

    @Override
    protected void onDestroy() {
        mGeneration++;
        super.onDestroy();
    }
}
