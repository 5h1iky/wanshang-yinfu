package com.dywatch.app.util;

// 后台单线程串行落盘队列：用于状态覆盖写类存储（如 SeenStore / HistoryStore），
// 保证按 FIFO 顺序落盘并避免阻塞主线程；关键崩溃记录仍走同步写路径。

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AsyncDisk {

    private static volatile ExecutorService sExec;

    private AsyncDisk() {}

    /** 提交一次落盘任务；线程池懒建（守护线程，不拖住进程退出） */
    public static void run(Runnable task) {
        if (task == null) return;
        try {
            ExecutorService e = sExec;
            if (e == null) {
                synchronized (AsyncDisk.class) {
                    if (sExec == null) {
                        sExec = Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                            @Override
                            public Thread newThread(Runnable r) {
                                Thread t = new Thread(r, "dywatch-disk");
                                t.setDaemon(true);
                                return t;
                            }
                        });
                    }
                    e = sExec;
                }
            }
            e.execute(task);
        } catch (Throwable ignored) {
            // 线程池都起不来（极端内存压力）也不能让调用方崩：这次落盘丢了就丢了，
            // 下一次记账会写下更新更全的快照。
        }
    }
}
