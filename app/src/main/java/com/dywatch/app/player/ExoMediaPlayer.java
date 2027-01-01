package com.dywatch.app.player;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Surface;
import android.view.SurfaceHolder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException;
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.DefaultExtractorsFactory;

import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.util.AppLog;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import xyz.doikki.videoplayer.player.AbstractPlayer;

/**
 * 基于 AndroidX Media3 ExoPlayer 的纯 Java 播放核心（适配 DKVideoPlayer {@link AbstractPlayer}）。
 *
 * 特性：
 * - 零 .so 依赖，保持 32/64 位全架构兼容；
 * - 针对低内存手表收紧缓冲上限（约 6 MB / 15 秒）；
 * - 支持自动（硬解优先 + 异常自动切系统软解）、强制硬解与强制系统软解；
 * - 原生支持 MP4、FLV、HLS（m3u8）与纯音频，且在 Android 5.0+ 全版本支持倍速。
 */
@UnstableApi
public final class ExoMediaPlayer extends AbstractPlayer {

    private static final String TAG = "player";

    private final Context mAppContext;
    private final int mConfiguredMode;

    private ExoPlayer mPlayer;
    private MediaSource mMediaSource;
    private String mDataSourcePath;
    private Map<String, String> mDataSourceHeaders;
    private Surface mSurface;
    private SurfaceHolder mSurfaceHolder;

    private int mActiveMode;
    private boolean mFallbackTried;
    private boolean mIsPreparing;
    private boolean mPreparedDispatched;
    private boolean mFirstFramePending;
    private boolean mFirstFrameDispatched;
    private boolean mIsBuffering;
    private boolean mLooping;
    private float mVolume = 1.0f;
    private float mSpeed = 1.0f;
    private long mLastKnownPosition;
    private boolean mReleased;

    public ExoMediaPlayer(Context context, int decoderMode) {
        mAppContext = context.getApplicationContext();
        mConfiguredMode = decoderMode;
        mActiveMode = decoderMode;
    }

    @Override
    public void initPlayer() {
        mReleased = false;
        mFallbackTried = false;
        mActiveMode = mConfiguredMode;
        buildInternalPlayer(mActiveMode);
    }

