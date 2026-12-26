package com.dywatch.app.net;

import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.util.AppLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 视频流、播放档位选择与通用分页结果解析器（纯函数，支持 JVM 单元测试）。
 */
final class DouyinFeedParser {

    private DouyinFeedParser() {}

    static List<FeedVideo> parseFeed(String json) {
        List<FeedVideo> out = new ArrayList<>();
        JsonElement rootEl = JsonParser.parseString(json);
        if (!rootEl.isJsonObject()) return out;
        JsonObject root = rootEl.getAsJsonObject();
        JsonArray arr = DouyinJson.arrOf(root, "aweme_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            FeedVideo v = itemToVideo(el.getAsJsonObject());
            if (v != null) out.add(v);
        }
        return out;
    }

    /** 将单条 aweme JSON 对象解析为 {@link FeedVideo}；无可用播放地址时返回 null */
    static FeedVideo itemToVideo(JsonObject item) {
        String awemeId = DouyinJson.optString(item, "aweme_id");
        String title = DouyinJson.optString(item, "desc");
        String author = "";
        String authorSecUid = "";
        String authorAvatar = "";
        JsonObject authorObj = DouyinJson.objOf(item, "author");
        if (authorObj != null) {
            author = DouyinJson.optString(authorObj, "nickname");
            authorSecUid = DouyinJson.optString(authorObj, "sec_uid");
            authorAvatar = DouyinJson.imageUrl(authorObj, "avatar_thumb");
        }
        long digg = 0, comment = 0, collect = 0;
        JsonObject stats = DouyinJson.objOf(item, "statistics");
        if (stats != null) {
            digg = DouyinJson.optLong(stats, "digg_count");
            comment = DouyinJson.optLong(stats, "comment_count");
            collect = DouyinJson.optLong(stats, "collect_count");
        }
        String playUrl = "";
        String coverUrl = "";
        long durationMs = 0L;
        JsonObject video = DouyinJson.objOf(item, "video");
        if (video != null) {
            playUrl = pickGearUrl(video, awemeId);
            if (playUrl.isEmpty()) playUrl = firstUrl(video, "play_addr", awemeId);
            if (playUrl.isEmpty()) playUrl = firstUrl(video, "play_addr_lowbr", awemeId);
            // 封面必须取 url_list 直链，不能复用播放地址拼接逻辑
            coverUrl = DouyinJson.imageUrl(video, "cover");
            if (coverUrl.isEmpty()) coverUrl = DouyinJson.imageUrl(video, "origin_cover");
            durationMs = DouyinJson.optLong(video, "duration");
        }
        if (durationMs <= 0) durationMs = DouyinJson.optLong(item, "duration");
        if (durationMs > 0 && durationMs < 1000L) durationMs *= 1000L;
        if (playUrl.isEmpty()) return null;
        FeedVideo v = new FeedVideo(title, playUrl, coverUrl, awemeId, author, digg, comment, collect);
        v.authorSecUid = authorSecUid;
        v.authorAvatar = authorAvatar;
        v.durationMs = durationMs;
        v.liked = DouyinJson.optLong(item, "user_digged") == 1;
        v.collected = DouyinJson.optLong(item, "collect_stat") == 1;
        return v;
    }

    /** 按画质偏好计算档位优先级：0=省流量(540p) / 1=平衡(720p) / 2=清晰(1080p) */
    static int gearRank(String gearName) {
        boolean p540 = gearName.contains("_540_");
        boolean p720 = gearName.contains("_720_");
        boolean p1080 = gearName.contains("_1080_");
        if (DouyinApi.sQuality >= 2) return p1080 ? 3 : p720 ? 2 : p540 ? 1 : 0;
        if (DouyinApi.sQuality == 1) return p720 ? 3 : p540 ? 2 : 1;
        return p540 ? 3 : p720 ? 2 : 1;
    }

