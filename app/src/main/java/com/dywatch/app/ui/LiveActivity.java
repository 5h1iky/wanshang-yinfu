package com.dywatch.app.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.dywatch.app.R;
import com.dywatch.app.feed.FullscreenGestureHelper;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import xyz.doikki.videoplayer.player.VideoView;

/** 独立直播播放页：深色毛玻璃上下浮层，支持清晰度切换、横屏沉浸、双指缩放与表冠音量。 */
public class LiveActivity extends UiActivity {
    private static final String EXTRA_ROOM = "room";

    public static void open(Activity activity, DouyinApi.LiveRoom room) {
        Intent it = new Intent(activity, LiveActivity.class);
        it.putExtra(EXTRA_ROOM, room);
        activity.startActivity(it);
    }

    private DouyinApi.LiveRoom mRoom;
    private DouyinApi mApi;
    private VideoView mPlayer;
    private ImageView mCover;
    private TextView mHint, mQuality, mResetPill;
    private View mTitleBar, mControls;
    private ProgressBar mLoading;
    private final List<DouyinApi.LiveStream> mStreams = new ArrayList<>();
    private int mStreamIndex, mGeneration;
    private boolean mLoadingRoom, mControlsVisible = true, mStarted, mFullscreen;
    private boolean mResumed, mStoppedByLifecycle;
    private FullscreenGestureHelper mGesture;
    private float mCrownAccum;
    private long mLastCrownMs;
    private final android.os.Handler mUi = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mHideControls = () -> {
        if (!isFinishing() && !isDestroyed()) hideControls();
    };
    private final Runnable mHideHint = () -> {
        if (mHint != null) fadeView(mHint, false);
    };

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
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_live);
        mRoom = (DouyinApi.LiveRoom) getIntent().getSerializableExtra(EXTRA_ROOM);
        mPlayer = findViewById(R.id.live_player);
        mHint = findViewById(R.id.tv_live_hint);
        mTitleBar = findViewById(R.id.live_title_bar);
        mControls = findViewById(R.id.live_controls);
        mQuality = findViewById(R.id.btn_live_quality);
        mResetPill = findViewById(R.id.btn_live_reset);
        mLoading = findViewById(R.id.live_progress);

        findViewById(R.id.btn_live_exit).setOnClickListener(v -> finish());
        if (mRoom == null || mRoom.webRid.isEmpty()) {
            hint("直播间信息不完整，请返回重试");
            return;
        }
        TextView title = findViewById(R.id.tv_live_title);
        title.setText(mRoom.title.isEmpty() ? "直播中" : mRoom.title);
        ((TextView) findViewById(R.id.tv_live_owner)).setText(
                mRoom.ownerName.isEmpty() ? "主播" : mRoom.ownerName);
        mCover = findViewById(R.id.iv_live_cover);
        Glide.with(this)
                .load(mRoom.coverUrl)
                .centerCrop()
                .format(DecodeFormat.PREFER_RGB_565)
                .into(mCover);
        mPlayer.setLooping(false);
        mPlayer.addOnStateChangeListener(new VideoView.OnStateChangeListener() {
            @Override public void onPlayerStateChanged(int state) {}
            @Override public void onPlayStateChanged(int state) {
                if (!mResumed && (state == VideoView.STATE_PLAYING
                        || state == VideoView.STATE_BUFFERING)) {
                    if (mPlayer != null) mPlayer.pause();
                    return;
                }
                if (state == VideoView.STATE_PLAYING) {
                    mLoading.setVisibility(View.GONE);
                    if (mCover != null && mCover.getVisibility() != View.GONE) {
                        mCover.setVisibility(View.GONE);
                        Glide.with(LiveActivity.this).clear(mCover);
                    }
                    hint("直播中 · 单击显隐控制");
                    showControls();
                } else if (state == VideoView.STATE_BUFFERING || state == VideoView.STATE_PREPARING) {
                    mLoading.setVisibility(View.VISIBLE);
                } else if (state == VideoView.STATE_ERROR) {
                    mLoading.setVisibility(View.GONE);
                    hint("播放失败 · 点右上角重连或切换清晰度");
                    showControls();
                } else if (state == VideoView.STATE_PLAYBACK_COMPLETED) {
                    mLoading.setVisibility(View.GONE);
                    hint("直播已结束或中断 · 点右上角重连");
                    showControls();
                }
            }
        });
        setupGestures();
        findViewById(R.id.btn_live_reconnect).setOnClickListener(v -> {
            showControls();
            loadRoom();
        });
        findViewById(R.id.btn_live_rotate).setOnClickListener(v -> toggleRotation());
        mResetPill.setOnClickListener(v -> {
            resetZoom();
            showControls();
            UiToast.show(this, "画面已复位");
        });
        mQuality.setOnClickListener(v -> {
            if (mStreams.isEmpty()) return;
            showControls();
            mStreamIndex = (mStreamIndex + 1) % mStreams.size();
            playCurrent();
        });
        showControls();
        loadRoom();
    }

    private void loadRoom() {
        if (mLoadingRoom) return;
        mLoadingRoom = true;
        final int generation = mGeneration;
        mPlayer.release();
        mLoading.setVisibility(View.VISIBLE);
        hint("正在进入直播间…");
        new Thread(() -> {
            try {
                List<DouyinApi.LiveStream> streams = ensureApi().enterLive(mRoom.webRid);
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoadingRoom = false;
                    mStreams.clear();
                    java.util.Collections.sort(streams, (a, b) -> {
                        if (a.hls != b.hls) return a.hls ? -1 : 1;
                        return streamRank(a) - streamRank(b);
                    });
                    for (DouyinApi.LiveStream stream : streams) {
                        boolean duplicate = false;
                        for (DouyinApi.LiveStream old : mStreams) {
                            if (old.url.equals(stream.url)) {
                                duplicate = true;
                                break;
                            }
                        }
                        if (!duplicate) mStreams.add(stream);
                    }
                    mStreamIndex = 0;
                    playCurrent();
                });
            } catch (Exception e) {
                AppLog.i("live", "进房失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (generation != mGeneration || isFinishing() || isDestroyed()) return;
                    mLoadingRoom = false;
                    mLoading.setVisibility(View.GONE);
                    hint(DouyinApi.friendlyMessage(e));
                });
            }
        }, "live-enter").start();
    }

    private int streamRank(DouyinApi.LiveStream stream) {
        String name = stream.name.toUpperCase(Locale.US);
        if (stream.codec.toUpperCase(Locale.US).contains("265")) return 50;
        if (name.contains("SD") || name.contains("540") || name.contains("LD")) return 0;
        if (name.contains("FULL") || name.contains("1080") || name.contains("ORIGIN")) return 20;
        if (name.contains("HD") || name.contains("720")) return 10;
        return 15;
    }

    private void playCurrent() {
        if (mStreamIndex < 0 || mStreamIndex >= mStreams.size()) return;
        if (!mResumed || isFinishing() || isDestroyed()) {
            mStarted = true;
            mStoppedByLifecycle = true;
            return;
        }
        DouyinApi.LiveStream stream = mStreams.get(mStreamIndex);
        mQuality.setText((stream.hls ? "HLS " : "FLV ") + qualityName(stream.name));
        mPlayer.release();
        mPlayer.setUrl(stream.url, DouyinApi.livePlayHeaders());
        mLoading.setVisibility(View.VISIBLE);
        mPlayer.start();
        mStarted = true;
        mStoppedByLifecycle = false;
        hint("正在连接直播…");
        AppLog.i("live", "开始播放 protocol=" + (stream.hls ? "HLS" : "FLV")
                + " quality=" + stream.name);
    }

    private static String qualityName(String raw) {
        if (raw == null || raw.isEmpty()) return "流畅";
        String upper = raw.toUpperCase(Locale.US);
        if (upper.contains("ORIGIN")) return "原画";
        if (upper.contains("FULL")) return "超清";
        if (upper.contains("HD")) return "高清";
        if (upper.contains("SD")) return "标清";
        return raw;
    }

    private void setupGestures() {
        mGesture = new FullscreenGestureHelper(this,
                () -> mPlayer == null ? null : mPlayer.getRenderView(),
                new FullscreenGestureHelper.Callback() {
                    @Override public void onSingleTap() { toggleControls(); }
                    @Override public void onDoubleTap(MotionEvent e, boolean zoomed) {}
                });
        mGesture.setScaleListener(scale -> updateZoomBadge(scale));
        findViewById(R.id.live_touch).setOnTouchListener((v, event) -> {
            if (!Settings.fullscreenGesture(LiveActivity.this)) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) toggleControls();
                return true;
            }
            boolean consumed = mGesture.onTouchEvent(event);
            return consumed || event.getActionMasked() == MotionEvent.ACTION_DOWN;
        });
    }

    private void updateZoomBadge(float scale) {
        if (mResetPill == null) return;
        if (scale > 1.02f) {
            mResetPill.setText(String.format(Locale.US, "%.1fx · 点此复位", scale));
            mResetPill.setVisibility(View.VISIBLE);
        } else {
            mResetPill.setVisibility(View.GONE);
        }
    }

    private void toggleControls() {
        if (mControlsVisible) hideControls();
        else showControls();
    }

    private void showControls() {
        mControlsVisible = true;
        fadeView(mControls, true);
        fadeView(mTitleBar, true);
        mUi.removeCallbacks(mHideControls);
        mUi.postDelayed(mHideControls, 3500L);
    }

    private void hideControls() {
        mControlsVisible = false;
        fadeView(mControls, false);
        fadeView(mTitleBar, false);
        mUi.removeCallbacks(mHideControls);
    }

    private void fadeView(final View v, boolean show) {
        if (v == null) return;
        boolean anim = Settings.animationsEnabled(this);
        v.animate().cancel();
        if (show) {
            if (v.getVisibility() != View.VISIBLE) {
                v.setAlpha(anim ? 0f : 1f);
                v.setVisibility(View.VISIBLE);
            }
            if (anim) v.animate().alpha(1f).setDuration(150).start();
            else v.setAlpha(1f);
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            if (anim) {
                v.animate().alpha(0f).setDuration(130).withEndAction(() -> v.setVisibility(View.GONE)).start();
            } else {
                v.setVisibility(View.GONE);
            }
        }
    }

    private void toggleRotation() {
        int cur = getRequestedOrientation();
        boolean toLandscape = cur != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                && cur != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        applyFullscreenState(toLandscape);
        AppLog.i("live", "旋转：" + (toLandscape ? "横屏" : "竖屏"));
    }

    private void applyFullscreenState(boolean fullscreen) {
        mFullscreen = fullscreen;
        setRequestedOrientation(fullscreen
                ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        applyImmersive(fullscreen);
        resetZoom();
        showControls();
    }

    private void applyImmersive(boolean on) {
        View decor = getWindow().getDecorView();
        if (on) {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    private void resetZoom() {
        if (mGesture != null) mGesture.reset();
        updateZoomBadge(1f);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && ev != null
                && ev.getAction() == MotionEvent.ACTION_SCROLL
                && (ev.getSource() & InputDevice.SOURCE_ROTARY_ENCODER) != 0
                && Settings.feedCrownMode(this) == Settings.CROWN_VOLUME) {
            mCrownAccum += ev.getAxisValue(MotionEvent.AXIS_SCROLL);
            long now = System.currentTimeMillis();
            if (Math.abs(mCrownAccum) >= 0.45f && (now - mLastCrownMs) >= 90L) {
                int dir = mCrownAccum > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
                mCrownAccum = 0f;
                mLastCrownMs = now;
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0);
                    int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    hint("音量  " + Math.round(cur * 100f / max) + "%");
                }
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && mFullscreen) applyImmersive(true);
    }

    @Override
    public void onBackPressed() {
        if (mFullscreen || getRequestedOrientation()
                == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            applyFullscreenState(false);
            AppLog.i("live", "返回：先退出全屏");
            return;
        }
        super.onBackPressed();
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            mApi = NetClients.createDouyinApi(this);
        }
        return mApi;
    }

    private void hint(String text) {
        mHint.setText(text);
        fadeView(mHint, true);
        mUi.removeCallbacks(mHideHint);
        mUi.postDelayed(mHideHint, 2200L);
    }

    @Override protected boolean keepScreenOnWhileVisible() { return true; }

    @Override
    protected void onPause() {
        mResumed = false;
        super.onPause();
        if (mPlayer != null) mPlayer.pause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mPlayer != null && mStarted) {
            mPlayer.release();
            mStoppedByLifecycle = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
        if (mStoppedByLifecycle && mStarted && !mStreams.isEmpty()) {
            mStoppedByLifecycle = false;
            playCurrent();
        } else if (mStarted && mPlayer != null) {
            mPlayer.resume();
        }
    }

    @Override
    protected void onDestroy() {
        mResumed = false;
        mGeneration++;
        mUi.removeCallbacksAndMessages(null);
        if (mPlayer != null) mPlayer.release();
        super.onDestroy();
    }
}
