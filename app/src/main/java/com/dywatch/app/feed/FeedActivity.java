package com.dywatch.app.feed;

// Based on DKVideoPlayer TikTok2Activity (Apache-2.0, Copyright Doikki; see lib/LICENSE-DKVideoPlayer.txt).

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.viewpager.widget.ViewPager;

import com.dywatch.app.R;
import com.dywatch.app.kernel.KernelSeam;
import com.dywatch.app.ui.Loading;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.widget.VerticalViewPager;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 刷视频全屏播放页。
 *
 * 由 {@link FeedLoader} 负责数据分页、{@link FeedPlayerHost} 负责单播放器与全屏生命周期、
 * {@link FeedInteractionController} 负责点赞/收藏/评论/分享互动，本类仅协调页面视图与生命周期。
 */
public class FeedActivity extends UiActivity implements FeedAdapter.ActionListener {

    public static final String EXTRA_VIDEO_LIST = "video_list";
    public static final String EXTRA_START_INDEX = "start_index";
    public static final String EXTRA_VIDEO_SOURCE = "video_source";

    private final PlaybackLifecycle mLifecycle = new PlaybackLifecycle();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private VerticalViewPager mViewPager;
    private FeedAdapter mAdapter;
    private FeedLoader mLoader;
    private FeedPlayerHost mPlayerHost;
    private FeedInteractionController mInteractions;
    private VideoSource mCurrentSource;
    private boolean mLoadingRelated;
    private float mCrownAccum;
    private long mLastCrownStepMs;

    @Override
    protected int pageTransitionStyle() {
        return TRANSITION_MEDIA;
    }

    @Override
    protected boolean enableSwipeBack() {
        return false;
    }

    @Override
    protected boolean enableQuickNav() {
        return false;
    }

