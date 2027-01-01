package com.dywatch.app.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.annotation.OptIn;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;

import com.dywatch.app.ui.Settings;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 手表端硬解/系统软解选择器与播放辅助逻辑单元测试。
 */
@OptIn(markerClass = UnstableApi.class)
public class WatchDecoderSelectorTest {

    @Test
    public void classifiesHardwareAndSoftwareDecodersAcrossVendors() {
        assertTrue(WatchDecoderSelector.isSoftwareDecoder("OMX.google.h264.decoder", false, false));
        assertTrue(WatchDecoderSelector.isSoftwareDecoder("c2.android.avc.decoder", false, false));
        assertTrue(WatchDecoderSelector.isSoftwareDecoder("OMX.ffmpeg.h264.decoder", false, false));
        assertTrue(WatchDecoderSelector.isSoftwareDecoder("OMX.sec.avc.sw.dec", false, false));
        assertTrue(WatchDecoderSelector.isSoftwareDecoder("custom.codec", true, false));

        assertFalse(WatchDecoderSelector.isSoftwareDecoder("OMX.qcom.video.decoder.avc", false, false));
        assertFalse(WatchDecoderSelector.isSoftwareDecoder("c2.qti.avc.decoder", false, false));
        assertFalse(WatchDecoderSelector.isSoftwareDecoder("OMX.MTK.VIDEO.DECODER.AVC", false, false));
        assertFalse(WatchDecoderSelector.isSoftwareDecoder("OMX.sprd.h264.decoder", false, false));
        assertFalse(WatchDecoderSelector.isSoftwareDecoder("OMX.Exynos.avc.dec", false, true));
    }

    @Test
    public void filtersAndPrioritizesSoftwareDecoders() {
        List<String> codecs = Arrays.asList(
                "OMX.sprd.h264.decoder",
                "OMX.sec.avc.sw.dec",
                "OMX.google.h264.decoder",
                "c2.android.avc.decoder",
                "OMX.qcom.video.decoder.avc"
        );

        List<String> sw = WatchDecoderSelector.filterCodecNames(codecs, Settings.DECODER_SOFTWARE);
        assertEquals(Arrays.asList(
                "c2.android.avc.decoder",
                "OMX.google.h264.decoder",
                "OMX.sec.avc.sw.dec",
                "OMX.sprd.h264.decoder",
                "OMX.qcom.video.decoder.avc"
        ), sw);

        List<String> hw = WatchDecoderSelector.filterCodecNames(codecs, Settings.DECODER_HARDWARE);
        assertEquals(Arrays.asList(
                "OMX.sprd.h264.decoder",
                "OMX.qcom.video.decoder.avc",
                "OMX.sec.avc.sw.dec",
                "OMX.google.h264.decoder",
                "c2.android.avc.decoder"
        ), hw);

        List<String> auto = WatchDecoderSelector.filterCodecNames(codecs, Settings.DECODER_AUTO);
        assertEquals(codecs, auto);
    }

    @Test
    public void fallsBackToOriginalListWhenRequestedCategoryMissing() {
        List<String> hwOnly = Collections.singletonList("OMX.sprd.h264.decoder");
        assertEquals(hwOnly, WatchDecoderSelector.filterCodecNames(hwOnly, Settings.DECODER_SOFTWARE));

        List<String> swOnly = Collections.singletonList("OMX.google.h264.decoder");
        assertEquals(swOnly, WatchDecoderSelector.filterCodecNames(swOnly, Settings.DECODER_HARDWARE));
    }

    @Test
    public void detectsHlsUrlsAndDecoderErrors() {
        assertTrue(ExoMediaPlayer.isHlsUrl("https://pull-hls-l1.douyincdn.com/stage/stream-123.m3u8?auth=1"));
        assertTrue(ExoMediaPlayer.isHlsUrl("https://example.com/live?format=m3u8"));
        assertFalse(ExoMediaPlayer.isHlsUrl("http://127.0.0.1:41234/token/video.mp4"));
        assertFalse(ExoMediaPlayer.isHlsUrl("https://pull-flv-l1.douyincdn.com/stage/stream-123.flv"));

        assertTrue(ExoMediaPlayer.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED));
        assertTrue(ExoMediaPlayer.isDecoderErrorCode(PlaybackException.ERROR_CODE_DECODING_FAILED));
        assertTrue(ExoMediaPlayer.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES));
        assertFalse(ExoMediaPlayer.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT));
        assertFalse(ExoMediaPlayer.isDecoderFailure(null));
    }
}
