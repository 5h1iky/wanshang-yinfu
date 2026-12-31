package com.dywatch.app.ui;

// 作者主页：通过原生只读接口加载作者资料、作品列表与按需显隐的合集列表。

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.feed.VideoSource;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.net.PageResult;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class UserActivity extends UiActivity {

    public static final String EXTRA_SEC_UID = "sec_uid";
    public static final String EXTRA_NAME = "name";

    private static final int TAB_POSTS = 0;
    private static final int TAB_MIXES = 1;

    private androidx.recyclerview.widget.RecyclerView mList;
    private MediaRowAdapter mAdapter;
    private TextView mHint, mName, mStats;
    private View mTabRow;
    private Button mBtnPosts, mBtnMixes;
    private DouyinApi mApi;
    private String mSecUid;
    private int mTab = TAB_POSTS;

    private boolean mPostsHasMore;
    private boolean mLoadingPosts;
    private long mPostsCursor;
    private final List<FeedVideo> mVideos = new ArrayList<>();
    private final Set<String> mSeenAwemeIds = new HashSet<>();

    private boolean mMixesHasMore;
    private boolean mLoadingMixes;
    private long mMixesCursor;
    private final List<DouyinApi.MixInfo> mMixes = new ArrayList<>();
    private final Set<String> mSeenMixIds = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user);

        mSecUid = getIntent().getStringExtra(EXTRA_SEC_UID);
        if (mSecUid == null) mSecUid = "";
        setPageTitle("主页");

        mList = findViewById(R.id.rv_user);
        mList.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof Integer) {
                playAt((Integer) payload);
            } else if (payload instanceof DouyinApi.MixInfo) {
                openMix((DouyinApi.MixInfo) payload);
            }
        });
        mList.setAdapter(mAdapter);
        CollapsibleSubHeader.attach(mList, findViewById(R.id.user_sub_header));
        wireAutoLoadMore();

        mHint = findViewById(R.id.tv_user_hint);
        mName = findViewById(R.id.tv_user_name);
        mStats = findViewById(R.id.tv_user_stats);
        mTabRow = findViewById(R.id.user_tab_row);
        mBtnPosts = findViewById(R.id.btn_user_posts);
        mBtnMixes = findViewById(R.id.btn_user_mixes);

        if (mBtnPosts != null) {
            mBtnPosts.setSelected(true);
            mBtnPosts.setOnClickListener(v -> switchTab(TAB_POSTS));
        }
        if (mBtnMixes != null) {
            mBtnMixes.setOnClickListener(v -> switchTab(TAB_MIXES));
        }

        String name = getIntent().getStringExtra(EXTRA_NAME);
        mName.setText(name == null || name.isEmpty() ? "作者" : name);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        if (mSecUid.isEmpty()) {
            hint("拿不到作者标识，无法打开主页");
            return;
        }
        load();
    }

    private void switchTab(int tab) {
        if (mTab == tab) return;
        mTab = tab;
        if (mBtnPosts != null && mBtnMixes != null) {
            boolean posts = tab == TAB_POSTS;
            mBtnPosts.setSelected(posts);
            mBtnMixes.setSelected(!posts);
            mBtnPosts.setTextColor(ContextCompat.getColor(this,
                    posts ? R.color.accent : R.color.text_secondary));
            mBtnMixes.setTextColor(ContextCompat.getColor(this,
                    !posts ? R.color.accent : R.color.text_secondary));
        }
        mList.scrollToPosition(0);
        if (tab == TAB_POSTS) {
            renderPosts();
        } else {
            renderMixes();
        }
    }

    private void load() {
        hint("正在拉取作品…");
        Loading.show(this, true);
        new Thread(() -> {
            try {
                final DouyinApi api = ensureApi();
                final List<FeedVideo> posts = api.fetchUserPosts(mSecUid, 0);
                final boolean more = api.lastPostsHasMore;
                final long next = api.lastPostsCursor;

                DouyinApi.UserInfo info = null;
                try {
                    info = api.fetchUserInfo(mSecUid);
                } catch (Exception e) {
                    AppLog.i("user", "作者信息失败: " + e.getClass().getSimpleName());
                }

                PageResult<DouyinApi.MixInfo> mixPage = null;
                try {
                    mixPage = api.fetchUserMixes(mSecUid, 0);
                } catch (Exception e) {
                    AppLog.i("user", "作者合集探测失败: " + e.getClass().getSimpleName());
                }

                final DouyinApi.UserInfo finfo = info;
                final PageResult<DouyinApi.MixInfo> fmix = mixPage;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (finfo != null) {
                        mName.setText(finfo.nickname.isEmpty() ? "作者" : finfo.nickname);
                        StringBuilder sb = new StringBuilder();
                        sb.append("粉丝 ").append(FeedVideo.formatCount(finfo.followerCount));
                        sb.append(" · 作品 ").append(finfo.awemeCount);
                        sb.append(" · 获赞 ").append(FeedVideo.formatCount(finfo.totalFavorited));
                        mStats.setText(sb.toString());
                        setPageTitle(finfo.nickname.isEmpty() ? "主页" : finfo.nickname);
                    }
                    if (fmix != null && !fmix.items().isEmpty()) {
                        mMixes.clear();
                        mSeenMixIds.clear();
                        for (DouyinApi.MixInfo m : fmix.items()) {
                            if (mSeenMixIds.add(m.mixId)) mMixes.add(m);
                        }
                        mMixesCursor = fmix.cursor();
                        mMixesHasMore = fmix.hasMore();
                        if (mTabRow != null && mBtnMixes != null) {
                            mBtnMixes.setText("合集 (" + mMixes.size() + (mMixesHasMore ? "+" : "") + ")");
                            mTabRow.setVisibility(View.VISIBLE);
                        }
                    }
                    mVideos.clear();
                    mSeenAwemeIds.clear();
                    for (FeedVideo v : posts) {
                        if (v == null) continue;
                        if (v.awemeId != null && !v.awemeId.isEmpty()
                                && !mSeenAwemeIds.add(v.awemeId)) {
                            continue;
                        }
                        mVideos.add(v);
                    }
                    mPostsCursor = next;
                    mPostsHasMore = more && next > 0;
                    Loading.show(UserActivity.this, false);
                    renderPosts();
                });
            } catch (final Exception e) {
                AppLog.i("user", "作品列表失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    hint(DouyinApi.friendlyMessage(e));
                    Loading.show(UserActivity.this, false);
                });
            }
        }, "user-load").start();
    }

    private void renderPosts() {
        List<MediaRowAdapter.Item> items = new ArrayList<>();
        for (int i = 0; i < mVideos.size(); i++) {
            items.add(VideoRows.of(mVideos.get(i), i));
        }
        mAdapter.submitList(items);
        if (mVideos.isEmpty()) hint("这个作者还没有作品");
        else clearHint();
    }

    private void renderMixes() {
        List<MediaRowAdapter.Item> items = new ArrayList<>();
        for (DouyinApi.MixInfo m : mMixes) {
            items.add(mixRowOf(m));
        }
        mAdapter.submitList(items);
        if (mMixes.isEmpty()) hint("这个作者暂未创建合集");
        else clearHint();
    }

    private MediaRowAdapter.Item mixRowOf(DouyinApi.MixInfo m) {
        StringBuilder meta = new StringBuilder();
        if (m.episodeCount > 0) meta.append("共 ").append(m.episodeCount).append(" 集");
        if (m.playCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(FeedVideo.formatCount(m.playCount)).append(" 播放");
        }
        int kind = (m.coverUrl == null || m.coverUrl.isEmpty())
                ? MediaRowAdapter.KIND_FOLDER : MediaRowAdapter.KIND_VIDEO;
        String badge = m.episodeCount > 0 ? m.episodeCount + "集" : "合集";
        return new MediaRowAdapter.Item(m.mixName, meta.toString(), m.desc,
                m.coverUrl, m, kind, badge);
    }

    private void loadMorePosts() {
        if (mLoadingPosts || !mPostsHasMore || mSecUid.isEmpty()) return;
        mLoadingPosts = true;
        hint("正在加载更多作品…");
        new Thread(() -> {
            try {
                final DouyinApi api = ensureApi();
                final List<FeedVideo> posts = api.fetchUserPosts(mSecUid, mPostsCursor);
                final boolean more = api.lastPostsHasMore;
                final long next = api.lastPostsCursor;
                runOnUiThread(() -> {
                    mLoadingPosts = false;
                    if (isFinishing() || isDestroyed()) return;
                    mPostsCursor = next;
                    mPostsHasMore = more && next > 0;
                    List<MediaRowAdapter.Item> addedRows = new ArrayList<>();
                    for (FeedVideo v : posts) {
                        if (v == null) continue;
                        if (v.awemeId != null && !v.awemeId.isEmpty()
                                && !mSeenAwemeIds.add(v.awemeId)) {
                            continue;
                        }
                        int index = mVideos.size();
                        mVideos.add(v);
                        addedRows.add(VideoRows.of(v, index));
                    }
                    if (mTab == TAB_POSTS) {
                        mAdapter.append(addedRows);
                        if (mPostsHasMore) clearHint();
                        else hint("已经到底了");
                    }
                });
            } catch (final Exception e) {
                AppLog.i("user", "作品续拉失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    mLoadingPosts = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (mTab == TAB_POSTS) hint(DouyinApi.friendlyMessage(e));
                });
            }
        }, "user-more").start();
    }

    private void loadMoreMixes() {
        if (mLoadingMixes || !mMixesHasMore || mSecUid.isEmpty()) return;
        mLoadingMixes = true;
        hint("正在加载更多合集…");
        new Thread(() -> {
            try {
                PageResult<DouyinApi.MixInfo> page = ensureApi().fetchUserMixes(mSecUid, mMixesCursor);
                runOnUiThread(() -> {
                    mLoadingMixes = false;
                    if (isFinishing() || isDestroyed()) return;
                    mMixesCursor = page.cursor();
                    mMixesHasMore = page.hasMore();
                    List<MediaRowAdapter.Item> added = new ArrayList<>();
                    for (DouyinApi.MixInfo m : page.items()) {
                        if (mSeenMixIds.add(m.mixId)) {
                            mMixes.add(m);
                            added.add(mixRowOf(m));
                        }
                    }
                    if (mBtnMixes != null) {
                        mBtnMixes.setText("合集 (" + mMixes.size() + (mMixesHasMore ? "+" : "") + ")");
                    }
                    if (mTab == TAB_MIXES) {
                        mAdapter.append(added);
                        if (mMixesHasMore) clearHint();
                        else hint("已经到底了");
                    }
                });
            } catch (Exception e) {
                AppLog.i("user", "合集续拉失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    mLoadingMixes = false;
                    if (!isFinishing() && !isDestroyed() && mTab == TAB_MIXES) {
                        hint(DouyinApi.friendlyMessage(e));
                    }
                });
            }
        }, "user-mix-more").start();
    }

    private void wireAutoLoadMore() {
        mList.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView rv,
                                   int dx, int dy) {
                if (dy <= 0) return;
                androidx.recyclerview.widget.LinearLayoutManager lm =
                        (androidx.recyclerview.widget.LinearLayoutManager) mList.getLayoutManager();
                if (lm == null || mList.getAdapter() == null) return;
                int last = lm.findLastVisibleItemPosition();
                int count = mList.getAdapter().getItemCount();
                if (count <= 0 || last < count - 3) return;
                if (mTab == TAB_POSTS && !mLoadingPosts && mPostsHasMore) loadMorePosts();
                else if (mTab == TAB_MIXES && !mLoadingMixes && mMixesHasMore) loadMoreMixes();
            }
        });
    }

    private void playAt(int index) {
        if (index < 0 || index >= mVideos.size()) return;
        Intent it = new Intent(this, FeedActivity.class);
        it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, FeedListTransfer.put(mVideos));
        it.putExtra(FeedActivity.EXTRA_START_INDEX, index);
        it.putExtra(FeedActivity.EXTRA_VIDEO_SOURCE,
                VideoSource.user(mSecUid, mPostsCursor, mPostsHasMore));
        startActivity(it);
    }

    private void openMix(DouyinApi.MixInfo mix) {
        Intent it = new Intent(this, MixEpisodesActivity.class);
        it.putExtra(MixEpisodesActivity.EXTRA_MIX_ID, mix.mixId);
        it.putExtra(MixEpisodesActivity.EXTRA_MIX_NAME, mix.mixName);
        startActivity(it);
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            mApi = NetClients.createDouyinApi(this);
        } else {
            mApi.setSessionCookie(com.dywatch.app.login.LoginManager.getCookies(getApplicationContext()));
        }
        return mApi;
    }

    private void hint(String text) {
        if (mHint == null) return;
        mHint.setText(text);
        mHint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        if (mHint != null) mHint.setVisibility(View.GONE);
    }
}
