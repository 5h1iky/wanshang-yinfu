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

    /** 抖音热搜词条 */
    public static class HotSearchItem {
        public String word = "";
        public long hotValue;
        public int label;
        public int position;
    }

    /** 作者合集摘要 */
    public static class MixInfo implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public String mixId = "", mixName = "", desc = "", coverUrl = "";
        public int episodeCount;
        public long playCount;
    }

    /** 频道分区配置 */
    public static final class ChannelOption {
        public final String tagId;
        public final String name;
        public final String sub;

        public ChannelOption(String tagId, String name, String sub) {
            this.tagId = tagId;
            this.name = name;
            this.sub = sub;
        }
    }

    /** 刷视频频道分区预设（与抖音 Web 端频道 tag_id 对齐） */
    public static final ChannelOption[] CHANNELS = {
            new ChannelOption("300205", "游戏", "主机/手游"),
            new ChannelOption("300206", "二次元", "番剧/漫剪"),
            new ChannelOption("300209", "音乐", "现场/翻唱"),
            new ChannelOption("300204", "美食", "探店/教程"),
            new ChannelOption("300203", "知识", "科普/数码"),
            new ChannelOption("300207", "体育", "赛事/运动")
    };

    /** 作者主页头部资料 */
    public static class UserInfo {
        public String nickname = "";
        public String signature = "";
        public String avatarUrl = "";
        public long followerCount;
        public long totalFavorited;
        public long awemeCount;
    }

    /** 评论回复分页解析结果（供原生直连与 WebView 同源通道共用） */
    public static final class ReplyPage {
        public final List<Comment> comments;
        public final boolean hasMore;
        public final long cursor;

        public ReplyPage(List<Comment> comments, boolean hasMore, long cursor) {
            this.comments = comments == null ? Collections.<Comment>emptyList() : comments;
            this.hasMore = hasMore;
            this.cursor = cursor;
        }
    }

    /** 点赞/取消点赞原生接口返回结果 */
    public static final class DiggResult {
        public final boolean ok;
        public final int httpCode;
        public final int statusCode;
        public final String decision;
        public final String message;

        public DiggResult(boolean ok, int httpCode, int statusCode, String decision, String message) {
            this.ok = ok;
            this.httpCode = httpCode;
            this.statusCode = statusCode;
            this.decision = decision == null ? "" : decision;
            this.message = message == null ? "" : message;
        }
    }

    private final DouyinTransport mTransport;
    private volatile String mCsrfToken = "";
    private volatile long mCsrfAt;
    private static final long CSRF_TTL_MS = 10 * 60 * 1000L;
    private int mRefreshIndex = 0;

    public volatile boolean lastFollowingHasMore;
    public volatile long lastFollowingCursor;
    public volatile boolean lastPostsHasMore;
    public volatile long lastPostsCursor = -1;
    public volatile boolean lastCommentHasMore;
    public volatile long lastCommentCursor;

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
        if (mTransport.setSessionCookie(cookieHeader)) {
            mCsrfToken = "";
            mCsrfAt = 0L;
        }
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
            int statusCode = -1;
            try {
                JsonElement el = JsonParser.parseString(body);
                if (el != null && el.isJsonObject()) {
                    statusCode = DouyinJson.optInt(el.getAsJsonObject(), "status_code");
                }
            } catch (Exception ignored) {
            }
            throw new IOException("feed 为空（status=" + statusCode
                    + " len=" + (body == null ? 0 : body.length()) + "）");
        }
        return list;
    }

    /** 拉取已关注博主的最新动态视频流（纯只读） */
    public PageResult<FeedVideo> fetchFollowFeed(long cursor) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("cursor", String.valueOf(Math.max(0L, cursor)));
        p.put("level", "1");
        p.put("count", "15");
        p.put("pull_type", cursor > 0 ? "2" : "1");
        p.put("refresh_type", "1");
        String query = mTransport.joinAndSign(p);
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/follow/feed/",
                query, "https://www.douyin.com/follow", "关注动态");
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        int code = DouyinJson.optInt(root, "status_code");
        if (code == 8 || code == 2154) {
            throw new IOException("登录状态已失效，请重新扫码登录");
        }
        List<FeedVideo> list = DouyinDomainParser.parseFollowFeed(root);
        return DouyinFeedParser.pageFromResponse(root, cursor, list, "", "cursor", "max_cursor");
    }

    /** 拉取指定频道分区的推荐视频流 */
    public List<FeedVideo> fetchChannelFeed(String tagId, int count) throws IOException {
        mTransport.ensureTtwid();
        mRefreshIndex++;
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("tag_id", tagId == null ? "" : tagId);
        p.put("count", String.valueOf(Math.max(6, Math.min(count, 20))));
        p.put("refresh_index", String.valueOf(mRefreshIndex));
        p.put("video_type_select", "1");
        p.put("share_aweme_id", "");
        String body = mTransport.getRaw(
                "https://www.douyin.com/aweme/v1/web/channel/feed/?" + mTransport.joinAndSign(p),
                "https://www.douyin.com/channel/" + safePathSegment(tagId),
                Collections.<String, String>emptyMap());
        List<FeedVideo> list = parseFeed(body);
        if (list.isEmpty()) {
            throw new IOException("该频道暂时没有拉到视频，稍后再试");
        }
        return list;
    }

    /** 拉取当前视频的相似推荐视频流 */
    public List<FeedVideo> fetchRelatedVideos(String awemeId, int count) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("aweme_id", awemeId == null ? "" : awemeId);
        p.put("count", String.valueOf(Math.max(6, Math.min(count, 20))));
        p.put("filterGids", "");
        p.put("awemePcRecRawData", "{\"is_client\":false}");
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/aweme/related/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/video/" + safePathSegment(awemeId),
                "相似推荐");
        return parseFeed(body);
    }

    /** 拉取抖音实时热搜榜（无需登录亦可读取） */
    public List<HotSearchItem> fetchHotSearch() throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("board_type", "0");
        p.put("channel_list", "");
        p.put("detail_list", "1");
        JsonObject root = mTransport.getJson("/aweme/v1/web/hot/search/list/",
                mTransport.joinAndSign(p), "https://www.douyin.com/hot", "热搜榜");
        return DouyinDomainParser.parseHotSearch(root);
    }

    /** 拉取搜索输入联想词 */
    public List<String> fetchSearchSuggest(String keyword) throws IOException {
        if (keyword == null || keyword.trim().isEmpty()) return Collections.emptyList();
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("keyword", keyword.trim());
        p.put("from_group_id", "");
        JsonObject root = mTransport.getJson("/aweme/v1/web/search/sug/",
                mTransport.joinAndSign(p), "https://www.douyin.com/", "搜索联想");
        return DouyinDomainParser.parseSearchSuggest(root);
    }

    /** 拉取作者主页合集列表 */
    public PageResult<MixInfo> fetchUserMixes(String secUid, long cursor) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("sec_user_id", secUid == null ? "" : secUid);
        p.put("count", "20");
        p.put("cursor", String.valueOf(Math.max(0L, cursor)));
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/mix/list/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/user/" + safePathSegment(secUid),
                "作者合集");
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        return DouyinFeedParser.pageFromResponse(root, cursor,
                DouyinDomainParser.parseMixList(root), "", "cursor", "max_cursor");
    }

    /** 拉取指定合集内的剧集视频列表 */
    public PageResult<FeedVideo> fetchMixEpisodes(String mixId, long cursor) throws IOException {
        mTransport.ensureTtwid();
        Map<String, String> p = DouyinTransport.baseDeviceParams(
                DouyinTransport.VER_COMMON_CODE, DouyinTransport.VER_COMMON_NAME);
        p.put("mix_id", mixId == null ? "" : mixId);
        p.put("count", "20");
        p.put("cursor", String.valueOf(Math.max(0L, cursor)));
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/mix/aweme/",
                mTransport.joinAndSign(p),
                "https://www.douyin.com/",
                "合集剧集");
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        return DouyinFeedParser.pageFromResponse(root, cursor, parseFeed(body), "",
                "cursor", "max_cursor");
    }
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
                + safePathSegment(secUid) + "?showTab=like";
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
        String referer = "https://www.douyin.com/user/" + safePathSegment(secUid);
        String body = fetchWithWebSignFallback(
                "https://www.douyin.com/aweme/v1/web/aweme/post/", query, referer, "作品列表");
        List<FeedVideo> list = parseFeed(body);
        JsonElement rootEl = JsonParser.parseString(body);
        if (rootEl.isJsonObject()) {
            JsonObject root = rootEl.getAsJsonObject();
            boolean hasMore = DouyinJson.optInt(root, "has_more") == 1;
            long next = DouyinJson.optLong(root, "max_cursor");
            boolean canContinue = hasMore && next > 0 && next != cursor && !list.isEmpty();
            lastPostsHasMore = canContinue;
            lastPostsCursor = canContinue ? next : -1;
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
                "https://www.douyin.com/user/" + safePathSegment(secUid),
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
                mTransport.joinAndSign(p), "https://www.douyin.com/user/" + safePathSegment(self.secUid), "关注列表");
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
                "https://live.douyin.com/" + safePathSegment(webRid), "直播间");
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

    /** 拉取一级评论分页（返回不可变分页快照） */
    public ReplyPage fetchCommentsPage(String awemeId, long cursor, int count) throws IOException {
        mTransport.ensureTtwid();
        String encodedId = DouyinTransport.urlEncode(awemeId == null ? "" : awemeId);
        String base = "aweme_id=" + encodedId + "&cursor=" + cursor + "&count=" + count;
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
        boolean hasMore = DouyinJson.optInt(o, "has_more") == 1;
        long nextCursor = DouyinJson.optLong(o, "cursor");
        lastCommentHasMore = hasMore;
        lastCommentCursor = nextCursor;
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
        return new ReplyPage(out, hasMore, nextCursor);
    }

    /** 拉取一级评论列表 */
    public List<Comment> fetchComments(String awemeId, long cursor, int count) throws IOException {
        return fetchCommentsPage(awemeId, cursor, count).comments;
    }

    /** 拉取指定一级评论的回复分页（纯 HTTP 接口，返回不可变分页快照） */
    public ReplyPage fetchCommentRepliesPage(String awemeId, String commentId, long cursor, int count)
            throws IOException {
        mTransport.ensureTtwid();
        String verifyFp = mTransport.cookieValue("s_v_web_id");
        if (verifyFp.isEmpty()) verifyFp = generateVerifyFp();
        String webid = mTransport.cookieValue("webid");
        String msToken = mTransport.cookieValue("msToken");
        String fullQuery = buildCommentRepliesQuery(
                awemeId, commentId, cursor, count, webid, msToken, verifyFp, mTransport.signer());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json, text/plain, */*");
        String body = mTransport.getRaw(
                "https://www.douyin.com/aweme/v1/web/comment/list/reply/?" + fullQuery,
                "https://www.douyin.com/video/" + safePathSegment(awemeId),
                headers);
        AppLog.i("api", "评论回复直连响应 len=" + (body == null ? 0 : body.length()));
        ReplyPage page = parseCommentReplyPage(body);
        lastCommentHasMore = page.hasMore;
        lastCommentCursor = page.cursor;
        return page;
    }

    /** 拉取指定一级评论的回复列表（纯 HTTP 接口，不依赖 WebView） */
    public List<Comment> fetchCommentReplies(String awemeId, String commentId, long cursor, int count)
            throws IOException {
        return fetchCommentRepliesPage(awemeId, commentId, cursor, count).comments;
    }

    /**
     * 按浏览器实录线序构建二级评论回复查询串：
     * 不带 uifid，使用主站 www.douyin.com 专用 a_bogus 档位，
     * 且 verifyFp / fp 必须追加在 a_bogus 之后而不参与签名。
     */
    static String buildCommentRepliesQuery(String awemeId, String commentId, long cursor, int count,
                                           String webid, String msToken, String verifyFp,
                                           Signer signer) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("device_platform", "webapp");
        p.put("aid", "6383");
        p.put("channel", "channel_pc_web");
        p.put("item_id", awemeId == null ? "" : awemeId);
        p.put("comment_id", commentId == null ? "" : commentId);
        p.put("cut_version", "1");
        p.put("cursor", String.valueOf(cursor));
        p.put("count", String.valueOf(count));
        p.put("item_type", "0");
        p.put("update_version_code", DouyinTransport.VER_COMMON_CODE);
        p.put("pc_client_type", "1");
        p.put("pc_libra_divert", "Windows");
        p.put("support_h265", "1");
        p.put("support_dash", "1");
        p.put("cpu_core_num", "20");
        p.put("version_code", DouyinTransport.VER_COMMON_CODE);
        p.put("version_name", DouyinTransport.VER_COMMON_NAME);
        p.put("cookie_enabled", "true");
        p.put("screen_width", "2560");
        p.put("screen_height", "1440");
        p.put("browser_language", "zh-CN");
        p.put("browser_platform", "Win32");
        p.put("browser_name", "Chrome");
        p.put("browser_version", "135.0.0.0");
        p.put("browser_online", "true");
        p.put("engine_name", "Blink");
        p.put("engine_version", "135.0.0.0");
        p.put("os_name", "Windows");
        p.put("os_version", "10");
        p.put("device_memory", "8");
        p.put("platform", "PC");
        p.put("downlink", "10");
        p.put("effective_type", "4g");
        p.put("round_trip_time", "0");
        if (webid != null && !webid.isEmpty()) p.put("webid", webid);
        if (msToken != null && !msToken.isEmpty()) p.put("msToken", msToken);
        String baseQuery = DouyinTransport.joinQuery(p);
        StringBuilder q = new StringBuilder(baseQuery)
                .append("&a_bogus=")
                .append(DouyinTransport.urlEncode(signer.makeABogusForReply(baseQuery)));
        if (verifyFp != null && !verifyFp.isEmpty()) {
            String encFp = DouyinTransport.urlEncode(verifyFp);
            q.append("&verifyFp=").append(encFp).append("&fp=").append(encFp);
        }
        return q.toString();
    }

    private static String generateVerifyFp() {
        final String chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
        java.security.SecureRandom rng = new java.security.SecureRandom();
        String ts = Long.toString(System.currentTimeMillis(), 36);
        StringBuilder sb = new StringBuilder("verify_").append(ts).append('_');
        int[] groups = {8, 4, 4, 4, 12};
        for (int g = 0; g < groups.length; g++) {
            if (g > 0) sb.append('_');
            for (int i = 0; i < groups[g]; i++) {
                sb.append(chars.charAt(rng.nextInt(chars.length())));
            }
        }
        return sb.toString();
    }

    /** 解析评论回复分页 JSON */
    public static ReplyPage parseCommentReplyPage(String rawJson) throws IOException {
        return DouyinDomainParser.parseCommentReplyPage(rawJson);
    }

    /**
     * 原生视频点赞 / 取消点赞（POST /aweme/v1/web/commit/item/digg/）。
     * 以 status_code == 0 判定成功（响应中的 is_digg 为操作前状态，不可作为结果）。
     */
    public DiggResult diggVideo(String awemeId, boolean like, String selfUid,
                                com.dywatch.app.chat.api.ImCreds creds) throws IOException {
        if (awemeId == null || awemeId.isEmpty()) {
            throw new IOException("视频 ID 为空");
        }
        if (mTransport.cookieValue("sessionid").isEmpty()) {
            throw new IOException("未登录（缺少 sessionid）");
        }
        mTransport.ensureTtwid();
        String referer = "https://www.douyin.com/discover?modal_id=" + safePathSegment(awemeId);
        String csrf = ensureCsrfToken(referer);
        String verifyFp = mTransport.cookieValue("s_v_web_id");
        if (verifyFp.isEmpty()) verifyFp = generateVerifyFp();
        String uifid = mTransport.cookieValue("UIFID");
        String msToken = mTransport.cookieValue("msToken");
        String uidMd5 = (selfUid == null || selfUid.isEmpty()) ? "" : md5Hex(selfUid);

        String query = buildDiggQuery(verifyFp, uifid, msToken, uidMd5, mTransport.signer());
        String form = "aweme_id=" + DouyinTransport.urlEncode(awemeId)
                + "&item_type=0&type=" + (like ? "1" : "0");

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Origin", "https://www.douyin.com");
        headers.put("Accept", "application/json, text/plain, */*");
        if (!csrf.isEmpty()) headers.put("x-secsdk-csrf-token", csrf);
        if (!uifid.isEmpty()) headers.put("uifid", uifid);
        headers.putAll(com.dywatch.app.chat.api.ImSend.buildReadonlyGuardHeaders(creds));

        DouyinTransport.HttpResult res = mTransport.postForm(
                "https://www.douyin.com/aweme/v1/web/commit/item/digg/?" + query,
                form, referer, headers, "原生点赞");
        DiggResult parsed = parseDiggResponse(res.code, res.body, res.decision);
        AppLog.i("api", "原生点赞 HTTP=" + parsed.httpCode + " status=" + parsed.statusCode
                + " ok=" + parsed.ok + " like=" + like
                + " csrf=" + (!csrf.isEmpty())
                + " guard=" + (creds != null && creds.complete())
                + " decision=" + (parsed.decision.isEmpty() ? "none" : ("len=" + parsed.decision.length()))
                + " aweme=" + awemeId);
        return parsed;
    }

    static String buildDiggBaseQuery(String verifyFp, String uifid, String msToken) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("device_platform", "webapp");
        p.put("aid", "6383");
        p.put("channel", "channel_pc_web");
        p.put("update_version_code", DouyinTransport.VER_COMMON_CODE);
        p.put("pc_client_type", "1");
        p.put("pc_libra_divert", "Windows");
        p.put("support_h265", "1");
        p.put("support_dash", "1");
        p.put("cpu_core_num", "20");
        p.put("version_code", DouyinTransport.VER_COMMON_CODE);
        p.put("version_name", DouyinTransport.VER_COMMON_NAME);
        p.put("cookie_enabled", "true");
        p.put("screen_width", "2560");
        p.put("screen_height", "1440");
        p.put("browser_language", "zh-CN");
        p.put("browser_platform", "Win32");
        p.put("browser_name", "Chrome");
        p.put("browser_version", "135.0.0.0");
        p.put("browser_online", "true");
        p.put("engine_name", "Blink");
        p.put("engine_version", "135.0.0.0");
        p.put("os_name", "Windows");
        p.put("os_version", "10");
        p.put("device_memory", "8");
        p.put("platform", "PC");
        p.put("downlink", "10");
        p.put("effective_type", "4g");
        p.put("round_trip_time", "0");
        if (verifyFp != null && !verifyFp.isEmpty()) {
            p.put("verifyFp", verifyFp);
            p.put("fp", verifyFp);
        }
        if (uifid != null && !uifid.isEmpty()) p.put("uifid", uifid);
        if (msToken != null && !msToken.isEmpty()) p.put("msToken", msToken);
        return DouyinTransport.joinQuery(p);
    }

    static String buildDiggQuery(String verifyFp, String uifid, String msToken,
                                 String uidMd5, Signer signer) {
        String baseQuery = buildDiggBaseQuery(verifyFp, uifid, msToken);
        return appendDiggSignature(baseQuery, signer.makeABogusForReply(baseQuery), uidMd5);
    }

    static String appendDiggSignature(String baseQuery, String aBogus, String uidMd5) {
        StringBuilder q = new StringBuilder(baseQuery)
                .append("&a_bogus=")
                .append(DouyinTransport.urlEncode(aBogus));
        if (uidMd5 != null && !uidMd5.isEmpty()) {
            q.append("&uid=").append(DouyinTransport.urlEncode(uidMd5));
        }
        return q.toString();
    }

    static DiggResult parseDiggResponse(int httpCode, String body, String decisionHeader) {
        String decision = decisionHeader == null ? "" : decisionHeader.trim();
        if (!decision.isEmpty()) {
            return new DiggResult(false, httpCode, -1, decision, "风控拦截");
        }
        String trimmed = body == null ? "" : body.trim();
        if (httpCode < 200 || httpCode >= 300 || !trimmed.startsWith("{")) {
            return new DiggResult(false, httpCode, -1, "", "HTTP " + httpCode);
        }
        try {
            com.google.gson.JsonElement el = com.google.gson.JsonParser.parseString(trimmed);
            if (el == null || !el.isJsonObject()) {
                return new DiggResult(false, httpCode, -1, "", "响应格式异常");
            }
            com.google.gson.JsonObject root = el.getAsJsonObject();
            int status = (root.has("status_code") && !root.get("status_code").isJsonNull())
                    ? DouyinJson.optInt(root, "status_code") : -1;
            String msg = DouyinJson.optString(root, "status_msg");
            if (status == 0) {
                return new DiggResult(true, httpCode, 0, "", "");
            }
            return new DiggResult(false, httpCode, status, "",
                    msg.isEmpty() ? ("status=" + status) : msg);
        } catch (Exception e) {
            return new DiggResult(false, httpCode, -1, "", "解析失败");
        }
    }

    private String ensureCsrfToken(String referer) {
        long now = System.currentTimeMillis();
        if (!mCsrfToken.isEmpty() && now - mCsrfAt < CSRF_TTL_MS) {
            return mCsrfToken;
        }
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("x-secsdk-csrf-request", "1");
            h.put("x-secsdk-csrf-version", "1.2.22");
            h.put("accept", "*/*");
            h.put("accept-language", "zh-CN,zh;q=0.9");
            String raw = mTransport.headHeader(
                    "https://www.douyin.com/service/2/abtest_config/",
                    referer, h, "X-Ware-Csrf-Token");
            String[] parts = raw.split(",");
            if (parts.length > 1 && !parts[1].trim().isEmpty()) {
                mCsrfToken = parts[1].trim();
                mCsrfAt = now;
            }
        } catch (IOException ignored) {
        }
        return mCsrfToken;
    }

    private static String safePathSegment(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.replace("\r", "").replace("\n", "").trim();
        return DouyinTransport.urlEncode(cleaned);
    }

    static String md5Hex(String input) {
        if (input == null || input.isEmpty()) return "";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] dig = md.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : dig) {
                sb.append(String.format(java.util.Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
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
