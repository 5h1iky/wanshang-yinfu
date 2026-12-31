package com.dywatch.app.feed;

// 全屏播放控制层：上下分层渐变浮层、中央毛玻璃播放键、动态缩放复位胶囊与 3.5s 自动淡隐。

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Animation;
import android.widget.FrameLayout;
import android.widget.ImageView;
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

public class FullscreenControlView extends FrameLayout implements IControlComponent {

    private static final long AUTO_HIDE_MS = 3500L;

    public interface Listener {
        void onExitFullscreen();
        void onRotate();
        void onCycleSpeed();
        void onLongPressSpeed(boolean active);
    }

    public interface RenderTargetProvider {
        View get();
    }

    private final Handler mUi = new Handler(Looper.getMainLooper());
    private ControlWrapper mControlWrapper;
    private Listener mListener;
    private RenderTargetProvider mTargetProvider;
    private FullscreenGestureHelper mGesture;

    private View mTopBar;
    private View mBar;
    private View mPlayContainer;
    private ImageView mPlayToggle;
    private SeekBar mSeek;
    private View mExit;
    private View mRotate;
    private TextView mSpeedBtn;
    private TextView mTitleText;
    private TextView mReset;
    private TextView mPosText;
    private TextView mDurText;
    private TextView mSeekFeedback;

    private boolean mControlsShown = true;
    private boolean mFromUser;
    private long mPendingSeek = -1;
    private long mSeekSettleUntil;
    private long mLastDragLogSec = -1;

