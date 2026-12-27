package com.dywatch.app.chat;

// 旧内核私信 JS 语法补丁的本地磁盘缓存。
// 以去除 query 的规范化 host+path SHA-256 哈希为键原子落盘，避免低性能手表重复改写脚本并防止半截文件损坏缓存。

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

public final class JsPatchCache {

    /**
     * 补丁逻辑版本号：改写规则或缓存键格式变更时递增，自动淘汰旧缓存产物。
     */
    public static final int PATCH_VERSION = 4;

    private final File mDir;

    public JsPatchCache(File dir) {
        mDir = dir;
        if (mDir != null && !mDir.exists()) mDir.mkdirs();
    }

    /** 缓存键：补丁版本 + 去 query/fragment 后的完整规范化 URL SHA-256 摘要 */
    public static String keyOf(String url) {
        if (url == null) return "v" + PATCH_VERSION + "_null";
        String s = url.trim();
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        return "v" + PATCH_VERSION + "_" + sha256Hex16(s.toLowerCase(Locale.US));
    }

    private static String sha256Hex16(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format(Locale.US, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(input.hashCode() & 0xFFFFFFFFL);
        }
    }

    /** 读缓存；未命中、0 字节损坏或异常返回 null */
    public String load(String url) {
        if (mDir == null) return null;
        File f = fileFor(url);
        if (f == null || !f.exists()) return null;
        if (f.length() <= 0) {
            delete(f);
            return null;
        }
        try {
            String s = readAll(f);
            if (s.isEmpty()) {
                delete(f);
                return null;
            }
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 原子写缓存：先写入同目录临时文件再 renameTo 覆盖，防止并发读到半截脚本 */
    public void save(String url, String js) {
        if (mDir == null || js == null || js.isEmpty()) return;
        File target = fileFor(url);
        if (target == null) return;
        File tmp = new File(mDir, target.getName() + ".tmp." + Thread.currentThread().getId());
        boolean moved = false;
        try {
            byte[] data = js.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = new FileOutputStream(tmp)) {
                os.write(data);
                os.flush();
            }
            if (tmp.renameTo(target)) {
                moved = true;
            } else {
                // Windows/部分文件系统中目标已存在时需先删除再重命名
                if (target.exists() && target.delete() && tmp.renameTo(target)) {
                    moved = true;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (!moved) delete(tmp);
        }
    }

    /** 清掉全部缓存 */
    public void clear() {
        if (mDir == null) return;
        File[] fs = mDir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isFile()) delete(f);
        }
    }

    /**
     * 清理过期版本缓存与残余临时文件，并按容量上限从最旧文件开始淘汰。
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
            if (!f.getName().startsWith(keepPrefix) || !f.getName().endsWith(".js") || f.length() <= 0) {
                if (delete(f)) deleted++;
            } else {
                alive.add(f);
            }
        }
        if (maxTotalBytes > 0) {
            long total = 0;
            for (File f : alive) total += f.length();
            if (total > maxTotalBytes) {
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
        try (InputStream is = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
