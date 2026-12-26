package com.dywatch.app.feed;

// 本地观看历史记录（供「我的」页展示，按时间倒序 LRU 保存标题与封面，与 SeenStore 去重账本职责独立）。
// 内存保序镜像保证主线程零磁盘 I/O，序列化落盘交由 AsyncDisk 单线程队列执行。

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class HistoryStore {

    private static final String PREF = "watch_history";
    private static final String KEY = "items_v1";
    /** 手表存储与内存都有限，看过留 300 条足够回看 */
    private static final int CAP = 300;

    /** 进程内镜像（最新在前）。null = 尚未从磁盘读过 */
    private static List<Entry> sCache;
    /** 清空代次：每次 clear 自增，用于丢弃清空前排队的旧写盘快照 */
    private static int sGeneration;

    private HistoryStore() {}

    /** 一条看过记录 */
    public static class Entry {
        public final String awemeId;
        public final String title;
        public final String coverUrl;
        public final long timeMs;

        public Entry(String awemeId, String title, String coverUrl, long timeMs) {
            this.awemeId = awemeId == null ? "" : awemeId;
            this.title = title == null ? "" : title;
            this.coverUrl = coverUrl == null ? "" : coverUrl;
            this.timeMs = timeMs;
        }
    }

    /** 播放即记账：同一条重复看会挪到最前（最新） */
    public static void mark(Context ctx, String awemeId, String title, String coverUrl) {
        if (awemeId == null || awemeId.isEmpty()) return;
        final Context app = app(ctx);
        synchronized (HistoryStore.class) {
            List<Entry> list = cacheList(app);
            // 已存在就先删（后面重新插到头部），避免重复
            for (int i = 0; i < list.size(); i++) {
                if (awemeId.equals(list.get(i).awemeId)) { list.remove(i); break; }
            }
            list.add(0, new Entry(awemeId, title, coverUrl, System.currentTimeMillis()));
            while (list.size() > CAP) list.remove(list.size() - 1);
        }
        persistAsync(app);
    }

    /** 返回快照副本：调用方（「我的」页）会拿去渲染，不能让它看见后续改动 */
    public static List<Entry> read(Context ctx) {
        synchronized (HistoryStore.class) {
            return new ArrayList<>(cacheList(ctx));
        }
    }

    /** 清空观看历史：推进代次并在 AsyncDisk 同队列执行磁盘清除，保证并发顺序一致 */
    public static void clear(Context ctx) {
        final Context app = app(ctx);
        final int generation;
        synchronized (HistoryStore.class) {
            sCache = new ArrayList<>();
            generation = ++sGeneration;
        }
        final Context target = app;
        com.dywatch.app.util.AsyncDisk.run(new Runnable() {
            @Override
            public void run() {
                synchronized (HistoryStore.class) {
                    // 有更新的清空/写入发生后，这次清盘就不必做了（后来者会写对的状态）
                    if (sGeneration != generation) return;
                }
                try {
                    prefs(target).edit().remove(KEY).apply();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static int size(Context ctx) {
        synchronized (HistoryStore.class) {
            return cacheList(ctx).size();
        }
    }

    private static List<Entry> cacheList(Context ctx) {
        if (sCache == null) sCache = load(ctx);
        return sCache;
    }

    private static List<Entry> load(Context ctx) {
        List<Entry> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String raw = prefs(ctx).getString(KEY, "");
            if (raw == null || raw.isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Entry(o.optString("id"), o.optString("t"),
                        o.optString("c"), o.optLong("ts")));
            }
        } catch (Throwable ignored) {
            // 解析坏就当空，别让历史页崩掉
        }
        return out;
    }

    private static void persistAsync(final Context ctx) {
        final int generation;
        synchronized (HistoryStore.class) {
            generation = sGeneration;
        }
        com.dywatch.app.util.AsyncDisk.run(new Runnable() {
            @Override
            public void run() {
                JSONArray arr = new JSONArray();
                try {
                    synchronized (HistoryStore.class) {
                        // 期间发生过 clear()：这份快照已经过期，丢弃（否则会把清掉的历史写回去）
                        if (sGeneration != generation) return;
                        for (Entry e : cacheList(ctx)) {
                            JSONObject o = new JSONObject();
                            o.put("id", e.awemeId);
                            o.put("t", e.title);
                            o.put("c", e.coverUrl);
                            o.put("ts", e.timeMs);
                            arr.put(o);
                        }
                    }
                } catch (Throwable ignored) {
                    return;
                }
                try {
                    prefs(ctx).edit().putString(KEY, arr.toString()).apply();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static Context app(Context ctx) {
        if (ctx == null) return null;
        Context a = ctx.getApplicationContext();
        return a == null ? ctx : a;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
}