    private final Runnable mAutoHide = new Runnable() {
        @Override public void run() {
            if (mControlWrapper != null && !mControlWrapper.isPlaying()) return;
            setControlsVisible(false);
        }
    };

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
        mUi.removeCallbacksAndMessages(null);
        if (mSeekFeedback != null) {
            mSeekFeedback.removeCallbacks(mHideSeekFeedback);
            mSeekFeedback.animate().cancel();
        }
        super.onDetachedFromWindow();
    }

    public FullscreenControlView(@NonNull Context context) {
        this(context, null);
    }

    public FullscreenControlView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        View content = inflate(context, R.layout.layout_fullscreen_controls, this);
        mTopBar = content.findViewById(R.id.fs_top_bar);
        mBar = content.findViewById(R.id.fs_bar);
        mPlayContainer = content.findViewById(R.id.fs_play_container);
        mPlayToggle = content.findViewById(R.id.fs_play_toggle);
        mSeek = content.findViewById(R.id.fs_seek);
        mExit = content.findViewById(R.id.fs_exit);
        mRotate = content.findViewById(R.id.fs_rotate);
        mSpeedBtn = content.findViewById(R.id.fs_speed);
        mTitleText = content.findViewById(R.id.tv_fs_title);
        mReset = content.findViewById(R.id.fs_reset);
        mPosText = content.findViewById(R.id.tv_fs_pos);
        mDurText = content.findViewById(R.id.tv_fs_dur);
        mSeekFeedback = content.findViewById(R.id.tv_fs_seek_feedback);

        if (mPlayContainer != null) {
            mPlayContainer.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mControlWrapper == null) return;
                    mControlWrapper.togglePlay();
                    refreshPlayIcon();
                    scheduleAutoHideIfPlaying();
                }
            });
        }

        mExit.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (mListener != null) mListener.onExitFullscreen();
            }
        });
        mRotate.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (mListener != null) mListener.onRotate();
                scheduleAutoHideIfPlaying();
            }
        });
        if (mSpeedBtn != null) {
            mSpeedBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (mListener != null) mListener.onCycleSpeed();
                    scheduleAutoHideIfPlaying();
                }
            });
        }
        mReset.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                resetZoom();
                UiToast.show(getContext(), "画面已复位");
                scheduleAutoHideIfPlaying();
            }
        });

        mSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || mControlWrapper == null) return;
                long duration = mControlWrapper.getDuration();
                if (duration <= 0) return;
                mPendingSeek = (long) (progress / (float) seekBar.getMax() * duration);
                updateTimeText(mPendingSeek, duration, true);
                if (mLastDragLogSec != mPendingSeek / 1000) {
                    mLastDragLogSec = mPendingSeek / 1000;
                    com.dywatch.app.util.AppLog.i("seek", "全屏拖动至 "
                            + (mPendingSeek / 1000) + "s/" + (duration / 1000) + "s（松手生效）");
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mFromUser = true;
                mPendingSeek = -1;
                mUi.removeCallbacks(mAutoHide);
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
                        com.dywatch.app.util.AppLog.i("seek", "全屏松手生效 → "
                                + (mPendingSeek / 1000) + "s/" + (duration / 1000) + "s");
                    }
                    mPendingSeek = -1;
                }
                scheduleAutoHideIfPlaying();
            }
        });

        View layer = content.findViewById(R.id.fs_gesture_layer);
        mGesture = new FullscreenGestureHelper(context, new FullscreenGestureHelper.TargetProvider() {
            @Override public View get() {
                return mTargetProvider == null ? null : mTargetProvider.get();
            }
        }, new FullscreenGestureHelper.Callback() {
            @Override public void onSingleTap() {
                toggleBar();
            }

            @Override
            public void onDoubleTap(MotionEvent e, boolean zoomed) {
                if (mControlWrapper == null) return;
                long duration = mControlWrapper.getDuration();
                if (duration <= 0) return;
                boolean forward = e.getX() >= getWidth() / 2f;
                long target = mControlWrapper.getCurrentPosition() + (forward ? 10_000 : -10_000);
                if (target < 0) target = 0;
                if (target > duration) target = duration;
                mControlWrapper.seekTo(target);
                showSeekFeedback(forward ? "+10s »  " + TikTokView.formatTime(target)
                        : "« -10s  " + TikTokView.formatTime(target));
            }
        });
        mGesture.setScaleListener(new FullscreenGestureHelper.ScaleListener() {
            @Override public void onScaleChanged(float scale) {
                updateZoomBadge(scale);
            }
        });
        mGesture.setLongPressListener(new FullscreenGestureHelper.LongPressListener() {
            @Override public void onLongPressSpeed(boolean active) {
                if (active) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                        UiToast.show(getContext(), "倍速播放需要 Android 6.0 及以上");
                        return;
                    }
                    if (mControlWrapper == null || !mControlWrapper.isPlaying()) return;
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    if (mListener != null) mListener.onLongPressSpeed(true);
                    showPersistentFeedback("» 2.0x 倍速中");
                } else {
                    if (mListener != null) mListener.onLongPressSpeed(false);
                    hideFeedbackNow();
                }
            }
        });
        layer.setOnTouchListener(new OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (!Settings.fullscreenGesture(getContext())) {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) toggleBar();
                    return true;
                }
                boolean consumed = mGesture.onTouchEvent(event);
                return consumed || event.getActionMasked() == MotionEvent.ACTION_DOWN;
            }
        });
    }

    public void setRenderTargetProvider(RenderTargetProvider p) {
        mTargetProvider = p;
    }

    public void setListener(Listener l) {
        mListener = l;
    }

    public void setTitle(String title) {
        if (mTitleText != null) mTitleText.setText(title == null ? "" : title);
    }

    public void setSpeedLabel(float speed) {
        if (mSpeedBtn == null) return;
        mSpeedBtn.setText(TikTokView.formatSpeed(speed));
        boolean boosted = Math.abs(speed - 1.0f) >= 0.05f;
        mSpeedBtn.setBackgroundResource(boosted
                ? R.drawable.bg_player_accent_pill : R.drawable.bg_player_glass_pill);
        mSpeedBtn.setTextColor(ContextCompat.getColor(getContext(),
                boosted ? R.color.accent : R.color.on_video_text));
    }

    public void showVolumeFeedback(int percent) {
        showSeekFeedback("音量  " + Math.max(0, Math.min(100, percent)) + "%");
    }

    public void resetZoom() {
        if (mGesture != null) mGesture.reset();
        updateZoomBadge(1f);
    }

    public boolean isZoomed() {
        return mGesture != null && mGesture.isZoomed();
    }

    public float currentScale() {
        return mGesture == null ? 1f : mGesture.scale();
    }

    public void toggleBar() {
        setControlsVisible(!mControlsShown);
    }

    private void setControlsVisible(boolean show) {
        mControlsShown = show;
        mUi.removeCallbacks(mAutoHide);
        fadeView(mTopBar, show);
        fadeView(mBar, show);
        boolean showPlay = show || (mControlWrapper != null && !mControlWrapper.isPlaying());
        fadeView(mPlayContainer, showPlay);
        updateZoomBadge(currentScale());
        if (show) scheduleAutoHideIfPlaying();
    }

    private void scheduleAutoHideIfPlaying() {
        mUi.removeCallbacks(mAutoHide);
        if (mControlsShown && mControlWrapper != null && mControlWrapper.isPlaying()) {
            mUi.postDelayed(mAutoHide, AUTO_HIDE_MS);
        }
    }

    private void updateZoomBadge(float scale) {
        if (mReset == null) return;
        boolean zoomed = scale > 1.02f;
        if (zoomed) {
            mReset.setText(String.format(Locale.US, "%.1fx · 点此复位", scale));
            mReset.setVisibility(VISIBLE);
        } else {
            mReset.setVisibility(GONE);
        }
    }

    private void fadeView(final View v, boolean show) {
        if (v == null) return;
        boolean anim = Settings.animationsEnabled(getContext());
        v.animate().cancel();
        if (show) {
            if (v.getVisibility() != VISIBLE) {
                v.setAlpha(anim ? 0f : 1f);
                v.setVisibility(VISIBLE);
            }
            if (anim) v.animate().alpha(1f).setDuration(150).start();
            else v.setAlpha(1f);
        } else {
            if (v.getVisibility() != VISIBLE) return;
            if (anim) {
                v.animate().alpha(0f).setDuration(130).withEndAction(new Runnable() {
                    @Override public void run() {
                        v.setVisibility(GONE);
                    }
                }).start();
            } else {
                v.setVisibility(GONE);
            }
        }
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
    }

    @Override
    public void onPlayStateChanged(int playState) {
        refreshPlayIcon();
        if (playState == VideoView.STATE_PAUSED) {
            mUi.removeCallbacks(mAutoHide);
            fadeView(mPlayContainer, true);
        } else if (playState == VideoView.STATE_PLAYING && mControlsShown) {
            scheduleAutoHideIfPlaying();
        }
    }

    @Override
    public void onPlayerStateChanged(int playerState) {
        boolean full = playerState == VideoView.PLAYER_FULL_SCREEN;
        setVisibility(full ? VISIBLE : GONE);
        if (full) {
            setControlsVisible(true);
            refreshPlayIcon();
            if (mControlWrapper != null && mControlWrapper.getDuration() > 0) {
                updateTimeText(mControlWrapper.getCurrentPosition(),
                        mControlWrapper.getDuration(), false);
            }
        } else {
            mUi.removeCallbacks(mAutoHide);
            resetZoom();
        }
    }

    @Override
    public void setProgress(int duration, int position) {
        if (mSeek == null || duration <= 0) return;
        if (mFromUser) return;
        if (System.currentTimeMillis() < mSeekSettleUntil) return;
        mSeek.setMax(1000);
        mSeek.setProgress((int) (position * 1000L / duration));
        updateTimeText(position, duration, false);
    }

    private void refreshPlayIcon() {
        if (mPlayToggle != null && mControlWrapper != null) {
            mPlayToggle.setSelected(mControlWrapper.isPlaying());
        }
    }

    private void updateTimeText(long posMs, long durMs, boolean dragging) {
        if (durMs <= 0) return;
        if (mPosText != null) {
            mPosText.setText(TikTokView.formatTime(posMs));
            mPosText.setTextColor(ContextCompat.getColor(getContext(),
                    dragging ? R.color.accent : R.color.on_video_text));
        }
        if (mDurText != null) {
            mDurText.setText(TikTokView.formatTime(durMs));
        }
    }

    private void showSeekFeedback(String label) {
        if (mSeekFeedback == null) return;
        mSeekFeedback.removeCallbacks(mHideSeekFeedback);
        mSeekFeedback.animate().cancel();
        mSeekFeedback.setText(label);
        mSeekFeedback.setAlpha(1f);
        mSeekFeedback.setVisibility(VISIBLE);
        mSeekFeedback.postDelayed(mHideSeekFeedback, 700L);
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

    @Override
    public void onLockStateChanged(boolean isLocked) {
    }
}
