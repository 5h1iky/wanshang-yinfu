package com.dywatch.app.chat.model;

/** 聊天消息模型（M3） */
public class ChatMessage {

    public static final int IN = 0;
    public static final int OUT = 1;

    public final int direction;
    public final String text;
    public final long timeMs;
    /** 页面时间文案（如"刚刚"/"18:34"，DOM 抓取原样） */
    public String timeText = "";
    /** 原始 IM 消息类型：7=文本 5=表情 8=分享视频 27=图片 77=分享图文 */
    public int type;
    public java.util.ArrayList<String> imageUrls = new java.util.ArrayList<>();
    public java.util.ArrayList<String> originImageUrls = new java.util.ArrayList<>();
    public boolean isSticker;
    public String shareAwemeId = "";
    public String shareAuthor = "";

    public ChatMessage(int direction, String text, long timeMs) {
        this.direction = direction;
        this.text = text == null ? "" : text;
        this.timeMs = timeMs;
    }

    public boolean hasImages() {
        return imageUrls != null && !imageUrls.isEmpty();
    }

    public boolean isShareCard() {
        return (type == 8 || type == 77) && !shareAwemeId.isEmpty();
    }
}
