package com.dywatch.app.feed;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FeedPlayerFormatTest {

    @Test
    public void formatSpeedCoversAllPresets() {
        assertEquals("1.0x", TikTokView.formatSpeed(1.0f));
        assertEquals("1.25x", TikTokView.formatSpeed(1.25f));
        assertEquals("1.5x", TikTokView.formatSpeed(1.5f));
        assertEquals("2.0x", TikTokView.formatSpeed(2.0f));
    }

    @Test
    public void formatTimeHandlesSecondsMinutesAndHours() {
        assertEquals("00:00", TikTokView.formatTime(0L));
        assertEquals("00:00", TikTokView.formatTime(-5000L));
        assertEquals("00:09", TikTokView.formatTime(9_200L));
        assertEquals("01:24", TikTokView.formatTime(84_000L));
        assertEquals("1:05:03", TikTokView.formatTime(3_903_000L));
    }
}
