package com.dywatch.app.feed;

import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;

import com.dywatch.app.cache.PreloadManager;
import com.dywatch.app.cache.ProxyVideoCacheManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.widget.VerticalViewPager;

import java.util.Collections;
import java.util.List;

import xyz.doikki.videoplayer.player.VideoView;

/**
 * 刷视频页播放器宿主控制器。
 *
 * 负责单播放器实例复用、本地代理缓存异常时保留进度直连降级、全屏/旋转联动以及前后台静音拦截。
 */
final class FeedPlayerHost {

    interface Host {
        boolean isAlive();
        boolean isDestroyedLifecycle();
        void onFullscreenChanged(boolean fullscreen);
        void onNeedResolveDetail(int position, String awemeId);
        void showHint(String text);
    }

    private static final String TAG = "feed";

    private final FeedActivity mActivity;
    private final Handler mMainHandler;
    private final Host mHost;

    private PreloadManager mPreloadManager;
    private VideoView mVideoView;
    private TikTokController mController;
    private FullscreenControlView mFullscreenView;
    private TikTokView mCurTikTokView;

    private int mCurPos = -1;
    private boolean mFullscreen;
    private String mPlayingRawUrl = "";
    private boolean mPlayingViaProxy;
    private boolean mProxyFallbackTried;
    private int mPlayToken;
    private boolean mActivityVisible = true;
    private boolean mPausedForBackground;
    private float mBaseSpeed = 1.0f;
    private boolean mLongPressBoost;
    private boolean mSpeedAppliedNonDefault;
    private final int mPreloadOwnerId = System.identityHashCode(this);
    private FeedVideo mCurrentVideo;
    private FeedAdapter.ViewHolder mCurrentHolder;

    int preloadOwnerId() {
        return mPreloadOwnerId;
    }

    FeedPlayerHost(FeedActivity activity, Handler mainHandler, Host host) {
        mActivity = activity;
        mMainHandler = mainHandler;
        mHost = host;
    }

