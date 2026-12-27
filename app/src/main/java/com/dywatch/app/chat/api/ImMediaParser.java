package com.dywatch.app.chat.api;

import com.dywatch.app.web.WebOriginPolicy;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 原生 IM 消息媒体与卡片 JSON 解析器（纯 Java，无 Android 依赖，支持 JVM 单测）。
 *
 * 支持：
 * - 文本消息（type=7）与系统提示（tips）
 * - 大表情 / 贴纸消息（type=5）
 * - 图片消息（type=27，直链图片可展示；cipher_v2 加密图标记为 encrypted）
 * - 分享视频 / 图文卡片（type=8 / 77，提取封面与 itemId 供跳转播放）
 */
public final class ImMediaParser {

    public static final int TYPE_STICKER = 5;
    public static final int TYPE_TEXT = 7;
    public static final int TYPE_SHARE_VIDEO = 8;
    public static final int TYPE_VOICE = 17;
    public static final int TYPE_IMAGE = 27;
    public static final int TYPE_SHARE_PHOTOS = 77;
    public static final int TYPE_READ_RECEIPT = 50001;

    private ImMediaParser() {}

    public static final class Parsed {
        public String text = "";
        public final ArrayList<String> imageUrls = new ArrayList<>();
        public final ArrayList<String> originImageUrls = new ArrayList<>();
        public boolean isSticker;
        public boolean encryptedMedia;
        public String shareAwemeId = "";
        public String shareAuthor = "";
        public String shareTitle = "";
        public String schemaKeys = "";
    }

    public static Parsed parse(int type, String content) {
        Parsed out = new Parsed();
        if (content == null || content.isEmpty()) {
            out.text = fallbackLabel(type);
            return out;
        }
        String trimmed = content.trim();
        if (!trimmed.startsWith("{")) {
            out.text = trimmed;
            return out;
        }
        JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(trimmed);
            if (el == null || !el.isJsonObject()) {
                out.text = fallbackLabel(type);
                return out;
            }
            root = el.getAsJsonObject();
        } catch (RuntimeException e) {
            out.text = fallbackLabel(type);
            return out;
        }

        if (type != TYPE_TEXT && type != TYPE_READ_RECEIPT) {
            out.schemaKeys = collectSafeKeys(root);
        }

        String text = str(root, "text");
        String tips = str(root, "tips");
        if (type == TYPE_STICKER) {
            parseSticker(root, out);
        } else if (type == TYPE_IMAGE) {
            parseImage(root, out);
        } else if (type == TYPE_SHARE_VIDEO || type == TYPE_SHARE_PHOTOS) {
            parseShareCard(root, type, out);
        }

