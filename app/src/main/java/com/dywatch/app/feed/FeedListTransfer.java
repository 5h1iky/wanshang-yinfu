package com.dywatch.app.feed;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 进程内轻量视频列表传递器。
 *
 * 避免通过 Intent Serializable 跨 Binder 传输数百条含长签名 URL 的 {@link FeedVideo} 列表
 * 触发 Android 1 MB Binder 事务上限（{@code TransactionTooLargeException}）。
 */
public final class FeedListTransfer {

    public static final String EXTRA_TRANSFER_TOKEN = "video_list_token";

    private static final AtomicInteger sSeq = new AtomicInteger(1);
    private static int sToken;
    private static List<FeedVideo> sList;

    private FeedListTransfer() {}

    /** 存入待传递列表并返回一次性令牌 */
    public static synchronized int put(List<FeedVideo> list) {
        if (list == null || list.isEmpty()) {
            sToken = 0;
            sList = null;
            return 0;
        }
        int token = sSeq.incrementAndGet();
        sToken = token;
        sList = new ArrayList<>(list);
        return token;
    }

    /** 按令牌取出并消费列表；令牌失效或进程重建时返回 null */
    public static synchronized List<FeedVideo> take(int token) {
        if (token <= 0 || token != sToken || sList == null) return null;
        List<FeedVideo> out = sList;
        sToken = 0;
        sList = null;
        return out;
    }
}
