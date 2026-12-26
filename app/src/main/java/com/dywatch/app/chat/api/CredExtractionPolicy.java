package com.dywatch.app.chat.api;

/**
 * 凭证提取轮询状态机（纯 Java，支持 JVM 单元测试）。
 *
 * 规则：完整凭证优先返回 COMPLETE；未完整且未超时返回 WAIT；仅达到总超时才返回 TIMEOUT。
 */
public final class CredExtractionPolicy {

    public enum Decision {
        WAIT,
        COMPLETE,
        TIMEOUT
    }

    private CredExtractionPolicy() {}

    public static Decision decide(boolean complete, long elapsedMs, long timeoutMs) {
        if (complete) return Decision.COMPLETE;
        if (timeoutMs > 0 && elapsedMs >= timeoutMs) return Decision.TIMEOUT;
        return Decision.WAIT;
    }
}
