package com.dywatch.app.net;

import com.dywatch.app.chat.model.Comment;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** 评论图片、表情贴纸与二级回复分页 JSON 解析单元测试 */
public class CommentParsingTest {

    @Test
    public void parseComment_extractsImageListPreferringCompatibleNonExCdn() {
        String json = "{"
                + "\"cid\":\"c1\","
                + "\"text\":\"看图\","
                + "\"create_time\":1700000000,"
                + "\"digg_count\":12,"
                + "\"reply_comment_total\":5,"
                + "\"user\":{\"nickname\":\"小王\",\"sec_uid\":\"sec1\","
                + "  \"avatar_thumb\":{\"url_list\":["
                + "    \"https://p5-ex-sign.douyinpic.com/av.heic\","
                + "    \"https://p3-pc.douyinpic.com/av.jpeg\""
                + "  ]}},"
                + "\"image_list\":[{"
                + "  \"medium_url\":{\"url_list\":["
                + "    \"https://p5-ex-gddgtc-sign.douyinpic.com/a.heic?x=1\","
                + "    \"https://p5-ex-gddgtc-sign.douyinpic.com/a.jpeg?x=1\","
                + "    \"https://p3-sign.douyinpic.com/a.jpeg?x=1\""
                + "  ]},"
                + "  \"origin_url\":{\"url_list\":["
                + "    \"https://p5-ex-gddgtc-sign.douyinpic.com/orig.heic?x=1\","
                + "    \"http://p11-sign.douyinpic.com/orig.jpeg?x=1\""
                + "  ]}"
                + "}]"
                + "}";
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        Comment cm = DouyinApi.parseComment(obj);
        assertNotNull(cm);
        assertEquals("https://p3-pc.douyinpic.com/av.jpeg", cm.avatarUrl);
        assertTrue(cm.hasImages());
        assertFalse(cm.hasSticker);
        assertEquals(1, cm.imageUrls.size());
        assertEquals("https://p3-sign.douyinpic.com/a.jpeg?x=1", cm.imageUrls.get(0));
        assertEquals("https://p11-sign.douyinpic.com/orig.jpeg?x=1", cm.originImageUrls.get(0));
    }

    @Test
    public void parseComment_extractsStickerAndFlagsHasSticker() {
        String json = "{"
                + "\"cid\":\"c2\","
                + "\"text\":\"\","
                + "\"create_time\":1700000000,"
                + "\"digg_count\":0,"
                + "\"user\":{\"nickname\":\"贴纸用户\"},"
                + "\"sticker\":{"
                + "  \"static_url\":{\"url_list\":[\"https://p3-sign.douyinpic.com/st.png?x=1\"]},"
                + "  \"animate_url\":{\"url_list\":[\"https://p3-sign.douyinpic.com/st.webp?x=1\"]}"
                + "}"
                + "}";
        Comment cm = DouyinApi.parseComment(JsonParser.parseString(json).getAsJsonObject());
        assertNotNull(cm);
        assertTrue(cm.hasSticker);
        assertTrue(cm.hasImages());
        assertEquals("", cm.text);
        assertEquals("https://p3-sign.douyinpic.com/st.png?x=1", cm.imageUrls.get(0));
        assertEquals("https://p3-sign.douyinpic.com/st.png?x=1", cm.originImageUrls.get(0));
    }

    @Test
    public void parseCommentReplyPage_parsesRepliesWithImagesAndPagination() throws Exception {
        String raw = "{"
                + "\"status_code\":0,"
                + "\"has_more\":1,"
                + "\"cursor\":20,"
                + "\"comments\":[{"
                + "  \"cid\":\"r1\","
                + "  \"text\":\"回复带图\","
                + "  \"create_time\":1700000100,"
                + "  \"digg_count\":3,"
                + "  \"user\":{\"nickname\":\"甲\"},"
                + "  \"reply_to_user\":{\"nickname\":\"乙\"},"
                + "  \"image_list\":[{"
                + "    \"medium_url\":{\"url_list\":[\"https://p26-sign.douyinpic.com/m.jpeg\"]},"
                + "    \"origin_url\":{\"url_list\":[\"https://p26-sign.douyinpic.com/o.jpeg\"]}"
                + "  }]"
                + "}]"
                + "}";
        DouyinApi.ReplyPage page = DouyinApi.parseCommentReplyPage(raw);
        assertTrue(page.hasMore);
        assertEquals(20L, page.cursor);
        assertEquals(1, page.comments.size());
        Comment r = page.comments.get(0);
        assertEquals("r1", r.cid);
        assertEquals("甲", r.name);
        assertEquals("乙", r.replyToName);
        assertTrue(r.hasImages());
        assertEquals("https://p26-sign.douyinpic.com/m.jpeg", r.imageUrls.get(0));
        assertEquals("https://p26-sign.douyinpic.com/o.jpeg", r.originImageUrls.get(0));
    }

    @Test
    public void parseCommentReplyPage_rejectsEmptyOrNonZeroStatus() {
        String[] invalid = { "", "   ", "<html>blocked</html>", "{\"status_code\":5,\"comments\":[]}" };
        for (String body : invalid) {
            try {
                DouyinApi.parseCommentReplyPage(body);
                fail("应抛出 IOException: " + body);
            } catch (IOException expected) {
                assertNotNull(expected.getMessage());
            }
        }
    }

    @Test
    public void buildCommentRepliesQuery_omitsUifidAndPlacesVerifyFpAfterABogus() throws Exception {
        com.dywatch.app.sign.Signer signer = new com.dywatch.app.sign.Signer(java.util.Arrays.asList(
                readSignAsset("utils.js"),
                readSignAsset("sm3.js"),
                readSignAsset("vm_decode.js")));
        String q = DouyinApi.buildCommentRepliesQuery(
                "7720861201596452137", "123456", 0, 20, "webid1", "ms1", "verify_test", signer);
        assertFalse("二级评论接口不应携带 uifid", q.contains("uifid="));
        int abIdx = q.indexOf("&a_bogus=");
        int fpIdx = q.indexOf("&verifyFp=");
        int fp2Idx = q.indexOf("&fp=");
        assertTrue(abIdx > 0);
        assertTrue("verifyFp 必须位于 a_bogus 之后", fpIdx > abIdx);
        assertTrue("fp 必须位于 verifyFp 之后", fp2Idx > fpIdx);
        assertTrue("cpu_core_num 必须位于 support_dash 之后",
                q.indexOf("&cpu_core_num=") > q.indexOf("&support_dash="));
        assertTrue("cpu_core_num 必须位于 version_code 之前",
                q.indexOf("&cpu_core_num=") < q.indexOf("&version_code="));
        assertTrue(q.contains("&round_trip_time=0"));
        assertTrue(q.contains("&webid=webid1"));
        assertTrue(q.contains("&msToken=ms1"));
    }

    private static String readSignAsset(String name) throws IOException {
        java.nio.file.Path p = java.nio.file.Paths.get("src", "main", "assets", "sign", name);
        return new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }
}
