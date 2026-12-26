package com.dywatch.app.net;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
     * 分页请求的不可变结果容器（包含只读条目列表、下一页游标与是否还有更多）。
     *
     * 通过每次请求独立返回不可变结果消除并发游标竞态；当 hasMore=false 或游标为负时统一归一为 END。
     */
public final class PageResult<T> {

    /** 没有下一页时的统一游标。 */
    public static final long END = -1L;

    private final List<T> items;
    private final long cursor;
    private final boolean hasMore;
    private final String searchId;

    public PageResult(List<T> items, long cursor, boolean hasMore) {
        this(items, cursor, hasMore, "");
    }

    public PageResult(List<T> items, long cursor, boolean hasMore, String searchId) {
        List<T> copy = new ArrayList<>();
        if (items != null) {
            for (T item : items) {
                if (item != null) copy.add(item);
            }
        }
        this.items = Collections.unmodifiableList(copy);
        this.hasMore = hasMore && cursor >= 0;
        this.cursor = this.hasMore ? cursor : END;
        this.searchId = searchId == null ? "" : searchId;
    }

    /** 本页条目；只读。 */
    public List<T> items() {
        return items;
    }

    /** 下一页请求应使用的游标；没有下一页时为 -1。 */
    public long cursor() {
        return cursor;
    }

    /** 服务端是否明确表示还有下一页（且游标有效）。 */
    public boolean hasMore() {
        return hasMore;
    }

    /** 搜索接口的 search_id/impr_id；非搜索分页为空字符串。 */
    public String searchId() {
        return searchId;
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public static <T> PageResult<T> empty() {
        return new PageResult<>(Collections.<T>emptyList(), END, false, "");
    }
}
