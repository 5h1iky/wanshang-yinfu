package com.dywatch.app.player;

import android.content.Context;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;

import com.dywatch.app.ui.Settings;

import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.player.AndroidMediaPlayer;
import xyz.doikki.videoplayer.player.PlayerFactory;

/**
 * 动态播放器工厂：每次起播按当前设置实时选择 ExoPlayer（自动/硬解/软解）或系统原生播放器。
 */
public final class DyPlayerFactory extends PlayerFactory<AbstractPlayer> {

    private static final DyPlayerFactory INSTANCE = new DyPlayerFactory();

    /** 最近一次成功初始化的解码器描述，供设置页诊断日志展示。 */
    private static volatile String sLastDecoderSummary = "尚未播放";

    private DyPlayerFactory() {}

    public static DyPlayerFactory create() {
        return INSTANCE;
    }

    public static String lastDecoderSummary() {
        return sLastDecoderSummary;
    }

    static void noteDecoderUsed(String summary) {
        if (summary != null && !summary.trim().isEmpty()) {
            sLastDecoderSummary = summary;
        }
    }

    @Override
    @OptIn(markerClass = UnstableApi.class)
    public AbstractPlayer createPlayer(Context context) {
        int mode = Settings.decoderMode(context);
        if (mode == Settings.DECODER_SYSTEM) {
            noteDecoderUsed("系统原生 MediaPlayer");
            return new AndroidMediaPlayer(context);
        }
        return new ExoMediaPlayer(context, mode);
    }
}
