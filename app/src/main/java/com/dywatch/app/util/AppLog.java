package com.dywatch.app.util;

// 应用内轻量诊断日志：同步写入内存环形缓冲与 logcat（tag=dywatch），
// 并在后台单线程批量追加至 filesDir/app.log（自动按上限截断）。
// 调用方严禁传入 Cookie、令牌、昵称或私信/评论正文。

import android.content.Context;

import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

public final class AppLog {

    /** logcat 过滤用的 tag：adb logcat -s dywatch */
    private static final String LOGCAT_TAG = "dywatch";

    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final int MAX = 200;
    private static Context sCtx;
    private static volatile boolean sLogcatEnabled;
    private static final Object FILE_IO_LOCK = new Object();

    /** 落盘日志大小上限与裁剪保留大小（按行对齐截断，防止占用手表存储） */
    private static final long MAX_FILE_BYTES = 256 * 1024L;
    private static final long KEEP_FILE_BYTES = 128 * 1024L;
    private static final String LOG_FILE = "app.log";

    /** 待落盘队列（跨线程，统一在 AppLog.class 锁下访问） */
    private static final ArrayDeque<String> PENDING = new ArrayDeque<>();
    /** 队列上限：后台线程万一卡死，也不能让内存跟着涨 */
    private static final int PENDING_MAX = 512;
    /** 单次批量写最多合并多少条 */
    private static final int BATCH_MAX = 64;

    private static Thread sWriter;
    /** 缓存的文件当前长度；-1 = 未知，需要真查一次 */
    private static long sFileLen = -1;

    /** 复用的时间戳格式化器（在 AppLog.class 锁保护下使用） */
    private static final SimpleDateFormat STAMP = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private AppLog() {}

