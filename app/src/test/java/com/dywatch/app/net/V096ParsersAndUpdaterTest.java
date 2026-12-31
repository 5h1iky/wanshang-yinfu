package com.dywatch.app.net;

import com.dywatch.app.feed.FeedVideo;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** 覆盖热搜/联想/关注流/图文/合集解析器与内置更新下载器的纯 Java 单测。 */
public class V096ParsersAndUpdaterTest {

    @Test
    public void updateCheckerParsesAssetSizeDigestAndSumsFile() {
        String sha = "a77bdabe5af56110da9eb9f6b73f64fae67ee20c53e3388e2d3b11b9749fdedd";
        String json = "{"
                + "\"tag_name\":\"v0.9.6\","
                + "\"body\":\"新功能发布\","
                + "\"html_url\":\"https://github.com/5h1iky/wanshang-yinfu/releases/tag/v0.9.6\","
                + "\"assets\":["
                + "{\"name\":\"SHA256SUMS.txt\",\"browser_download_url\":\"https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6/SHA256SUMS.txt\"},"
                + "{\"name\":\"wanshang-yinfu-v0.9.6-webview-release.apk\",\"size\":7372800,\"digest\":\"sha256:" + sha + "\",\"browser_download_url\":\"https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6/wanshang-yinfu-v0.9.6-webview-release.apk\"}"
                + "]}";
        UpdateChecker.UpdateInfo info = UpdateChecker.parseRelease(json, "webview");
        assertNotNull(info);
        assertEquals("0.9.6", info.version);
        assertEquals(7372800L, info.apkSize);
        assertEquals(sha, info.apkSha256);
        assertTrue(info.sumsUrl.endsWith("SHA256SUMS.txt"));
        assertEquals(sha, UpdateChecker.parseExpectedSha256(
                sha + "  wanshang-yinfu-v0.9.6-webview-release.apk\n# comment",
                "wanshang-yinfu-v0.9.6-webview-release.apk"));
    }

    @Test
    public void apkUpdaterRoutesAndFileNamesAreSafe() {
        String raw = "https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6/app.apk";
        assertEquals(raw, ApkUpdater.buildDownloadUrl(raw, ApkUpdater.ROUTE_DIRECT));
        assertTrue(ApkUpdater.buildDownloadUrl(raw, ApkUpdater.ROUTE_MIRROR_1).endsWith(raw));
        assertFalse(ApkUpdater.buildDownloadUrl(raw, ApkUpdater.ROUTE_MIRROR_1).equals(raw));
        assertEquals("dywatch-0.9.6-webview.apk", ApkUpdater.safeApkFileName("../0.9.6", "webview"));
        assertEquals("7.0 MB", ApkUpdater.formatSize(7L * 1024L * 1024L));
    }

    @Test
    public void parsesHotSearchAndSuggestions() {
        JsonObject hotRoot = JsonParser.parseString(
                "{\"data\":{\"word_list\":["
                        + "{\"word\":\"手表刷抖音\",\"hot_value\":1250000,\"label\":3},"
                        + "{\"word\":\"露营装备\",\"hot_value\":820000,\"label\":1}"
                        + "]}}").getAsJsonObject();
        List<DouyinApi.HotSearchItem> hot = DouyinDomainParser.parseHotSearch(hotRoot);
        assertEquals(2, hot.size());
        assertEquals("手表刷抖音", hot.get(0).word);
        assertEquals(1, hot.get(0).position);
        assertEquals(3, hot.get(0).label);

        JsonObject sugRoot = JsonParser.parseString(
                "{\"sug_list\":["
                        + "{\"content\":\"手表 教程\"},"
                        + "{\"content\":\"手表 教程\"},"
                        + "{\"content\":\"手表 推荐\"}"
                        + "]}").getAsJsonObject();
        List<String> sugs = DouyinDomainParser.parseSearchSuggest(sugRoot);
        assertEquals(2, sugs.size());
        assertEquals("手表 教程", sugs.get(0));
    }

