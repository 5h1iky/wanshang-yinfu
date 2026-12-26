package com.dywatch.app.chat.model;

/** 视频评论条目（含昵称、正文、时间地点、点赞数、图片与回复预览） */
public class Comment implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    public String cid = "";
    public String secUid = "";
    public String avatarUrl = "";
    public String replyToName = "";
    public String replyToCid = "";
    public long replyCount;
    /** 评论附带图片或表情贴纸缩略图直链列表（与 originImageUrls 一一对应） */
    public java.util.ArrayList<String> imageUrls = new java.util.ArrayList<>();
    /** 评论附带图片高清原图直链列表（点击放大预览时优先加载） */
    public java.util.ArrayList<String> originImageUrls = new java.util.ArrayList<>();
    /** 是否包含评论表情贴纸（用于缩略图按原比例居中展示） */
    public boolean hasSticker;
    /** 一级评论响应中的首条回复预览；无预览时为空。 */
    public java.util.ArrayList<Comment> previewReplies = new java.util.ArrayList<>();
    public final String name;
    public final String text;
    public final String time;
    public final String likes;

    public Comment(String name, String text, String time, String likes) {
        this.name = name == null ? "" : name;
        this.text = text == null ? "" : text;
        this.time = time == null ? "" : time;
        this.likes = likes == null ? "" : likes;
    }

    public boolean hasImages() {
        return imageUrls != null && !imageUrls.isEmpty();
    }
}
