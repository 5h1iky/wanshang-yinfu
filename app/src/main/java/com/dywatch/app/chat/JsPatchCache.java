package com.dywatch.app.chat;

// 旧内核私信 JS 语法补丁的本地磁盘缓存。
// 以去除 query 的 URL 哈希为键存储在应用缓存目录，避免低性能手表每次进入聊天重复改写大体积脚本。

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public final class JsPatchCache {

    /**
     * 补丁逻辑版本号：**改写规则一变就必须 +1**。
     * 否则旧的（可能是错的）改写产物会一直命中缓存，排查时会误以为"补丁无效"，
     * 而清理缓存又只能用 pm clear（会连登录态一起清掉，代价太大）。
     * 历史：v1 的类字段规则误伤 switch 的 break;，产物被改坏；v2 修掉。
     */
    public static final int PATCH_VERSION = 3;

    private final File mDir;

    public JsPatchCache(File dir) {
        mDir = dir;
        if (mDir != null && !mDir.exists()) mDir.mkdirs();
    }

    /** 缓存键：补丁版本 + 文件名哈希（不含 query，避免签名参数变化导致永不命中） */
    public static String keyOf(String url) {
        if (url == null) return "v" + PATCH_VERSION + "_null";
        String s = url;
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        // 只取末段文件名（含版本号 hash），足够区分
        int slash = s.lastIndexOf('/');
        String name = slash >= 0 ? s.substring(slash + 1) : s;
        return "v" + PATCH_VERSION + "_" + Math.abs(name.hashCode()) + "_" + name.length();
    }

    /** 读缓存；未命中/异常返回 null */
    public String load(String url) {
        if (mDir == null) return null;
        File f = fileFor(url);
        if (f == null || !f.exists()) return null;
        try {
            return readAll(f);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 写缓存；失败静默（缓存不是正确性依赖） */
    public void save(String url, String js) {
        if (mDir == null || js == null) return;
        File f = fileFor(url);
        if (f == null) return;
        try {
            OutputStream os = new FileOutputStream(f);
            os.write(js.getBytes("UTF-8"));
            os.close();
        } catch (Throwable ignored) {
        }
    }

    /** 清掉全部缓存（设置里可挂"清理缓存"；也便于补丁逻辑升级后强制重算） */
    public void clear() {
        if (mDir == null) return;
        File[] fs = mDir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isFile()) {
                try { f.delete(); } catch (Throwable ignored) { }
            }
        }
    }

    /**
     * 清理过期版本缓存并按容量上限从最旧文件开始淘汰。
     *
     * @param maxTotalBytes 最大保留总字节数；<=0 表示仅清理非当前补丁版本文件
     * @return 已删除的文件数量
     */
    public int pruneStale(long maxTotalBytes) {
        if (mDir == null) return 0;
        File[] fs = mDir.listFiles();
        if (fs == null) return 0;
        int deleted = 0;
        final String keepPrefix = "jsp_v" + PATCH_VERSION + "_";
        java.util.List<File> alive = new java.util.ArrayList<>();
        for (File f : fs) {
            if (!f.isFile()) continue;
            if (!f.getName().startsWith(keepPrefix)) {
                if (delete(f)) deleted++;
            } else {
                alive.add(f);
            }
        }
        if (maxTotalBytes > 0) {
            long total = 0;
            for (File f : alive) total += f.length();
            if (total > maxTotalBytes) {
                // 最旧的先走（lastModified 升序）
                java.util.Collections.sort(alive, new java.util.Comparator<File>() {
                    @Override public int compare(File a, File b) {
                        return Long.compare(a.lastModified(), b.lastModified());
                    }
                });
                for (File f : alive) {
                    if (total <= maxTotalBytes) break;
                    long len = f.length();
                    if (delete(f)) {
                        total -= len;
                        deleted++;
                    }
                }
            }
        }
        return deleted;
    }

    private static boolean delete(File f) {
        try {
            return f.delete();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private File fileFor(String url) {
        if (mDir == null) return null;
        return new File(mDir, "jsp_" + keyOf(url) + ".js");
    }

    private static String readAll(File f) throws Exception {
        InputStream is = new FileInputStream(f);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }
}