    /**
     * 优先选择手表解码友好的 H.264 非 DASH 档位，按画质偏好排序并在同档内取较低码率。
     * DASH 为音视频分轨流，单 URL 播放会导致无声，因此显式排除。
     */
    static String pickGearUrl(JsonObject video, String awemeId) {
        JsonArray gears = DouyinJson.arrOf(video, "bit_rate");
        if (gears == null || gears.size() == 0) return "";
        String bestUrl = "";
        int bestRank = 0;
        long bestBr = 0;
        String bestGear = "";
        for (JsonElement el : gears) {
            if (!el.isJsonObject()) continue;
            JsonObject g = el.getAsJsonObject();
            if (DouyinJson.optInt(g, "is_h265") != 0 || DouyinJson.optInt(g, "is_bytevc1") != 0) {
                continue;
            }
            JsonObject addr = DouyinJson.objOf(g, "play_addr");
            if (addr == null) continue;
            String url = urlFromAddr(addr, awemeId);
            if (url.isEmpty() || url.contains("/play/dash/")) continue;
            String gear = DouyinJson.optString(g, "gear_name");
            int rank = gearRank(gear);
            long br = DouyinJson.optLong(g, "bit_rate");
            if (bestUrl.isEmpty() || rank > bestRank || (rank == bestRank && br < bestBr)) {
                bestUrl = url;
                bestRank = rank;
                bestBr = br;
                bestGear = gear;
            }
        }
        if (bestUrl.isEmpty()) return "";
        AppLog.i("feed", "选档 " + awemeId + " → " + bestGear
                + " " + (bestBr / 1000) + "kbps（共 " + gears.size() + " 档候选）");
        return bestUrl;
    }

    /**
     * 优先使用 www.douyin.com 跳转式播放地址，缺失时按 uri 拼接官方播放端点。
     * 避免直接返回边缘直连 CDN 地址（易被防盗链 403 拒绝）。
     */
    static String urlFromAddr(JsonObject addr, String awemeId) {
        JsonArray list = DouyinJson.arrOf(addr, "url_list");
        if (list == null || list.size() == 0) return "";
        for (int i = 0; i < list.size(); i++) {
            String u = list.get(i).getAsString();
            if (u.startsWith("https://www.douyin.com/")) return u;
        }
        String uri = DouyinJson.optString(addr, "uri");
        if (!uri.isEmpty()) {
            return "https://www.douyin.com/aweme/v1/play/?video_id=" + uri
                    + "&ratio=1080p&line=0"
                    + (awemeId == null || awemeId.isEmpty() ? "" : "&item_id=" + awemeId);
        }
        return "";
    }

    static String firstUrl(JsonObject video, String key, String awemeId) {
        JsonObject addr = DouyinJson.objOf(video, key);
        return addr == null ? "" : urlFromAddr(addr, awemeId);
    }

    /**
     * 将服务端 has_more 与游标转换为不可变分页结果。
     * 当条目为空、游标无效或游标未前进时强制置 hasMore=false，防止无限翻页。
     */
    static <T> PageResult<T> pageFromResponse(JsonObject root, long requestCursor,
                                              List<T> items, String searchId,
                                              String... cursorKeys) {
        if (root == null) return new PageResult<>(items, PageResult.END, false, searchId);
        long next = DouyinJson.firstLong(root, cursorKeys);
        boolean more;
        if (root.has("has_more")) {
            more = DouyinJson.optInt(root, "has_more") == 1;
        } else {
            boolean hasCursorField = false;
            for (String key : cursorKeys) {
                if (root.has(key)) {
                    hasCursorField = true;
                    break;
                }
            }
            more = hasCursorField && next > 0 && next != requestCursor;
        }
        if (items == null || items.isEmpty() || next < 0 || next == requestCursor) {
            more = false;
        }
        return new PageResult<>(items, more ? next : PageResult.END, more, searchId);
    }

    static <T> PageResult<T> searchPage(JsonObject root, int requestOffset, int pageSize,
                                        List<T> items, String searchId) {
        boolean more = root != null && DouyinJson.optInt(root, "has_more") == 1
                && items != null && !items.isEmpty();
        long next = (long) requestOffset + pageSize;
        return new PageResult<>(items, more ? next : PageResult.END, more, searchId);
    }
}
