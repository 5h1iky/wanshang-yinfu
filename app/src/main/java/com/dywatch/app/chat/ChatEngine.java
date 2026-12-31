package com.dywatch.app.chat;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.chat.model.Conversation;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.dywatch.app.web.SecureWebViewClient;
import com.dywatch.app.web.TouchShield;
import com.dywatch.app.web.WebOriginPolicy;
import com.dywatch.app.web.WebViewBaseline;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局单例 WebView 协议引擎。
 *
 * 承载需要官方页面 SDK 签名与风控票据的互动操作（点赞/收藏/评论）以及网页兜底私信通道，
 * 通过安全基线限制导航域、隔离触摸并校验每次桥回调的随机文档令牌。
 */
public class ChatEngine {

    public interface Listener {
        void onEngineReady();
        void onMessages(List<ChatMessage> list);
        void onConversations(List<Conversation> list);
        void onComments(List<Comment> list);
        /** 评论加载更多追加结果；atEnd=true 表示已到底 */
        void onCommentsMore(List<Comment> list, boolean atEnd);
        void onAuth(boolean ok, String message);
        void onEngineError(String err);
        /** 引擎尚在初始化/预热中，UI 应显示等待态而非报错 */
        void onEngineWaiting(String why);
    }

    /** 一次性互动动作（点赞/收藏/评论）结果回调 */
    public interface ActionListener {
        void onActionResult(String action, boolean ok, String detail);
    }

    /** 文本发送结果回调（必定在成功、失败或超时时触发一次终态） */
    public interface SendListener {
        void onSendResult(boolean ok, String detail, String text);
    }

    public static final String BRIDGE_NAME = "AndroidBridge";
    private static final String TAG = "engine";
    private static final String MESSAGES_URL = "https://www.douyin.com/chat";
    private static final long SEND_TIMEOUT_MS = 20_000L;

    private static ChatEngine sInstance;

    public static synchronized ChatEngine getInstance(Context ctx, Listener listener) {
        return getInstance(ctx, listener, null);
    }

    /**
     * 获取全局单例引擎。
     *
     * @param initialUrl 仅首次创建时生效；传入 null 时默认加载私信页
     */
    public static synchronized ChatEngine getInstance(Context ctx, Listener listener, String initialUrl) {
        if (sInstance == null) {
            sInstance = new ChatEngine(ctx.getApplicationContext(), listener,
                    initialUrl == null ? MESSAGES_URL : initialUrl);
        } else if (listener != null) {
            // 仅在调用方传入有效监听器时换绑，防止后台动作调用冲掉当前页面的监听
            sInstance.mListener = listener;
            if (sInstance.mReady) listener.onEngineReady();
        }
        return sInstance;
    }

    private final Context mCtx;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final FrameLayout mShield;
    private final JsPatchInterceptor mJsPatch;
    private final Map<String, ActionListener> mActionCallbacks = new HashMap<>();
    private final ArrayDeque<String> mPendingJs = new ArrayDeque<>();

    private Listener mListener;
    private WebView mWebView;
    private Activity mHost;
    private volatile String mBridgeKey = "";
    private boolean mReady;
    private String mDocToken = "";
    private long mReqSeq;

    private SendListener mSendListener;
    private String mSendText = "";
    private String mSendReqId = "";
    private int mSendSeq;

    private final Runnable mSendTimeout = new Runnable() {
        @Override
        public void run() {
            SendListener cb = mSendListener;
            String text = mSendText;
            clearPendingSend();
            if (cb != null) cb.onSendResult(false, "发送超时（页面无回应）", text);
        }
    };

