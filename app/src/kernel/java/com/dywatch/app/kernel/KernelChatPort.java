package com.dywatch.app.kernel;

import android.app.Activity;

import com.dywatch.app.chat.ChatEngine;
import com.dywatch.app.chat.ChatPort;

/**
 * kernel 变体的聊天通道：将私信页面调用路由至 GeckoView + 内置扩展桥。
 */
public final class KernelChatPort implements ChatPort {

    private final Activity mActivity;
    private final ChatEngine.Listener mListener;

    public KernelChatPort(Activity activity, ChatEngine.Listener listener) {
        mActivity = activity;
        mListener = listener;
        GeckoKernel.chatStart(activity, listener);
    }

    @Override
    public void ensureImHome() {
        GeckoKernel.chatStart(mActivity, mListener);
        GeckoKernel.chat(mActivity, "chatEnsureHome", null, null);
    }

    @Override
    public void rebind() {
        GeckoKernel.chatStart(mActivity, mListener);
    }

    @Override
    public void attach(Activity activity) {
        // 内核视图挂载由 GeckoKernel 统一管理
    }

    @Override
    public void detach(Activity activity) {
        // 页面不可见时保留后台内核会话，便于持续接收消息
    }

    @Override
    public void fetchConversations() {
        GeckoKernel.chat(mActivity, "chatList", null, null);
    }

    @Override
    public void fetchMessages() {
        GeckoKernel.chat(mActivity, "chatMessages", null, null);
    }

    @Override
    public void openConversation(String name) {
        GeckoKernel.chat(mActivity, "chatOpen", name, null);
    }

    @Override
    public boolean sendText(String text, SendCallback cb) {
        if (!GeckoKernel.isChatReady()) return false;
        return GeckoKernel.chatSend(mActivity, text, cb);
    }

    @Override
    public boolean isPatchApplied() {
        return true;
    }

    @Override
    public void reloadIm() {
        GeckoKernel.chat(mActivity, "chatReload", null, null);
    }

    @Override
    public void setListenerDetached(ChatEngine.Listener listener) {
        GeckoKernel.clearChatListener(listener);
    }
}
