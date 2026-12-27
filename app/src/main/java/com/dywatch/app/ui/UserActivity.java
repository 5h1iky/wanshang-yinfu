package com.dywatch.app.ui;

// 作者主页：通过原生只读接口加载作者资料与作品列表，点选作品复用 FeedActivity 预置列表播放。

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class UserActivity extends UiActivity {

    public static final String EXTRA_SEC_UID = "sec_uid";
    public static final String EXTRA_NAME = "name";

    private androidx.recyclerview.widget.RecyclerView mList;
    private MediaRowAdapter mAdapter;
    private TextView mHint, mName, mStats;
    private DouyinApi mApi;
    private String mSecUid;
    /** 翻页状态（滚到底自动续拉） */
    private boolean mPostsHasMore;
    private boolean mLoadingPosts;
    private long mPostsCursor;
    /** 当前作品列表（点条目进播放页要用） */
    private final List<FeedVideo> mVideos = new ArrayList<>();
    private final Set<String> mSeenAwemeIds = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user);

        mSecUid = getIntent().getStringExtra(EXTRA_SEC_UID);
        if (mSecUid == null) mSecUid = "";
        setPageTitle("主页");

        mList = findViewById(R.id.rv_user);
        mList.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        // 作者主页先给“作品封面 + 标题”的选片列表，点具体一条才进全屏视频流。
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof Integer) playAt((Integer) payload);
        });
        mList.setAdapter(mAdapter);
        CollapsibleSubHeader.attach(mList, findViewById(R.id.user_sub_header));
        wireAutoLoadMore();

        mHint = findViewById(R.id.tv_user_hint);
        mName = findViewById(R.id.tv_user_name);
        mStats = findViewById(R.id.tv_user_stats);

        // 先用上一页带来的昵称占位，避免头部空着（信息接口要等一下）
        String name = getIntent().getStringExtra(EXTRA_NAME);
        mName.setText(name == null || name.isEmpty() ? "作者" : name);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { finish(); }
        });

        if (mSecUid.isEmpty()) {
            hint("拿不到作者标识，无法打开主页");
            return;
        }
        load();
    }

    private void load() {
        hint("正在拉取作品…");
        com.dywatch.app.ui.Loading.show(this, true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final DouyinApi api = ensureApi();
                    // 两个请求都做，但任何一个失败都不该让整页空白
                    final List<FeedVideo> posts = api.fetchUserPosts(mSecUid, 0);
                    DouyinApi.UserInfo info = null;
                    try {
                        info = api.fetchUserInfo(mSecUid);
                    } catch (Exception e) {
                        AppLog.i("user", "作者信息失败（不影响作品列表）: " + e.getClass().getSimpleName());
                    }
                    final DouyinApi.UserInfo finfo = info;
                    final boolean more = api.lastPostsHasMore;
                    final long next = api.lastPostsCursor;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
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
                            show(posts);
                            mPostsCursor = next;
                            mPostsHasMore = more && next >= 0;
                        }
                    });
                } catch (final Exception e) {
                    AppLog.i("user", "作品列表失败: " + e.getClass().getSimpleName());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            hint(DouyinApi.friendlyMessage(e));
                            com.dywatch.app.ui.Loading.show(UserActivity.this, false);
                        }
                    });
                }
            }
        }, "user-load").start();
    }

    /**
     * 自动续拉（滚到底触发）：作者主页作品常超过一屏，只拉首页的话
     * 用户会以为"这人就没几个视频"。
     */
    private void loadMorePosts() {
        if (mLoadingPosts || !mPostsHasMore || mSecUid.isEmpty()) return;
        mLoadingPosts = true;
        hint("正在加载更多作品…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final DouyinApi api = ensureApi();
                    final List<FeedVideo> posts = api.fetchUserPosts(mSecUid, mPostsCursor);
                    final boolean more = api.lastPostsHasMore;
                    final long next = api.lastPostsCursor;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            mLoadingPosts = false;
                            if (isFinishing() || isDestroyed()) return;
                            mPostsCursor = next;
                            mPostsHasMore = more && next >= 0;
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
                            mAdapter.append(addedRows);
                            AppLog.i("user", "作品续拉 +" + addedRows.size() + " 条，累计 "
                                    + mVideos.size() + "，还有更多=" + mPostsHasMore);
                            if (mPostsHasMore) clearHint();
                            else hint("已经到底了");
                        }
                    });
                } catch (final Exception e) {
                    AppLog.i("user", "作品续拉失败: " + e.getClass().getSimpleName());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            mLoadingPosts = false;
                            if (isFinishing() || isDestroyed()) return;
                            hint(DouyinApi.friendlyMessage(e));
                        }
                    });
                }
            }
        }, "user-more").start();
    }

    /** 滚动近底 → 自动续拉（与评论页同一套口径） */
    private void wireAutoLoadMore() {
        mList.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView rv,
                                   int dx, int dy) {
                if (mLoadingPosts || !mPostsHasMore) return;
                androidx.recyclerview.widget.LinearLayoutManager lm =
                        (androidx.recyclerview.widget.LinearLayoutManager) mList.getLayoutManager();
                if (lm == null || mList.getAdapter() == null) return;
                int last = lm.findLastVisibleItemPosition();
                int count = mList.getAdapter().getItemCount();
                if (count > 0 && last >= count - 3) loadMorePosts();
            }
        });
    }

    private void show(List<FeedVideo> list) {
        mVideos.clear();
        mSeenAwemeIds.clear();
        List<MediaRowAdapter.Item> items = new ArrayList<>();
        for (FeedVideo v : list) {
            if (v == null) continue;
            if (v.awemeId != null && !v.awemeId.isEmpty() && !mSeenAwemeIds.add(v.awemeId)) {
                continue;
            }
            int idx = mVideos.size();
            mVideos.add(v);
            items.add(VideoRows.of(v, idx));
        }
        mAdapter.submitList(items);
        com.dywatch.app.ui.Loading.show(this, false);
        if (mVideos.isEmpty()) {
            hint("这个作者还没有作品");
        } else {
            clearHint();
        }
    }

    /** 点条目 → 用预置列表模式播放该主页的全部作品 */
    private void playAt(int index) {
        if (index < 0 || index >= mVideos.size()) return;
        android.content.Intent it = new android.content.Intent(this,
                com.dywatch.app.feed.FeedActivity.class);
        it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN,
                FeedListTransfer.put(mVideos));
        it.putExtra(com.dywatch.app.feed.FeedActivity.EXTRA_START_INDEX, index);
        it.putExtra(com.dywatch.app.feed.FeedActivity.EXTRA_VIDEO_SOURCE,
                com.dywatch.app.feed.VideoSource.user(mSecUid, mPostsCursor, mPostsHasMore));
        startActivity(it);
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi != null) return mApi;
        mApi = NetClients.createDouyinApi(this);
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