    @Override
    protected boolean keepScreenOnWhileVisible() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_feed);
        installKernelDebugButton();

        mLoader = new FeedLoader(this, new FeedLoader.Host() {
            @Override public boolean isAlive() { return FeedActivity.this.isAlive(); }
            @Override public boolean isAlive(int generation) { return FeedActivity.this.isAlive(generation); }
            @Override public int captureGeneration() { return mLifecycle.capture(); }
            @Override public void runOnUi(Runnable r) { runOnUiThread(r); }
            @Override public void postDelayed(Runnable r, long delayMs) { mMainHandler.postDelayed(r, delayMs); }
            @Override public void showHint(String text) { FeedActivity.this.showHint(text); }
            @Override public void clearHint() { FeedActivity.this.clearHint(); }
            @Override public void showLoading(boolean show) { Loading.show(FeedActivity.this, show); }

            @Override
            public void onListChanged(boolean replayCurrent) {
                if (mAdapter != null) mAdapter.notifyDataSetChanged();
                if (replayCurrent && mViewPager != null) {
                    mPlayerHost.startPlay(mViewPager.getCurrentItem(), mLoader.items(), mViewPager);
                }
            }

            @Override
            public void onDetailResolved(int position) {
                if (mViewPager != null && mViewPager.getCurrentItem() == position) {
                    mPlayerHost.startPlay(position, mLoader.items(), mViewPager);
                }
            }
        });

        mPlayerHost = new FeedPlayerHost(this, mMainHandler, new FeedPlayerHost.Host() {
            @Override public boolean isAlive() { return FeedActivity.this.isAlive(); }
            @Override public boolean isDestroyedLifecycle() { return mLifecycle.isDestroyed(); }
            @Override public void showHint(String text) { FeedActivity.this.showHint(text); }

            @Override
            public void onFullscreenChanged(boolean fullscreen) {
                if (fullscreen) {
                    getWindow().getDecorView().getRootView().setPadding(0, 0, 0, 0);
                    if (getOverlayHost() != null) getOverlayHost().setPadding(0, 0, 0, 0);
                } else {
                    applyPageInsets();
                }
            }

            @Override
            public void onNeedResolveDetail(int position, String awemeId) {
                mLoader.resolveDetail(position, awemeId);
            }
        });

        mInteractions = new FeedInteractionController(this, new FeedInteractionController.Host() {
            @Override public boolean isAlive() { return FeedActivity.this.isAlive(); }
        });

        initViewPager();
        mPlayerHost.init();

        Serializable source = savedInstanceState != null
                ? savedInstanceState.getSerializable("state_video_source")
                : getIntent().getSerializableExtra(EXTRA_VIDEO_SOURCE);
        if (source instanceof VideoSource) {
            mCurrentSource = (VideoSource) source;
            mLoader.setSource(mCurrentSource);
        }

        int transferToken = savedInstanceState != null
                ? savedInstanceState.getInt("state_transfer_token", 0)
                : getIntent().getIntExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, 0);
        int startExtra = savedInstanceState != null
                ? savedInstanceState.getInt("state_cur_index", 0)
                : getIntent().getIntExtra(EXTRA_START_INDEX, 0);

        List<FeedVideo> preset = FeedListTransfer.take(transferToken);
        if (preset == null) {
            @SuppressWarnings("unchecked")
            Serializable extra = getIntent().getSerializableExtra(EXTRA_VIDEO_LIST);
            if (extra instanceof ArrayList) {
                preset = (List<FeedVideo>) extra;
            }
        }
        if (preset != null && !preset.isEmpty()) {
            mLoader.initPreset(preset);
            int start = Math.max(0, Math.min(startExtra, preset.size() - 1));
            mViewPager.setCurrentItem(start, false);
            AppLog.i("feed", "预置列表播放 " + preset.size() + " 条，从 #" + start + " 开始");
            mPlayerHost.startPlay(start, mLoader.items(), mViewPager);
            if (mLoader.canPaginate() && start >= preset.size() - 2) {
                mLoader.loadMore(false);
            }
            return;
        }

        mLoader.loadCacheOrEmpty();
        mLoader.loadInitialFeed();
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!isAlive()) return;
                mPlayerHost.startPlay(0, mLoader.items(), mViewPager);
            }
        });
    }

    private void initViewPager() {
        mViewPager = findViewById(R.id.vvp);
        mViewPager.setOffscreenPageLimit(1);
        mAdapter = new FeedAdapter(mLoader.items(), this, mPlayerHost.preloadOwnerId());
        mViewPager.setAdapter(mAdapter);
        mViewPager.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mViewPager.setOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {

            private float mLastScrollPos = -1f;
            private boolean mIsReverseScroll;

            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                float cur = position + positionOffset;
                if (mLastScrollPos >= 0f && Math.abs(cur - mLastScrollPos) > 0.001f) {
                    mIsReverseScroll = cur < mLastScrollPos;
                }
                mLastScrollPos = cur;
            }

            @Override
            public void onPageSelected(final int position) {
                if (position == mPlayerHost.currentPosition()) return;
                clearHint();
                final int generation = mLifecycle.capture();
                final int playToken = mPlayerHost.currentPlayToken();
                mMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAlive(generation) || playToken != mPlayerHost.currentPlayToken()) {
                            return;
                        }
                        if (mViewPager == null || mViewPager.getCurrentItem() != position) return;
                        mPlayerHost.startPlay(position, mLoader.items(), mViewPager);
                    }
                });
                if (mLoader.canPaginate() && position >= mLoader.items().size() - 2) {
                    mLoader.loadMore(false);
                }
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (state == VerticalViewPager.SCROLL_STATE_IDLE && mViewPager != null) {
                    mLastScrollPos = mViewPager.getCurrentItem();
                }
                mPlayerHost.onScrollStateChanged(state, mIsReverseScroll);
            }
        });
    }

    private boolean isAlive() {
        return !mLifecycle.isDestroyed() && !isFinishing() && !isDestroyed();
    }

    private boolean isAlive(int generation) {
        return mLifecycle.isValid(generation) && !isFinishing() && !isDestroyed();
    }

    private void showHint(String text) {
        TextView hint = findViewById(R.id.tv_feed_hint);
        if (hint == null) return;
        hint.setText(text);
        hint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        TextView hint = findViewById(R.id.tv_feed_hint);
        if (hint != null) hint.setVisibility(View.GONE);
    }

    /** 仅在 kernel 可调试构建下挂载内核透视开关，用于排查隐藏页渲染状态 */
    private void installKernelDebugButton() {
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!KernelSeam.enabled() || !debuggable) return;
        final TextView btn = new TextView(this);
        btn.setText("内核");
        btn.setTextSize(12);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundColor(0x99000000);
        btn.setPadding(20, 10, 20, 10);
        final boolean[] shown = {false};
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shown[0] = !shown[0];
                KernelSeam.debugVisible(FeedActivity.this, shown[0]);
                btn.setText(shown[0] ? "收回" : "内核");
                btn.bringToFront();
                UiToast.show(FeedActivity.this,
                        shown[0] ? "显示内核页面（点「收回」返回）" : "已收回内核页面");
            }
        });
        try {
            ViewGroup root = findViewById(android.R.id.content);
            if (root == null) return;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.topMargin = 10;
            lp.rightMargin = 10;
            root.addView(btn, lp);
        } catch (Throwable t) {
            AppLog.i("kernel", "内核调试按钮添加失败: " + t.getClass().getSimpleName());
        }
    }

    /** 供播放器顶栏展示当前内容流或合集集数徽标 */
    String sourceBadgeFor(FeedVideo video, int position) {
        if (mCurrentSource == null) return "";
        if (mCurrentSource.type == VideoSource.MIX) {
            int ep = (video != null && video.mixEpisode > 0) ? video.mixEpisode : (position + 1);
            int total = (video != null && video.mixTotal > 0)
                    ? video.mixTotal : (mLoader == null ? 0 : mLoader.items().size());
            return total > 0 ? "合集 · " + ep + "/" + total : "合集 · 第" + ep + "集";
        }
        return mCurrentSource.label == null ? "" : mCurrentSource.label;
    }

    // ---- FeedAdapter.ActionListener ----

    @Override
    public void onBack() {
        if (mPlayerHost != null && mPlayerHost.isFullscreen()) {
            mPlayerHost.exitFullscreen();
        } else {
            finish();
        }
    }

    @Override
    public void onLike(FeedVideo video, FeedAdapter.ViewHolder holder) {
        mInteractions.onLike(video, holder);
    }

    @Override
    public void onDoubleTapLike(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video == null) return;
        if (!video.liked) {
            mInteractions.onLike(video, holder);
        }
    }

    @Override
    public void onComment(FeedVideo video) {
        mInteractions.onComment(video);
    }

    @Override
    public void onCollect(FeedVideo video, FeedAdapter.ViewHolder holder) {
        mInteractions.onCollect(video, holder);
    }

    @Override
    public void onShare(FeedVideo video) {
        mInteractions.onShare(video);
    }

    @Override
    public void onMore(final FeedVideo video, final FeedAdapter.ViewHolder holder) {
        if (video == null || !isAlive()) return;
        FeedMoreDialog.show(this, video, new FeedMoreDialog.Listener() {
            @Override
            public void onToggleLike(Runnable refreshUi) {
                mInteractions.onLike(video, holder, refreshUi);
            }

            @Override
            public void onToggleCollect(Runnable refreshUi) {
                mInteractions.onCollect(video, holder, refreshUi);
            }

            @Override
            public void onSaveMedia() {
                saveCurrentMedia(video, holder);
            }

            @Override
            public void onRelated() {
                openRelatedVideos(video);
            }

            @Override
            public void onOpenMix() {
                if (video.mixId == null || video.mixId.isEmpty()) return;
                android.content.Intent it = new android.content.Intent(
                        FeedActivity.this, com.dywatch.app.ui.MixEpisodesActivity.class);
                it.putExtra(com.dywatch.app.ui.MixEpisodesActivity.EXTRA_MIX_ID, video.mixId);
                it.putExtra(com.dywatch.app.ui.MixEpisodesActivity.EXTRA_MIX_NAME, video.mixName);
                startActivity(it);
            }

            @Override
            public void onShare() {
                mInteractions.onShare(video);
            }
        });
    }

    private void saveCurrentMedia(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video.isPhotoPost) {
            String imgUrl = (holder != null && holder.mPhotoPostView != null)
                    ? holder.mPhotoPostView.currentImageUrl()
                    : (video.imageUrls.isEmpty() ? video.coverUrl : video.imageUrls.get(0));
            UiToast.show(this, "正在保存图片…");
            com.dywatch.app.ui.CommentImageSaver.save(this, imgUrl, video.coverUrl,
                    new com.dywatch.app.ui.CommentImageSaver.Callback() {
                        @Override public void onSaved(String hint) {
                            UiToast.show(FeedActivity.this, hint);
                        }
                        @Override public void onError(String message) {
                            UiToast.show(FeedActivity.this, message);
                        }
                    });
            return;
        }
        UiToast.show(this, "开始保存视频…");
        final boolean[] milestones = new boolean[2];
        com.dywatch.app.ui.VideoSaver.save(this, video.playUrl, video.awemeId,
                new com.dywatch.app.ui.VideoSaver.Callback() {
                    @Override public void onProgress(int percent) {
                        if (!milestones[0] && percent >= 30 && percent < 70) {
                            milestones[0] = true;
                            UiToast.show(FeedActivity.this, "视频保存中 " + percent + "%…");
                        } else if (!milestones[1] && percent >= 70 && percent < 100) {
                            milestones[1] = true;
                            UiToast.show(FeedActivity.this, "视频保存中 " + percent + "%…");
                        }
                    }
                    @Override public void onSaved(String hint) {
                        UiToast.show(FeedActivity.this, hint);
                    }
                    @Override public void onError(String message) {
                        UiToast.show(FeedActivity.this, message);
                    }
                });
    }

    private void openRelatedVideos(final FeedVideo video) {
        if (mLoadingRelated || video.awemeId == null || video.awemeId.isEmpty()) return;
        mLoadingRelated = true;
        UiToast.show(this, "正在加载相似推荐…");
        new Thread(() -> {
            try {
                com.dywatch.app.net.DouyinApi api =
                        com.dywatch.app.net.NetClients.createDouyinApi(FeedActivity.this);
                final List<FeedVideo> list = api.fetchRelatedVideos(video.awemeId, 12);
                runOnUiThread(() -> {
                    mLoadingRelated = false;
                    if (!isAlive()) return;
                    if (list.isEmpty()) {
                        UiToast.show(FeedActivity.this, "暂时没有相似推荐视频");
                        return;
                    }
                    android.content.Intent it = new android.content.Intent(
                            FeedActivity.this, FeedActivity.class);
                    it.putExtra(FeedListTransfer.EXTRA_TRANSFER_TOKEN, FeedListTransfer.put(list));
                    it.putExtra(EXTRA_START_INDEX, 0);
                    it.putExtra(EXTRA_VIDEO_SOURCE, VideoSource.related(video.awemeId, false));
                    startActivity(it);
                });
            } catch (Exception e) {
                AppLog.i("feed", "相似推荐失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    mLoadingRelated = false;
                    if (isAlive()) {
                        UiToast.show(FeedActivity.this,
                                com.dywatch.app.net.DouyinApi.friendlyMessage(e));
                    }
                });
            }
        }, "feed-related").start();
    }

    @Override
    public void onAvatar(FeedVideo video) {
        mInteractions.onAvatar(video);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && ev != null
                && ev.getAction() == MotionEvent.ACTION_SCROLL
                && (ev.getSource() & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
            int mode = Settings.feedCrownMode(this);
            if (mode != Settings.CROWN_OFF) {
                float delta = ev.getAxisValue(MotionEvent.AXIS_SCROLL);
                if (handleFeedCrown(mode, delta)) return true;
            }
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    /** 播放页表冠接管：默认微调媒体音量并显示胶囊；可选切上下视频 */
    private boolean handleFeedCrown(int mode, float scrollDelta) {
        if (Math.abs(scrollDelta) < 0.01f) return true;
        mCrownAccum += scrollDelta;
        long now = System.currentTimeMillis();
        if (mode == Settings.CROWN_VOLUME) {
            if (Math.abs(mCrownAccum) < 0.45f || (now - mLastCrownStepMs) < 90L) return true;
            int dir = mCrownAccum > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
            mCrownAccum = 0f;
            mLastCrownStepMs = now;
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0);
                int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int pct = Math.round(cur * 100f / max);
                if (mPlayerHost != null) mPlayerHost.showVolumeFeedback(pct);
            }
            return true;
        }
        if (mode == Settings.CROWN_SWITCH && mViewPager != null && mLoader != null) {
            if (Math.abs(mCrownAccum) < 0.8f || (now - mLastCrownStepMs) < 280L) return true;
            int step = mCrownAccum < 0 ? 1 : -1;
            mCrownAccum = 0f;
            mLastCrownStepMs = now;
            int target = mViewPager.getCurrentItem() + step;
            if (target >= 0 && target < mLoader.items().size()) {
                mViewPager.setCurrentItem(target, true);
            }
            return true;
        }
        return false;
    }

    // ---- Activity 生命周期 ----

    @Override
    public void onBackPressed() {
        if (mPlayerHost != null && mPlayerHost.isFullscreen()) {
            mPlayerHost.exitFullscreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mLoader != null && !mLoader.items().isEmpty()) {
            outState.putInt("state_transfer_token", FeedListTransfer.put(mLoader.items()));
            outState.putInt("state_cur_index",
                    mViewPager != null ? mViewPager.getCurrentItem() : 0);
        }
        if (mCurrentSource != null) {
            outState.putSerializable("state_video_source", mCurrentSource);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mPlayerHost != null && mPlayerHost.isFullscreen()) {
            getWindow().getDecorView().getRootView().setPadding(0, 0, 0, 0);
            if (getOverlayHost() != null) getOverlayHost().setPadding(0, 0, 0, 0);
        }
        if (mPlayerHost != null) mPlayerHost.onResume();
        if (mInteractions != null) mInteractions.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mInteractions != null) mInteractions.onPause();
        if (mPlayerHost != null) mPlayerHost.onPause();
    }

    @Override
    protected void onStop() {
        if (mPlayerHost != null) mPlayerHost.onStop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mLifecycle.destroy();
        mMainHandler.removeCallbacksAndMessages(null);
        if (mInteractions != null) mInteractions.onDestroy();
        if (mPlayerHost != null) mPlayerHost.onDestroy();
        super.onDestroy();
    }
}
