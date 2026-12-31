package com.dywatch.app.ui;

import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.feed.TikTokView;

/** 视频列表统一的文字、封面与时长角标映射，确保全站媒体行风格一致。 */
public final class VideoRows {
    private VideoRows() {}

    public static MediaRowAdapter.Item of(FeedVideo video, int index) {
        String title = video.title.isEmpty() ? "（无标题）" : video.title;
        StringBuilder meta = new StringBuilder();
        if (!video.authorName.isEmpty()) meta.append(video.authorName);
        if (video.diggCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(FeedVideo.formatCount(video.diggCount)).append(" 赞");
        }
        String badge;
        if (video.isPhotoPost) {
            badge = "图文 " + video.imageUrls.size() + "张";
        } else {
            badge = video.durationMs > 0 ? TikTokView.formatTime(video.durationMs) : "";
        }
        return new MediaRowAdapter.Item(title, meta.toString(), "",
                video.coverUrl, index, MediaRowAdapter.KIND_VIDEO, badge);
    }
}