    private final BridgeEventDispatcher.Sink mDispatchSink = new BridgeEventDispatcher.Sink() {
        @Override
        public void onMessages(List<ChatMessage> list) {
            if (mListener != null) mListener.onMessages(list);
        }

        @Override
        public void onConversations(List<Conversation> list) {
            if (mListener != null) mListener.onConversations(list);
        }

        @Override
        public void onComments(List<Comment> list) {
            if (mListener != null) mListener.onComments(list);
        }

        @Override
        public void onCommentsMore(List<Comment> list, boolean atEnd) {
            if (mListener != null) mListener.onCommentsMore(list, atEnd);
        }

        @Override
        public void onAuth(boolean ok, String message) {
            if (!ok && LoginManager.isSessionExpiredMessage(message) && mCtx != null) {
                LoginManager.markSessionExpired(mCtx, "webview_auth");
            }
            if (mListener != null) mListener.onAuth(ok, message);
        }

        @Override
        public void onAuthPending(String message) {
            if (mListener != null) {
                mListener.onEngineWaiting(message == null || message.isEmpty()
                        ? "正在确认登录状态…" : message);
            }
        }

        @Override
        public void onSent(String reqId, boolean ok, String note) {
            AppLog.i(TAG, "发送结果: ok=" + ok + " " + BridgeLog.safeText(note));
            if (!reqId.isEmpty() && reqId.equals(mSendReqId)) {
                SendListener cb = mSendListener;
                String text = mSendText;
                clearPendingSend();
                if (cb != null) cb.onSendResult(ok, note, text);
            } else if (mSendListener != null) {
                AppLog.i(TAG, "发送结果 reqId 不匹配，已忽略迟到回调");
            }
        }

        @Override
        public void onActionFinal(String reqId, String action, boolean ok,
                                  String before, String after, String detail) {
            AppLog.i(TAG, "互动结果: " + action + " ok=" + ok + " "
                    + BridgeLog.safeCount(before) + "→" + BridgeLog.safeCount(after)
                    + " " + BridgeLog.safeText(detail));
            ActionListener cb = reqId.isEmpty() ? null : mActionCallbacks.remove(reqId);
            if (cb != null) {
                cb.onActionResult(action, ok, detail);
            } else {
                AppLog.i(TAG, "互动结果无接收方（reqId="
                        + (reqId.isEmpty() ? "缺失" : reqId) + "），仅记录");
            }
        }

        @Override
        public void onNavigation(String type) {
            AppLog.i(TAG, "导航事件: " + type);
        }

        @Override
        public void onHome(boolean ok) {
            AppLog.i(TAG, ok ? "引擎已在私信页" : "引擎归位：导航回 /chat");
        }

        @Override
        public void onError(String reqId, String message) {
            if (!reqId.isEmpty() && reqId.equals(mSendReqId)) {
                SendListener cb = mSendListener;
                String text = mSendText;
                clearPendingSend();
                if (cb != null) cb.onSendResult(false, message, text);
            }
            if (mListener != null) mListener.onEngineError(message);
        }

        @Override
        public void onParseError(String error) {
            if (mListener != null) mListener.onEngineError(error);
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private ChatEngine(Context ctx, Listener listener, String homeUrl) {
        mCtx = ctx;
        mListener = listener;
        logWebViewEnv();
        mJsPatch = new JsPatchInterceptor(ctx);

        mWebView = new WebView(ctx);
        mWebView.addJavascriptInterface(this, BRIDGE_NAME);
        mShield = new TouchShield(ctx);
        mShield.addView(mWebView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        WebSettings s = mWebView.getSettings();
        WebViewBaseline.hardenSettings(s);
        s.setUserAgentString(DouyinApi.UA);

        mWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    String msg = cm.message() == null ? "" : cm.message();
                    if (msg.contains("upgrade-insecure-requests")
                            || msg.contains("chrome-extension://")) {
                        return true;
                    }
                    AppLog.i(TAG, "JS错误: " + BridgeLog.safeText(msg)
                            + " @" + WebOriginPolicy.safeHost(cm.sourceId())
                            + ":" + cm.lineNumber());
                }
                return true;
            }
        });

        mWebView.setWebViewClient(new SecureWebViewClient(TAG) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return mJsPatch.intercept(req);
            }

