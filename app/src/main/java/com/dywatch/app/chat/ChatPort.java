package com.dywatch.app.chat;

import android.app.Activity;

/**
 * 聊天通道接缝（0.9.0 双构建）。
 *
 * 两个变体共用同一套聊天页面（会话列表 / 聊天页），底层通道不同：
 *   - webview 变体：{@link ChatEngine}（隐藏 WebView + JS 桥，现有路径，一行不改）；
 *   - kernel 变体：{@code KernelChatPort}（GeckoView + WebExtension，反射装配）。
 *
 * 这样 UI 只依赖这一个接口，不必在 Activity 里到处写 if (kernel)。
 */
public interface ChatPort {

    /** 把引擎归位到私信页（会被上一次互动留在视频页） */
    void ensureImHome();

    /** 页面回到前台时把结果监听者重新绑到当前页（内核线需要，WebView 线无需处理） */
    void rebind();

    /** 页面可见/恢复时的通道附着（WebView 线需要，内核线无需处理） */
    void attach(Activity activity);

    /** 页面不可见时的通道解绑（WebView 线需要，内核线保持后台页面） */
    void detach(Activity activity);

    void fetchConversations();

    void fetchMessages();

    void openConversation(String name);

    /**
     * 按稳定身份打开会话。
     *
     * @param key  稳定定位键（原生通道为 conversation_id，网页通道为页面行键）
     * @param name 显示名称，仅用于展示或网页通道兼容，禁止前缀模糊匹配
     */
    default void openConversation(String key, String name) {
        openConversation(name);
    }

    /**
     * 当前通道的“空会话列表”是否可信。
     *
     * 原生 API 的 init 成功返回 0 条 = 真实 0 会话，应直接显示空态；
     * DOM / kernel 通道的 0 条可能只是页面还没渲染完，必须继续走等待/重试诊断。
     */
    default boolean isConvListAuthoritative() {
        return false;
    }

    /**
     * 发送一条文本消息。
     *
     * @param cb 非空时在收到服务端/通道终态或超时后回调
     * @return false 表示通道未就绪或参数无效未发出（UI 不应追加本地回声）；true 表示已受理
     */
    boolean sendText(String text, SendCallback cb);

    /** 是否已应用语法补丁：WebView 线用于提示状态机；内核线恒 true（不需要补丁） */
    boolean isPatchApplied();

    /** 网络恢复后重载私信页 */
    void reloadIm();

    /** 页面销毁时解除监听（引擎本身可能复用，不能连带销毁） */
    void setListenerDetached(ChatEngine.Listener listener);

    /** 文本发送终态回调；ok=false 时 UI 应撤回乐观气泡并回填草稿 */
    interface SendCallback {
        /**
         * @param ok     true = 服务端已接受；false = 已尝试但失败
         * @param detail 失败原因（给用户看的一句话；成功时为空）
         * @param text   这次发送的原文（UI 用来定位是哪条气泡）
         */
        void onSendResult(boolean ok, String detail, String text);
    }
}
