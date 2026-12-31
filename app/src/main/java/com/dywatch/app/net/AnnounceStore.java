package com.dywatch.app.net;

// 公告本地持久化缓存与已读状态存储（last_read_id 与 cached_json）。

import android.content.Context;
import android.content.SharedPreferences;

public final class AnnounceStore {

    private static final String PREF = "announce";
    private static final String KEY_LAST_READ = "last_read_id";
    private static final String KEY_CACHED = "cached_json";
    private static final String KEY_CACHED_AT = "cached_at";

    /** 进程内是否已自动拉过（主屏多次 onResume 不重复打网络；设置页显式刷新不受此限） */
    private static volatile boolean sFetchedThisProcess;

    private AnnounceStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static String lastReadId(Context c) {
        return sp(c).getString(KEY_LAST_READ, "");
    }

    /** 用户关闭某条公告 → 记已读 */
    public static void markRead(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        sp(c).edit().putString(KEY_LAST_READ, id).apply();
    }

    /** 检查更新页要展示的公告：忽略“已读”，但保留过期/停用判定。 */
    public static AnnounceApi.Announcement current(Context c) {
        String json = sp(c).getString(KEY_CACHED, "");
        if (json == null || json.isEmpty()) return null;
        AnnounceApi.Announcement a = AnnounceApi.parse(json, System.currentTimeMillis());
        if (a == null) return null;
        if (a.showUntil > 0 && System.currentTimeMillis() > a.showUntil) return null;
        return a;
    }

    /** 主屏要展示的公告（来自缓存 + 已读/过期判定）；没有则 null */
    public static AnnounceApi.Announcement pending(Context c) {
        String json = sp(c).getString(KEY_CACHED, "");
        if (json == null || json.isEmpty()) return null;
        AnnounceApi.Announcement a = AnnounceApi.parse(json, System.currentTimeMillis());
        if (!AnnounceApi.shouldShow(a, lastReadId(c), System.currentTimeMillis())) return null;
        return a;
    }

    private static void save(Context c, AnnounceApi.Announcement a) {
        SharedPreferences.Editor e = sp(c).edit().putLong(KEY_CACHED_AT, System.currentTimeMillis());
        if (a == null) {
            e.remove(KEY_CACHED).apply();   // 无公告 → 清缓存（别把旧公告一直挂着）
        } else {
            e.putString(KEY_CACHED, toJson(a)).apply();
        }
    }

    private static String toJson(AnnounceApi.Announcement a) {
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("id", a.id);
        o.addProperty("level", a.level);
        o.addProperty("title", a.title);
        o.addProperty("text", a.text);
        o.addProperty("link", a.link);
        o.addProperty("showUntil", a.showUntil);
        o.addProperty("enabled", true);
        return o.toString();
    }

    /**
     * 后台拉一次公告并落缓存；完成后在主线程回调 done（可为 null）。
     * @param force true=忽略"进程内已拉过"标记（设置页用）；false=进程内只自动拉一次（主屏用）
     */
    public static void refreshInBackground(final Context ctx, final boolean force, final Runnable done) {
        if (!force && sFetchedThisProcess) {
            if (done != null) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(done);
            }
            return;
        }
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AnnounceApi.FetchResult res = new AnnounceApi().fetchResult();
                    if (res.status == AnnounceApi.FetchResult.STATUS_OK) {
                        sFetchedThisProcess = true;
                        save(app, res.announcement);
                    } else if (res.status == AnnounceApi.FetchResult.STATUS_EMPTY) {
                        sFetchedThisProcess = true;
                        save(app, null);
                    }
                } catch (Throwable t) {
                    com.dywatch.app.util.AppLog.i("announce", "拉取异常: " + t.getClass().getSimpleName());
                }
                if (done != null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(done);
                }
            }
        }, "announce-fetch").start();
    }

    /** 仅供测试/调试：重置进程内标记 */
    static void resetFetchedFlagForTest() {
        sFetchedThisProcess = false;
    }
}
