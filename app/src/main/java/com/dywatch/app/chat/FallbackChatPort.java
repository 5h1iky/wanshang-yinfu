package com.dywatch.app.chat;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.chat.model.Conversation;
import com.dywatch.app.kernel.KernelSeam;
import com.dywatch.app.util.AppLog;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * kernel 变体的聊天通道包装：优先内核，内核启动失败/超时后自动切回系统 WebView。
 *
 * 为什么需要这一层：
 *   - {@link KernelChatPort} 只证明“类存在”，不能证明 GeckoView 运行时真的起来了；
 *   - 如果扩展/页面起不来，单靠 KernelChatPort 会让聊天页一直转圈；
 *   - 用户装 kernel 版是为了更稳，不是为了让聊天不可用，所以失败必须能回到旧通道。
 *
 * 切换只发生一次：一旦进入 WebView 通道，本次页面生命周期内不再尝试内核，避免
 * 两边来回抢同一个聊天页。下次重新进页面会重新创建 FallbackChatPort，再给内核一次机会。
 */
final class FallbackChatPort implements ChatPort {

    /** 手表上 Gecko 冷启动比手机慢，给 35 秒；超过这个时间还没 ready 才回落。 */
    private static final long KERNEL_READY_TIMEOUT_MS = 35_000L;

    /** 内核通道首屏拿到会话数据的超时阈值（75 秒），超时后自动回落至系统 WebView */
    private static final long KERNEL_DATA_TIMEOUT_MS = 75_000L;

    private final Activity mActivity;
    private final ChatEngine.Listener mOuter;
    private final Handler mMain = new Handler(Looper.getMainLooper());

    private ChatPort mKernel;
    private ChatPort mWeb;
    private boolean mUsingKernel;
    private boolean mKernelReady;
    private boolean mAttached;
    private boolean mDetached;
    private boolean mKernelGotData;
    private boolean mNeedWebFetch;

    /** 进程内会话/消息缓存：用于二次进入快速首显，后台刷新超时时触发内核页重载 */
    private static List<Conversation> sConvCache;
    private static final Map<String, List<ChatMessage>> sMsgCache = new HashMap<>();
    private String mCurrentConv;
    private boolean mConvResponseThisRound;
    private boolean mReviveScheduled;
    private SendCallback mPendingKernelSendCb;
    private String mPendingKernelSendText = "";

    /** 退出登录时清空进程内静态会话与消息缓存，防止账号切换后数据串显 */
    static synchronized void clearCaches() {
        sConvCache = null;
        sMsgCache.clear();
    }

    private static synchronized List<Conversation> readConvCache() {
        return sConvCache;
    }

    private static synchronized void writeConvCache(List<Conversation> list) {
        sConvCache = list;
    }

    private static synchronized List<ChatMessage> readMsgCache(String convKey) {
        return convKey == null ? null : sMsgCache.get(convKey);
    }

    private static synchronized void writeMsgCache(String convKey, List<ChatMessage> list) {
        if (convKey != null && list != null && !list.isEmpty()) {
            sMsgCache.put(convKey, list);
        }
    }

    private final Runnable mRevive = new Runnable() {
        @Override
        public void run() {
            mReviveScheduled = false;
            if (!mUsingKernel || mDetached || mConvResponseThisRound) return;
            AppLog.i("kernel", "内核页无响应，后台重载一次（列表继续用缓存）");
            try {
                active().reloadIm();
            } catch (Throwable t) {
                AppLog.i("kernel", "后台重载内核页失败: " + t);
            }
        }
    };

    private final Runnable mTimeout = new Runnable() {
        @Override
        public void run() {
            if (mUsingKernel && !mKernelReady && mAttached && !mDetached
                    && !mActivity.isFinishing()) {
                switchToWebView("内核启动超时（" + (KERNEL_READY_TIMEOUT_MS / 1000) + "s）");
            }
        }
    };

    /** 内核 ready 了但一直拿不到会话数据：说明这一路实际上不可用，切回 WebView。 */
    private final Runnable mDataTimeout = new Runnable() {
        @Override
        public void run() {
            if (mUsingKernel && !mKernelGotData && mAttached && !mDetached
                    && !mActivity.isFinishing()) {
                switchToWebView("内核 " + (KERNEL_DATA_TIMEOUT_MS / 1000) + "s 未拿到会话数据");
            }
        }
    };

    FallbackChatPort(Activity activity, ChatEngine.Listener listener) {
        mActivity = activity;
        mOuter = listener;
        mKernel = KernelSeam.chatPort(activity, mKernelCallbacks);
        mUsingKernel = mKernel != null;
        if (!mUsingKernel) {
            // 反射失败：直接走 WebView，不让用户看到“内核构建却聊不了天”。
            mWeb = new WebViewChatPort(activity, mWebCallbacks);
        }
    }

