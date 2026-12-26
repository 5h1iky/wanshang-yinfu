package com.dywatch.app.feed;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.widget.SeekBar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.dywatch.app.R;

import xyz.doikki.videoplayer.controller.BaseVideoController;
import xyz.doikki.videoplayer.player.VideoView;

/**
     * 信息流播放控制器：托管空壳布局、双击 ±10s 兜底手势及播放进度轮询启停。
     * 暂停键与进度条位于 TikTokView 直接子层以保证触摸事件优先可达。
     */
public class TikTokController extends BaseVideoController {

    private static final long SEEK_STEP_MS = 10_000;   // 双击快进/快退步长

    private GestureDetector mGesture;

    public TikTokController(@NonNull Context context) {
        super(context);
    }

    public TikTokController(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public TikTokController(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    {
        mGesture = new GestureDetector(getContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(@NonNull MotionEvent e) {
                        boolean forward = e.getX() >= getWidth() / 2f;
                        doSeek(forward ? SEEK_STEP_MS : -SEEK_STEP_MS);
                        return true;
                    }
                });
    }

    @Override
    protected int getLayoutId() {
        return R.layout.layout_tiktok_control_bar;
    }

    /** 通过控制器接口进退全屏，同步处理横竖屏方向切换 */
    public void enterFullscreen() {
        startFullScreen();
    }

    public void exitFullscreen() {
        stopFullScreen();
    }

    @Override
    public boolean showNetWarning() {
        return false;
    }

    @Override
    protected void onPlayStateChanged(int playState) {
        super.onPlayStateChanged(playState);
        if (mControlWrapper == null) return;
        // 进度刷新开关（TikTokView.setProgress 消费回调更新 UI）
        if (playState == VideoView.STATE_PLAYING || playState == VideoView.STATE_PAUSED) {
            mControlWrapper.startProgress();
        } else if (playState == VideoView.STATE_BUFFERED) {
            // 缓冲结束后恢复进度条轮询（内部自带去重保护）
            mControlWrapper.startProgress();
        } else if (playState == VideoView.STATE_BUFFERING) {
            mControlWrapper.stopProgress();
        } else if (playState == VideoView.STATE_IDLE
                || playState == VideoView.STATE_ERROR
                || playState == VideoView.STATE_PLAYBACK_COMPLETED) {
            mControlWrapper.stopProgress();
        }
    }

    @Override
    protected void setProgress(int duration, int position) {
        // UI 更新已由 TikTokView.setProgress 承担（组件分发的同一份数据）；
        // 这里不再重复驱动控件，保留空实现避免 super 噪音。
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 不消费：穿透给上层 TikTokView（单击呼出面板/双击 seek 都在那一层有主路径）；
        // 本手势只做双击兜底。
        mGesture.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    private void doSeek(long delta) {
        if (mControlWrapper == null) return;
        long duration = mControlWrapper.getDuration();
        if (duration <= 0) return;
        long target = mControlWrapper.getCurrentPosition() + delta;
        if (target < 0) target = 0;
        if (target > duration) target = duration;
        mControlWrapper.seekTo(target);
        com.dywatch.app.util.AppLog.i("seek", (delta >= 0 ? "双击+10s" : "双击-10s")
                + " → " + (target / 1000) + "s/" + (duration / 1000) + "s");
    }
}
