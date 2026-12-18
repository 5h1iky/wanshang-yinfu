package com.dywatch.app.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WatchPreviewSpecTest {

    @Test
    public void realWatchNeverActivatesPreview() {
        assertFalse(WatchPreviewSpec.isPhoneHost(320, 320));
        assertFalse(WatchPreviewSpec.isPhoneHost(372, 430));
        assertFalse(WatchPreviewSpec.isPhoneHost(466, 466));

        WatchPreviewSpec.Metrics m = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_372x430, 372, 430, 240, 1.0f);
        assertFalse(m.active);
        assertEquals(372, m.boxWidthPx);
        assertEquals(430, m.boxHeightPx);
        assertEquals(240, m.targetDensityDpi);
    }

    @Test
    public void phoneActivatesSquareAndRoundPresetsWithAuthenticLogicalWidth() {
        assertTrue(WatchPreviewSpec.isPhoneHost(1080, 1920));

        WatchPreviewSpec.Metrics square = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_372x430, 1080, 1920, 480, 1.0f);
        assertTrue(square.active);
        assertFalse(square.preset.round);
        assertTrue(square.boxWidthPx <= Math.round(1080 * 0.86f) + 1);
        assertTrue(square.boxHeightPx <= Math.round(1920 * 0.66f) + 1);
        float logicalW = square.boxWidthPx / (square.targetDensityDpi / 160f);
        assertEquals(square.preset.designWidthDp, logicalW, 2.0f);

        WatchPreviewSpec.Metrics round = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_466_ROUND, 1080, 1920, 480, 1.0f);
        assertTrue(round.active);
        assertTrue(round.preset.round);
        assertEquals(round.boxWidthPx, round.boxHeightPx);
    }

    @Test
    public void largerUiScaleProducesHigherDensityDpi() {
        WatchPreviewSpec.Metrics small = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_OFF, 1080, 1920, 480, 0.85f);
        WatchPreviewSpec.Metrics std = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_OFF, 1080, 1920, 480, 1.0f);
        WatchPreviewSpec.Metrics big = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_OFF, 1080, 1920, 480, 1.3f);

        assertTrue(small.targetDensityDpi < std.targetDensityDpi);
        assertTrue(big.targetDensityDpi > std.targetDensityDpi);

        WatchPreviewSpec.Metrics previewBig = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_372x430, 1080, 1920, 480, 1.2f);
        WatchPreviewSpec.Metrics previewStd = WatchPreviewSpec.compute(
                WatchPreviewSpec.PRESET_372x430, 1080, 1920, 480, 1.0f);
        assertTrue(previewBig.targetDensityDpi > previewStd.targetDensityDpi);
    }
}
