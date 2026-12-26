package com.dywatch.app.util;

import java.util.concurrent.atomic.AtomicBoolean;

/** 基于 CAS 的轻量单飞防重闸门，防止慢网络操作连点触发重复请求或重复跳转。 */
public final class InFlightGuard {

    private final AtomicBoolean inFlight = new AtomicBoolean(false);

    /** @return true 表示本次拿到了执行权；false 表示已有任务在途。 */
    public boolean tryAcquire() {
        return inFlight.compareAndSet(false, true);
    }

    /** 任务结束必须调用（放在所有退出路径上）。重复 release 是幂等的。 */
    public void release() {
        inFlight.set(false);
    }

    public boolean isInFlight() {
        return inFlight.get();
    }
}