    void init() {
        mPreloadManager = PreloadManager.getInstance(mActivity);
        mVideoView = new VideoView(mActivity);
        mVideoView.setLooping(true);
        mVideoView.setRenderViewFactory(TikTokRenderViewFactory.create());
        mController = new TikTokController(mActivity);
        mVideoView.setVideoController(mController);

        mFullscreenView = new FullscreenControlView(mActivity);
        mController.addControlComponent(mFullscreenView, false);
        mFullscreenView.setListener(new FullscreenControlView.Listener() {
            @Override
            public void onExitFullscreen() {
                exitFullscreen();
            }

            @Override
            public void onRotate() {
                toggleRotation();
            }

            @Override
            public void onCycleSpeed() {
                cycleSpeed();
            }

            @Override
            public void onLongPressSpeed(boolean active) {
                setLongPressSpeed(active);
            }
        });
        mFullscreenView.setRenderTargetProvider(new FullscreenControlView.RenderTargetProvider() {
            @Override
            public View get() {
                return mVideoView == null ? null : mVideoView.getRenderView();
            }
        });

        mVideoView.addOnStateChangeListener(new VideoView.OnStateChangeListener() {
            @Override
            public void onPlayerStateChanged(int playerState) {
                if (mHost.isDestroyedLifecycle()) return;
                AppLog.i(TAG, "播放器状态: " + playerStateName(playerState));
                boolean full = playerState == VideoView.PLAYER_FULL_SCREEN;
                if (full != mFullscreen) {
                    mFullscreen = full;
                    if (!full && mFullscreenView != null) {
                        mFullscreenView.resetZoom();
                    }
                    mHost.onFullscreenChanged(full);
                    if (mCurTikTokView != null) mCurTikTokView.setFullscreenState(full);
                    AppLog.i(TAG, "全屏状态变更: " + (full ? "进入" : "退出"));
                }
            }

            @Override
            public void onPlayStateChanged(int playState) {
                if (mHost.isDestroyedLifecycle()) return;
                AppLog.i(TAG, "播放状态: " + playerStateName(playState));
                if (playState == VideoView.STATE_PLAYING) {
                    if (mPlayingViaProxy) ProxyVideoCacheManager.noteProxyPlaybackSuccess();
                    applySpeedIfPlaying();
                }
                if (!mActivityVisible
                        && (playState == VideoView.STATE_PLAYING
                        || playState == VideoView.STATE_BUFFERING)) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (mHost.isDestroyedLifecycle() || mActivityVisible || mVideoView == null) {
                                return;
                            }
                            mPausedForBackground = true;
                            mVideoView.pause();
                            AppLog.i(TAG, "页面不可见，拦截后台起播");
                        }
                    });
                }
                if (playState == VideoView.STATE_ERROR) {
                    final int token = mPlayToken;
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!mHost.isAlive() || token != mPlayToken) return;
                            if (!fallbackToDirectPlay()) {
                                AppLog.i(TAG, "播放失败且无法降级，等待用户切换");
                            }
                        }
                    });
                }
            }
        });
    }

    int currentPosition() {
        return mCurPos;
    }

    int currentPlayToken() {
        return mPlayToken;
    }

    boolean isFullscreen() {
        return mVideoView != null && mVideoView.isFullScreen();
    }

    void onScrollStateChanged(int state, boolean isReverseScroll) {
        if (!mHost.isAlive() || mPreloadManager == null) return;
        int pos = Math.max(0, mCurPos);
        if (state == VerticalViewPager.SCROLL_STATE_IDLE) {
            mPreloadManager.resumePreload(pos, isReverseScroll);
        } else {
            mPreloadManager.pausePreload(pos, isReverseScroll);
        }
    }

    void startPlay(final int position, final List<FeedVideo> list, final VerticalViewPager pager) {
        startPlay(position, list, pager, 0);
    }

    private void startPlay(final int position, final List<FeedVideo> list,
                           final VerticalViewPager pager, final int attempt) {
        if (!mHost.isAlive() || pager == null || list == null) return;
        if (position < 0 || position >= list.size()) return;
        if (pager.getCurrentItem() != position) return;

        final FeedVideo pending = list.get(position);
        if (pending == null) return;
        // 同一条目已在播放或准备中时不再重复 release/start，避免列表刷新打断播放
        if (position == mCurPos && pending == mCurrentVideo && mVideoView != null
                && mVideoView.getCurrentPlayState() != VideoView.STATE_IDLE
                && mVideoView.getCurrentPlayState() != VideoView.STATE_ERROR) {
            return;
        }
        if (!pending.isPhotoPost && pending.playUrl.isEmpty() && !pending.awemeId.isEmpty()) {
            mHost.onNeedResolveDetail(position, pending.awemeId);
            return;
        }
        if (!pending.isPhotoPost && pending.playUrl.isEmpty()) {
            mHost.showHint("这条视频没有可用播放地址");
            return;
        }

        int count = pager.getChildCount();
        for (int i = 0; i < count; i++) {
            View itemView = pager.getChildAt(i);
            FeedAdapter.ViewHolder holder = (FeedAdapter.ViewHolder) itemView.getTag();
            if (holder != null && holder.mPosition == position) {
                attachAndPlay(position, pending, holder);
                return;
            }
        }

        if (attempt < 6) {
            AppLog.i(TAG, "页视图未就绪，重试挂载 #" + position + " (第" + attempt + "次)");
            final int tokenAtSchedule = mPlayToken;
            mMainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!mHost.isAlive() || tokenAtSchedule != mPlayToken) return;
                    if (pager.getCurrentItem() != position) return;
                    startPlay(position, list, pager, attempt + 1);
                }
            }, 250);
        } else {
            AppLog.i(TAG, "挂载失败，放弃 #" + position);
        }
    }

    private void attachAndPlay(final int position, final FeedVideo video,
                               final FeedAdapter.ViewHolder holder) {
        mPlayToken++;
        mPausedForBackground = false;
        mLongPressBoost = false;
        mSpeedAppliedNonDefault = false;
        mCurrentVideo = video;
        mCurrentHolder = holder;
        if (video.isPhotoPost && isFullscreen()) {
            exitFullscreen();
        }
        mVideoView.release();
        if (mVideoView.getParent() instanceof ViewGroup) {
            ((ViewGroup) mVideoView.getParent()).removeView(mVideoView);
        }

        // 真正开始播放时才记入已看过与历史记录，避免未看条目被提前过滤
        if (video.awemeId != null && !video.awemeId.isEmpty()) {
            SeenStore.markSeen(mActivity, Collections.singletonList(video.awemeId));
            HistoryStore.mark(mActivity, video.awemeId, video.title, video.coverUrl);
        }

        // 图文作品动态暂禁全局右滑返回以放行左右横滑翻图，切回普通视频时自动恢复
        mActivity.setRuntimeSwipeBackEnabled(!video.isPhotoPost);

        if (video.isPhotoPost) {
            mCurTikTokView = null;
            String bgmUrl = (video.musicUrl != null && !video.musicUrl.isEmpty())
                    ? video.musicUrl : video.playUrl;
            if (bgmUrl != null && !bgmUrl.isEmpty()) {
                mPlayingRawUrl = bgmUrl;
                mPlayingViaProxy = false;
                mProxyFallbackTried = true;
                mVideoView.setUrl(bgmUrl, DouyinApi.playHeaders());
                holder.mPlayerContainer.addView(mVideoView, 0);
                mVideoView.start();
                if (!mActivityVisible) {
                    mPausedForBackground = true;
                    mVideoView.pause();
                }
            } else {
                mPlayingRawUrl = "";
                mPlayingViaProxy = false;
            }
            mCurPos = position;
            AppLog.i(TAG, "图文展示 #" + position + " 张数=" + video.imageUrls.size());
            return;
        }

        String playUrl = mPreloadManager.getPlayUrl(video.playUrl);
        mPlayingRawUrl = video.playUrl;
        mPlayingViaProxy = !playUrl.equals(video.playUrl);
        mProxyFallbackTried = false;

        mVideoView.setUrl(playUrl, DouyinApi.playHeaders());
        holder.mTikTokView.resetTransientState();
        holder.mTikTokView.setSpeedLabel(mBaseSpeed);
        holder.mTikTokView.setSourceBadge(mActivity.sourceBadgeFor(video, position));
        if (mFullscreenView != null) {
            mFullscreenView.resetZoom();
            mFullscreenView.setTitle(video.title);
            mFullscreenView.setSpeedLabel(mBaseSpeed);
        }
        mController.addControlComponent(holder.mTikTokView, true);
        holder.mTikTokView.setOnFullscreenClickListener(new TikTokView.OnFullscreenClick() {
            @Override
            public void onFullscreenClick() {
                if (mVideoView.isFullScreen()) {
                    exitFullscreen();
                } else {
                    enterFullscreen();
                }
            }
        });
        holder.mTikTokView.setOnRetryClickListener(new TikTokView.OnRetryClick() {
            @Override
            public void onRetryClick() {
                retryCurrent();
            }
        });
        holder.mTikTokView.setOnSpeedChangeListener(new TikTokView.OnSpeedChange() {
            @Override
            public void onCycleSpeed() {
                cycleSpeed();
            }

            @Override
            public void onLongPressSpeed(boolean active) {
                setLongPressSpeed(active);
            }
        });
        holder.mTikTokView.setFullscreenState(mVideoView.isFullScreen());
        mCurTikTokView = holder.mTikTokView;
        holder.mPlayerContainer.addView(mVideoView, 0);
        mVideoView.start();

        if (!mActivityVisible) {
            mPausedForBackground = true;
            mVideoView.pause();
            AppLog.i(TAG, "页面不可见，本次起播转为静默挂起");
        }
        mCurPos = position;
        AppLog.i(TAG, "开始播放 #" + position + " "
                + playUrl.substring(0, Math.min(40, playUrl.length())));
    }

    /** 出错卡片点击重试：清掉可能损坏的本地代理缓存并重新挂载播放 */
    private void retryCurrent() {
        if (!mHost.isAlive() || mCurrentVideo == null || mCurrentHolder == null || mCurPos < 0) {
            return;
        }
        if (mPreloadManager != null && !mPlayingRawUrl.isEmpty()) {
            mPreloadManager.removePreloadTask(mPlayingRawUrl);
        }
        if (!mPlayingRawUrl.isEmpty()) {
            ProxyVideoCacheManager.evict(mActivity, mPlayingRawUrl);
        }
        attachAndPlay(mCurPos, mCurrentVideo, mCurrentHolder);
    }

    /** 循环切换倍速（1.0x → 1.25x → 1.5x → 2.0x → 1.0x） */
    private void cycleSpeed() {
        if (!supportsSpeedControl()) {
            UiToast.show(mActivity, "系统原生播放器倍速需要 Android 6.0 及以上");
            return;
        }
        int idx = 0;
        for (int i = 0; i < TikTokView.SPEED_STEPS.length; i++) {
            if (Math.abs(TikTokView.SPEED_STEPS[i] - mBaseSpeed) < 0.05f) {
                idx = i;
                break;
            }
        }
        mBaseSpeed = TikTokView.SPEED_STEPS[(idx + 1) % TikTokView.SPEED_STEPS.length];
        syncSpeedLabels();
        applySpeedIfPlaying();
        UiToast.show(mActivity, "倍速 " + TikTokView.formatSpeed(mBaseSpeed));
    }

    private void setLongPressSpeed(boolean active) {
        mLongPressBoost = active;
        applySpeedIfPlaying();
    }

    private boolean supportsSpeedControl() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                || Settings.decoderMode(mActivity) != Settings.DECODER_SYSTEM;
    }

    private void syncSpeedLabels() {
        if (mCurTikTokView != null) mCurTikTokView.setSpeedLabel(mBaseSpeed);
        if (mFullscreenView != null) mFullscreenView.setSpeedLabel(mBaseSpeed);
    }

    private void applySpeedIfPlaying() {
        if (!supportsSpeedControl() || mVideoView == null) return;
        if (mCurrentVideo != null && mCurrentVideo.isPhotoPost) return;
        if (!mVideoView.isPlaying()) return;
        float target = mLongPressBoost ? 2.0f : mBaseSpeed;
        boolean nonDefault = Math.abs(target - 1.0f) >= 0.05f;
        if (!nonDefault && !mSpeedAppliedNonDefault) return;
        try {
            mVideoView.setSpeed(target);
            mSpeedAppliedNonDefault = nonDefault;
        } catch (Throwable ignored) {}
    }

    void showVolumeFeedback(int percent) {
        if (mFullscreen && mFullscreenView != null) {
            mFullscreenView.showVolumeFeedback(percent);
        } else if (mCurTikTokView != null) {
            mCurTikTokView.showVolumeFeedback(percent);
        }
    }

    /**
     * 本地代理播放失败时清除损坏缓存并改走直连重播一次，同时保留出错时的播放进度。
     */
    private boolean fallbackToDirectPlay() {
        if (!mHost.isAlive() || !mPlayingViaProxy || mProxyFallbackTried
                || mPlayingRawUrl.isEmpty()) {
            return false;
        }
        mProxyFallbackTried = true;
        final String rawUrl = mPlayingRawUrl;
        final long resumePosition = mVideoView == null ? 0 : mVideoView.getCurrentPosition();
        AppLog.i(TAG, "代理播放失败，清理缓存并直连重播，恢复位置 " + (resumePosition / 1000) + "s");
        if (mPreloadManager != null) mPreloadManager.removePreloadTask(rawUrl);
        ProxyVideoCacheManager.evict(mActivity, rawUrl);
        ProxyVideoCacheManager.noteProxyPlaybackFailure();
        try {
            mVideoView.release();
            mPlayingViaProxy = false;
            mVideoView.setUrl(rawUrl, DouyinApi.playHeaders());
            if (resumePosition > 0) {
                mVideoView.skipPositionWhenPlay((int) Math.min(Integer.MAX_VALUE, resumePosition));
            }
            if (mCurTikTokView != null) {
                mController.addControlComponent(mCurTikTokView, true);
            }
            mVideoView.start();
            if (!mActivityVisible) {
                mPausedForBackground = true;
                mVideoView.pause();
            }
        } catch (Throwable e) {
            AppLog.i(TAG, "降级重播失败: " + e.getClass().getSimpleName());
        }
        return true;
    }

    void enterFullscreen() {
        if (mVideoView == null || mVideoView.isFullScreen()) return;
        mController.enterFullscreen();
        AppLog.i(TAG, "进入全屏");
    }

    void exitFullscreen() {
        if (mVideoView == null || !mVideoView.isFullScreen()) return;
        mController.exitFullscreen();
        AppLog.i(TAG, "退出全屏");
    }

    private void toggleRotation() {
        int cur = mActivity.getRequestedOrientation();
        boolean toLandscape = cur != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                && cur != ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        mActivity.setRequestedOrientation(toLandscape
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        if (mFullscreenView != null) mFullscreenView.resetZoom();
        AppLog.i(TAG, "全屏旋转: " + (toLandscape ? "横屏" : "竖屏"));
    }

    void onResume() {
        mActivityVisible = true;
        if (mVideoView != null && mPausedForBackground) {
            mPausedForBackground = false;
            mVideoView.resume();
        }
        if (mPreloadManager != null) mPreloadManager.resumeAll();
    }

    void onPause() {
        mActivityVisible = false;
        if (mPreloadManager != null) mPreloadManager.pauseAll();
        pauseForBackground();
    }

    void onStop() {
        pauseForBackground();
    }

    void onDestroy() {
        mPlayToken++;
        if (mVideoView != null) mVideoView.release();
        if (mPreloadManager != null) mPreloadManager.removePreloadTasksForOwner(mPreloadOwnerId);
    }

    private void pauseForBackground() {
        if (mVideoView == null) return;
        int state = mVideoView.getCurrentPlayState();
        if (state == VideoView.STATE_PLAYING
                || state == VideoView.STATE_BUFFERING
                || state == VideoView.STATE_BUFFERED
                || state == VideoView.STATE_PREPARING
                || state == VideoView.STATE_PREPARED) {
            mPausedForBackground = true;
            mVideoView.pause();
        }
    }

    private static String playerStateName(int s) {
        switch (s) {
            case VideoView.STATE_IDLE: return "IDLE";
            case VideoView.STATE_PREPARING: return "PREPARING";
            case VideoView.STATE_PREPARED: return "PREPARED";
            case VideoView.STATE_PLAYING: return "PLAYING";
            case VideoView.STATE_PAUSED: return "PAUSED";
            case VideoView.STATE_BUFFERING: return "BUFFERING";
            case VideoView.STATE_BUFFERED: return "BUFFERED";
            case VideoView.STATE_PLAYBACK_COMPLETED: return "COMPLETED";
            case VideoView.STATE_ERROR: return "ERROR";
            default: return "state=" + s;
        }
    }
}
