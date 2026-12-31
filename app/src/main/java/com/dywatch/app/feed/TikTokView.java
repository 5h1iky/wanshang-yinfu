package com.dywatch.app.feed;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.Animation;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiToast;

import java.util.Locale;

import xyz.doikki.videoplayer.controller.ControlWrapper;
import xyz.doikki.videoplayer.controller.IControlComponent;
import xyz.doikki.videoplayer.player.VideoView;
import xyz.doikki.videoplayer.util.L;

/**
 * 单个视频页交互控制视图：
 * - 单击呼出/收起深色毛玻璃控制面板（清屏模式下单击先退出清屏）；
 * - 双击左右半屏 ±10s 快退/快进；
 * - 长按画面临时 2.0x 倍速播放，松手恢复；
 * - 常驻 2dp 极细底边进度线 + 展开后的纤细拖动条与实时时间预览；
 * - 顶栏提供倍速切换与清屏模式，出错时提供就地重试浮层。
 */
public class TikTokView extends FrameLayout implements IControlComponent {

    private static final long SEEK_STEP_MS = 10_000L;
    static final float[] SPEED_STEPS = {1.0f, 1.25f, 1.5f, 2.0f};

    public interface OnFullscreenClick {
        void onFullscreenClick();
    }

    public interface OnBackClick {
        void onBackClick();
    }

    public interface OnRetryClick {
        void onRetryClick();
    }

    public interface OnSpeedChange {
        void onCycleSpeed();
        void onLongPressSpeed(boolean active);
    }

    public interface OnDoubleTapLike {
        void onDoubleTapLike();
    }

    private final ImageView thumb;
    private ControlWrapper mControlWrapper;
    private final int mScaledTouchSlop;
    private int mStartX, mStartY;
    private final GestureDetector mGesture;

    private View mTopScrim;
    private View mBottomScrim;
    private View mTopBar;
    private View mBackBtn;
    private TextView mSourceBadge;
    private TextView mSpeedBtn;
    private View mCleanBtn;
    private View mPlayToggle;
    private ImageView mPlayStateIcon;
    private ProgressBar mBuffering;
    private View mErrorCard;
    private View mActionsBar;
    private View mTitleView;
    private ProgressBar mMiniProgress;
    private View mProgressRow;
    private ImageView mFullscreenBtn;
    private SeekBar mSeekBar;
    private TextView mProgressTime;
    private TextView mSeekFeedback;

    private OnFullscreenClick mFullscreenClick;
    private OnBackClick mBackClick;
    private OnRetryClick mRetryClick;
    private OnSpeedChange mSpeedChange;
    private OnDoubleTapLike mDoubleTapLike;

    private boolean mFullscreen;
    private boolean mPanelVisible;
    private boolean mCleanMode;
    private boolean mPausedState;
    private boolean mErrorState;
    private boolean mLongPressSpeedActive;
    private boolean mFromUser;
    private long mSeekSettleUntil;
    private long mLastDragLogSec = -1;
    private long mPendingSeek = -1;

