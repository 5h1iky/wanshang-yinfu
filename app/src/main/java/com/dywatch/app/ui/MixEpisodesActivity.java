package com.dywatch.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.feed.TikTokView;
import com.dywatch.app.feed.VideoSource;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.net.PageResult;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 作者合集选集页：按集数顺序展示并支持一键从任意集进入全屏顺序连播。 */
public class MixEpisodesActivity extends UiActivity {

    public static final String EXTRA_MIX_ID = "mix_id";
    public static final String EXTRA_MIX_NAME = "mix_name";

    private String mMixId = "";
    private String mMixName = "";
    private RecyclerView mList;
    private MediaRowAdapter mAdapter;
    private TextView mHint;
    private DouyinApi mApi;
    private long mCursor;
    private boolean mHasMore = true;
    private boolean mLoading;
    private final List<FeedVideo> mEpisodes = new ArrayList<>();
    private final Set<String> mSeenIds = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mix_episodes);

        mMixId = getIntent().getStringExtra(EXTRA_MIX_ID);
        if (mMixId == null) mMixId = "";
        mMixName = getIntent().getStringExtra(EXTRA_MIX_NAME);
        if (mMixName == null || mMixName.isEmpty()) mMixName = "合集";
        setPageTitle(mMixName);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        mHint = findViewById(R.id.tv_mix_hint);
        mList = findViewById(R.id.rv_mix_episodes);
        mList.setLayoutManager(new LinearLayoutManager(this));
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof Integer) openAt((Integer) payload);
        });
        mList.setAdapter(mAdapter);
        CollapsibleSubHeader.attach(mList, findViewById(R.id.mix_sub_header));

        View playFirst = findViewById(R.id.btn_mix_play_first);
        if (playFirst != null) {
            PressScale.attach(playFirst);
            playFirst.setOnClickListener(v -> {
                if (!mEpisodes.isEmpty()) openAt(0);
            });
        }

        mList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || mLoading || !mHasMore) return;
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm != null && lm.findLastVisibleItemPosition() >= mAdapter.getItemCount() - 3) {
                    load(false);
                }
            }
        });

        if (mMixId.isEmpty()) {
            hint("合集标识无效");
            return;
        }
        load(true);
    }

    private void load(final boolean first) {
        if (mLoading || !mHasMore || isFinishing() || isDestroyed()) return;
        mLoading = true;
        hint(first ? "正在加载合集剧集…" : "正在加载更多剧集…");
        if (first) Loading.show(this, true);
        new Thread(() -> {
            try {
                PageResult<FeedVideo> page = ensureApi().fetchMixEpisodes(mMixId, mCursor);
                runOnUiThread(() -> {
                    mLoading = false;
                    if (isFinishing() || isDestroyed()) return;
                    mCursor = page.cursor();
                    mHasMore = page.hasMore();
                    List<MediaRowAdapter.Item> added = new ArrayList<>();
                    for (FeedVideo v : page.items()) {
                        if (v == null) continue;
                        if (v.awemeId != null && !v.awemeId.isEmpty()
                                && !mSeenIds.add(v.awemeId)) {
                            continue;
                        }
                        int idx = mEpisodes.size();
                        mEpisodes.add(v);
                        added.add(episodeRowOf(v, idx));
                    }
                    mAdapter.append(added);
                    Loading.show(MixEpisodesActivity.this, false);
                    if (mEpisodes.isEmpty()) hint("该合集暂时没有可播剧集");
                    else if (!mHasMore) hint("共 " + mEpisodes.size() + " 集 · 已全部加载");
                    else clearHint();
                });
            } catch (Exception e) {
                AppLog.i("mix", "合集剧集加载失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    mLoading = false;
                    if (isFinishing() || isDestroyed()) return;
                    Loading.show(MixEpisodesActivity.this, false);
                    hint(DouyinApi.friendlyMessage(e));
                });
            }
        }, "mix-episodes").start();
    }

    private MediaRowAdapter.Item episodeRowOf(FeedVideo v, int index) {
        int ep = v.mixEpisode > 0 ? v.mixEpisode : (index + 1);
        String epTag = "第" + ep + "集";
        String title = v.title.isEmpty() ? epTag : (epTag + " · " + v.title);
        String meta = v.diggCount > 0 ? FeedVideo.formatCount(v.diggCount) + " 赞" : "";
        String badge = v.isPhotoPost
                ? ("图文 " + v.imageUrls.size() + "张")
                : (v.durationMs > 0 ? TikTokView.formatTime(v.durationMs) : epTag);
        return new MediaRowAdapter.Item(title, meta, "", v.coverUrl,
                index, MediaRowAdapter.KIND_VIDEO, badge);
    }

    private void openAt(int index) {
        if (index < 0 || index >= mEpisodes.size()) return;
        Intent it = new Intent(this, FeedActivity.class);
        it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, FeedListTransfer.put(mEpisodes));
        it.putExtra(FeedActivity.EXTRA_START_INDEX, index);
        it.putExtra(FeedActivity.EXTRA_VIDEO_SOURCE,
                VideoSource.mix(mMixId, mMixName, mCursor, mHasMore));
        startActivity(it);
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) mApi = NetClients.createDouyinApi(this);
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