        if (!text.isEmpty() && out.text.isEmpty()) out.text = text;
        if (out.text.isEmpty() && !tips.isEmpty()) out.text = tips;
        if (out.text.isEmpty() && out.imageUrls.isEmpty()) {
            out.text = fallbackLabel(type);
        }
        return out;
    }

    private static void parseSticker(JsonObject root, Parsed out) {
        String staticUrl = pickFirst(root, "static_url", "url", "origin_url");
        String animateUrl = pickFirst(root, "animate_url", "gif_url");
        JsonObject stickerObj = obj(root, "sticker");
        if (staticUrl.isEmpty() && stickerObj != null) {
            staticUrl = pickFirst(stickerObj, "static_url", "url", "origin_url");
        }
        if (animateUrl.isEmpty() && stickerObj != null) {
            animateUrl = pickFirst(stickerObj, "animate_url", "gif_url");
        }
        String thumb = !staticUrl.isEmpty() ? staticUrl : animateUrl;
        String origin = (!animateUrl.isEmpty() && hasGifExt(animateUrl))
                ? animateUrl : (!staticUrl.isEmpty() ? staticUrl : animateUrl);
        if (!thumb.isEmpty()) {
            out.isSticker = true;
            out.imageUrls.add(thumb);
            out.originImageUrls.add(origin.isEmpty() ? thumb : origin);
        } else {
            String name = str(root, "display_name");
            out.text = name.isEmpty() ? "[表情]" : ("[" + name + "]");
        }
    }

    private static void parseImage(JsonObject root, Parsed out) {
        String thumb = pickFirst(root,
                "thumb_url", "medium_url", "display_url", "preview_url",
                "origin_url", "image_url", "url", "url_list");
        String origin = pickFirst(root,
                "origin_url", "download_url", "medium_url", "display_url",
                "preview_url", "thumb_url", "image_url", "url", "url_list");
        if (thumb.isEmpty()) thumb = origin;
        if (origin.isEmpty()) origin = thumb;

        if (!thumb.isEmpty()) {
            out.imageUrls.add(thumb);
            out.originImageUrls.add(origin);
            return;
        }
        JsonObject imagesHolder = obj(root, "image");
        if (imagesHolder != null) {
            String nested = pickFirst(imagesHolder, "thumb_url", "medium_url", "origin_url", "url", "url_list");
            if (!nested.isEmpty()) {
                out.imageUrls.add(nested);
                out.originImageUrls.add(nested);
                return;
            }
        }
        JsonObject res = obj(root, "resource_url");
        if (res != null && (!str(res, "oid").isEmpty() || !str(res, "skey").isEmpty())) {
            out.encryptedMedia = true;
            out.text = "[加密图片，暂仅支持官方客户端查看]";
            return;
        }
        out.text = "[图片]";
    }

    private static void parseShareCard(JsonObject root, int type, Parsed out) {
        out.shareAwemeId = firstNonEmpty(str(root, "itemId"), str(root, "aweme_id"), str(root, "item_id"));
        out.shareAuthor = firstNonEmpty(str(root, "content_name"), str(root, "author_name"));
        out.shareTitle = firstNonEmpty(str(root, "content_title"), str(root, "title"), str(root, "desc"));
        String cover = pickFirst(root, "content_thumb", "cover_url", "cover_url_v2");
        if (!cover.isEmpty()) {
            out.imageUrls.add(cover);
            out.originImageUrls.add(cover);
        }
        if (!out.shareTitle.isEmpty()) {
            out.text = out.shareTitle;
        } else {
            out.text = type == TYPE_SHARE_PHOTOS ? "[分享图文]" : "[分享视频]";
        }
    }

    private static String fallbackLabel(int type) {
        switch (type) {
            case TYPE_STICKER: return "[表情]";
            case TYPE_SHARE_VIDEO: return "[分享视频]";
            case TYPE_SHARE_PHOTOS: return "[分享图文]";
            case TYPE_VOICE: return "[语音]";
            case TYPE_IMAGE: return "[图片]";
            case TYPE_READ_RECEIPT: return "";
            default: return "";
        }
    }

    private static String pickFirst(JsonObject holder, String... keys) {
        if (holder == null) return "";
        for (String key : keys) {
            if (!holder.has(key)) continue;
            String best = pickBestUrl(holder.get(key));
            if (!best.isEmpty()) return best;
        }
        return "";
    }

    /** 从字符串、字符串数组或 {url_list:[...]} 对象中挑选最兼容的 HTTPS 图片地址 */
    static String pickBestUrl(JsonElement el) {
        if (el == null || el.isJsonNull()) return "";
        List<String> candidates = new ArrayList<>();
        if (el.isJsonPrimitive()) {
            addIfHttp(candidates, el.getAsString());
        } else if (el.isJsonArray()) {
            collectArray(candidates, el.getAsJsonArray());
        } else if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("url_list") && o.get("url_list").isJsonArray()) {
                collectArray(candidates, o.getAsJsonArray("url_list"));
            }
            if (o.has("urlList") && o.get("urlList").isJsonArray()) {
                collectArray(candidates, o.getAsJsonArray("urlList"));
            }
            if (o.has("url") && o.get("url").isJsonPrimitive()) {
                addIfHttp(candidates, o.get("url").getAsString());
            }
            if (o.has("uri") && o.get("uri").isJsonPrimitive()) {
                addIfHttp(candidates, o.get("uri").getAsString());
            }
        }
        String best = "";
        int bestScore = -1;
        for (String u : candidates) {
            int score = scoreUrl(u);
            if (score > bestScore) {
                bestScore = score;
                best = u;
            }
        }
        return best;
    }

    private static void collectArray(List<String> out, JsonArray arr) {
        for (int i = 0; i < arr.size(); i++) {
            JsonElement item = arr.get(i);
            if (item != null && item.isJsonPrimitive()) {
                addIfHttp(out, item.getAsString());
            }
        }
    }

    private static void addIfHttp(List<String> out, String raw) {
        if (raw == null) return;
        String u = raw.trim();
        if (u.startsWith("http://")) u = "https://" + u.substring(7);
        if (WebOriginPolicy.isTrustedImageUrl(u)) out.add(u);
    }

    private static int scoreUrl(String url) {
        int q = url.indexOf('?');
        String path = (q >= 0 ? url.substring(0, q) : url).toLowerCase(Locale.US);
        int schemeEnd = url.indexOf("://");
        int hostStart = schemeEnd >= 0 ? schemeEnd + 3 : 0;
        int hostEnd = url.indexOf('/', hostStart);
        String host = (hostEnd >= 0 ? url.substring(hostStart, hostEnd) : url.substring(hostStart))
                .toLowerCase(Locale.US);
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

    private static boolean hasGifExt(String url) {
        int q = url.indexOf('?');
        String path = (q >= 0 ? url.substring(0, q) : url).toLowerCase(Locale.US);
        return path.endsWith(".gif");
    }

    private static String collectSafeKeys(JsonObject root) {
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            String k = e.getKey();
            if (k != null && k.matches("[a-zA-Z0-9_]{1,24}")) {
                keys.add(k);
            }
        }
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        int max = Math.min(keys.size(), 10);
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(',');
            sb.append(keys.get(i));
        }
        return sb.toString();
    }

    private static JsonObject obj(JsonObject root, String key) {
        if (root == null || !root.has(key) || !root.get(key).isJsonObject()) return null;
        return root.getAsJsonObject(key);
    }

    private static String str(JsonObject root, String key) {
        if (root == null || !root.has(key) || !root.get(key).isJsonPrimitive()) return "";
        try {
            String s = root.get(key).getAsString();
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }
}