    public static synchronized void init(Context ctx) {
        sCtx = ctx.getApplicationContext();
        try {
            sLogcatEnabled = (sCtx.getApplicationInfo().flags
                    & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        } catch (Throwable ignored) {
            sLogcatEnabled = false;
        }
        // 启动时就先看一次（上次运行可能已经涨过线）
        synchronized (FILE_IO_LOCK) {
            try {
                java.io.File f = new java.io.File(sCtx.getFilesDir(), LOG_FILE);
                long len = f.length();
                if (len > MAX_FILE_BYTES) {
                    trim(f, KEEP_FILE_BYTES);
                    len = f.length();
                }
                sFileLen = len;
            } catch (Throwable ignored) {
            }
        }
    }

    public static synchronized void i(String tag, String msg) {
        String line = STAMP.format(new Date()) + " [" + tag + "] " + msg;
        RING.addLast(line);
        while (RING.size() > MAX) RING.removeFirst();
        // 仅在可调试构建同步输出至 logcat，正式发布包仅落盘至应用私有目录
        if (sLogcatEnabled) {
            try {
                android.util.Log.i(LOGCAT_TAG, line);
            } catch (Throwable ignored) {
            }
        }
        if (sCtx == null) return;
        PENDING.addLast(line);
        while (PENDING.size() > PENDING_MAX) PENDING.removeFirst();
        ensureWriter();
        AppLog.class.notifyAll();
    }

    /** 把队列里攒下的日志**同步**写完（崩溃处理器在进程死掉前调用） */
    public static void flush() {
        String batch;
        synchronized (AppLog.class) {
            if (PENDING.isEmpty()) return;
            batch = drain();
        }
        writeBatch(batch);
    }

    private static void ensureWriter() {
        if (sWriter != null) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                writerLoop();
            }
        }, "dywatch-applog");
        t.setDaemon(true);
        sWriter = t;
        t.start();
    }

    private static void writerLoop() {
        while (true) {
            String batch;
            synchronized (AppLog.class) {
                while (PENDING.isEmpty()) {
                    try {
                        AppLog.class.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                batch = drain();
            }
            writeBatch(batch);
        }
    }

    /** 取出并拼好当前队列（调用方必须持有 AppLog.class 锁） */
    private static String drain() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        while (!PENDING.isEmpty() && n < BATCH_MAX) {
            sb.append(PENDING.pollFirst()).append('\n');
            n++;
        }
        return sb.toString();
    }

    /** 真正的落盘（后台线程 / flush；失败静默——日志系统自己不能成为故障源） */
    private static void writeBatch(String batch) {
        if (batch == null || batch.isEmpty()) return;
        final Context ctx;
        synchronized (AppLog.class) {
            ctx = sCtx;
        }
        if (ctx == null) return;
        try {
            byte[] bytes = batch.getBytes("UTF-8");
            java.io.File f = new java.io.File(ctx.getFilesDir(), LOG_FILE);
            synchronized (FILE_IO_LOCK) {
                if (sFileLen < 0) sFileLen = f.length();
                if (sFileLen > MAX_FILE_BYTES) {
                    if (trim(f, KEEP_FILE_BYTES)) sFileLen = f.length();
                }
                try (FileOutputStream fos = ctx.openFileOutput(LOG_FILE, Context.MODE_APPEND)) {
                    fos.write(bytes);
                }
                sFileLen += bytes.length;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把日志文件砍到只剩最后 keepBytes 字节，**按行对齐**（丢掉第一行那个被切一半的残行，
     * 否则 UTF-8 多字节字符会被截断成乱码）。纯 java.io，不依赖 Android → 可 JVM 单测。
     *
     * @return 是否真的裁剪过
     */
    static boolean trim(java.io.File f, long keepBytes) {
        if (f == null || !f.isFile() || keepBytes <= 0) return false;
        long len = f.length();
        if (len <= keepBytes) return false;
        java.io.RandomAccessFile raf = null;
        try {
            raf = new java.io.RandomAccessFile(f, "rw");
            long start = len - keepBytes;
            raf.seek(start);
            byte[] buf = new byte[(int) (len - start)];
            raf.readFully(buf);
            String tail = new String(buf, "UTF-8");
            int nl = tail.indexOf('\n');
            if (nl >= 0) {
                tail = tail.substring(nl + 1);   // 丢掉被切一半的那行
            }
            byte[] out = tail.getBytes("UTF-8");
            raf.setLength(0);
            raf.seek(0);
            raf.write(out);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (raf != null) raf.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 最近 n 条日志（倒序拼接，给诊断页/错误提示用） */
    public static synchronized String tail(int n) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String s : RING) {
            if (RING.size() - i <= n) sb.append(s).append('\n');
            i++;
        }
        return sb.toString();
    }

    /** 读取落盘日志末尾最近 maxLines 行（保留重启/刷流前的关键诊断记录，失败回退内存缓冲） */
    public static String tailFromDisk(int maxLines) {
        flush();
        final Context ctx;
        synchronized (AppLog.class) {
            ctx = sCtx;
        }
        if (ctx == null || maxLines <= 0) return tail(Math.max(1, maxLines));
        synchronized (FILE_IO_LOCK) {
            java.io.File f = new java.io.File(ctx.getFilesDir(), LOG_FILE);
            if (!f.isFile() || f.length() <= 0) return tail(maxLines);
            java.io.RandomAccessFile raf = null;
            try {
                raf = new java.io.RandomAccessFile(f, "r");
                long len = raf.length();
                long readBytes = Math.min(len, MAX_FILE_BYTES);
                raf.seek(len - readBytes);
                byte[] buf = new byte[(int) readBytes];
                raf.readFully(buf);
                String text = new String(buf, "UTF-8");
                if (len > readBytes) {
                    int firstNl = text.indexOf('\n');
                    if (firstNl >= 0) text = text.substring(firstNl + 1);
                }
                String[] lines = text.split("\n");
                java.util.ArrayList<String> kept = new java.util.ArrayList<>();
                for (String ln : lines) {
                    if (ln.isEmpty()
                            || ln.contains("[imapi] 非文本消息")
                            || ln.contains("[feed] 选档 ")
                            || ln.contains("[feed] 头像加载")
                            || ln.contains("[feed] 封面加载")
                            || ln.contains("[feed] 播放状态:")
                            || ln.contains("[feed] 播放器状态:")
                            || ln.contains("[marquee]")
                            || ln.contains("[cache] 预加载")) {
                        continue;
                    }
                    kept.add(ln);
                }
                int from = Math.max(0, kept.size() - maxLines);
                StringBuilder sb = new StringBuilder();
                for (int i = from; i < kept.size(); i++) {
                    sb.append(kept.get(i)).append('\n');
                }
                if (sb.length() > 0) return sb.toString();
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (raf != null) raf.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return tail(maxLines);
    }
}