    private ChatPort active() {
        return mUsingKernel ? mKernel : mWeb;
    }

    @Override
    public void ensureImHome() {
        active().ensureImHome();
        scheduleKernelTimeout();
    }

    @Override
    public void rebind() {
        active().rebind();
        scheduleKernelTimeout();
    }

    @Override
    public void attach(Activity activity) {
        mAttached = true;
        active().attach(activity);
        scheduleKernelTimeout();
    }

    @Override
    public void detach(Activity activity) {
        mAttached = false;
        mMain.removeCallbacks(mTimeout);
        mMain.removeCallbacks(mDataTimeout);
        mMain.removeCallbacks(mRevive);
        mReviveScheduled = false;
        active().detach(activity);
    }

    @Override
    public void fetchConversations() {
        List<Conversation> cached = readConvCache();
        if (mUsingKernel && cached != null && !cached.isEmpty()) {
            // 先秒显上次的列表，别让用户对着转圈等内核重新拉
            mOuter.onConversations(cached);
            mConvResponseThisRound = false;
            if (!mReviveScheduled) {
                mReviveScheduled = true;
                mMain.postDelayed(mRevive, 5_000L);
            }
        }
        active().fetchConversations();
        scheduleDataTimeout();
    }

    @Override
    public void fetchMessages() {
        if (mUsingKernel && mCurrentConv != null) {
            List<ChatMessage> cached = readMsgCache(mCurrentConv);
            if (cached != null && !cached.isEmpty()) mOuter.onMessages(cached);
        }
        active().fetchMessages();
    }

    @Override
    public void openConversation(String name) {
        openConversation(null, name);
    }

    @Override
    public void openConversation(String key, String name) {
        // 缓存键优先用稳定 key（原生通道=conversation_id）；老通道没有 key 时退回 name。
        mCurrentConv = (key != null && !key.isEmpty()) ? key : name;
        if (mUsingKernel && mCurrentConv != null) {
            List<ChatMessage> cached = readMsgCache(mCurrentConv);
            if (cached != null && !cached.isEmpty()) mOuter.onMessages(cached);
        }
        active().openConversation(key, name);
    }

    @Override
    public boolean isConvListAuthoritative() {
        // 只有原生 API 的 0 条是权威结果；内核/DOM 的 0 条仍要等待重试。
        return active().isConvListAuthoritative();
    }

    @Override
    public boolean sendText(String text, final SendCallback cb) {
        if (!mUsingKernel || cb == null) {
            return active().sendText(text, cb);
        }
        final SendCallback wrapped = new SendCallback() {
            @Override
            public void onSendResult(boolean ok, String detail, String sentText) {
                if (mPendingKernelSendCb == cb) {
                    mPendingKernelSendCb = null;
                    mPendingKernelSendText = "";
                }
                cb.onSendResult(ok, detail, sentText);
            }
        };
        mPendingKernelSendCb = cb;
        mPendingKernelSendText = text == null ? "" : text;
        boolean accepted = active().sendText(text, wrapped);
        if (!accepted && mPendingKernelSendCb == cb) {
            mPendingKernelSendCb = null;
            mPendingKernelSendText = "";
        }
        return accepted;
    }

    @Override
    public boolean isPatchApplied() {
        return active().isPatchApplied();
    }

    @Override
    public void reloadIm() {
        active().reloadIm();
    }

    @Override
    public void setListenerDetached(ChatEngine.Listener listener) {
        mDetached = true;
        mMain.removeCallbacks(mTimeout);
        mMain.removeCallbacks(mDataTimeout);
        mMain.removeCallbacks(mRevive);
        mReviveScheduled = false;
        mPendingKernelSendCb = null;
        mPendingKernelSendText = "";
        if (mUsingKernel && mKernel != null) {
            mKernel.setListenerDetached(mKernelCallbacks);
        } else if (mWeb != null) {
            mWeb.setListenerDetached(mWebCallbacks);
        }
    }

    private void scheduleKernelTimeout() {
        mMain.removeCallbacks(mTimeout);
        if (mUsingKernel && !mKernelReady && mAttached && !mDetached) {
            mMain.postDelayed(mTimeout, KERNEL_READY_TIMEOUT_MS);
        }
    }

    private void scheduleDataTimeout() {
        if (!mUsingKernel || mKernelGotData || !mAttached || mDetached) return;
        mMain.removeCallbacks(mDataTimeout);
        mMain.postDelayed(mDataTimeout, KERNEL_DATA_TIMEOUT_MS);
    }

