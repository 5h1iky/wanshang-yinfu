package com.dywatch.app.chat.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ImMediaParserTest {

    @Test
    public void parsesStickerFromUrlListAndPrefersCompatibleHost() {
        String json = "{\"aweType\":510,\"display_name\":\"笑哭\","
                + "\"url\":{\"url_list\":["
                + "\"https://p3-ex-sign.douyinpic.com/a.heic\","
                + "\"https://p3-sign.douyinpic.com/a.gif\""
                + "]}}";
        ImMediaParser.Parsed p = ImMediaParser.parse(ImMediaParser.TYPE_STICKER, json);
        assertTrue(p.isSticker);
        assertEquals(1, p.imageUrls.size());
        assertEquals("https://p3-sign.douyinpic.com/a.gif", p.imageUrls.get(0));
        assertEquals("https://p3-sign.douyinpic.com/a.gif", p.originImageUrls.get(0));
        assertEquals("", p.text);
    }

    @Test
    public void parsesPlainImageAndEncryptedImageDifferently() {
        String plain = "{\"thumb_url\":{\"url_list\":[\"https://p11.douyinpic.com/t.jpeg\"]},"
                + "\"origin_url\":{\"url_list\":[\"https://p11.douyinpic.com/o.png\"]}}";
        ImMediaParser.Parsed p1 = ImMediaParser.parse(ImMediaParser.TYPE_IMAGE, plain);
        assertFalse(p1.encryptedMedia);
        assertEquals("https://p11.douyinpic.com/t.jpeg", p1.imageUrls.get(0));
        assertEquals("https://p11.douyinpic.com/o.png", p1.originImageUrls.get(0));

        String enc = "{\"aweType\":2702,\"resource_url\":{\"oid\":\"tos-cn-i-xxx\",\"skey\":\"secret\"}}";
        ImMediaParser.Parsed p2 = ImMediaParser.parse(ImMediaParser.TYPE_IMAGE, enc);
        assertTrue(p2.encryptedMedia);
        assertTrue(p2.imageUrls.isEmpty());
        assertTrue(p2.text.contains("加密图片"));
    }

    @Test
    public void parsesShareVideoCardWithCoverAndItemId() {
        String json = "{\"aweType\":800,\"itemId\":\"7356193166732709139\","
                + "\"content_name\":\"作者A\",\"content_title\":\"视频标题\","
                + "\"content_thumb\":{\"url_list\":[\"https://p3.douyinpic.com/cover.webp\"]}}";
        ImMediaParser.Parsed p = ImMediaParser.parse(ImMediaParser.TYPE_SHARE_VIDEO, json);
        assertEquals("7356193166732709139", p.shareAwemeId);
        assertEquals("作者A", p.shareAuthor);
        assertEquals("视频标题", p.text);
        assertEquals("https://p3.douyinpic.com/cover.webp", p.imageUrls.get(0));
    }

    @Test
    public void preservesTextAndTipsAndSafeKeys() {
        ImMediaParser.Parsed text = ImMediaParser.parse(ImMediaParser.TYPE_TEXT, "{\"text\":\"你好\"}");
        assertEquals("你好", text.text);
        assertEquals("", text.schemaKeys);

        ImMediaParser.Parsed tip = ImMediaParser.parse(999, "{\"tips\":\"仅限文字\",\"bad-key!\":\"x\"}");
        assertEquals("仅限文字", tip.text);
        assertEquals("tips", tip.schemaKeys);
    }

    @Test
    public void preservesPlainTextWithBracesAndDropsNonHttpImageUrls() {
        ImMediaParser.Parsed plain = ImMediaParser.parse(ImMediaParser.TYPE_TEXT, "hello {world}");
        assertEquals("hello {world}", plain.text);

        String nonHttp = "{\"thumb_url\":{\"url_list\":[\"file:///etc/passwd\",\"javascript:alert(1)\"]}}";
        ImMediaParser.Parsed dropped = ImMediaParser.parse(ImMediaParser.TYPE_IMAGE, nonHttp);
        assertTrue("非 HTTP/HTTPS 图片链接必须被丢弃", dropped.imageUrls.isEmpty());

        String newCdn = "{\"thumb_url\":{\"url_list\":[\"https://p9-cdn.volccdn.com/pic.webp\"]}}";
        ImMediaParser.Parsed ok = ImMediaParser.parse(ImMediaParser.TYPE_IMAGE, newCdn);
        assertEquals(1, ok.imageUrls.size());
    }
}
