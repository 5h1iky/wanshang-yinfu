package com.dywatch.app.net;

import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.sign.Signer;
import com.dywatch.app.util.AppLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 抖音 Web 只读接口统一门面。
 *
 * 传输与签名由 {@link DouyinTransport} 承担，JSON 解析由 {@link DouyinFeedParser}
 * 与 {@link DouyinDomainParser} 承担；本类仅编排各只读端点与对外数据模型。
 */
public final class DouyinApi {

    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36";

    /** 画质偏好（由设置页写入）：0=省流量(540p) 1=平衡(720p) 2=清晰(1080p) */
    public static volatile int sQuality = 0;

    /** 直播流播放请求头 */
    public static Map<String, String> livePlayHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA);
        h.put("Referer", "https://live.douyin.com/");
        h.put("Accept", "*/*");
        return h;
    }

    /** 点播视频拉流请求头（CDN 校验 Referer） */
    public static Map<String, String> playHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA);
        h.put("Referer", "https://www.douyin.com/");
        return h;
    }

    /** 本人身份标识（仅供关注/收藏等接口传参，不写入日志） */
    public static class SelfIdentity {
        public String uid = "";
        public String secUid = "";
    }

    /** 用户摘要（关注列表与用户搜索结果） */
    public static class UserSummary {
        public String uid = "", secUid = "", nickname = "", signature = "", avatarUrl = "";
        public long followerCount, awemeCount;
    }

    /** 收藏夹目录项 */
    public static class CollectionInfo implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public String id = "", name = "";
        public int count;
        public boolean isPrivate;
    }

    /** 直播间摘要 */
    public static class LiveRoom implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public String webRid = "", title = "", ownerName = "", coverUrl = "", viewerText = "";
    }

    /** 互动通知项 */
    public static class NoticeItem {
        public String id = "", nickname = "", text = "", time = "", awemeId = "", secUid = "";
        public int group;
        public String imageUrl = "";
    }

    /** 直播播放流线路 */
    public static class LiveStream {
        public String name = "", url = "", codec = "";
        public boolean hls = true;
    }

    /** 作者主页头部资料 */
    public static class UserInfo {
        public String nickname = "";
        public String signature = "";
        public String avatarUrl = "";
        public long followerCount;
        public long totalFavorited;
        public long awemeCount;
    }

    private final DouyinTransport mTransport;
    private int mRefreshIndex = 0;

    public volatile boolean lastFollowingHasMore;
    public volatile long lastFollowingCursor;
    public volatile boolean lastPostsHasMore;
    public volatile long lastPostsCursor = -1;
    public boolean lastCommentHasMore;
    public long lastCommentCursor;

    public DouyinApi(Signer signer) {
        mTransport = new DouyinTransport(signer);
    }

    public void setRefreshIndex(int idx) {
        mRefreshIndex = idx;
    }

    public int getRefreshIndex() {
        return mRefreshIndex;
    }

    /** 注入登录会话 Cookie（格式为 "k1=v1; k2=v2"） */
    public void setSessionCookie(String cookieHeader) {
        mTransport.setSessionCookie(cookieHeader);
    }

    /** 预热获取设备 ttwid Cookie */
    public void ensureTtwid() throws IOException {
        mTransport.ensureTtwid();
    }

    // ---- 视频流与作品 ----

    /** 拉取推荐视频流，每次调用自动递增 refresh_index 翻页 */
    public List<FeedVideo> fetchFeed(int count) throws IOException {
        mTransport.ensureTtwid();
        mRefreshIndex++;
        String query = buildFeedQuery(count, mRefreshIndex, mTransport.signer());
        String body = mTransport.getRaw(
                "https://www.douyin.com/aweme/v1/web/tab/feed/?" + query,
                "https://www.douyin.com/",
                Collections.<String, String>emptyMap());
        List<FeedVideo> list = parseFeed(body);
        if (list.isEmpty()) {
            throw new IOException("feed 为空，status=" + body.substring(0, Math.min(120, body.length())));
        }
        return list;
    }

    /** 按 aweme_id 获取单条作品详情与最新可播地址 */
    public FeedVideo fetchDetail(String awemeId) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("aweme_id", awemeId == null ? "" : awemeId);
        SecSdkWebSigner.Result signed = SecSdkWebSigner.sign(
                mTransport.joinAndSign(p), mTransport.fullCookie());
        String body = mTransport.getRaw(
                "https://www.douyin.com/aweme/v1/web/aweme/detail/?" + signed.query,
                "https://www.douyin.com/",
                signed.headers);
        JsonElement rootEl = JsonParser.parseString(body);
        if (!rootEl.isJsonObject()) throw new IOException("detail 非 JSON");
        JsonObject root = rootEl.getAsJsonObject();
        int code = DouyinJson.optInt(root, "status_code");
        if (code != 0) throw new IOException("detail status=" + code);
        JsonObject item = DouyinJson.objOf(root, "aweme_detail");
        if (item == null) throw new IOException("detail 无 aweme_detail");
        return DouyinFeedParser.itemToVideo(item);
    }

    /** 拉取本人的「喜欢」作品列表；被风控拦截时自动以本地 webSign 重试一次 */
    public PageResult<FeedVideo> fetchFavorite(String secUid, long cursor) throws IOException {
        mTransport.ensureTtwid();
        String query = buildFavoriteQuery(secUid, cursor);
        String referer = "https://www.douyin.com/user/"
                + (secUid == null ? "" : secUid) + "?showTab=like";
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/aweme/favorite/", query, referer, "喜欢列表");
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        List<FeedVideo> list = parseFeed(body);
        if (list.isEmpty()) {
            int code = DouyinJson.optInt(root, "status_code");
            if (code != 0) {
                AppLog.i("api", "favorite status=" + code);
                throw new IOException("喜欢列表暂时不可用（status=" + code + "），稍后再试");
            }
        }
        return DouyinFeedParser.pageFromResponse(root, cursor, list, "", "max_cursor", "cursor");
    }

    /** 拉取作者主页作品列表；被风控拦截时自动以本地 webSign 重试一次 */
    public List<FeedVideo> fetchUserPosts(String secUid, long cursor) throws IOException {
        mTransport.ensureTtwid();
        String query = buildUserPostsQuery(secUid, cursor);
        String referer = "https://www.douyin.com/user/" + (secUid == null ? "" : secUid);
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/aweme/post/", query, referer, "作品列表");
        List<FeedVideo> list = parseFeed(body);
        JsonElement rootEl = JsonParser.parseString(body);
        if (rootEl.isJsonObject()) {
            JsonObject root = rootEl.getAsJsonObject();
            boolean hasMore = DouyinJson.optInt(root, "has_more") == 1;
            long next = DouyinJson.optLong(root, "max_cursor");
            lastPostsHasMore = hasMore;
            lastPostsCursor = hasMore ? next : -1;
            if (list.isEmpty()) {
                int code = DouyinJson.optInt(root, "status_code");
                if (code != 0) throw new IOException("作品列表 status=" + code);
            }
        } else {
            lastPostsHasMore = false;
            lastPostsCursor = -1;
        }
        return list;
    }

    private String fetchWithWebSignFallback(String url, String query, String referer, String label)
            throws IOException {
        String body;
        try {
            body = mTransport.getRawWithWebSign(url, query, referer, label, false);
        } catch (IOException first) {
            body = "";
        }
        if (body.trim().isEmpty() || !body.trim().startsWith("{")) {
            AppLog.i("api", label + "首次响应非 JSON，尝试 webSign 重试");
            body = mTransport.getRawWithWebSign(url, query, referer, label, true);
        }
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.isEmpty()) throw new IOException(label + "暂时没有返回内容，请稍后再试");
        if (!trimmed.startsWith("{")) throw new IOException(label + "暂时被接口拦截，请稍后再试");
        return trimmed;
    }

    // ---- 用户、关注与收藏 ----

    public SelfIdentity fetchSelfIdentity() throws IOException {
        String q = mTransport.joinAndSign(DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME));
        JsonObject root = mTransport.getJson("/aweme/v1/web/user/profile/self/", q,
                "https://www.douyin.com/", "本人信息");
        JsonObject user = DouyinJson.objOf(root, "user");
        if (user == null) throw new IOException("登录状态已失效，请重新扫码登录");
        SelfIdentity identity = new SelfIdentity();
        identity.uid = DouyinJson.optString(user, "uid");
        identity.secUid = DouyinJson.optString(user, "sec_uid");
        if (identity.secUid.isEmpty()) throw new IOException("无法读取当前账号，请重新登录");
        return identity;
    }

    public String fetchSelfSecUid() throws IOException {
        return fetchSelfIdentity().secUid;
    }

    public UserInfo fetchUserInfo(String secUid) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("sec_user_id", secUid == null ? "" : secUid);
        p.put("publish_video_strategy_type", "2");
        p.put("source", "channel_pc_web");
        p.put("personal_center_strategy", "1");
        p.put("profile_other_record_enable", "1");
        p.put("land_to", "1");
        String body = mTransport.getRaw(
                "https://www.douyin.com/aweme/v1/web/user/profile/other/?"
                        + mTransport.joinAndSign(p),
                "https://www.douyin.com/user/" + (secUid == null ? "" : secUid),
                Collections.<String, String>emptyMap());
        JsonElement el = JsonParser.parseString(body);
        if (!el.isJsonObject()) throw new IOException("profile/other 非 JSON");
        JsonObject u = DouyinJson.objOf(el.getAsJsonObject(), "user");
        if (u == null) throw new IOException("profile/other 无 user");
        return DouyinDomainParser.parseUserInfo(u);
    }

    public List<UserSummary> fetchFollowing(long maxTime) throws IOException {
        SelfIdentity self = fetchSelfIdentity();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("user_id", self.uid);
        p.put("sec_user_id", self.secUid);
        p.put("offset", "0");
        p.put("min_time", "0");
        p.put("max_time", String.valueOf(maxTime > 0 ? maxTime : System.currentTimeMillis() / 1000));
        p.put("count", "20");
        p.put("source_type", maxTime > 0 ? "1" : "2");
        p.put("gps_access", "0");
        p.put("address_book_access", "0");
        p.put("is_top", "1");
        p.put("webcast_sdk_version", DouyinTransport.VER_COMMON_CODE);
        p.put("webcast_version_code", DouyinTransport.VER_COMMON_CODE);
        JsonObject root = mTransport.getJson("/aweme/v1/web/user/following/list/",
                mTransport.joinAndSign(p), "https://www.douyin.com/user/" + self.secUid, "关注列表");
        lastFollowingHasMore = DouyinJson.optInt(root, "has_more") == 1;
        long next = DouyinJson.optLong(root, "min_time");
        lastFollowingCursor = lastFollowingHasMore && next > 0 ? next : -1;
        return DouyinDomainParser.parseFollowing(root);
    }

    public PageResult<CollectionInfo> fetchCollections(long cursor) throws IOException {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("cursor", String.valueOf(cursor));
        p.put("count", "20");
        SecSdkWebSigner.Result signed = SecSdkWebSigner.sign(
                mTransport.joinAndSign(p), mTransport.fullCookie());
        JsonObject root = mTransport.getJson("/aweme/v1/web/collects/list/", signed.query,
                "https://www.douyin.com/?recommend=1", "收藏夹", signed.headers);
        return DouyinFeedParser.pageFromResponse(root, cursor,
                DouyinDomainParser.parseCollections(root), "", "cursor", "max_cursor");
    }

    public PageResult<FeedVideo> fetchCollectionVideos(String collectionId, long cursor)
            throws IOException {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("collects_id", collectionId == null ? "" : collectionId);
        p.put("cursor", String.valueOf(cursor));
        p.put("count", "18");
        SecSdkWebSigner.Result signed = SecSdkWebSigner.sign(
                mTransport.joinAndSign(p), mTransport.fullCookie());
        JsonObject root = mTransport.getJson("/aweme/v1/web/collects/video/list/", signed.query,
                "https://www.douyin.com/", "收藏作品", signed.headers);
        return DouyinFeedParser.pageFromResponse(root, cursor, parseFeed(root.toString()), "",
                "cursor", "max_cursor");
    }

    /** 全部收藏接口为只读 POST 查询（参数在 query 中，空请求体） */
    public PageResult<FeedVideo> fetchAllCollectionVideos(long cursor) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("publish_video_strategy_type", "2");
        p.put("count", "18");
        p.put("cursor", String.valueOf(cursor));
        SecSdkWebSigner.Result signed = SecSdkWebSigner.sign(
                mTransport.joinAndSign(p), mTransport.fullCookie());
        String body = mTransport.postEmpty(
                "https://www.douyin.com/aweme/v1/web/aweme/listcollection/?" + signed.query,
                "https://www.douyin.com/",
                signed.headers,
                "全部收藏").trim();
        if (!body.startsWith("{")) throw new IOException("全部收藏暂时被接口拦截，请稍后再试");
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        if (DouyinJson.optInt(root, "status_code") != 0) {
            throw new IOException("全部收藏暂时不可用，请稍后重试");
        }
        return DouyinFeedParser.pageFromResponse(root, cursor, parseFeed(body), "",
                "cursor", "max_cursor");
    }

    // ---- 搜索、通知、直播与评论 ----

    public PageResult<FeedVideo> searchVideos(String keyword, int offset, String searchId)
            throws IOException {
        Map<String, String> p = DouyinTransport.baseDeviceParams("190600", "19.6.0");
        p.put("search_channel", "aweme_general");
        p.put("enable_history", "1");
        p.put("filter_selected", "{\"sort_type\":\"0\",\"publish_time\":\"0\",\"filter_duration\":\"\",\"search_range\":\"\",\"content_type\":\"\"}");
        p.put("keyword", keyword == null ? "" : keyword);
        p.put("search_source", "tab_search");
        p.put("query_correct_type", "1");
        p.put("is_filter_search", "0");
        p.put("from_group_id", "");
        p.put("disable_rs", "0");
        p.put("offset", String.valueOf(Math.max(0, offset)));
        p.put("count", "15");
        p.put("need_filter_settings", offset > 0 ? "0" : "1");
        p.put("list_type", "single");
        p.put("pc_search_top_1_params", "{\"enable_ai_search_top_1\":1}");
        p.put("search_id", searchId == null ? "" : searchId);
        JsonObject root = mTransport.getJson("/aweme/v1/web/general/search/single/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/search/" + DouyinTransport.urlEncode(keyword) + "?type=general",
                "视频搜索");
        String nextSearchId = DouyinJson.optString(root, "search_id");
        JsonObject log = DouyinJson.objOf(root, "log_pb");
        if (nextSearchId.isEmpty() && log != null) nextSearchId = DouyinJson.optString(log, "impr_id");
        return DouyinFeedParser.searchPage(root, offset, 15,
                DouyinDomainParser.parseSearchVideos(root), nextSearchId);
    }

    public PageResult<UserSummary> searchUsers(String keyword, int offset) throws IOException {
        Map<String, String> p = searchParams(keyword, "aweme_user_web", offset, 15);
        JsonObject root = mTransport.getJson("/aweme/v1/web/discover/search/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/search/" + DouyinTransport.urlEncode(keyword) + "?type=user",
                "用户搜索");
        return DouyinFeedParser.searchPage(root, offset, 15,
                DouyinDomainParser.parseSearchUsers(root), DouyinJson.optString(root, "search_id"));
    }

    public PageResult<LiveRoom> searchLive(String keyword, int offset) throws IOException {
        Map<String, String> p = searchParams(keyword, "aweme_live", offset, 15);
        JsonObject root = mTransport.getJson("/aweme/v1/web/live/search/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/search/" + DouyinTransport.urlEncode(keyword) + "?type=live",
                "直播搜索");
        String searchId = DouyinJson.optString(root, "search_id");
        if (searchId.isEmpty()) searchId = DouyinJson.firstString(root, "log_id", "rid");
        return DouyinFeedParser.searchPage(root, offset, 15,
                DouyinDomainParser.parseLiveRooms(root), searchId);
    }

    private Map<String, String> searchParams(String keyword, String channel, int offset, int count) {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("search_channel", channel);
        p.put("keyword", keyword == null ? "" : keyword);
        p.put("search_source", "normal_search");
        p.put("query_correct_type", "1");
        p.put("is_filter_search", "0");
        p.put("from_group_id", "");
        p.put("disable_rs", "0");
        p.put("offset", String.valueOf(offset));
        p.put("count", String.valueOf(count));
        p.put("need_filter_settings", offset > 0 ? "0" : "1");
        p.put("list_type", "single");
        p.put("pc_search_top_1_params", "{\"enable_ai_search_top_1\":1}");
        return p;
    }

    /** 拉取互动通知（不传 is_mark_read，避免产生已读副作用） */
    public PageResult<NoticeItem> fetchNotices(int group, long maxTime) throws IOException {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("is_new_notice", "1");
        p.put("notice_group", String.valueOf(group));
        p.put("count", "20");
        p.put("min_time", "0");
        p.put("max_time", String.valueOf(maxTime));
        JsonObject root = mTransport.getJson("/aweme/v1/web/notice/", mTransport.joinAndSign(p),
                "https://www.douyin.com/?recommend=1", "互动通知");
        return DouyinFeedParser.pageFromResponse(root, maxTime,
                DouyinDomainParser.parseNotices(root, group), "", "max_time", "cursor");
    }

    /** 根据公开 web_rid 获取直播间 HLS / FLV 播放线路 */
    public List<LiveStream> enterLive(String webRid) throws IOException {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("aid", "6383");
        p.put("app_name", "douyin_web");
        p.put("live_id", "1");
        p.put("device_platform", "web");
        p.put("language", "zh-CN");
        p.put("enter_from", "link_share");
        p.put("cookie_enabled", "true");
        p.put("screen_width", "2560");
        p.put("screen_height", "1440");
        p.put("browser_language", "zh-CN");
        p.put("browser_platform", "Win32");
        p.put("browser_name", "Chrome");
        p.put("browser_version", "135.0.0.0");
        p.put("os_name", "Windows");
        p.put("os_version", "10");
        p.put("web_rid", webRid == null ? "" : webRid);
        JsonObject root = mTransport.getJson("/webcast/room/web/enter/", mTransport.joinAndSign(p),
                "https://live.douyin.com/" + webRid, "直播间");
        JsonObject data = DouyinJson.objOf(root, "data");
        if (data == null) throw new IOException("直播间暂时无法进入，请稍后重试");
        JsonArray rooms = DouyinJson.arrOf(data, "data");
        if (rooms == null || rooms.size() == 0 || !rooms.get(0).isJsonObject()) {
            throw new IOException("直播已结束或房间不存在");
        }
        JsonObject room = rooms.get(0).getAsJsonObject();
        JsonObject stream = DouyinJson.objOf(room, "stream_url");
        if (stream == null) stream = DouyinJson.objOf(DouyinJson.objOf(room, "room"), "stream_url");
        List<LiveStream> out = DouyinDomainParser.parseLiveStreams(stream);
        if (out.isEmpty()) throw new IOException("直播间没有可播放的 HLS/FLV 地址");
        return out;
    }

    /** 拉取一级评论列表 */
    public List<Comment> fetchComments(String awemeId, long cursor, int count) throws IOException {
        mTransport.ensureTtwid();
        String base = "aweme_id=" + awemeId + "&cursor=" + cursor + "&count=" + count;
        String url = "https://www-hj.douyin.com/aweme/v1/web/comment/list/?" + base
                + "&a_bogus=" + DouyinTransport.urlEncode(mTransport.signer().makeABogus(base));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Origin", "https://www.douyin.com");
        String body = mTransport.getRaw(url, "https://www.douyin.com/", headers);
        JsonElement el = JsonParser.parseString(body);
        if (!el.isJsonObject()) throw new IOException("评论接口非 JSON");
        JsonObject o = el.getAsJsonObject();
        int code = DouyinJson.optInt(o, "status_code");
        if (code != 0) throw new IOException("评论列表 status=" + code);
        lastCommentHasMore = DouyinJson.optInt(o, "has_more") == 1;
        lastCommentCursor = DouyinJson.optLong(o, "cursor");
        List<Comment> out = new ArrayList<>();
        JsonArray arr = DouyinJson.arrOf(o, "comments");
        if (arr != null) {
            for (JsonElement ce : arr) {
                if (ce.isJsonObject()) {
                    Comment cm = DouyinDomainParser.parseComment(ce.getAsJsonObject());
                    if (cm != null) out.add(cm);
                }
            }
        }
        return out;
    }

    /** 拉取指定一级评论的回复列表 */
    public List<Comment> fetchCommentReplies(String awemeId, String commentId, long cursor, int count)
            throws IOException {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("item_id", awemeId == null ? "" : awemeId);
        p.put("comment_id", commentId == null ? "" : commentId);
        p.put("cut_version", "1");
        p.put("cursor", String.valueOf(cursor));
        p.put("count", String.valueOf(count));
        p.put("item_type", "0");
        String verifyFp = mTransport.cookieValue("s_v_web_id");
        String webid = mTransport.cookieValue("webid");
        String uifid = mTransport.cookieValueAny("uifid", "uifid_temp", "uifidtemp", "UIFID", "UIFID_TEMP");
        if (!webid.isEmpty()) p.put("webid", webid);
        if (!uifid.isEmpty()) p.put("uifid", uifid);
        if (!verifyFp.isEmpty()) {
            p.put("verifyFp", verifyFp);
            p.put("fp", verifyFp);
        }
        String msToken = mTransport.cookieValue("msToken");
        if (!msToken.isEmpty()) p.put("msToken", msToken);
        String baseQuery = DouyinTransport.joinQuery(p);
        String query = baseQuery + "&a_bogus="
                + DouyinTransport.urlEncode(mTransport.signer().makeABogusWithMagic(baseQuery, 8));
        Map<String, String> extra = new LinkedHashMap<>();
        if (!uifid.isEmpty()) extra.put("uifid", uifid);
        JsonObject root = mTransport.getJson("/aweme/v1/web/comment/list/reply/", query,
                "https://www.douyin.com/video/" + awemeId, "评论回复", extra);
        lastCommentHasMore = DouyinJson.optInt(root, "has_more") == 1;
        lastCommentCursor = DouyinJson.optLong(root, "cursor");
        List<Comment> out = new ArrayList<>();
        JsonArray arr = DouyinJson.arrOf(root, "comments");
        if (arr != null) {
            for (JsonElement el : arr) {
                if (el.isJsonObject()) {
                    Comment cm = DouyinDomainParser.parseComment(el.getAsJsonObject());
                    if (cm != null) out.add(cm);
                }
            }
        }
        return out;
    }

    // ---- Query 构建与静态工具转发（供纯函数单元测试调用） ----

    String buildFavoriteQuery(String secUid, long cursor) {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("sec_user_id", secUid == null ? "" : secUid);
        p.put("max_cursor", String.valueOf(cursor));
        p.put("min_cursor", "0");
        p.put("whale_cut_token", "");
        p.put("cut_version", "1");
        p.put("count", "18");
        p.put("publish_video_strategy_type", "2");
        return mTransport.joinAndSign(p);
    }

    String buildUserPostsQuery(String secUid, long cursor) {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_POST_CODE, DouyinTransport.VER_POST_NAME);
        p.put("sec_user_id", secUid == null ? "" : secUid);
        p.put("max_cursor", String.valueOf(cursor));
        p.put("locate_query", "false");
        p.put("show_live_replay_strategy", "1");
        p.put("need_time_list", "1");
        p.put("time_list_query", "0");
        p.put("whale_cut_token", "");
        p.put("cut_version", "1");
        p.put("count", "18");
        p.put("publish_video_strategy_type", "2");
        p.put("from_user_page", "1");
        return mTransport.joinAndSign(p);
    }

    public static String buildFeedQuery(int count, Signer signer) {
        return buildFeedQuery(count, 1, signer);
    }

    public static String buildFeedQuery(int count, int refreshIndex, Signer signer) {
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("round_trip_time", "500");
        p.put("count", String.valueOf(count));
        p.put("refresh_index", String.valueOf(refreshIndex));
        p.put("tag_id", "");
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (q.length() > 0) q.append('&');
            q.append(e.getKey()).append('=').append(e.getValue());
        }
        String ab = signer.makeABogus(q.toString());
        return q + "&a_bogus=" + DouyinTransport.urlEncode(ab);
    }

    public static List<FeedVideo> parseFeed(String json) {
        return DouyinFeedParser.parseFeed(json);
    }

    public static String friendlyMessage(Throwable t) {
        return DouyinTransport.friendlyMessage(t);
    }

    static String pickGearUrl(JsonObject video, String awemeId) {
        return DouyinFeedParser.pickGearUrl(video, awemeId);
    }

    static String imageUrl(JsonObject holder, String key) {
        return DouyinJson.imageUrl(holder, key);
    }

    static String formatCommentTime(long epochSec) {
        return DouyinJson.formatCommentTime(epochSec);
    }

    static String favoriteFailureMessage(int httpCode, String body) {
        return DouyinTransport.favoriteFailureMessage(httpCode, body);
    }

    static boolean hasChinese(String s) {
        return DouyinTransport.hasChinese(s);
    }

    static String headOf(String s, int n) {
        return DouyinTransport.headOf(s, n);
    }

    static String escapeQueryValue(String v) {
        return DouyinTransport.escapeQueryValue(v);
    }

    static List<UserSummary> parseFollowing(JsonObject root) {
        return DouyinDomainParser.parseFollowing(root);
    }

    static Comment parseComment(JsonObject c) {
        return DouyinDomainParser.parseComment(c);
    }

    static List<LiveRoom> parseLiveRooms(JsonObject root) {
        return DouyinDomainParser.parseLiveRooms(root);
    }

    static List<LiveStream> parseLiveStreams(JsonObject stream) {
        return DouyinDomainParser.parseLiveStreams(stream);
    }

    static List<NoticeItem> parseNoticesForTest(JsonObject root, int group) {
        return DouyinDomainParser.parseNotices(root, group);
    }
}
