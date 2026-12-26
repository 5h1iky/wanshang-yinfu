package com.dywatch.app.login;

import com.dywatch.app.web.BridgeToken;

/**
 * 登录会话校验单飞门控（防并发竞态与超时自愈）。
 *
 * 每次发起 profile/self 校验生成独立的一次性 128-bit 令牌，同时承担防伪桥校验与请求匹配职责；
 * 与页面适配令牌完全隔离，确保登录跳转刷新页面适配令牌时不会丢弃在途校验回调。
 */
final class LoginVerifyGate {

    static final long DEFAULT_TIMEOUT_MS = 15_000L;

    private final long mTimeoutMs;
    private volatile boolean mInFlight;
    private volatile String mActiveToken = "";
    private volatile long mStartedAtMs;

    LoginVerifyGate() {
        this(DEFAULT_TIMEOUT_MS);
    }

    LoginVerifyGate(long timeoutMs) {
        mTimeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
    }

    /** 尝试开启新一轮校验；若已有未超时的在途校验则返回 null */
    synchronized String begin(long nowMs) {
        if (mInFlight && (nowMs - mStartedAtMs) < mTimeoutMs) {
            return null;
        }
        String token = BridgeToken.generate();
        mActiveToken = token;
        mStartedAtMs = nowMs;
        mInFlight = true;
        return token;
    }

    /** 当前是否存在在途校验 */
    boolean isInFlight() {
        return mInFlight;
    }

    /** 跨线程快速校验回传令牌是否匹配当前在途校验 */
    boolean matchesActiveToken(String token) {
        return mInFlight && BridgeToken.matches(mActiveToken, token);
    }

    /** 消费本次校验结果；仅当令牌匹配当前在途校验时返回 true 并复位（一次性生效） */
    synchronized boolean complete(String token) {
        if (!mInFlight || !BridgeToken.matches(mActiveToken, token)) {
            return false;
        }
        mInFlight = false;
        mActiveToken = "";
        mStartedAtMs = 0L;
        return true;
    }

    /** 若指定令牌对应的校验仍未结束则按超时复位，返回是否发生了复位 */
    synchronized boolean expireIfActive(String token) {
        if (!mInFlight || !BridgeToken.matches(mActiveToken, token)) {
            return false;
        }
        mInFlight = false;
        mActiveToken = "";
        mStartedAtMs = 0L;
        return true;
    }

    /** 若在途校验已超出超时窗口则复位（用于前后台恢复兜底） */
    synchronized boolean expireIfStale(long nowMs) {
        if (!mInFlight || (nowMs - mStartedAtMs) < mTimeoutMs) {
            return false;
        }
        mInFlight = false;
        mActiveToken = "";
        mStartedAtMs = 0L;
        return true;
    }

    /** 无条件清空状态（宿主页销毁或渲染进程退出时调用） */
    synchronized void reset() {
        mInFlight = false;
        mActiveToken = "";
        mStartedAtMs = 0L;
    }
}
