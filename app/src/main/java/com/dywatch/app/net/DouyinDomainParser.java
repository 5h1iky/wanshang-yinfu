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
            cm.avatarUrl = DouyinJson.imageUrl(u, "avatar_thumb");
        }
        JsonObject replyTo = DouyinJson.objOf(c, "reply_to_user");
        if (replyTo != null) cm.replyToName = DouyinJson.optString(replyTo, "nickname");
        JsonObject reply = DouyinJson.objOf(c, "reply_to_reply");
        if (reply != null) cm.replyToCid = DouyinJson.optString(reply, "cid");
        if (cm.replyToCid.isEmpty()) cm.replyToCid = DouyinJson.optString(c, "reply_to_reply_id");
        return cm;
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
}