    /**
     * 切到 WebView。只在主线程调用（超时 Handler / Gecko 的 UI 回调都在主线程）。
     * 切之前先解除内核监听，避免旧内核的迟到结果串到新通道。
     */
    private void switchToWebView(String why) {
        if (!mUsingKernel || mDetached) return;
        mUsingKernel = false;
        mKernelReady = false;
        mNeedWebFetch = true;
        mMain.removeCallbacks(mTimeout);
        mMain.removeCallbacks(mDataTimeout);
        mMain.removeCallbacks(mRevive);
        mReviveScheduled = false;

        AppLog.i("kernel", "聊天内核不可用，回落 WebView：" + why);
        SendCallback pendingCb = mPendingKernelSendCb;
        String pendingText = mPendingKernelSendText;
        mPendingKernelSendCb = null;
        mPendingKernelSendText = "";
        if (pendingCb != null) {
            pendingCb.onSendResult(false, "内核通道切换，请重试发送", pendingText);
        }

        ChatPort old = mKernel;
        mKernel = null;
        if (old != null) {
            try {
                old.setListenerDetached(mKernelCallbacks);
            } catch (Throwable t) {
                AppLog.i("kernel", "解除内核聊天监听失败: " + t.getClass().getSimpleName());
            }
        }

        mOuter.onEngineWaiting("内核聊天未就绪，已切回系统 WebView…");
        mWeb = new WebViewChatPort(mActivity, mWebCallbacks);
        if (mAttached) mWeb.attach(mActivity);
        mWeb.ensureImHome();
    }

    private final ChatEngine.Listener mKernelCallbacks = new ChatEngine.Listener() {
        @Override
        public void onEngineReady() {
            if (!mUsingKernel) return;
            mKernelReady = true;
            mMain.removeCallbacks(mTimeout);
            mOuter.onEngineReady();
        }

        @Override
        public void onMessages(List<ChatMessage> list) {
            if (!mUsingKernel) return;
            if (list != null && !list.isEmpty() && mCurrentConv != null) {
                writeMsgCache(mCurrentConv, list);
            }
            mOuter.onMessages(list);
        }

        @Override
        public void onConversations(List<Conversation> list) {
            if (!mUsingKernel) return;
            mConvResponseThisRound = true;
            mMain.removeCallbacks(mRevive);
            mReviveScheduled = false;
            if (list != null && !list.isEmpty()) {
                mKernelGotData = true;
                writeConvCache(list);
                mMain.removeCallbacks(mDataTimeout);
            }
            mOuter.onConversations(list);
        }

        @Override
        public void onComments(List<Comment> list) {
            if (mUsingKernel) mOuter.onComments(list);
        }

        @Override
        public void onCommentsMore(List<Comment> list, boolean atEnd) {
            if (mUsingKernel) mOuter.onCommentsMore(list, atEnd);
        }

        @Override
        public void onAuth(boolean ok, String message) {
            if (mUsingKernel) mOuter.onAuth(ok, message);
        }

        @Override
        public void onEngineError(String err) {
            if (!mUsingKernel) return;
            AppLog.i("kernel", "内核聊天错误，准备回落 WebView: " + err);
            switchToWebView("内核错误: " + err);
        }

        @Override
        public void onEngineWaiting(String why) {
            if (mUsingKernel) mOuter.onEngineWaiting(why);
        }
    };

    private final ChatEngine.Listener mWebCallbacks = new ChatEngine.Listener() {
        @Override
        public void onEngineReady() {
            if (mUsingKernel || mDetached) return;
            // ChatEngine 单例已就绪时会在 WebViewChatPort 构造期内同步回调，须延后到队尾确保 mWeb 已赋值
            mMain.post(new Runnable() {
                @Override
                public void run() {
                    if (mUsingKernel || mDetached || mWeb == null) return;
                    if (mNeedWebFetch) {
                        mNeedWebFetch = false;
                        mWeb.fetchConversations();
                    }
                    mOuter.onEngineReady();
                }
            });
        }

        @Override
        public void onMessages(List<ChatMessage> list) {
            if (!mUsingKernel) mOuter.onMessages(list);
        }

        @Override
        public void onConversations(List<Conversation> list) {
            if (!mUsingKernel) mOuter.onConversations(list);
        }

        @Override
        public void onComments(List<Comment> list) {
            if (!mUsingKernel) mOuter.onComments(list);
        }

        @Override
        public void onCommentsMore(List<Comment> list, boolean atEnd) {
            if (!mUsingKernel) mOuter.onCommentsMore(list, atEnd);
        }

        @Override
        public void onAuth(boolean ok, String message) {
            if (!mUsingKernel) mOuter.onAuth(ok, message);
        }

        @Override
        public void onEngineError(String err) {
            if (!mUsingKernel) mOuter.onEngineError(err);
        }

        @Override
        public void onEngineWaiting(String why) {
            if (!mUsingKernel) mOuter.onEngineWaiting(why);
        }
    };
}