            @TargetApi(23)
            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    String host = WebOriginPolicy.safeHost(
                            req.getUrl() == null ? null : req.getUrl().toString());
                    AppLog.i(TAG, "主文档加载失败 code=" + err.getErrorCode()
                            + " " + err.getDescription() + " host=" + host);
                }
            }

            @TargetApi(23)
            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req,
                                            WebResourceResponse resp) {
                if (req != null && req.isForMainFrame()) {
                    String host = WebOriginPolicy.safeHost(
                            req.getUrl() == null ? null : req.getUrl().toString());
                    AppLog.i(TAG, "主文档 HTTP " + resp.getStatusCode() + " host=" + host);
                }
            }

            @Override
            protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
                final String reason = "渲染进程被系统回收（手表内存不足），已重置引擎，请重进本页";
                mReady = false;
                mDocToken = "";
                mBridgeKey = "";
                detachFromView();
                mHost = null;
                SendListener pendingSend = mSendListener;
                clearPendingSend();
                if (pendingSend != null) {
                    try { pendingSend.onSendResult(false, reason, ""); } catch (Throwable ignored) {}
                }
                java.util.List<ActionListener> cbs = new java.util.ArrayList<>(mActionCallbacks.values());
                mActionCallbacks.clear();
                for (ActionListener cb : cbs) {
                    if (cb != null) {
                        try { cb.onActionResult("render_gone", false, reason); } catch (Throwable ignored) {}
                    }
                }
                mPendingJs.clear();
                WebViewBaseline.safeDestroy(view, TAG, BRIDGE_NAME);
                mWebView = null;
                synchronized (ChatEngine.class) {
                    if (sInstance == ChatEngine.this) sInstance = null;
                }
                if (mListener != null) {
                    mListener.onEngineError(reason);
                }
                return true;
            }

            @Override
            protected void onTrustedPageFinished(WebView view, String url) {
                mReady = true;
                injectBridge();
                if (mWebView == null) return;
                // SPA 路由切换会反复触发 onPageFinished，用桥生成的文档令牌去重
                mWebView.evaluateJavascript("window.__dywatch_doc||''", new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String raw) {
                        String token = raw == null ? "" : raw.replace("\"", "");
                        if (token.isEmpty()) return;
                        if (token.equals(mDocToken)) {
                            AppLog.i(TAG, "同文档重复 onPageFinished，忽略");
                            return;
                        }
                        mDocToken = token;
                        AppLog.i(TAG, "页面加载完成 host=" + WebOriginPolicy.safeHost(url));
                        if (mListener != null) mListener.onEngineReady();
                        runJs("ChatBridge.checkAuth();");
                        tryRunPending();
                    }
                });
            }
        });

        LoginManager.restoreToCookieManager(ctx);
        mWebView.loadUrl(homeUrl);
    }

    private void logWebViewEnv() {
        try {
            String pkg = "未知";
            if (Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo pi = WebView.getCurrentWebViewPackage();
                pkg = (pi == null) ? "未安装/未启用" : (pi.packageName + " v" + pi.versionName);
            }
            String defUa = "";
            try {
                defUa = WebSettings.getDefaultUserAgent(mCtx);
            } catch (Throwable ignored) {}
            AppLog.i(TAG, "WebView内核=" + pkg + " | 默认UA=" + defUa + " | 屏="
                    + mCtx.getResources().getDisplayMetrics().widthPixels + "x"
                    + mCtx.getResources().getDisplayMetrics().heightPixels
                    + "@" + mCtx.getResources().getDisplayMetrics().densityDpi + "dpi");
        } catch (Throwable t) {
            AppLog.i(TAG, "环境探测失败: " + t.getClass().getSimpleName());
        }
    }

    static boolean isAllowedNavUrl(String url) {
        return WebOriginPolicy.isAllowedMainFrameUrl(url);
    }

    static String hostOf(String url) {
        return WebOriginPolicy.safeHost(url);
    }

    private void injectBridge() {
        if (mWebView == null) return;
        try {
            if (mBridgeKey.isEmpty()) {
                mBridgeKey = BridgeToken.generate();
            }
            String js = readAsset("chat_bridge.js");
            // 通过 IIFE 局部变量注入令牌，避免在 window 全局持久暴露 __dywatch_key
            mWebView.evaluateJavascript(
                    "(function(__dywatch_injected_key){\n" + js + "\n})("
                            + JSONObject.quote(mBridgeKey) + ");",
                    null);
        } catch (Exception e) {
            AppLog.i(TAG, "桥注入失败: " + e.getClass().getSimpleName());
        }
    }

    private String registerAction(ActionListener cb) {
        String id = "r" + (++mReqSeq);
        if (cb != null) mActionCallbacks.put(id, cb);
        return id;
    }

    /** 宿主页销毁时撤销待决互动回调，防止强引用泄漏视图树 */
    public void cancelAction(String reqId) {
        if (reqId != null) mActionCallbacks.remove(reqId);
    }

    public boolean isReady() {
        return mWebView != null && mReady;
    }

    public boolean isPatchApplied() {
        return mJsPatch.isApplied();
    }

    public void sendText(final String text) {
        sendText(text, null);
    }

    /** 发送文本消息并通过 reqId 绑定唯一终态回调 */
    public void sendText(final String text, final SendListener cb) {
        if (cb == null) {
            runJs("ChatBridge.sendText(" + JSONObject.quote(text) + ");");
            return;
        }
        final String reqId = "s" + (++mSendSeq);
        mSendListener = cb;
        mSendText = text == null ? "" : text;
        mSendReqId = reqId;
        mHandler.removeCallbacks(mSendTimeout);
        mHandler.postDelayed(mSendTimeout, SEND_TIMEOUT_MS);
        runJs("ChatBridge.sendText(" + JSONObject.quote(text)
                + "," + JSONObject.quote(reqId) + ");");
    }

    private void clearPendingSend() {
        mHandler.removeCallbacks(mSendTimeout);
        mSendListener = null;
        mSendText = "";
        mSendReqId = "";
    }

    public void fetchMessages() {
        runJs("ChatBridge.fetchMessages();");
    }

    public void fetchConversations() {
        runJs("ChatBridge.fetchConversations();");
    }

    public void checkAuth() {
        runJs("ChatBridge.checkAuth();");
    }

    public void openConversation(String name) {
        runJs("ChatBridge.openConversation(" + JSONObject.quote(name == null ? "" : name) + ");");
    }

    public void backToList() {
        runJs("ChatBridge.backToList();");
    }

    /** 互动操作离开私信页后切回 /chat，避免聊天页 DOM 抓取空转 */
    public void ensureImHome() {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mWebView == null || !mReady) return;
                mWebView.evaluateJavascript("ChatBridge.ensureImHome();", null);
            }
        });
    }

    public void rebindListener(Listener l) {
        if (l != null) mListener = l;
    }

    public void setListenerDetached(Listener l) {
        if (mListener == l) mListener = null;
    }

    /** 断网恢复后重载私信页，脱离 Chromium 离线错误页 */
    public void reloadIm() {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mWebView == null) return;
                AppLog.i(TAG, "重载私信页");
                mReady = false;
                mWebView.loadUrl(MESSAGES_URL);
            }
        });
    }

    /**
     * 将引擎挂载到宿主内容层最底层（index 0），保持真实视口尺寸与可见性状态，
     * 由上层不透明背景遮挡并由 {@link TouchShield} 拦截全部触摸。
     */
    public static void attachTo(Activity a) {
        final ChatEngine e = sInstance;
        if (e == null || a == null || a.isFinishing() || e.mWebView == null) return;
        final ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return;
        if (e.mHost == a && e.mShield.getParent() == content) return;
        e.detachFromView();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        content.addView(e.mShield, 0, lp);
        e.mHost = a;
        AppLog.i(TAG, "引擎已挂载至宿主视口");
    }

    public static void detachFrom(Activity a) {
        final ChatEngine e = sInstance;
        if (e == null || a == null || e.mHost != a) return;
        e.detachFromView();
        e.mHost = null;
    }

    private void detachFromView() {
        if (mShield != null && mShield.getParent() instanceof ViewGroup) {
            ((ViewGroup) mShield.getParent()).removeView(mShield);
        }
    }

    public String currentUrl() {
        return mWebView == null ? "" : mWebView.getUrl();
    }

    private void runAction(String js) {
        mPendingJs.addLast(js);
        tryRunPending();
    }

    private void tryRunPending() {
        if (!mReady) return;
        while (!mPendingJs.isEmpty()) runJs(mPendingJs.pollFirst());
    }

    public String likeVideo(String awemeId, boolean want, ActionListener cb) {
        String reqId = registerAction(cb);
        runAction("ChatBridge.likeVideo(" + JSONObject.quote(awemeId) + "," + want
                + "," + JSONObject.quote(reqId) + ");");
        return reqId;
    }

    public String collectVideo(String awemeId, boolean want, ActionListener cb) {
        String reqId = registerAction(cb);
        runAction("ChatBridge.collectVideo(" + JSONObject.quote(awemeId) + "," + want
                + "," + JSONObject.quote(reqId) + ");");
        return reqId;
    }

    public void fetchComments(String awemeId) {
        runAction("ChatBridge.fetchComments(" + JSONObject.quote(awemeId) + ");");
    }

    public void loadMoreComments(String awemeId) {
        runAction("ChatBridge.loadMoreComments(" + JSONObject.quote(awemeId) + ");");
    }

    public String sendComment(String awemeId, String text, ActionListener cb) {
        String reqId = registerAction(cb);
        runAction("ChatBridge.sendComment(" + JSONObject.quote(awemeId) + ","
                + JSONObject.quote(text) + "," + JSONObject.quote(reqId) + ");");
        return reqId;
    }

    public String sendCommentReply(String awemeId, String text, String commentId,
                                   String replyToReplyId, String targetName,
                                   String targetTextPrefix, ActionListener cb) {
        String reqId = registerAction(cb);
        runAction("ChatBridge.sendCommentReply(" + JSONObject.quote(awemeId) + ","
                + JSONObject.quote(text) + "," + JSONObject.quote(commentId)
                + "," + JSONObject.quote(replyToReplyId) + ","
                + JSONObject.quote(targetName) + ","
                + JSONObject.quote(targetTextPrefix) + ","
                + JSONObject.quote(reqId) + ");");
        return reqId;
    }

    /** JS 桥回传入口（运行在 JavaBridge 线程，校验令牌并脱敏记录后切主线程分发） */
    @JavascriptInterface
    public void onBridgeEvent(final String json) {
        if (!BridgeLog.hasValidKey(json, mBridgeKey)) {
            AppLog.i(TAG, "桥事件密钥不符，已丢弃");
            return;
        }
        AppLog.i(TAG, "桥事件: " + BridgeLog.summarize(json));
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                BridgeEventDispatcher.dispatch(json, mDispatchSink);
            }
        });
    }

    private void runJs(final String script) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mWebView == null) return;
                if (!mReady) {
                    if (mListener != null) mListener.onEngineWaiting("引擎尚未就绪");
                    return;
                }
                mWebView.evaluateJavascript(script, null);
            }
        });
    }

    private String readAsset(String name) throws Exception {
        InputStream is = mCtx.getAssets().open(name);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    /** 退出登录时销毁单例引擎，防止内存中已加载页面继续沿用旧会话 */
    public static void resetForLogout() {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (sInstance != null) {
                        sInstance.destroy();
                        AppLog.i(TAG, "退出登录：引擎已销毁");
                    }
                } catch (Throwable t) {
                    AppLog.i(TAG, "退出登录销毁引擎失败: " + t.getClass().getSimpleName());
                }
            }
        });
    }

    public void destroy() {
        mReady = false;
        mDocToken = "";
        mBridgeKey = "";
        clearPendingSend();
        mListener = null;
        mActionCallbacks.clear();
        mPendingJs.clear();
        detachFromView();
        mHost = null;
        synchronized (ChatEngine.class) {
            if (sInstance == this) sInstance = null;
        }
        WebViewBaseline.safeDestroy(mWebView, TAG, BRIDGE_NAME);
        mWebView = null;
    }
}
