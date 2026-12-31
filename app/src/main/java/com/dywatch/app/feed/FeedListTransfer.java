package com.dywatch.app.feed;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 进程内轻量视频列表传递器。
 *
 * 避免通过 Intent Serializable 跨 Binder 传输数百条含长签名 URL 的 {@link FeedVideo} 列表
 * 触发 Android 1 MB Binder 事务上限（{@code TransactionTooLargeException}）。
 */
public final class FeedListTransfer {

    public static final String EXTRA_TRANSFER_TOKEN = "video_list_token";

    private static final int MAX_ENTRIES = 6;
    private static final AtomicInteger sSeq = new AtomicInteger(1);
    private static final LinkedHashMap<Integer, List<FeedVideo>> sStore = new LinkedHashMap<>();

    private FeedListTransfer() {}

    /** 存入待传递列表（自动过滤 null 条目）并返回令牌 */
    public static synchronized int put(List<FeedVideo> list) {
        if (list == null || list.isEmpty()) return 0;
        List<FeedVideo> clean = new ArrayList<>(list.size());
        for (FeedVideo v : list) {
            if (v != null) clean.add(v);
        }
        if (clean.isEmpty()) return 0;
        int token = sSeq.incrementAndGet();
        sStore.put(token, clean);
        while (sStore.size() > MAX_ENTRIES) {
            Map.Entry<Integer, List<FeedVideo>> oldest = sStore.entrySet().iterator().next();
            sStore.remove(oldest.getKey());
        }
        return token;
    }

    /** 按令牌取出并消费列表；令牌失效或进程重建时返回 null */
    public static synchronized List<FeedVideo> take(int token) {
        if (token <= 0) return null;
        return sStore.remove(token);
    }
}