    @Test
    public void parsesPhotoPostAndMixMetadata() {
        String json = "{\"aweme_list\":[{"
                + "\"aweme_id\":\"99887766\","
                + "\"aweme_type\":68,"
                + "\"desc\":\"川西六图攻略\","
                + "\"author\":{\"nickname\":\"旅拍君\",\"sec_uid\":\"sec123\"},"
                + "\"statistics\":{\"digg_count\":500,\"comment_count\":32,\"collect_count\":18},"
                + "\"images\":["
                + "{\"url_list\":[\"https://p3.douyinpic.com/1.jpeg\"]},"
                + "{\"url_list\":[\"https://p3.douyinpic.com/2.png\"]}"
                + "],"
                + "\"music\":{\"play_url\":{\"url_list\":[\"https://sf1.byteimg.com/bgm.mp3\"]}},"
                + "\"mix_info\":{\"mix_id\":\"mix42\",\"mix_name\":\"川西合集\",\"statis\":{\"current_episode\":2,\"updated_to_episode\":6}}"
                + "}]}";
        List<FeedVideo> list = DouyinFeedParser.parseFeed(json);
        assertEquals(1, list.size());
        FeedVideo v = list.get(0);
        assertTrue(v.isPhotoPost);
        assertEquals(2, v.imageUrls.size());
        assertEquals("https://p3.douyinpic.com/1.jpeg", v.coverUrl);
        assertEquals("https://sf1.byteimg.com/bgm.mp3", v.musicUrl);
        assertEquals("mix42", v.mixId);
        assertEquals("川西合集", v.mixName);
        assertEquals(2, v.mixEpisode);
        assertEquals(6, v.mixTotal);
    }

    @Test
    public void parsesFollowFeedAndMixList() {
        JsonObject followRoot = JsonParser.parseString(
                "{\"data\":[{\"aweme\":{"
                        + "\"aweme_id\":\"12345\",\"desc\":\"关注新作\","
                        + "\"video\":{\"play_addr\":{\"url_list\":[\"https://www.douyin.com/aweme/v1/play/?video_id=abc\"]}}"
                        + "}}]}").getAsJsonObject();
        List<FeedVideo> follow = DouyinDomainParser.parseFollowFeed(followRoot);
        assertEquals(1, follow.size());
        assertEquals("12345", follow.get(0).awemeId);

        JsonObject mixRoot = JsonParser.parseString(
                "{\"mix_infos\":[{"
                        + "\"mix_id\":\"m1\",\"mix_name\":\"手表开发日记\",\"desc\":\"从零写起\","
                        + "\"cover_url\":{\"url_list\":[\"https://p3.douyinpic.com/c.jpg\"]},"
                        + "\"statis\":{\"updated_to_episode\":12,\"play_vv\":860000}"
                        + "}]}").getAsJsonObject();
        List<DouyinApi.MixInfo> mixes = DouyinDomainParser.parseMixList(mixRoot);
        assertEquals(1, mixes.size());
        assertEquals("m1", mixes.get(0).mixId);
        assertEquals(12, mixes.get(0).episodeCount);
    }

    @Test
    public void firstLongSkipsZeroFallbackAndUrlFromAddrSkipsJsonNull() {
        JsonObject root = JsonParser.parseString(
                "{\"cursor\":0,\"max_cursor\":1735600000000}").getAsJsonObject();
        assertEquals(1735600000000L, DouyinJson.firstLong(root, "cursor", "max_cursor"));

        JsonObject addr = JsonParser.parseString(
                "{\"url_list\":[null,\"https://www.douyin.com/aweme/v1/play/?video_id=ok\"]}")
                .getAsJsonObject();
        assertEquals("https://www.douyin.com/aweme/v1/play/?video_id=ok",
                DouyinFeedParser.urlFromAddr(addr, "1001"));
    }

    @Test
    public void parsesApkUpdaterContentRangeHeaders() {
        assertEquals(1024L, ApkUpdater.parseContentRangeStart("bytes 1024-2047/4096"));
        assertEquals(4096L, ApkUpdater.parseContentRangeTotal("bytes 1024-2047/4096"));
        assertEquals(0L, ApkUpdater.parseContentRangeStart("bytes 0-999/*"));
        assertEquals(-1L, ApkUpdater.parseContentRangeTotal("bytes 0-999/*"));
        assertEquals(-1L, ApkUpdater.parseContentRangeStart("items 0-10/20"));
        assertEquals(-1L, ApkUpdater.parseContentRangeStart(null));
    }
}
