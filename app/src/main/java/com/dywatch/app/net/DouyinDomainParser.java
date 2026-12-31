package com.dywatch.app.net;

import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.feed.FeedVideo;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 抖音各垂直业务（关注、收藏夹、搜索、通知、直播、评论、用户资料）的纯 JSON 解析器。
 */
final class DouyinDomainParser {

    private DouyinDomainParser() {}

    static List<DouyinApi.UserSummary> parseFollowing(JsonObject root) {
        List<DouyinApi.UserSummary> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "followings");
        if (arr == null) arr = DouyinJson.arrOf(root, "following_list");
        if (arr == null) arr = DouyinJson.arrOf(root, "user_following_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            DouyinApi.UserSummary u = parseUserSummary(el.getAsJsonObject());
            if (!u.secUid.isEmpty()) out.add(u);
        }
        return out;
    }

    static DouyinApi.UserSummary parseUserSummary(JsonObject item) {
        DouyinApi.UserSummary u = new DouyinApi.UserSummary();
        u.uid = DouyinJson.optString(item, "uid");
        u.secUid = DouyinJson.optString(item, "sec_uid");
        u.nickname = DouyinJson.optString(item, "nickname");
        u.signature = DouyinJson.optString(item, "signature");
        u.followerCount = DouyinJson.optLong(item, "follower_count");
        u.awemeCount = DouyinJson.optLong(item, "aweme_count");
        u.avatarUrl = DouyinJson.imageUrl(item, "avatar_thumb");
        if (u.avatarUrl.isEmpty()) u.avatarUrl = DouyinJson.imageUrl(item, "avatar_medium");
        return u;
    }

    static List<DouyinApi.CollectionInfo> parseCollections(JsonObject root) {
        List<DouyinApi.CollectionInfo> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "collects_list");
        if (arr == null) arr = DouyinJson.arrOf(root, "collects");
        if (arr == null) arr = DouyinJson.arrOf(root, "collection_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            DouyinApi.CollectionInfo info = new DouyinApi.CollectionInfo();
            info.id = DouyinJson.firstString(o, "collects_id", "collection_id", "id");
            info.name = DouyinJson.firstString(o, "collects_name", "collection_name", "name");
            info.count = (int) DouyinJson.firstLong(o, "total", "aweme_count", "count");
            info.isPrivate = DouyinJson.optInt(o, "status") == 1
                    || DouyinJson.optInt(o, "is_private") == 1;
            if (!info.id.isEmpty()) out.add(info);
        }
        return out;
    }

    static List<FeedVideo> parseSearchVideos(JsonObject root) {
        List<FeedVideo> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray data = DouyinJson.arrOf(root, "data");
        if (data == null) return DouyinFeedParser.parseFeed(root.toString());
        for (JsonElement el : data) {
            if (!el.isJsonObject()) continue;
            JsonObject wrapper = el.getAsJsonObject();
            JsonObject item = DouyinJson.objOf(wrapper, "aweme_info");
            if (item == null && wrapper.has("aweme_id")) item = wrapper;
            if (item != null) {
                FeedVideo v = DouyinFeedParser.itemToVideo(item);
                if (v != null) out.add(v);
            }
        }
        return out;
    }

    static List<DouyinApi.UserSummary> parseSearchUsers(JsonObject root) {
        List<DouyinApi.UserSummary> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "user_list");
        if (arr == null) arr = DouyinJson.arrOf(root, "data");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            JsonObject u = DouyinJson.objOf(o, "user_info");
            if (u == null) u = DouyinJson.objOf(o, "user");
            if (u == null) u = o;
            DouyinApi.UserSummary user = parseUserSummary(u);
            if (!user.secUid.isEmpty()) out.add(user);
        }
        return out;
    }

    static List<DouyinApi.LiveRoom> parseLiveRooms(JsonObject root) {
        List<DouyinApi.LiveRoom> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "data");
        if (root.has("data") && root.get("data").isJsonObject()) {
            JsonObject container = root.getAsJsonObject("data");
            JsonArray nested = DouyinJson.arrOf(container, "data");
            if (nested != null) arr = nested;
        }
        if (arr != null) {
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject wrapper = el.getAsJsonObject();
                JsonArray nested = DouyinJson.arrOf(wrapper, "data");
                if (nested == null) continue;
                for (JsonElement child : nested) {
                    if (child.isJsonObject()) addLiveRoom(out, child.getAsJsonObject(), wrapper);
                }
            }
            if (!out.isEmpty()) return out;
        }
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject wrapper = el.getAsJsonObject();
            JsonElement lives = wrapper.get("lives");
            if (lives != null && lives.isJsonArray()) {
                for (JsonElement le : lives.getAsJsonArray()) {
                    if (le.isJsonObject()) addLiveRoom(out, le.getAsJsonObject(), wrapper);
                }
            } else if (lives != null && lives.isJsonObject()) {
                addLiveRoom(out, lives.getAsJsonObject(), wrapper);
            } else {
                addLiveRoom(out, wrapper, wrapper);
            }
        }
        return out;
    }

    private static void addLiveRoom(List<DouyinApi.LiveRoom> out, JsonObject item, JsonObject wrapper) {
        String webRid = DouyinJson.findStringRecursive(item, "web_rid", 0);
        if (webRid.isEmpty()) webRid = DouyinJson.findStringRecursive(item, "webRid", 0);
        if (webRid.isEmpty()) webRid = DouyinJson.firstString(wrapper, "web_rid");
        if (webRid.isEmpty()) return;
        JsonObject room = DouyinJson.findObjectRecursive(item, "web_rid", 0);
        if (room == null) room = item;
        DouyinApi.LiveRoom live = new DouyinApi.LiveRoom();
        live.webRid = webRid;
        live.title = DouyinJson.findStringRecursive(item, "title", 0);
        if (live.title.isEmpty()) live.title = DouyinJson.firstString(item, "desc");
        JsonObject owner = DouyinJson.objOf(item, "owner");
        if (owner == null) owner = DouyinJson.objOf(item, "author");
        if (owner == null) owner = DouyinJson.findObjectRecursive(item, "nickname", 0);
        if (owner != null) live.ownerName = DouyinJson.optString(owner, "nickname");
        live.coverUrl = DouyinJson.imageUrl(room, "cover");
        if (live.coverUrl.isEmpty()) live.coverUrl = DouyinJson.imageUrl(item, "cover");
        JsonObject stats = DouyinJson.objOf(room, "stats");
        if (stats != null) {
            live.viewerText = DouyinJson.firstString(stats, "user_count_str", "total_user_str");
        }
        out.add(live);
    }

    static List<DouyinApi.NoticeItem> parseNotices(JsonObject root, int group) {
        List<DouyinApi.NoticeItem> out = new ArrayList<>();
        JsonArray arr = DouyinJson.arrOf(root, "notice_list_v2");
        if (arr == null) arr = DouyinJson.arrOf(root, "notice_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            DouyinApi.NoticeItem item = new DouyinApi.NoticeItem();
            item.group = DouyinJson.optInt(o, "notice_group");
            if (item.group == 0) item.group = group;
            item.id = DouyinJson.firstString(o, "nid_str", "notice_id", "id", "cid");
            if (item.id.isEmpty() && DouyinJson.firstLong(o, "nid") > 0) {
                item.id = String.valueOf(DouyinJson.firstLong(o, "nid"));
            }
            item.time = DouyinJson.formatCommentTime(DouyinJson.firstLong(o, "create_time", "time"));
            item.awemeId = DouyinJson.firstString(o, "aweme_id", "item_id");
            JsonObject general = DouyinJson.objOf(o, "general_notice");
            if (general != null) {
                item.nickname = DouyinJson.firstString(general, "sender_name");
                item.text = DouyinJson.firstString(general, "content", "title");
            }
            JsonObject follow = DouyinJson.objOf(o, "follow");
            JsonObject user = DouyinJson.objOf(o, "user");
            if (user == null) user = DouyinJson.objOf(o, "from_user");
            if (user == null && follow != null) user = DouyinJson.objOf(follow, "from_user");
            if (user != null) {
                if (item.nickname.isEmpty()) item.nickname = DouyinJson.optString(user, "nickname");
                item.secUid = DouyinJson.optString(user, "sec_uid");
                item.imageUrl = DouyinJson.imageUrl(user, "avatar_thumb");
            }
            JsonObject commentWrap = DouyinJson.objOf(o, "comment");
            JsonObject comment = commentWrap == null ? null : DouyinJson.objOf(commentWrap, "comment");
            if (comment != null) {
                JsonObject cu = DouyinJson.objOf(comment, "user");
                if (cu != null) {
                    if (item.nickname.isEmpty()) item.nickname = DouyinJson.optString(cu, "nickname");
                    if (item.secUid.isEmpty()) item.secUid = DouyinJson.optString(cu, "sec_uid");
                    if (item.imageUrl.isEmpty()) item.imageUrl = DouyinJson.imageUrl(cu, "avatar_thumb");
                }
                if (item.text.isEmpty()) item.text = DouyinJson.optString(comment, "text");
            }
            JsonObject aweme = DouyinJson.objOf(o, "aweme");
            if (aweme == null && commentWrap != null) aweme = DouyinJson.objOf(commentWrap, "aweme");
            if (aweme == null) aweme = DouyinJson.objOf(o, "aweme_info");
            if (aweme != null) {
                if (item.awemeId.isEmpty()) item.awemeId = DouyinJson.optString(aweme, "aweme_id");
                if (item.imageUrl.isEmpty()) item.imageUrl = DouyinJson.imageUrl(aweme, "cover");
                if (item.text.isEmpty()) item.text = DouyinJson.optString(aweme, "desc");
            }
            if (item.text.isEmpty()) item.text = follow != null ? "关注了你" : noticeText(item.group);
            out.add(item);
        }
        return out;
    }

    static String noticeText(int group) {
        switch (group) {
            case 401: return "关注了你";
            case 601: return "提到了你";
            case 2: return "评论了你";
            case 3: return "赞了你";
            default: return "新互动";
        }
    }

    static List<DouyinApi.LiveStream> parseLiveStreams(JsonObject stream) {
        List<DouyinApi.LiveStream> out = new ArrayList<>();
        if (stream == null) return out;
        addUrlMap(out, DouyinJson.objOf(stream, "hls_pull_url_map"), true);
        addUrlMap(out, DouyinJson.objOf(stream, "flv_pull_url"), false);
        JsonObject sdk = DouyinJson.objOf(stream, "live_core_sdk_data");
        if (sdk != null) {
            JsonObject pull = DouyinJson.objOf(sdk, "pull_data");
            if (pull != null) {
                String nested = DouyinJson.optString(pull, "stream_data");
                if (!nested.isEmpty()) {
                    try {
                        collectNestedStreams(JsonParser.parseString(nested), out, 0);
                    } catch (Exception ignored) {}
                }
            }
        }
        return out;
    }

    private static void addUrlMap(List<DouyinApi.LiveStream> out, JsonObject map, boolean hls) {
        if (map == null) return;
        for (Map.Entry<String, JsonElement> entry : map.entrySet()) {
            if (!entry.getValue().isJsonPrimitive()) continue;
            String url = entry.getValue().getAsString();
            if (url.startsWith("http://")) url = "https://" + url.substring(7);
            if (!url.startsWith("https://")) continue;
            DouyinApi.LiveStream stream = new DouyinApi.LiveStream();
            stream.name = entry.getKey();
            stream.url = url;
            stream.hls = hls;
            out.add(stream);
        }
    }

    private static void collectNestedStreams(JsonElement el, List<DouyinApi.LiveStream> out, int depth) {
        if (el == null || depth > 7) return;
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("url") && o.get("url").isJsonPrimitive()) {
                String url = DouyinJson.optString(o, "url");
                if (url.startsWith("http://")) url = "https://" + url.substring(7);
                if (url.startsWith("https://") && (url.contains("m3u8") || url.contains("flv"))) {
                    DouyinApi.LiveStream stream = new DouyinApi.LiveStream();
                    stream.url = url;
                    stream.hls = url.contains("m3u8");
                    stream.name = DouyinJson.firstString(o, "quality_name", "name", "sdk_key");
                    stream.codec = DouyinJson.firstString(o, "v_codec", "codec");
                    out.add(stream);
                }
            }
            for (Map.Entry<String, JsonElement> entry : o.entrySet()) {
                collectNestedStreams(entry.getValue(), out, depth + 1);
            }
        } else if (el.isJsonArray()) {
            for (JsonElement child : el.getAsJsonArray()) {
                collectNestedStreams(child, out, depth + 1);
            }
        }
    }

    static Comment parseComment(JsonObject c) {
        if (c == null) return null;
        JsonObject u = DouyinJson.objOf(c, "user");
        String name = u == null ? "" : DouyinJson.optString(u, "nickname");
        Comment cm = new Comment(
                name,
                DouyinJson.optString(c, "text"),
                DouyinJson.formatCommentTime(DouyinJson.optLong(c, "create_time")),
                FeedVideo.formatCount(DouyinJson.optLong(c, "digg_count")));
        cm.cid = DouyinJson.optString(c, "cid");
        cm.replyCount = DouyinJson.optLong(c, "reply_comment_total");
        if (cm.replyCount == 0) cm.replyCount = DouyinJson.optLong(c, "reply_count");
        JsonArray preview = DouyinJson.arrOf(c, "reply_comment");
        if (preview != null) {
            for (JsonElement reply : preview) {
                if (reply.isJsonObject()) {
                    Comment item = parseComment(reply.getAsJsonObject());
                    if (item != null && !item.cid.isEmpty()) cm.previewReplies.add(item);
                }
            }
        }
        if (u != null) {
            cm.secUid = DouyinJson.optString(u, "sec_uid");
            cm.avatarUrl = pickFirstCompatibleUrl(u, "avatar_thumb", "avatar_medium");
        }
        JsonObject replyTo = DouyinJson.objOf(c, "reply_to_user");
        if (replyTo != null) cm.replyToName = DouyinJson.optString(replyTo, "nickname");
        JsonObject reply = DouyinJson.objOf(c, "reply_to_reply");
        if (reply != null) cm.replyToCid = DouyinJson.optString(reply, "cid");
        if (cm.replyToCid.isEmpty()) cm.replyToCid = DouyinJson.optString(c, "reply_to_reply_id");
        parseCommentMedia(c, cm);
        return cm;
    }

    /** 解析评论附带的图片列表（image_list）与表情贴纸（sticker），规避 HEIC 与异常 CDN 节点 */
    private static void parseCommentMedia(JsonObject c, Comment cm) {
        JsonArray imageList = DouyinJson.arrOf(c, "image_list");
        if (imageList != null) {
            for (JsonElement el : imageList) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject img = el.getAsJsonObject();
                String thumb = pickFirstCompatibleUrl(img,
                        "medium_url", "thumb_url", "crop_url", "origin_url", "download_url");
                String origin = pickFirstCompatibleUrl(img,
                        "origin_url", "download_url", "medium_url", "thumb_url", "crop_url");
                if (thumb.isEmpty()) thumb = origin;
                if (origin.isEmpty()) origin = thumb;
                if (!thumb.isEmpty() && !cm.imageUrls.contains(thumb)) {
                    cm.imageUrls.add(thumb);
                    cm.originImageUrls.add(origin);
                }
            }
        }
        JsonObject sticker = DouyinJson.objOf(c, "sticker");
        if (sticker != null) {
            String staticUrl = pickCompatibleImageUrl(DouyinJson.objOf(sticker, "static_url"));
            String animateUrl = pickCompatibleImageUrl(DouyinJson.objOf(sticker, "animate_url"));
            String thumb = !staticUrl.isEmpty() ? staticUrl : animateUrl;
            String origin = (!animateUrl.isEmpty() && hasGifExtension(animateUrl))
                    ? animateUrl : (!staticUrl.isEmpty() ? staticUrl : animateUrl);
            if (!thumb.isEmpty()) {
                cm.hasSticker = true;
                if (!cm.imageUrls.contains(thumb)) {
                    cm.imageUrls.add(thumb);
                    cm.originImageUrls.add(origin.isEmpty() ? thumb : origin);
                }
            }
        }
    }

    private static String pickFirstCompatibleUrl(JsonObject holder, String... keys) {
        if (holder == null) return "";
        for (String key : keys) {
            String u = pickCompatibleImageUrl(DouyinJson.objOf(holder, key));
            if (!u.isEmpty()) return u;
        }
        return "";
    }

    /**
     * 从 url_list 中挑选兼容性最高的图片地址：
     * 优先选择常见标准 CDN 节点（非 -ex- 边缘节点）上的 JPEG/PNG/WEBP/GIF，
     * 尽量避开老版 Android 5.x 无法硬解的 HEIC/AVIF。
     */
    static String pickCompatibleImageUrl(JsonObject urlObj) {
        if (urlObj == null) return "";
        return pickCompatibleImageUrlFromArray(DouyinJson.arrOf(urlObj, "url_list"));
    }

    static String pickCompatibleImageUrlFromArray(JsonArray list) {
        if (list == null || list.size() == 0) return "";
        String best = "";
        int bestScore = -1;
        for (int i = 0; i < list.size(); i++) {
            JsonElement el = list.get(i);
            if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) continue;
            String raw;
            try {
                raw = el.getAsString();
            } catch (Exception ignored) {
                continue;
            }
            if (raw == null) continue;
            String u = raw.trim();
            if (u.startsWith("http://")) u = "https://" + u.substring(7);
            if (!u.startsWith("https://")) continue;
            int score = scoreImageUrl(u);
            if (score > bestScore) {
                bestScore = score;
                best = u;
            }
        }
        return best;
    }

    private static int scoreImageUrl(String url) {
        int q = url.indexOf('?');
        String path = (q >= 0 ? url.substring(0, q) : url).toLowerCase(java.util.Locale.US);
        int schemeEnd = url.indexOf("://");
        int hostStart = schemeEnd >= 0 ? schemeEnd + 3 : 0;
        int hostEnd = url.indexOf('/', hostStart);
        String host = (hostEnd >= 0 ? url.substring(hostStart, hostEnd) : url.substring(hostStart))
                .toLowerCase(java.util.Locale.US);
        boolean exHost = host.contains("-ex-");
        boolean unsupported = path.endsWith(".heic") || path.endsWith(".heif") || path.endsWith(".avif");
        boolean compatExt = path.endsWith(".jpeg") || path.endsWith(".jpg")
                || path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".gif");
        if (compatExt && !exHost) return 4;
        if (compatExt) return 3;
        if (!unsupported && !exHost) return 2;
        if (!unsupported) return 1;
        return 0;
    }

    private static boolean hasGifExtension(String url) {
        if (url == null) return false;
        int q = url.indexOf('?');
        String path = (q >= 0 ? url.substring(0, q) : url).toLowerCase(java.util.Locale.US);
        return path.endsWith(".gif");
    }

    static DouyinApi.ReplyPage parseCommentReplyPage(String rawJson) throws java.io.IOException {
        String trimmed = rawJson == null ? "" : rawJson.trim();
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
            throw new java.io.IOException("评论回复响应非 JSON");
        }
        JsonElement el;
        try {
            el = JsonParser.parseString(trimmed);
        } catch (Exception e) {
            throw new java.io.IOException("评论回复 JSON 解析失败", e);
        }
        if (el == null || !el.isJsonObject()) {
            throw new java.io.IOException("评论回复响应格式无效");
        }
        JsonObject root = el.getAsJsonObject();
        int code = DouyinJson.optInt(root, "status_code");
        if (code != 0) {
            throw new java.io.IOException("评论回复 status=" + code);
        }
        boolean hasMore = DouyinJson.optInt(root, "has_more") == 1;
        long cursor = DouyinJson.optLong(root, "cursor");
        List<Comment> out = new ArrayList<>();
        JsonArray arr = DouyinJson.arrOf(root, "comments");
        if (arr != null) {
            for (JsonElement item : arr) {
                if (item != null && item.isJsonObject()) {
                    Comment cm = parseComment(item.getAsJsonObject());
                    if (cm != null) out.add(cm);
                }
            }
        }
        return new DouyinApi.ReplyPage(out, hasMore, cursor);
    }

    static DouyinApi.UserInfo parseUserInfo(JsonObject u) {
        DouyinApi.UserInfo info = new DouyinApi.UserInfo();
        info.nickname = DouyinJson.optString(u, "nickname");
        info.signature = DouyinJson.optString(u, "signature");
        info.followerCount = DouyinJson.optLong(u, "follower_count");
        info.totalFavorited = DouyinJson.optLong(u, "total_favorited");
        info.awemeCount = DouyinJson.optLong(u, "aweme_count");
        info.avatarUrl = DouyinJson.imageUrl(u, "avatar_thumb");
        return info;
    }

    /** 解析关注动态流（兼容 data[].aweme 与 aweme_list[] 两种结构） */
    static List<FeedVideo> parseFollowFeed(JsonObject root) {
        List<FeedVideo> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray data = DouyinJson.arrOf(root, "data");
        if (data != null) {
            for (JsonElement el : data) {
                if (!el.isJsonObject()) continue;
                JsonObject wrapper = el.getAsJsonObject();
                JsonObject item = DouyinJson.objOf(wrapper, "aweme");
                if (item == null && wrapper.has("aweme_id")) item = wrapper;
                if (item != null) {
                    FeedVideo v = DouyinFeedParser.itemToVideo(item);
                    if (v != null) out.add(v);
                }
            }
            if (!out.isEmpty()) return out;
        }
        return DouyinFeedParser.parseFeed(root.toString());
    }

    /** 解析抖音实时热搜榜（截取前 15 条精简热词） */
    static List<DouyinApi.HotSearchItem> parseHotSearch(JsonObject root) {
        List<DouyinApi.HotSearchItem> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = null;
        JsonObject data = DouyinJson.objOf(root, "data");
        if (data != null) arr = DouyinJson.arrOf(data, "word_list");
        if (arr == null) arr = DouyinJson.arrOf(root, "word_list");
        if (arr == null) return out;
        int rank = 0;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            String word = DouyinJson.optString(o, "word").trim();
            if (word.isEmpty()) continue;
            rank++;
            DouyinApi.HotSearchItem item = new DouyinApi.HotSearchItem();
            item.word = word;
            item.hotValue = DouyinJson.optLong(o, "hot_value");
            item.label = DouyinJson.optInt(o, "label");
            item.position = rank;
            out.add(item);
            if (out.size() >= 15) break;
        }
        return out;
    }

    /** 解析搜索输入联想词（最多返回 5 条去重词条） */
    static List<String> parseSearchSuggest(JsonObject root) {
        List<String> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "sug_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            String content = DouyinJson.optString(el.getAsJsonObject(), "content").trim();
            if (!content.isEmpty() && !out.contains(content)) {
                out.add(content);
                if (out.size() >= 5) break;
            }
        }
        return out;
    }

    /** 解析作者主页合集列表 */
    static List<DouyinApi.MixInfo> parseMixList(JsonObject root) {
        List<DouyinApi.MixInfo> out = new ArrayList<>();
        if (root == null) return out;
        JsonArray arr = DouyinJson.arrOf(root, "mix_infos");
        if (arr == null) arr = DouyinJson.arrOf(root, "mix_list");
        if (arr == null) return out;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            DouyinApi.MixInfo info = new DouyinApi.MixInfo();
            info.mixId = DouyinJson.firstString(o, "mix_id", "id");
            info.mixName = DouyinJson.firstString(o, "mix_name", "name");
            info.desc = DouyinJson.optString(o, "desc");
            info.coverUrl = pickCompatibleImageUrl(DouyinJson.objOf(o, "cover_url"));
            JsonObject statis = DouyinJson.objOf(o, "statis");
            if (statis != null) {
                info.episodeCount = (int) DouyinJson.firstLong(statis,
                        "updated_to_episode", "has_updated_episode", "current_episode");
                info.playCount = DouyinJson.firstLong(statis, "play_vv", "collect_vv");
            }
            if (!info.mixId.isEmpty() && !info.mixName.isEmpty()) out.add(info);
        }
        return out;
    }
}
