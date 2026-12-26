package com.dywatch.app.feed;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
     * 跨会话视频去重账本（按时间顺序 LRU 淘汰最旧记录，上限 CAP 条）。
     * 使用内存镜像提供 O(1) 查询，异步落盘交由 AsyncDisk 单线程队列执行。
     */
public final class SeenStore {

    private static final String PREF = "feed_seen";
    /** 有序版键名。不复用旧的 "ids"：那是 StringSet，按 String 读会 ClassCastException。 */
    private static final String KEY = "ids_v2";
    private static final int CAP = 1200;

    /** 进程内镜像（最新在末尾）。null = 尚未从磁盘读过 */
    private static List<String> sCache;
    /** isSeen 用的查表集合，与 sCache 同步重建 */
    private static Set<String> sLookup;
    /** 清空代次：每次 clear 自增，丢弃清空前已排队的旧写盘任务 */
    private static int sGeneration;

    private SeenStore() {}

    public static boolean isSeen(Context ctx, String awemeId) {
        if (awemeId == null || awemeId.isEmpty()) return false;
        synchronized (SeenStore.class) {
            return lookup(ctx).contains(awemeId);
        }
    }

    /** 批量记账；重复记账会把该条挪到最新端（LRU 语义），超上限只淘汰最旧的 */
    public static void markSeen(Context ctx, Iterable<String> ids) {
        final Context app = app(ctx);
        synchronized (SeenStore.class) {
            applyMark(cacheList(app), ids, CAP);
            rebuildLookup();
        }
        persistAsync(app);
    }

    /** 清空去重账本：递增代次并在 AsyncDisk 同队列清理持久化存储 */
    public static void clear(Context ctx) {
        final Context app = app(ctx);
        final int generation;
        synchronized (SeenStore.class) {
            sCache = new ArrayList<>();
            rebuildLookup();
            generation = ++sGeneration;
        }
        com.dywatch.app.util.AsyncDisk.run(new Runnable() {
            @Override
            public void run() {
                synchronized (SeenStore.class) {
                    if (sGeneration != generation) return;
                }
                try {
                    prefs(app).edit().clear().apply();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 当前记账条数（诊断/测试用） */
    public static int size(Context ctx) {
        synchronized (SeenStore.class) {
            return cacheList(ctx).size();
        }
    }

    /**
     * LRU 本体：就地改 list——已存在的 id 挪到末尾（算"最近又看过"），
     * 超过 cap 从头部（最旧）淘汰。抽成纯函数是为了能在 JVM 里直接测淘汰行为，
     * 不必造 Context。
     */
    static void applyMark(List<String> list, Iterable<String> ids, int cap) {
        for (String id : ids) {
            if (id == null || id.isEmpty()) continue;
            list.remove(id);
            list.add(id);
        }
        while (list.size() > cap) list.remove(0);
    }

    private static Set<String> lookup(Context ctx) {
        if (sLookup == null) rebuildLookup(ctx);
        return sLookup;
    }

    private static void rebuildLookup() {
        sLookup = new HashSet<>(sCache);
    }

    private static void rebuildLookup(Context ctx) {
        sLookup = new HashSet<>(cacheList(ctx));
    }

    private static List<String> cacheList(Context ctx) {
        if (sCache == null) sCache = load(ctx);
        return sCache;
    }

    private static List<String> load(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String raw = prefs(ctx).getString(KEY, "");
            if (raw == null || raw.isEmpty()) return out;
            for (String s : raw.split("\n")) {
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 整份覆盖写；单线程队列保证"后提交的更新快照"不会先落盘 */
    private static void persistAsync(final Context ctx) {
        final int generation;
        synchronized (SeenStore.class) {
            generation = sGeneration;
        }
        com.dywatch.app.util.AsyncDisk.run(new Runnable() {
            @Override
            public void run() {
                final String snapshot;
                synchronized (SeenStore.class) {
                    // 期间 clear() 过：这份快照过期了，丢弃（否则会把清空的账本写回去）
                    if (sGeneration != generation) return;
                    StringBuilder sb = new StringBuilder(cacheList(ctx).size() * 21);
                    List<String> list = cacheList(ctx);
                    for (int i = 0; i < list.size(); i++) {
                        if (i > 0) sb.append('\n');
                        sb.append(list.get(i));
                    }
                    snapshot = sb.toString();
                }
                try {
                    prefs(ctx).edit().remove("ids").putString(KEY, snapshot).apply();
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
