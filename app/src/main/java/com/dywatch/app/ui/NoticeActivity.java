package com.dywatch.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedListTransfer;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.util.InFlightGuard;

import java.util.ArrayList;
import java.util.List;

/** 互动通知：仅打开页面时拉取，不标记已读，不与私信混排。 */
public class NoticeActivity extends UiActivity {
    private final List<DouyinApi.NoticeItem> mNotices = new ArrayList<>();
    private MediaRowAdapter mAdapter;
    private TextView mHint;
    private RecyclerView mList;
    private Button[] mTabs;
    private DouyinApi mApi;
    private int mGroup = 700, mGeneration;
    private boolean mLoading;
    private long mCursor;
    private final InFlightGuard mOpenGuard = new InFlightGuard();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notice);
        setPageTitle("互动通知");
        mHint = findViewById(R.id.tv_notice_hint);
        mList = findViewById(R.id.rv_notice);
        mList.setLayoutManager(new LinearLayoutManager(this));
        mAdapter = new MediaRowAdapter(payload -> {
            if (payload instanceof DouyinApi.NoticeItem) open((DouyinApi.NoticeItem) payload);
        });
        mList.setAdapter(mAdapter);
        CollapsibleSubHeader.attach(mList, findViewById(R.id.notice_sub_header));
        mList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy <= 0) return;
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (mCursor > 0 && !mLoading && lm != null
                        && lm.findLastVisibleItemPosition() >= mAdapter.getItemCount() - 3) {
                    load();
                }
            }
        });
        mTabs = new Button[]{findViewById(R.id.btn_notice_all), findViewById(R.id.btn_notice_comment),
                findViewById(R.id.btn_notice_like), findViewById(R.id.btn_notice_at), findViewById(R.id.btn_notice_fans)};
        int[] groups = {700, 2, 3, 601, 401};
        for (int i = 0; i < mTabs.length; i++) {
            final int group = groups[i], index = i;
            mTabs[i].setOnClickListener(v -> switchGroup(group, index));
        }
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        selectTabVisual(0);
        if (LoginManager.hasSession(this)) load();
        else hintAction("登录后可查看互动通知 · 点此登录",
                v -> com.dywatch.app.login.LoginMethodDialog.show(this, this::load));
    }

    private void selectTabVisual(int index) {
        for (int i = 0; i < mTabs.length; i++) {
            boolean selected = i == index;
            mTabs[i].setSelected(selected);
            mTabs[i].setTextColor(androidx.core.content.ContextCompat.getColor(this,
                    selected ? R.color.accent : R.color.text_secondary));
        }
    }

    private void switchGroup(int group, int index) {
        if (mGroup == group && !mNotices.isEmpty()) {
            mList.smoothScrollToPosition(0);
            if (LoginManager.hasSession(this) && !mLoading) {
                UiToast.show(this, "正在刷新通知…");
                mGeneration++;
                mNotices.clear();
                mAdapter.clear();
                mCursor = 0;
                load();
            }
            return;
        }
        mGroup = group;
        selectTabVisual(index);
        mGeneration++;
        mLoading = false;
        mNotices.clear();
        mAdapter.clear();
        mCursor = 0;
        Loading.show(this, false);
        if (LoginManager.hasSession(this)) load();
    }

    private void load() {
        if (mLoading) return;
        mLoading = true;
        final int generation = mGeneration, group = mGroup;
        final long cursor = Math.max(0, mCursor);
        hint("仅本次打开时读取 · 不自动标记已读");
        Loading.show(this, true);
        new Thread(() -> {
            try {
                DouyinApi api = ensureApi();
                final com.dywatch.app.net.PageResult<DouyinApi.NoticeItem> page =
                        api.fetchNotices(group, cursor);
                final List<DouyinApi.NoticeItem> list = page.items();
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    // 下一页游标只属于本次请求；切分组后的迟到响应已被 generation 丢掉，
                    // 不会再出现用 A 组的 max_time 去接 B 组列表的串页。
                    mCursor = page.cursor();
                    for (DouyinApi.NoticeItem item : list) {
                        boolean duplicate = false;
                        for (DouyinApi.NoticeItem old : mNotices) {
                            if (!item.id.isEmpty() && old.id.equals(item.id)) { duplicate = true; break; }
                        }
                        if (!duplicate) mNotices.add(item);
                    }
                    // 服务端 says more 但本页为空、或游标没前进时，PageResult 已把
                    // hasMore 归一为 false；这里再兜底，避免滚动反复触发同一页。
                    if (!page.hasMore() || list.isEmpty()) mCursor = -1;
                    render();
                });
            } catch (Exception e) {
                AppLog.i("notice", "读取失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoading = false;
                    Loading.show(this, false);
                    hintAction(DouyinApi.friendlyMessage(e) + " · 点此重试", v -> load());
                });
            }
        }, "notice-load").start();
    }

    private void render() {
        List<MediaRowAdapter.Item> rows = new ArrayList<>();
        for (DouyinApi.NoticeItem item : mNotices) {
            String title = item.nickname.isEmpty() ? "抖音用户" : item.nickname;
            String action = item.group == 2 ? "评论了你："
                    : item.group == 3 ? "赞了你："
                    : item.group == 601 ? "提到了你："
                    : item.group == 401 ? "" : "";
            String bodyText = item.text == null ? "" : item.text;
            String actionPrefix = action.endsWith("：")
                    ? action.substring(0, action.length() - 1) : action;
            boolean dupAction = !actionPrefix.isEmpty() && bodyText.startsWith(actionPrefix);
            String summary = (dupAction ? bodyText : (action + bodyText))
                    + (item.awemeId.isEmpty() && item.secUid.isEmpty() ? "" : " ›");
            rows.add(new MediaRowAdapter.Item(title, item.time, summary, item.imageUrl, item,
                    MediaRowAdapter.KIND_USER));
        }
        mAdapter.submitList(rows);
        Loading.show(this, false);
        if (mNotices.isEmpty()) hint("暂无此类互动 · 未改动未读状态");
        else if (mCursor <= 0) hint("已显示全部 · 未改动未读状态");
        else hint("仅本次打开时读取 · 不自动标记已读");
    }

    private void open(DouyinApi.NoticeItem item) {
        if (item == null) return;
        if (item.group == 401 && !item.secUid.isEmpty()) {
            Intent it = new Intent(this, UserActivity.class);
            it.putExtra(UserActivity.EXTRA_SEC_UID, item.secUid);
            it.putExtra(UserActivity.EXTRA_NAME, item.nickname);
            startActivity(it);
        } else if (!item.awemeId.isEmpty()) {
            if (!mOpenGuard.tryAcquire()) return;
            // 通知只有定位 id：用 detail 换完整视频，再进入同一个全屏视频流。
            Loading.show(this, true);
            new Thread(() -> {
                try {
                    FeedVideo video = ensureApi().fetchDetail(item.awemeId);
                    runOnUiThread(() -> {
                        mOpenGuard.release();
                        if (isFinishing() || isDestroyed()) return;
                        Loading.show(this, false);
                        if (video == null) {
                            hint("该作品已失效或暂不支持播放");
                            return;
                        }
                        Intent it = new Intent(this, FeedActivity.class);
                        it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN,
                                FeedListTransfer.put(java.util.Collections.singletonList(video)));
                        it.putExtra(FeedActivity.EXTRA_START_INDEX, 0);
                        startActivity(it);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        mOpenGuard.release();
                        if (isFinishing() || isDestroyed()) return;
                        Loading.show(this, false);
                        hint(DouyinApi.friendlyMessage(e));
                    });
                }
            }, "notice-video").start();
        } else if (!item.secUid.isEmpty()) {
            Intent it = new Intent(this, UserActivity.class);
            it.putExtra(UserActivity.EXTRA_SEC_UID, item.secUid);
            it.putExtra(UserActivity.EXTRA_NAME, item.nickname);
            startActivity(it);
        }
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            mApi = NetClients.createDouyinApi(this);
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

    private void hintAction(String text, View.OnClickListener onClick) {
        mHint.setText(text);
        mHint.setClickable(onClick != null);
        mHint.setOnClickListener(onClick);
        mHint.setVisibility(View.VISIBLE);
    }
    @Override protected void onDestroy() { mGeneration++; super.onDestroy(); }
}
