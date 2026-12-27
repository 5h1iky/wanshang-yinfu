package com.dywatch.app.chat;

import android.app.Activity;

/**
 * WebView 变体的聊天通道：只是 {@link ChatEngine} 的薄适配，行为与 0.9.0 之前完全一致。
 */
final class WebViewChatPort implements ChatPort {

    private final ChatEngine mEngine;
    private final ChatEngine.Listener mListener;

    WebViewChatPort(Activity activity, ChatEngine.Listener listener) {
        mListener = listener;
        mEngine = ChatEngine.getInstance(activity, listener);
    }

    @Override
    public void ensureImHome() {
        mEngine.ensureImHome();
    }

    @Override
    public void rebind() {
        if (mEngine != null && mListener != null) {
            mEngine.rebindListener(mListener);
        }
    }

    @Override
    public void attach(Activity activity) {
        ChatEngine.attachTo(activity);
    }

    @Override
    public void detach(Activity activity) {
        ChatEngine.detachFrom(activity);
    }

    @Override
    public void fetchConversations() {
        mEngine.fetchConversations();
    }

    @Override
    public void fetchMessages() {
        mEngine.fetchMessages();
    }

    @Override
    public void openConversation(String name) {
        mEngine.openConversation(name);
    }

    @Override
    public boolean sendText(String text, final SendCallback cb) {
        // 仅在引擎已就绪时受理发送，未就绪返回 false 阻止 UI 插入乐观气泡
        if (mEngine == null || !mEngine.isReady()) return false;
        // 私信链路修复：WebView 通道也要有确定回调（桥的 sent / error / 20s 超时三选一），
        // 否则 ChatActivity 的发送锁只能靠 UI 超时兜底，状态会一直 pending。
        mEngine.sendText(text, cb == null ? null : new ChatEngine.SendListener() {
            @Override
            public void onSendResult(boolean ok, String detail, String text2) {
                cb.onSendResult(ok, detail, text2);
            }
        });
        return true;
    }

    @Override
    public boolean isPatchApplied() {
        return mEngine.isPatchApplied();
    }

    @Override
    public void reloadIm() {
        mEngine.reloadIm();
    }

    @Override
    public void setListenerDetached(ChatEngine.Listener listener) {
        mEngine.setListenerDetached(listener);
    }
}
