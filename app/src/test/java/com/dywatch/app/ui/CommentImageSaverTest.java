package com.dywatch.app.ui;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CommentImageSaverTest {

    @Test
    public void isSafeDownloadUrl_acceptsOnlyHttps() {
        assertTrue(CommentImageSaver.isSafeDownloadUrl("https://p3-sign.douyinpic.com/a.jpeg"));
        assertTrue(CommentImageSaver.isSafeDownloadUrl("https://cdn.volccdn.com/sticker.webp"));
        assertFalse(CommentImageSaver.isSafeDownloadUrl("http://p3-sign.douyinpic.com/a.jpeg"));
        assertFalse(CommentImageSaver.isSafeDownloadUrl("file:///sdcard/a.jpg"));
        assertFalse(CommentImageSaver.isSafeDownloadUrl("javascript:alert(1)"));
        assertFalse(CommentImageSaver.isSafeDownloadUrl(""));
        assertFalse(CommentImageSaver.isSafeDownloadUrl(null));
    }

    @Test
    public void detectFormat_sniffsMagicBytesAndRejectsHtml() {
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0, 0, 0, 0, 0, 0};
        CommentImageSaver.ImageFormat jFmt = CommentImageSaver.detectFormat("application/octet-stream", "", jpeg);
        assertNotNull(jFmt);
        assertEquals("jpg", jFmt.ext);
        assertEquals("image/jpeg", jFmt.mime);

        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        CommentImageSaver.ImageFormat pFmt = CommentImageSaver.detectFormat("", "", png);
        assertNotNull(pFmt);
        assertEquals("png", pFmt.ext);
        assertNull("PNG 魔数配 text/html 必须拒绝",
                CommentImageSaver.detectFormat("text/html; charset=utf-8", "", png));

        byte[] gif = "GIF89a000000".getBytes(StandardCharsets.US_ASCII);
        CommentImageSaver.ImageFormat gFmt = CommentImageSaver.detectFormat("", "", gif);
        assertNotNull(gFmt);
        assertEquals("gif", gFmt.ext);

        byte[] webp = "RIFF0000WEBP".getBytes(StandardCharsets.US_ASCII);
        CommentImageSaver.ImageFormat wFmt = CommentImageSaver.detectFormat("", "", webp);
        assertNotNull(wFmt);
        assertEquals("webp", wFmt.ext);

        byte[] html = "<html>403 Forbidden</html>".getBytes(StandardCharsets.US_ASCII);
        assertNull(CommentImageSaver.detectFormat("text/html", "https://x/a.jpg", html));
        assertNull("伪造 image/jpeg 配 HTML 正文必须拒绝",
                CommentImageSaver.detectFormat("image/jpeg", "https://x/a.jpg", html));
        assertNull(CommentImageSaver.detectFormat("image/jpeg", "https://x/a.jpg", new byte[]{1, 2, 3}));
    }
}