    private final Runnable mHideSeekFeedback = new Runnable() {
        @Override public void run() {
            if (mSeekFeedback == null) return;
            mSeekFeedback.animate()
                    .alpha(0f)
                    .setDuration(180)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            mSeekFeedback.setVisibility(GONE);
                        }
                    })
                    .start();
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        if (mSeekFeedback != null) {
            mSeekFeedback.removeCallbacks(mHideSeekFeedback);
            mSeekFeedback.animate().cancel();
        }
        super.onDetachedFromWindow();
    }

    public TikTokView(@NonNull Context context) {
        super(context);
    }

    public TikTokView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public TikTokView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    {
        LayoutInflater.from(getContext()).inflate(R.layout.layout_tiktok_controller, this, true);
        thumb = findViewById(R.id.iv_thumb);
        mTopScrim = findViewById(R.id.v_top_scrim);
        mBottomScrim = findViewById(R.id.v_bottom_scrim);
        mTopBar = findViewById(R.id.ll_feed_top_bar);
        mBackBtn = findViewById(R.id.btn_feed_back);
        mSourceBadge = findViewById(R.id.tv_feed_source_badge);
        mSpeedBtn = findViewById(R.id.btn_feed_speed);
        mCleanBtn = findViewById(R.id.btn_feed_clean);
        mPlayToggle = findViewById(R.id.fl_play_toggle);
        mPlayStateIcon = findViewById(R.id.iv_play_state);
        mBuffering = findViewById(R.id.pb_feed_buffering);
        mErrorCard = findViewById(R.id.ll_feed_error);
        mActionsBar = findViewById(R.id.ll_actions);
        mTitleView = findViewById(R.id.tv_title);
        mMiniProgress = findViewById(R.id.pb_mini_progress);
        mProgressRow = findViewById(R.id.ll_progress_row);
        mFullscreenBtn = findViewById(R.id.btn_fullscreen);
        mSeekBar = findViewById(R.id.sb_progress);
        mProgressTime = findViewById(R.id.tv_progress_time);
        mSeekFeedback = findViewById(R.id.tv_seek_feedback);
        mScaledTouchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

        if (mBackBtn != null) {
            mBackBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mBackClick != null) mBackClick.onBackClick();
                }
            });
        }

        if (mSpeedBtn != null) {
            mSpeedBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mSpeedChange != null) mSpeedChange.onCycleSpeed();
                    keepPanelAliveIfPlaying();
                }
            });
        }

        if (mCleanBtn != null) {
            mCleanBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    setCleanMode(!mCleanMode, true);
                }
            });
        }

        if (mErrorCard != null) {
            mErrorCard.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mRetryClick != null) {
                        mErrorState = false;
                        mErrorCard.setVisibility(GONE);
                        if (mBuffering != null) mBuffering.setVisibility(VISIBLE);
                        mRetryClick.onRetryClick();
                    }
                }
            });
        }

        if (mFullscreenBtn != null) {
            mFullscreenBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mFullscreenClick != null) mFullscreenClick.onFullscreenClick();
                }
            });
        }

        if (mPlayToggle != null) {
            mPlayToggle.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mControlWrapper == null) return;
                    mControlWrapper.togglePlay();
                    refreshPlayIcon();
                    pulseView(mPlayToggle);
                    if (mControlWrapper.isPlaying()) {
                        mControlWrapper.startFadeOut();
                    } else {
                        mControlWrapper.stopFadeOut();
                    }
                }
            });
        }

        if (mSeekBar != null) {
            mSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser || mControlWrapper == null) return;
                    long duration = mControlWrapper.getDuration();
                    if (duration <= 0) return;
                    mPendingSeek = (long) (progress / (float) seekBar.getMax() * duration);
                    updateTimeText(mPendingSeek, duration, true);
                    if (mLastDragLogSec != mPendingSeek / 1000) {
                        mLastDragLogSec = mPendingSeek / 1000;
                        com.dywatch.app.util.AppLog.i("seek", "拖动至 "
                                + (mPendingSeek / 1000) + "s/" + (duration / 1000) + "s（松手生效）");
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    mFromUser = true;
                    mPendingSeek = -1;
                    if (mControlWrapper != null) mControlWrapper.stopFadeOut();
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    mFromUser = false;
                    if (mControlWrapper != null && mPendingSeek >= 0) {
                        long duration = mControlWrapper.getDuration();
                        if (duration > 0) {
                            mControlWrapper.seekTo(mPendingSeek);
                            mSeekSettleUntil = System.currentTimeMillis() + 600;
                            updateTimeText(mPendingSeek, duration, false);
                            syncMiniProgress(mPendingSeek, duration);
                            com.dywatch.app.util.AppLog.i("seek", "松手生效 → "
                                    + (mPendingSeek / 1000) + "s/" + (duration / 1000) + "s");
                        }
                        mPendingSeek = -1;
                    }
                    keepPanelAliveIfPlaying();
                }
            });
        }

        mGesture = new GestureDetector(getContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                        if (mCleanMode) {
                            setCleanMode(false, true);
                            return true;
                        }
                        if (mControlWrapper != null) mControlWrapper.toggleShowState();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(@NonNull MotionEvent e) {
                        int w = getWidth();
                        float x = e.getX();
                        if (w > 0 && x >= w * 0.25f && x <= w * 0.75f) {
                            if (mDoubleTapLike != null) mDoubleTapLike.onDoubleTapLike();
                            showSeekFeedback("♥ 点赞");
                            return true;
                        }
                        if (mControlWrapper == null) return true;
                        long duration = mControlWrapper.getDuration();
                        if (duration <= 0) return true;
                        boolean forward = x >= w / 2f;
                        long target = mControlWrapper.getCurrentPosition()
                                + (forward ? SEEK_STEP_MS : -SEEK_STEP_MS);
                        if (target < 0) target = 0;
                        if (target > duration) target = duration;
                        mControlWrapper.seekTo(target);
                        syncMiniProgress(target, duration);
                        showSeekFeedback(forward ? "+10s »  " + formatTime(target)
                                : "« -10s  " + formatTime(target));
                        com.dywatch.app.util.AppLog.i("seek",
                                (forward ? "双击+10s" : "双击-10s") + " → "
                                        + (target / 1000) + "s/" + (duration / 1000) + "s");
                        return true;
                    }

                    @Override
                    public void onLongPress(@NonNull MotionEvent e) {
                        if (mFromUser || mErrorState || mControlWrapper == null) return;
                        if (!mControlWrapper.isPlaying()) return;
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                            UiToast.show(getContext(), "倍速播放需要 Android 6.0 及以上");
                            return;
                        }
                        mLongPressSpeedActive = true;
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        if (mSpeedChange != null) mSpeedChange.onLongPressSpeed(true);
                        showPersistentFeedback("» 2.0x 倍速中");
                    }
                });
    }

    private void keepPanelAliveIfPlaying() {
        if (mControlWrapper != null && mControlWrapper.isPlaying()) {
            mControlWrapper.startFadeOut();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (mProgressRow != null && w > 0) {
            boolean round = Settings.isRound(getContext());
            float ratio = round ? 0.76f : 0.88f;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mProgressRow.getLayoutParams();
            int target = (int) (w * ratio);
            if (lp.width != target) {
                lp.width = target;
                lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
                mProgressRow.setLayoutParams(lp);
            }
        }
    }

    public void setOnFullscreenClickListener(OnFullscreenClick l) {
        mFullscreenClick = l;
    }

    public void setOnBackClickListener(OnBackClick l) {
        mBackClick = l;
    }

    public void setOnRetryClickListener(OnRetryClick l) {
        mRetryClick = l;
    }

    public void setOnSpeedChangeListener(OnSpeedChange l) {
        mSpeedChange = l;
    }

    public void setOnDoubleTapLikeListener(OnDoubleTapLike l) {
        mDoubleTapLike = l;
    }

    public void setSourceBadge(@Nullable String label) {
        if (mSourceBadge == null) return;
        if (label == null || label.trim().isEmpty()) {
            mSourceBadge.setVisibility(GONE);
        } else {
            mSourceBadge.setText(label.trim());
            mSourceBadge.setVisibility(VISIBLE);
        }
    }

    public void setFullscreenState(boolean fullscreen) {
        mFullscreen = fullscreen;
        if (mFullscreenBtn != null) {
            mFullscreenBtn.setImageResource(fullscreen
                    ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
            mFullscreenBtn.setContentDescription(fullscreen ? "退出全屏" : "全屏");
        }
    }

    public boolean isFullscreenState() {
        return mFullscreen;
    }

    /** 同步倍速按钮视觉 */
    public void setSpeedLabel(float speed) {
        if (mSpeedBtn == null) return;
        mSpeedBtn.setText(formatSpeed(speed));
        boolean boosted = Math.abs(speed - 1.0f) >= 0.05f;
        mSpeedBtn.setBackgroundResource(boosted
                ? R.drawable.bg_player_accent_pill : R.drawable.bg_player_glass_pill);
        mSpeedBtn.setTextColor(ContextCompat.getColor(getContext(),
                boosted ? R.color.accent : R.color.on_video_text));
    }

    /** 切换清屏模式（隐藏右侧互动栏与标题，纯享视频画面；切条自动复位） */
    public void setCleanMode(boolean clean, boolean notify) {
        mCleanMode = clean;
        if (clean && mControlWrapper != null && mPanelVisible) {
            mControlWrapper.hide();
        }
        applyHudVisibility();
        if (notify) {
            showSeekFeedback(clean ? "已清屏 · 单击恢复" : "已恢复界面");
        }
    }

    /** 重置视图瞬态状态（ViewPager 复用或切条时调用） */
    public void resetTransientState() {
        mCleanMode = false;
        mErrorState = false;
        mPausedState = false;
        mPanelVisible = false;
        mFromUser = false;
        mPendingSeek = -1L;
        mSeekSettleUntil = 0L;
        mLongPressSpeedActive = false;
        if (mErrorCard != null) mErrorCard.setVisibility(GONE);
        if (mBuffering != null) mBuffering.setVisibility(GONE);
        if (mTopScrim != null) mTopScrim.setVisibility(GONE);
        if (mTopBar != null) mTopBar.setVisibility(GONE);
        if (mProgressRow != null) mProgressRow.setVisibility(GONE);
        if (mSeekFeedback != null) {
            mSeekFeedback.removeCallbacks(mHideSeekFeedback);
            mSeekFeedback.animate().cancel();
            mSeekFeedback.setVisibility(GONE);
        }
        if (mSeekBar != null) {
            mSeekBar.setProgress(0);
            mSeekBar.setSecondaryProgress(0);
        }
        if (mMiniProgress != null) {
            mMiniProgress.setProgress(0);
            mMiniProgress.setSecondaryProgress(0);
        }
        applyHudVisibility();
    }

    /** 表冠音量调节轻量胶囊反馈 */
    public void showVolumeFeedback(int percent) {
        showSeekFeedback("音量  " + Math.max(0, Math.min(100, percent)) + "%");
    }

    private void refreshPlayIcon() {
        if (mPlayStateIcon != null && mControlWrapper != null) {
            mPlayStateIcon.setSelected(mControlWrapper.isPlaying());
        }
    }

    private void applyHudVisibility() {
        boolean animate = Settings.animationsEnabled(getContext());
        long dur = animate ? 150L : 0L;
        if (mActionsBar != null) {
            if (mCleanMode) {
                mActionsBar.animate().alpha(0f).setDuration(dur).withEndAction(new Runnable() {
                    @Override public void run() {
                        if (mCleanMode) mActionsBar.setVisibility(GONE);
                    }
                }).start();
            } else {
                mActionsBar.setVisibility(VISIBLE);
                mActionsBar.animate().alpha(mPanelVisible ? 0.28f : 1f).setDuration(dur).start();
            }
        }
        if (mTitleView != null) {
            boolean showTitle = !mCleanMode && !mPanelVisible;
            mTitleView.animate().alpha(showTitle ? 1f : 0f).setDuration(dur).start();
        }
        if (mBottomScrim != null) {
            mBottomScrim.setVisibility(mCleanMode && !mPanelVisible ? GONE : VISIBLE);
        }
        if (mMiniProgress != null) {
            mMiniProgress.setVisibility(!mPanelVisible && !mErrorState ? VISIBLE : GONE);
        }
        if (mPlayToggle != null) {
            boolean showPlay = (mPanelVisible || mPausedState) && !mErrorState;
            setAnimatedVisibility(mPlayToggle, showPlay, true);
        }
    }

    private void setAnimatedVisibility(final View v, boolean show, boolean scalePop) {
        if (v == null) return;
        boolean animate = Settings.animationsEnabled(getContext());
        v.animate().cancel();
        if (show) {
            if (v.getVisibility() != VISIBLE) {
                v.setAlpha(animate ? 0f : 1f);
                if (scalePop && animate) {
                    v.setScaleX(0.86f);
                    v.setScaleY(0.86f);
                }
                v.setVisibility(VISIBLE);
            }
            if (animate) {
                v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start();
            } else {
                v.setAlpha(1f);
                v.setScaleX(1f);
                v.setScaleY(1f);
            }
        } else {
            if (v.getVisibility() != VISIBLE) return;
            if (animate) {
                v.animate().alpha(0f).setDuration(120).withEndAction(new Runnable() {
                    @Override public void run() {
                        v.setVisibility(GONE);
                    }
                }).start();
            } else {
                v.setVisibility(GONE);
            }
        }
    }

    private void pulseView(View v) {
        if (v == null || !Settings.animationsEnabled(getContext())) return;
        v.animate().cancel();
        v.setScaleX(0.9f);
        v.setScaleY(0.9f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        mGesture.onTouchEvent(event);
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                mStartX = (int) event.getX();
                mStartY = (int) event.getY();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mLongPressSpeedActive) {
                    mLongPressSpeedActive = false;
                    if (mSpeedChange != null) mSpeedChange.onLongPressSpeed(false);
                    hideFeedbackNow();
                    return true;
                }
                if (mFromUser) {
                    mFromUser = false;
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) {
                    int endX = (int) event.getX();
                    int endY = (int) event.getY();
                    if (Math.abs(endX - mStartX) < mScaledTouchSlop
                            && Math.abs(endY - mStartY) < mScaledTouchSlop) {
                        performClick();
                    }
                }
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public void attach(@NonNull ControlWrapper controlWrapper) {
        mControlWrapper = controlWrapper;
    }

    @Override
    public View getView() {
        return this;
    }

    @Override
    public void onVisibilityChanged(boolean isVisible, Animation anim) {
        mPanelVisible = isVisible;
        setAnimatedVisibility(mTopScrim, isVisible, false);
        setAnimatedVisibility(mTopBar, isVisible, false);
        setAnimatedVisibility(mProgressRow, isVisible, false);
        applyHudVisibility();
        if (isVisible) {
            refreshPlayIcon();
            if (mControlWrapper != null && mControlWrapper.getDuration() > 0) {
                updateTimeText(mControlWrapper.getCurrentPosition(),
                        mControlWrapper.getDuration(), false);
            }
        }
    }

    @Override
    public void onPlayStateChanged(int playState) {
        switch (playState) {
            case VideoView.STATE_IDLE:
                L.e("STATE_IDLE " + hashCode());
                mPausedState = false;
                mErrorState = false;
                thumb.setVisibility(VISIBLE);
                if (mBuffering != null) mBuffering.setVisibility(GONE);
                if (mErrorCard != null) mErrorCard.setVisibility(GONE);
                break;
            case VideoView.STATE_PREPARING:
            case VideoView.STATE_BUFFERING:
                mErrorState = false;
                if (mErrorCard != null) mErrorCard.setVisibility(GONE);
                if (mBuffering != null) mBuffering.setVisibility(VISIBLE);
                break;
            case VideoView.STATE_BUFFERED:
                if (mBuffering != null) mBuffering.setVisibility(GONE);
                break;
            case VideoView.STATE_PLAYING:
                L.e("STATE_PLAYING " + hashCode());
                mPausedState = false;
                mErrorState = false;
                thumb.setVisibility(GONE);
                if (mBuffering != null) mBuffering.setVisibility(GONE);
                if (mErrorCard != null) mErrorCard.setVisibility(GONE);
                break;
            case VideoView.STATE_PAUSED:
                L.e("STATE_PAUSED " + hashCode());
                mPausedState = true;
                thumb.setVisibility(GONE);
                if (mBuffering != null) mBuffering.setVisibility(GONE);
                break;
            case VideoView.STATE_PREPARED:
                L.e("STATE_PREPARED " + hashCode());
                break;
            case VideoView.STATE_ERROR:
                L.e("STATE_ERROR " + hashCode());
                mPausedState = false;
                mErrorState = true;
                if (mBuffering != null) mBuffering.setVisibility(GONE);
                if (mErrorCard != null) mErrorCard.setVisibility(VISIBLE);
                UiToast.show(getContext(), getContext().getString(R.string.dkplayer_error_message));
                break;
            default:
                break;
        }
        refreshPlayIcon();
        applyHudVisibility();
    }

    @Override
    public void onPlayerStateChanged(int playerState) {
    }

    @Override
    public void setProgress(int duration, int position) {
        if (duration <= 0) return;
        if (mFromUser) return;
        if (System.currentTimeMillis() < mSeekSettleUntil) return;
        int permille = (int) (position * 1000L / duration);
        int buffered = mControlWrapper != null ? mControlWrapper.getBufferedPercentage() * 10 : 0;
        if (mSeekBar != null) {
            mSeekBar.setMax(1000);
            mSeekBar.setProgress(permille);
            mSeekBar.setSecondaryProgress(buffered);
        }
        if (mMiniProgress != null) {
            mMiniProgress.setMax(1000);
            mMiniProgress.setProgress(permille);
            mMiniProgress.setSecondaryProgress(buffered);
        }
        updateTimeText(position, duration, false);
    }

    private void syncMiniProgress(long posMs, long durMs) {
        if (mMiniProgress == null || durMs <= 0) return;
        mMiniProgress.setMax(1000);
        mMiniProgress.setProgress((int) (posMs * 1000L / durMs));
    }

    private void updateTimeText(long posMs, long durMs, boolean dragging) {
        if (mProgressTime == null || durMs <= 0) return;
        mProgressTime.setText(formatTime(posMs) + " / " + formatTime(durMs));
        mProgressTime.setTextColor(ContextCompat.getColor(getContext(),
                dragging ? R.color.accent : R.color.on_video_text));
    }

    private void showSeekFeedback(String label) {
        if (mSeekFeedback == null) return;
        mSeekFeedback.removeCallbacks(mHideSeekFeedback);
        mSeekFeedback.animate().cancel();
        mSeekFeedback.setText(label);
        mSeekFeedback.setAlpha(1f);
        mSeekFeedback.setVisibility(VISIBLE);
        mSeekFeedback.postDelayed(mHideSeekFeedback, 750L);
    }

    private void showPersistentFeedback(String label) {
        if (mSeekFeedback == null) return;
        mSeekFeedback.removeCallbacks(mHideSeekFeedback);
        mSeekFeedback.animate().cancel();
        mSeekFeedback.setText(label);
        mSeekFeedback.setAlpha(1f);
        mSeekFeedback.setVisibility(VISIBLE);
    }

    private void hideFeedbackNow() {
        if (mSeekFeedback == null) return;
        mSeekFeedback.removeCallbacks(mHideSeekFeedback);
        mHideSeekFeedback.run();
    }

    /** 倍速显示格式化（1.0x / 1.25x / 1.5x / 2.0x） */
    public static String formatSpeed(float speed) {
        if (Math.abs(speed - 1.25f) < 0.01f) return "1.25x";
        return String.format(Locale.US, "%.1fx", speed);
    }

    /** 毫秒格式化为 mm:ss（超过 1 小时显示 h:mm:ss）。 */
    public static String formatTime(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long sec = totalSec % 60L;
        long min = (totalSec / 60L) % 60L;
        long hr = totalSec / 3600L;
        if (hr > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hr, min, sec);
        }
        return String.format(Locale.US, "%02d:%02d", min, sec);
    }

    @Override
    public void onLockStateChanged(boolean isLocked) {
    }
}
