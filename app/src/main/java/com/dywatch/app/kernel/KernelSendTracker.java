package com.dywatch.app.kernel;

/**
     * 内核通道单飞发送追踪器（纯 Java，与 {@link com.dywatch.app.chat.ChatEngine} 发送状态机对齐）。
     *
     * 为每次发送分配唯一 reqId 并绑定一次性终态回调，静默忽略迟到或失配事件。
     */
public final class KernelSendTracker {

    public interface Callback {
        void onResult(boolean ok, String detail, String text);
    }

    public static final class Delivery {
        public final Callback callback;
        public final boolean ok;
        public final String detail;
        public final String text;

        Delivery(Callback callback, boolean ok, String detail, String text) {
            this.callback = callback;
            this.ok = ok;
            this.detail = detail == null ? "" : detail;
            this.text = text == null ? "" : text;
        }
    }

    private int mSeq;
    private String mReqId = "";
    private String mText = "";
    private Callback mCb;

    /** 登记一次新的在途发送，返回唯一 reqId；新发送会覆盖旧的未完成登记。 */
    public synchronized String begin(String text, Callback cb) {
        String reqId = "ks" + (++mSeq);
        mReqId = reqId;
        mText = text == null ? "" : text;
        mCb = cb;
        return reqId;
    }

    /**
     * 桥返回 sent 或带 reqId 的 error 时调用。
     *
     * @return 命中当前在途发送且存在回调时返回 Delivery（调用方切主线程派发）；否则 null。
     */
    public synchronized Delivery complete(String reqId, boolean ok, String detail) {
        if (reqId == null || reqId.isEmpty() || !reqId.equals(mReqId)) {
            return null;
        }
        Callback cb = mCb;
        String text = mText;
        clearLocked();
        return cb == null ? null : new Delivery(cb, ok, detail, text);
    }

    /** 指定 reqId 超时；若已被新发送替换或已收到回包则返回 null。 */
    public synchronized Delivery timeout(String reqId, String detail) {
        return complete(reqId, false, detail);
    }

    /** 当前是否仍有在途发送。 */
    public synchronized boolean isInFlight() {
        return !mReqId.isEmpty();
    }

    /** 当前在途 reqId（无在途时返回空串）。 */
    public synchronized String currentReqId() {
        return mReqId;
    }

    /** 退出登录 / 解除页面监听时清空在途状态，阻止旧回调投递到已销毁页面。 */
    public synchronized void clear() {
        clearLocked();
    }

    private void clearLocked() {
        mReqId = "";
        mText = "";
        mCb = null;
    }

    /**
     * 日志脱敏：去掉 URL query（防止 token/参数落盘）。
     */
    public static String sanitizeUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        int q = url.indexOf('?');
        int h = url.indexOf('#');
        int cut = url.length();
        if (q >= 0 && q < cut) cut = q;
        if (h >= 0 && h < cut) cut = h;
        return url.substring(0, cut);
    }

    /** 返回响应头部的脱敏分类标签，禁止记录未知响应原文 */
    public static String classifyResponseHead(String head) {
        if (head == null || head.isEmpty()) return "";
        if (head.contains("用户未登录")) return "未登录";
        if (head.contains("blocked")) return "blocked";
        if (head.contains("NetworkError")) return "网络错误";
        if (head.contains("\"status_code\":0") || head.contains("status_code\":0")) return "ok";
        return "other";
    }
}