    private void buildInternalPlayer(int mode) {
        releaseInternalOnly();
        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(mAppContext)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setMediaCodecSelector(WatchDecoderSelector.forMode(mode))
                .setEnableDecoderFallback(true);

        // 手表低内存缓冲配置：平衡起播速度与内存占用，避免长视频默认 50s 缓冲导致 OOM
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(5_000, 15_000, 1_000, 2_000)
                .setTargetBufferBytes(6 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();

        mPlayer = new ExoPlayer.Builder(mAppContext, renderersFactory)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, false)
                .build();

        mPlayer.setRepeatMode(mLooping ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        mPlayer.setVolume(mVolume);
        if (Math.abs(mSpeed - 1.0f) >= 0.05f) {
            mPlayer.setPlaybackParameters(new PlaybackParameters(mSpeed));
        }
        if (mSurface != null) {
            mPlayer.setVideoSurface(mSurface);
        } else if (mSurfaceHolder != null) {
            mPlayer.setVideoSurfaceHolder(mSurfaceHolder);
        }
        mPlayer.addListener(mPlayerListener);
        mPlayer.addAnalyticsListener(mAnalyticsListener);
    }

    private void releaseInternalOnly() {
        ExoPlayer old = mPlayer;
        mPlayer = null;
        if (old == null) return;
        try {
            old.removeListener(mPlayerListener);
            old.removeAnalyticsListener(mAnalyticsListener);
            old.release();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        mDataSourcePath = path;
        mDataSourceHeaders = headers == null ? null : new LinkedHashMap<>(headers);
        mMediaSource = buildMediaSource(path, mDataSourceHeaders);
    }

    @Override
    public void setDataSource(AssetFileDescriptor fd) {
        // 本应用所有点播/直播均经 URL 加载；保留空实现防止意外抛异常
        if (mPlayerEventListener != null) {
            mPlayerEventListener.onError();
        }
    }

    private MediaSource buildMediaSource(String path, @Nullable Map<String, String> headers) {
        if (TextUtils.isEmpty(path)) return null;
        Uri uri = Uri.parse(path);
        String scheme = uri.getScheme();
        DataSource.Factory dsFactory;
        if ("file".equalsIgnoreCase(scheme)
                || "content".equalsIgnoreCase(scheme)
                || "android.resource".equalsIgnoreCase(scheme)) {
            dsFactory = new DefaultDataSource.Factory(mAppContext);
        } else {
            String ua = DouyinApi.UA;
            Map<String, String> cleanHeaders = new LinkedHashMap<>();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    if ("User-Agent".equalsIgnoreCase(entry.getKey())) {
                        ua = entry.getValue();
                    } else {
                        cleanHeaders.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                    .setUserAgent(ua)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(10_000)
                    .setReadTimeoutMs(15_000);
            if (!cleanHeaders.isEmpty()) {
                httpFactory.setDefaultRequestProperties(cleanHeaders);
            }
            dsFactory = httpFactory;
        }

        MediaItem item = MediaItem.fromUri(uri);
        if (isHlsUrl(path)) {
            return new HlsMediaSource.Factory(dsFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(item);
        }
        return new ProgressiveMediaSource.Factory(dsFactory, new DefaultExtractorsFactory())
                .createMediaSource(item);
    }

    static boolean isHlsUrl(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.US);
        return lower.contains(".m3u8") || lower.contains("format=m3u8");
    }

    @Override
    public void start() {
        if (mPlayer == null) return;
        mPlayer.setPlayWhenReady(true);
    }

    @Override
    public void pause() {
        if (mPlayer == null) return;
        mPlayer.setPlayWhenReady(false);
    }

    @Override
    public void stop() {
        if (mPlayer == null) return;
        mPlayer.stop();
    }

    @Override
    public void prepareAsync() {
        if (mPlayer == null || mMediaSource == null) {
            if (mPlayerEventListener != null) mPlayerEventListener.onError();
            return;
        }
        mIsPreparing = true;
        mPreparedDispatched = false;
        mFirstFramePending = false;
        mFirstFrameDispatched = false;
        mIsBuffering = false;
        mLastKnownPosition = 0L;
        mPlayer.setMediaSource(mMediaSource);
        mPlayer.setPlayWhenReady(true);
        mPlayer.prepare();
    }

    @Override
    public void reset() {
        if (mPlayer == null) return;
        mIsPreparing = false;
        mPreparedDispatched = false;
        mFirstFramePending = false;
        mFirstFrameDispatched = false;
        mIsBuffering = false;
        mPlayer.stop();
        mPlayer.clearMediaItems();
        mPlayer.setVideoSurface(null);
        mVolume = 1.0f;
        mPlayer.setVolume(1.0f);
    }

    @Override
    public boolean isPlaying() {
        if (mPlayer == null) return false;
        int state = mPlayer.getPlaybackState();
        return mPlayer.getPlayWhenReady()
                && (state == Player.STATE_READY || state == Player.STATE_BUFFERING);
    }

    @Override
    public void seekTo(long time) {
        if (mPlayer == null) return;
        long target = Math.max(0L, time);
        mLastKnownPosition = target;
        mPlayer.seekTo(target);
    }

    @Override
    public void release() {
        mReleased = true;
        mSurface = null;
        mSurfaceHolder = null;
        mMediaSource = null;
        releaseInternalOnly();
    }

    @Override
    public long getCurrentPosition() {
        if (mPlayer == null) return mLastKnownPosition;
        long pos = mPlayer.getCurrentPosition();
        if (pos >= 0L) mLastKnownPosition = pos;
        return Math.max(0L, pos);
    }

    @Override
    public long getDuration() {
        if (mPlayer == null) return 0L;
        long duration = mPlayer.getDuration();
        return duration == C.TIME_UNSET || duration < 0L ? 0L : duration;
    }

    @Override
    public int getBufferedPercentage() {
        return mPlayer == null ? 0 : mPlayer.getBufferedPercentage();
    }

    @Override
    public void setSurface(Surface surface) {
        mSurface = surface;
        mSurfaceHolder = null;
        if (mPlayer != null) {
            mPlayer.setVideoSurface(surface);
        }
    }

    @Override
    public void setDisplay(SurfaceHolder holder) {
        mSurfaceHolder = holder;
        mSurface = null;
        if (mPlayer != null) {
            mPlayer.setVideoSurfaceHolder(holder);
        }
    }

    @Override
    public void setVolume(float v1, float v2) {
        mVolume = Math.max(0f, Math.min(1f, (v1 + v2) * 0.5f));
        if (mPlayer != null) {
            mPlayer.setVolume(mVolume);
        }
    }

    @Override
    public void setLooping(boolean isLooping) {
        mLooping = isLooping;
        if (mPlayer != null) {
            mPlayer.setRepeatMode(isLooping ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        }
    }

    @Override
    public void setOptions() {
        // 编解码策略与低内存缓冲参数已在 buildInternalPlayer 中完成装配
    }

    @Override
    public void setSpeed(float speed) {
        if (speed <= 0f) return;
        mSpeed = speed;
        if (mPlayer != null) {
            mPlayer.setPlaybackParameters(new PlaybackParameters(speed));
        }
    }

    @Override
    public float getSpeed() {
        if (mPlayer == null) return mSpeed;
        PlaybackParameters params = mPlayer.getPlaybackParameters();
        return params.speed > 0f ? params.speed : 1.0f;
    }

    @Override
    public long getTcpSpeed() {
        return 0L;
    }

    private boolean hasVideoTrack() {
        if (mPlayer == null) return false;
        Tracks tracks = mPlayer.getCurrentTracks();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() == C.TRACK_TYPE_VIDEO && group.isSelected()) {
                return true;
            }
        }
        return false;
    }

    private boolean tryAutoFallbackDecoder(PlaybackException error) {
        if (mReleased || mFallbackTried) {
            return false;
        }
        if (!isDecoderFailure(error)) {
            return false;
        }
        if (TextUtils.isEmpty(mDataSourcePath)) {
            return false;
        }
        int nextMode = (mActiveMode == Settings.DECODER_SOFTWARE)
                ? Settings.DECODER_HARDWARE
                : Settings.DECODER_SOFTWARE;
        mFallbackTried = true;
        long resumePos = Math.max(0L, getCurrentPosition());
        boolean wasPlayWhenReady = mPlayer == null || mPlayer.getPlayWhenReady();
        mActiveMode = nextMode;
        AppLog.i(TAG, "解码异常(code=" + error.errorCode + ")，自动切换"
                + (nextMode == Settings.DECODER_SOFTWARE ? "系统软解" : "硬件解码")
                + "续播 pos=" + (resumePos / 1000L) + "s");
        try {
            buildInternalPlayer(nextMode);
            mMediaSource = buildMediaSource(mDataSourcePath, mDataSourceHeaders);
            if (mMediaSource == null || mPlayer == null) return false;
            mIsPreparing = true;
            mPreparedDispatched = false;
            mFirstFramePending = false;
            mFirstFrameDispatched = false;
            mIsBuffering = false;
            mPlayer.setMediaSource(mMediaSource);
            if (resumePos > 0L) {
                mPlayer.seekTo(resumePos);
            }
            mPlayer.setPlayWhenReady(wasPlayWhenReady);
            mPlayer.prepare();
            return true;
        } catch (Throwable t) {
            AppLog.i(TAG, "自动切换解码器重试失败: " + t.getClass().getSimpleName());
            return false;
        }
    }

    static boolean isDecoderFailure(@Nullable PlaybackException error) {
        if (error == null) return false;
        if (isDecoderErrorCode(error.errorCode)) {
            return true;
        }
        Throwable cause = error.getCause();
        while (cause != null) {
            if (cause instanceof MediaCodecRenderer.DecoderInitializationException
                    || cause instanceof MediaCodecDecoderException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    static boolean isDecoderErrorCode(int code) {
        return code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FAILED
                || code == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES;
    }

    private final Player.Listener mPlayerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if (mReleased || mPlayerEventListener == null) return;
            if (playbackState == Player.STATE_BUFFERING) {
                if (!mIsPreparing && !mIsBuffering) {
                    mIsBuffering = true;
                    mPlayerEventListener.onInfo(MEDIA_INFO_BUFFERING_START, getBufferedPercentage());
                }
            } else if (playbackState == Player.STATE_READY) {
                if (mIsPreparing) {
                    mIsPreparing = false;
                    mPreparedDispatched = true;
                    mPlayerEventListener.onPrepared();
                    if (mFirstFramePending || !hasVideoTrack()) {
                        mFirstFramePending = false;
                        if (!mFirstFrameDispatched) {
                            mFirstFrameDispatched = true;
                            mPlayerEventListener.onInfo(MEDIA_INFO_RENDERING_START, 0);
                        }
                    }
                } else if (mIsBuffering) {
                    mIsBuffering = false;
                    mPlayerEventListener.onInfo(MEDIA_INFO_BUFFERING_END, getBufferedPercentage());
                }
            } else if (playbackState == Player.STATE_ENDED) {
                if (!mLooping) {
                    mPlayerEventListener.onCompletion();
                }
            }
        }

        @Override
        public void onRenderedFirstFrame() {
            if (mReleased || mPlayerEventListener == null) return;
            if (!mPreparedDispatched) {
                // 等待 STATE_READY 派发 onPrepared 后再紧跟派发首帧，保证状态机顺序正确
                mFirstFramePending = true;
                return;
            }
            if (!mFirstFrameDispatched) {
                mFirstFrameDispatched = true;
                mPlayerEventListener.onInfo(MEDIA_INFO_RENDERING_START, 0);
            }
        }

        @Override
        public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
            if (mReleased || mPlayerEventListener == null) return;
            if (videoSize.width > 0 && videoSize.height > 0) {
                mPlayerEventListener.onVideoSizeChanged(videoSize.width, videoSize.height);
            }
            if (videoSize.unappliedRotationDegrees != 0) {
                mPlayerEventListener.onInfo(
                        MEDIA_INFO_VIDEO_ROTATION_CHANGED, videoSize.unappliedRotationDegrees);
            }
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            if (mReleased) return;
            if (tryAutoFallbackDecoder(error)) {
                return;
            }
            AppLog.i(TAG, "ExoPlayer 播放异常 code=" + error.errorCode
                    + " mode=" + mActiveMode + " " + error.getErrorCodeName());
            if (mPlayerEventListener != null) {
                mPlayerEventListener.onError();
            }
        }
    };

    private final AnalyticsListener mAnalyticsListener = new AnalyticsListener() {
        @Override
        public void onVideoDecoderInitialized(
                @NonNull EventTime eventTime,
                @NonNull String decoderName,
                long initializedTimestampMs,
                long initializationDurationMs) {
            String desc = WatchDecoderSelector.describeDecoder(decoderName);
            boolean sw = WatchDecoderSelector.isSoftwareDecoder(decoderName, false, false);
            if (mConfiguredMode == Settings.DECODER_SOFTWARE && !sw) {
                desc = desc + " · 系统软解不支持该编码已回退";
            } else if (mConfiguredMode == Settings.DECODER_HARDWARE && sw) {
                desc = desc + " · 硬解不可用已回退";
            }
            DyPlayerFactory.noteDecoderUsed(desc);
            AppLog.i(TAG, "视频解码器就绪: " + desc + " (mode=" + mActiveMode + ")");
        }
    };
}
