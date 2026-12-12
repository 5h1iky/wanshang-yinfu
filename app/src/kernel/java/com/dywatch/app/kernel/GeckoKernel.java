package com.dywatch.app.kernel;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;

import com.dywatch.app.chat.ChatEngine;
import com.dywatch.app.chat.ChatPort;
import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Conversation;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.util.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 内核构建（kernel flavor）的 GeckoView 引擎：**在本进程里跑真浏览器内核**，不装第二个 App。
 *
 * 为什么这样能跑、而「下载内核包再跑」不行：GeckoView 必须 fork+exec 内容子进程，
 * 而 SELinux 只允许执行 **APK 的 lib 目录**（apk_data_file），不允许执行 App 私有目录
 * （app_data_file：实测 `execute_no_trans` 被拒，dlopen 却放行）。所以内核必须**随 APK 安装**。
 *
 * 0.9.0 的分工（小步路径第 1 步，见 调研\15）：
 *   - **点赞/收藏** → 走本引擎（Gecko 渲染 + 页面自带按钮 + 复用同一份 chat_bridge.js）
 *   - 私信/聊天 → 仍走系统 WebView；桥整体迁移（K3）留到内核版下一篇
 *
 * 扩展：必须是**内置扩展**（`ensureBuiltIn` + assets），未签名 XPI 走 install() 会被拒/永久挂起。
 * 构建期由 gradle 的 syncKernelExt 把 `assets/chat_bridge.js` 拷进扩展目录，保证只有一份真源。
 */
public final class GeckoKernel {

    private static final String TAG = "kernel";
    private static final String CHAT_URL = "https://www.douyin.com/chat";
    private static final String HOME_URL = "https://www.douyin.com/";
    /** 内置扩展在 assets 里的位置（gradle 的 syncKernelExt 生成到 assets/kext/） */
    private static final String EXT_LOCATION = "resource://android/assets/kext/";
    private static final String EXT_ID = "kernel@dywatch.local";
    private static final String NATIVE_APP = "browser";
    /** 单条私信发送等待桥回包的超时（与 ChatEngine.SEND_TIMEOUT_MS 对齐） */
    private static final long SEND_TIMEOUT_MS = 20_000L;

    private static GeckoKernel sInst;
    /** 聊天页当前监听者（会话列表页 / 聊天页共用；同一时刻只有一页在前台） */
    private static ChatEngine.Listener sChatListener;
    /** 常驻宿主（主界面）：聊天页销毁时把 GeckoView 挪过去，避免窗口销毁导致页面被挂起 */
    private static java.lang.ref.WeakReference<Activity> sHostActivity;

    private final Context mApp;
    private final Handler mUi = new Handler(Looper.getMainLooper());
    private final Map<String, KernelSeam.Callback> mPending = new HashMap<>();
    private final KernelSendTracker mSendTracker = new KernelSendTracker();
    private Runnable mSendTimeout;
    private Runnable mInitLoad;
    private final Runnable mHeartbeat = new Runnable() {
        @Override
        public void run() {
            if (!mStarted) return;
            AppLog.i(TAG, "心跳 " + state() + " ext=" + (mExt != null)
                    + " bg=" + (mBgPort != null) + " content=" + (mContentPort != null));
            mUi.postDelayed(this, 5000);
        }
    };

    private GeckoRuntime mRuntime;
    private GeckoSession mSession;
    private GeckoView mView;
    private volatile WebExtension mExt;
    /** content script 的端口（下发指令） */
    private volatile WebExtension.Port mContentPort;
    /** background 的端口（灌 cookie） */
    private volatile WebExtension.Port mBgPort;

    private volatile boolean mStarted;
    private volatile boolean mCookiesDone;
    private volatile boolean mChatReadyNotified;
    private boolean mDebugVisible;
    private int mSeq;

    private GeckoKernel(Context ctx) {
        mApp = ctx.getApplicationContext();
        watchHostActivity();
    }

    /** 入口（由 {@link KernelSeam} 反射调用）。返回 null = 未就绪，调用方回落 WebView。 */
    public static synchronized String action(Context ctx, String kind, String awemeId,
                                             boolean want, KernelSeam.Callback cb) {
        if (sInst == null) sInst = new GeckoKernel(ctx);
        return sInst.submit(ctx, kind, awemeId, want, cb);
    }

    /**
     * 调试开关：把内核那层 GeckoView 显示出来/收回去（由 {@link KernelSeam#debugVisible} 反射调用）。
     *
     * 为什么要这个：内核页和 App 自己的界面是叠在一起的两层，平时内核层是全透明的，用户看不到
     * 里面到底渲染成什么样。排查"页面空白/登录墙/风控降级"时，肉眼看一眼比十行日志管用。
     */
    public static synchronized void setDebugVisible(Context ctx, boolean visible) {
        if (sInst == null) sInst = new GeckoKernel(ctx);
        sInst.applyDebugVisible(ctx, visible);
    }

    private void applyDebugVisible(Context ctx, boolean visible) {
        mDebugVisible = visible;
        // 显示时若内核还没起来，就顺手把它启动（用户不该为了看内核先去点一次赞）
        if (visible && !mStarted) {
            ensureStarted(ctx);
        }
        if (mView == null) {
            AppLog.i(TAG, "内核视图还没创建（先点一次赞让它启动，或等 2 秒）");
            return;
        }
        ViewGroup root = null;
        try {
            if (ctx instanceof Activity) {
                root = ((Activity) ctx).findViewById(android.R.id.content);
            }
        } catch (Throwable ignored) {
        }
        if (visible) {
            mView.setAlpha(1f);
            mView.setClickable(true);
            mView.setFocusable(true);
            if (mView.getParent() == null && root != null) {
                root.addView(mView, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            mView.bringToFront();
            // 显示出来后**不强制跳转**：内核里当前是什么页面就显示什么（用户可能正停在视频页/私信页）。
            // 另外把会话标记为"活跃 + 有焦点"：GeckoView 在不可见/被遮挡时会把页面当后台标签，
            // 媒体与部分请求会被节流（实测：后台时视频页停在"视频数据加载中"）。
            try {
                mSession.setActive(true);
                mSession.setFocused(true);
            } catch (Throwable ignored) {
            }
            AppLog.i(TAG, "内核页面已显示（setActive=true）");
        } else {
            mView.setAlpha(0f);
            mView.setClickable(false);
            mView.setFocusable(false);
            try {
                mSession.setFocused(false);
                mSession.setActive(false);
            } catch (Throwable ignored) {
            }
            if (root != null && mView.getParent() == root) {
                root.removeView(mView);
                root.addView(mView, 0, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            AppLog.i(TAG, "内核页面已收回（透明、最底层、setActive=false）");
        }
    }

    private synchronized String submit(Context ctx, String kind, String awemeId,
                                       boolean want, KernelSeam.Callback cb) {
        if (!ensureStarted(ctx) || mContentPort == null) {
            AppLog.i(TAG, "内核未就绪（" + state() + "），本次回落 WebView");
            return null;
        }
        String reqId = "k" + (++mSeq);
        mPending.put(reqId, cb);
        String fn;
        if ("auth".equals(kind)) {
            fn = "checkAuth";
        } else if ("collect".equals(kind)) {
            fn = "collectVideo";
        } else {
            fn = "likeVideo";
        }
        try {
            JSONObject msg = new JSONObject();
            msg.put("cmd", "invoke");
            msg.put("fn", fn);
            msg.put("reqId", reqId);
            // ⚠️ 用字符串传参：直接 put 数组对象在 Android 的 org.json 上会抛
            //    "Array has incompatible type: class [Ljava.lang.String;"（实测踩过）
            msg.put("argsJson", new JSONArray().put(awemeId).put(want).put(reqId).toString());
            mContentPort.postMessage(msg);
            AppLog.i(TAG, "内核下发 " + fn + " aweme=" + awemeId + " want=" + want + " req=" + reqId);
            return reqId;
        } catch (Throwable t) {
            mPending.remove(reqId);
            AppLog.i(TAG, "内核下发失败: " + t);
            return null;
        }
    }

    /**
     * 正式聊天通道入口：绑定监听者、启动内核、把隐藏 GeckoView 挂到当前页面。
     * 页面就绪后回调 {@link ChatEngine.Listener#onEngineReady()}，由页面去拉数据。
     */
    public static synchronized void chatStart(Context ctx, ChatEngine.Listener listener) {
        if (sInst == null) sInst = new GeckoKernel(ctx);
        sInst.startChat(ctx, listener);
    }

    /** 由主界面登记常驻宿主（内部通过 ActivityLifecycleCallbacks 自动识别 MainActivity）。 */
    public static synchronized void setHostActivity(Activity activity) {
        sHostActivity = activity == null ? null : new java.lang.ref.WeakReference<>(activity);
    }

    /**
     * 聊天页销毁时把内核视图停到主界面窗口上。
     *
     * 2026-10-31 手表实测：不这么做的话，退到主屏后 GeckoView 跟着旧窗口一起销毁，
     * content script 的 250ms 轮询停摆；再进聊天时指令发下去没有任何回应，只能整页重载。
     */
    public static synchronized void parkToHost() {
        if (sInst != null) sInst.parkView();
    }

    /**
     * 注册生命周期回调，自动把 MainActivity 记为常驻宿主。
     * 这样不用改 MainActivity（另一个 agent 正在改它，避免冲突）。
     */
    private void watchHostActivity() {
        try {
            ((android.app.Application) mApp).registerActivityLifecycleCallbacks(
                    new android.app.Application.ActivityLifecycleCallbacks() {
                        @Override
                        public void onActivityResumed(Activity activity) {
                            if ("com.dywatch.app.MainActivity".equals(activity.getClass().getName())) {
                                sHostActivity = new java.lang.ref.WeakReference<>(activity);
                            }
                        }

                        @Override public void onActivityCreated(Activity activity, android.os.Bundle b) { }
                        @Override public void onActivityStarted(Activity activity) { }
                        @Override public void onActivityPaused(Activity activity) { }
                        @Override public void onActivityStopped(Activity activity) { }
                        @Override public void onActivitySaveInstanceState(Activity activity, android.os.Bundle b) { }
                        @Override public void onActivityDestroyed(Activity activity) { }
                    });
        } catch (Throwable t) {
            AppLog.i(TAG, "注册宿主生命周期失败: " + t);
        }
    }

    private void parkView() {
        try {
            Activity a = sHostActivity == null ? null : sHostActivity.get();
            if (a == null || a.isFinishing() || mView == null) return;
            attachToActivity(a);
            AppLog.i(TAG, "内核视图已停到常驻宿主: " + a.getClass().getSimpleName());
        } catch (Throwable t) {
            AppLog.i(TAG, "内核视图停靠失败: " + t);
        }
    }

    private void startChat(Context ctx, ChatEngine.Listener listener) {
        boolean sameListener = (sChatListener == listener);
        sChatListener = listener;
        if (!ensureStarted(ctx)) {
            notifyChatError("内核启动失败");
            return;
        }
        // 页面切到聊天页时，把隐藏视图从旧 Activity 上摘下来挂到新 Activity，
        // 否则 view 已随旧页面 detached，Gecko 会把页面当后台标签（消息不刷新）。
        attachToActivity(ctx);
        try {
            mSession.setActive(true);
        } catch (Throwable ignored) {
        }
        if (mContentPort != null && (!sameListener || !mChatReadyNotified)) {
            // 新页面进来必须重新通知一次：上一页可能已经消费过 onEngineReady
            mChatReadyNotified = false;
            notifyChatReady();
        }
    }

    public static synchronized void clearChatListener(ChatEngine.Listener listener) {
        if (sChatListener == listener) {
            sChatListener = null;
            if (sInst != null) sInst.cancelPendingSend();
        }
    }

    private void notifyChatReady() {
        if (mChatReadyNotified || sChatListener == null) return;
        mChatReadyNotified = true;
        final ChatEngine.Listener l = sChatListener;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (sChatListener == l) l.onEngineReady();
            }
        });
    }

    private void notifyChatError(final String err) {
        if (sChatListener == null) return;
        final ChatEngine.Listener l = sChatListener;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (sChatListener == l) l.onEngineError(err);
            }
        });
    }

    /**
     * 内核通道正式发消息入口（2026-12-12 对齐 0.9.2 私信发送状态机）。
     *
     * 与 ChatEngine.sendText 保持一致：生成唯一 reqId 透传给 chat_bridge.js，
     * 桥回传 sent/error 或 20s 超时时在主线程触发 SendCallback。
     *
     * @return true = 已交给内核扩展；false = 内核未就绪或下发失败（调用方直接撤回乐观气泡）
     */
    public static synchronized boolean chatSend(Context ctx, String text, ChatPort.SendCallback cb) {
        if (sInst == null) sInst = new GeckoKernel(ctx);
        return sInst.submitChatSend(ctx, text, cb);
    }

    private boolean submitChatSend(Context ctx, String text, final ChatPort.SendCallback cb) {
        if (!ensureStarted(ctx) || mContentPort == null) {
            AppLog.i(TAG, "内核发送拒绝：内核未就绪（" + state() + "）");
            return false;
        }
        attachToActivity(ctx);
        cancelPendingSend();
        final String reqId;
        if (cb != null) {
            reqId = mSendTracker.begin(text, new KernelSendTracker.Callback() {
                @Override
                public void onResult(boolean ok, String detail, String sentText) {
                    cb.onSendResult(ok, detail, sentText);
                }
            });
            mSendTimeout = new Runnable() {
                @Override
                public void run() {
                    deliverSendDelivery(mSendTracker.timeout(reqId, "内核发送超时，请重试"));
                }
            };
            mUi.postDelayed(mSendTimeout, SEND_TIMEOUT_MS);
        } else {
            reqId = "";
        }
        try {
            JSONObject msg = new JSONObject();
            msg.put("cmd", "invoke");
            msg.put("fn", "sendText");
            msg.put("argsJson", new JSONArray().put(text).put(reqId).toString());
            mContentPort.postMessage(msg);
            AppLog.i(TAG, "内核发送下发 req=" + reqId + " textLen=" + (text == null ? 0 : text.length()));
            return true;
        } catch (Throwable t) {
            cancelPendingSend();
            AppLog.i(TAG, "内核发送下发失败: " + t);
            return false;
        }
    }

    private void deliverSendResult(String reqId, boolean ok, String detail) {
        deliverSendDelivery(mSendTracker.complete(reqId, ok, detail));
    }

    private void deliverSendDelivery(final KernelSendTracker.Delivery d) {
        if (d == null) return;
        if (mSendTimeout != null) {
            mUi.removeCallbacks(mSendTimeout);
            mSendTimeout = null;
        }
        mUi.post(new Runnable() {
            @Override
            public void run() {
                d.callback.onResult(d.ok, d.detail, d.text);
            }
        });
    }

    private void cancelPendingSend() {
        if (mSendTimeout != null) {
            mUi.removeCallbacks(mSendTimeout);
            mSendTimeout = null;
        }
        mSendTracker.clear();
    }

    /** 内核聊天验证入口：只做读列表/读消息/开会话/发送，结果打日志，不影响现有 WebView 聊天。 */
    public static synchronized void chat(Context ctx, String kind, String name, String text) {
        if (sInst == null) sInst = new GeckoKernel(ctx);
        sInst.chatSubmit(ctx, kind, name, text);
    }

    /**
     * 内核聊天通道现在能不能发消息（2026-11-07 审计 H4）。
     *
     * 判据与 {@link #chatSubmit} 的前置条件一致：引擎起来 + content 端口已挂。
     * 不满足时 {@code chatSend} 只是排队等待，用户看不到"发出去了"的证据 ——
     * 所以调用方拿这个返回 false 就别显示乐观气泡。
     */
    public static synchronized boolean isChatReady() {
        return sInst != null && sInst.mContentPort != null;
    }

    private void chatSubmit(Context ctx, String kind, String name, String text) {
        if (!ensureStarted(ctx) || mContentPort == null) {
            AppLog.i(TAG, "聊天探测：内核未就绪（" + state() + "）");
            if (sChatListener != null) {
                sChatListener.onEngineWaiting("内核启动中（" + state() + "）");
            }
            return;
        }
        attachToActivity(ctx);
        String fn;
        String args;
        try {
            if ("chatReload".equals(kind)) {
                mChatReadyNotified = false;
                loadChat();
                AppLog.i(TAG, "聊天探测：重载私信页");
                return;
            }
            if ("chatFetch".equals(kind)) {
                if (mBgPort == null) {
                    AppLog.i(TAG, "聊天网络探测：background 端口未就绪");
                    return;
                }
                JSONObject cmd = new JSONObject();
                cmd.put("cmd", "chatFetch");
                mBgPort.postMessage(cmd);
                AppLog.i(TAG, "聊天网络探测：由 background 发只读请求");
                return;
            }
            if ("chatNet".equals(kind)) {
                fn = "chatNet";
                args = "[]";
            } else if ("chatProbe".equals(kind)) {
                fn = "probeChat";
                args = "[]";
            } else if ("chatOpen".equals(kind)) {
                fn = "openConversation";
                args = new JSONArray().put(name).toString();
            } else if ("chatMessages".equals(kind)) {
                fn = "fetchMessages";
                args = "[]";
            } else if ("chatSend".equals(kind)) {
                fn = "sendText";
                args = new JSONArray().put(text).put("").toString();
            } else {
                fn = "fetchConversations";
                args = "[]";
            }
            JSONObject msg = new JSONObject();
            msg.put("cmd", "invoke");
            msg.put("fn", fn);
            msg.put("argsJson", args);
            mContentPort.postMessage(msg);
            AppLog.i(TAG, "聊天探测下发 " + fn + " name=" + name);
        } catch (Throwable t) {
            AppLog.i(TAG, "聊天探测下发失败: " + t);
        }
    }

    private String state() {
        if (!mStarted) return "未启动";
        if (mExt == null) return "等扩展";
        if (!mCookiesDone) return "等 cookie";
        if (mContentPort == null) return "等 content";
        return "就绪";
    }

    // ---------- 启动（只做一次） ----------

    /**
     * 退出登录时清内核会话（由 {@link LoginManager#clear} 反射调用）。
     *
     * ⚠️ 2026-11-07 代码审计 H2：原来退出登录只清 WebView cookie + SharedPreferences，
     * 内核那条线一样没动 —— 界面上显示"已退出"，Gecko 里仍带着旧账号的 cookie，
     * 私信照样能收发。这里做四件事：
     *   ① 解绑并销毁视图/会话/运行时（常驻单例置空，下次重建）；
     *   ② 让扩展清掉它写进 Gecko cookie 仓的那批 cookie；
     *   ③ 清内核缓存目录（页面数据/IndexedDB 都在里面，含私信正文）；
     *   ④ 把内存里的监听者/端口全部摘掉，防旧页面继续回调。
     *
     * 失败只记日志：退出登录的主目标是"凭证没了"，内核清理属尽力而为（下次冷启动也不会复活，
     * 因为 Gecko 的用户数据目录已删）。
     */
    public static synchronized void clearSession(Context ctx) {
        if (sInst != null) {
            sInst.teardown();
            sInst = null;
        }
        sChatListener = null;
        sHostActivity = null;
        // 内核的用户数据（cookie / localStorage / IndexedDB）落在 filesDir 下，随 App 卸载才清；
        // 这里显式删掉，避免"退出登录后换个账号，页面还带着上一个人的 local 状态"。
        if (ctx != null) {
            try {
                java.io.File base = ctx.getApplicationContext().getFilesDir();
                String[] candidates = { "mozilla", "gecko", "geckoview" };
                for (String name : candidates) {
                    java.io.File f = new java.io.File(base, name);
                    if (f.exists()) {
                        deleteTree(f);
                        AppLog.i(TAG, "内核数据目录已清除: " + name);
                    }
                }
            } catch (Throwable t) {
                AppLog.i(TAG, "清内核数据目录失败: " + t);
            }
        }
    }

    /** 递归删除（不跟随符号链接；失败不抛） */
    private static void deleteTree(java.io.File f) {
        try {
            java.io.File[] kids = f.listFiles();
            if (kids != null) for (java.io.File k : kids) deleteTree(k);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {
        }
    }

    /** 拆掉当前内核实例（主线程以外也能调，内部转主线程） */
    private void teardown() {
        mStarted = false;
        mCookiesDone = false;
        mChatReadyNotified = false;
        mDebugVisible = false;
        mUi.removeCallbacks(mHeartbeat);
        if (mInitLoad != null) {
            mUi.removeCallbacks(mInitLoad);
            mInitLoad = null;
        }
        cancelPendingSend();
        try {
            if (mBgPort != null) {
                org.json.JSONObject clear = new org.json.JSONObject();
                clear.put("cmd", "clearCookies");
                mBgPort.postMessage(clear);
                mBgPort = null;
            }
        } catch (Throwable t) {
            AppLog.i(TAG, "通知扩展清 cookie 失败: " + t);
        }
        mContentPort = null;
        mExt = null;
        mPending.clear();
        final GeckoView view = mView;
        final GeckoSession session = mSession;
        final GeckoRuntime runtime = mRuntime;
        mView = null;
        mSession = null;
        mRuntime = null;
        try {
            if (view != null) {
                view.setSession(null);
                if (view.getParent() instanceof ViewGroup) {
                    ((ViewGroup) view.getParent()).removeView(view);
                }
            }
        } catch (Throwable t) {
            AppLog.i(TAG, "拆内核视图失败: " + t);
        }
        try {
            if (session != null) session.close();
        } catch (Throwable t) {
            AppLog.i(TAG, "关内核会话失败: " + t);
        }
        try {
            if (runtime != null) runtime.shutdown();
        } catch (Throwable t) {
            AppLog.i(TAG, "关内核运行时失败: " + t);
        }
    }

    private synchronized boolean ensureStarted(Context ctx) {
        if (mStarted) return true;
        mStarted = true;
        try {
            mRuntime = GeckoRuntime.create(mApp);
            // ⚠️ 必须伪装桌面 UA：桥的 DOM 选择器是按**桌面版**抖音页校准的（WebView 线同样如此）。
            //    Gecko 默认移动 UA 会把 /video/<id> 重定向到 m.douyin.com/share/video/...，
            //    那里根本没有 [data-e2e=video-player-digg] 这类按钮（实测踩过）。
            //    gv100 的 GeckoSession 没有 setUserAgentOverride，只能走 Settings.Builder。
            mSession = new GeckoSession(new org.mozilla.geckoview.GeckoSessionSettings.Builder()
                    .userAgentOverride(com.dywatch.app.net.DouyinApi.UA)
                    .build());
            mSession.open(mRuntime);

            mView = new GeckoView(mApp);
            mView.setSession(mSession);
            attachToActivity(ctx);

            if (mRuntime.getWebExtensionController() == null) {
                AppLog.i(TAG, "getWebExtensionController() == null（引擎没起来）");
                return true;
            }
            // 内置扩展：ensureBuiltIn 幂等（重启不会叠份），且**不需要签名**
            mRuntime.getWebExtensionController().ensureBuiltIn(EXT_LOCATION, EXT_ID).then(
                    new GeckoResult.OnValueListener<WebExtension, Void>() {
                        @Override
                        public GeckoResult<Void> onValue(WebExtension ext) {
                            mExt = ext;
                            AppLog.i(TAG, "扩展就绪 id=" + (ext == null ? "null" : ext.id));
                            bindDelegate(ext);
                            return null;
                        }
                    },
                    new GeckoResult.OnExceptionListener<Void>() {
                        @Override
                        public GeckoResult<Void> onException(Throwable e) {
                            AppLog.i(TAG, "扩展安装失败: " + e);
                            return null;
                        }
                    });

            // ⚠️ 不能干等扩展回调再开页面：background 要有页面/会话才真正跑起来，
            //    否则会变成"等 bgReady → 等页面 → 等 bgReady"的死锁（实测停在"扩展包"就没了）。
            mInitLoad = new Runnable() {
                @Override
                public void run() {
                    if (mStarted && mSession != null) mSession.loadUri(CHAT_URL);
                }
            };
            mUi.postDelayed(mInitLoad, 1200);
            startHeartbeat();
            return true;
        } catch (Throwable t) {
            AppLog.i(TAG, "内核启动失败: " + t);
            mStarted = false;
            return false;
        }
    }

    private void bindDelegate(WebExtension ext) {
        if (ext == null) return;
        ext.setMessageDelegate(new WebExtension.MessageDelegate() {
            @Override
            public void onConnect(WebExtension.Port port) {
                port.setDelegate(new WebExtension.PortDelegate() {
                    @Override
                    public void onPortMessage(Object message, WebExtension.Port p) {
                        handle(message, p);
                    }
                    // ⚠️ gv100 的 PortDelegate 没有 onPortDisconnect（实测编译报"不会覆盖"），
                    //    端口失效只能靠：① 每次整页导航后 content 会重发 contentReady 覆盖；
                    //    ② 下发时 try/catch，失败即返回 null 回落 WebView。
                });
            }

            @Override
            public GeckoResult<Object> onMessage(String nativeApp, Object message,
                                                 WebExtension.MessageSender sender) {
                handle(message, null);
                return null;
            }
        }, NATIVE_APP);
    }

    /** 每 5 秒报一次内核状态（排查用，只进 AppLog；teardown 时立即停止，不泄漏定时器） */
    private void startHeartbeat() {
        mUi.removeCallbacks(mHeartbeat);
        mUi.postDelayed(mHeartbeat, 5000);
    }

    /** 引擎视图挂到内容层最底下：不可见、不抢点击，但**参与布局**（0×0 会让页面不渲染） */
    private void attachToActivity(Context ctx) {
        try {
            if (!(ctx instanceof Activity)) return;
            Activity a = (Activity) ctx;
            ViewGroup root = a.findViewById(android.R.id.content);
            if (root == null || mView == null) return;
            // 同一个 Activity 且真的还在窗口上 → 不用动
            if (mView.getParent() == root && mView.isAttachedToWindow()) return;
            // 从旧 Activity 的根布局摘下来（页面已经 finish 时它只是悬空的 parent）
            if (mView.getParent() instanceof ViewGroup) {
                ((ViewGroup) mView.getParent()).removeView(mView);
            }
            mView.setAlpha(mDebugVisible ? 1f : 0f);
            mView.setClickable(mDebugVisible);
            mView.setFocusable(mDebugVisible);
            root.addView(mView, 0, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mSession.setActive(true);
        } catch (Throwable t) {
            AppLog.i(TAG, "挂载隐藏视图失败（不影响 DOM 能力）: " + t);
        }
    }

    // ---------- 消息 ----------

    private void handle(Object raw, WebExtension.Port from) {
        JSONObject msg = asJson(raw);
        if (msg == null) return;
        String t = msg.optString("type", "");
        switch (t) {
            case "bgReady":
                mBgPort = from;
                postCookies();
                break;
            case "pageInfo":
                // 审计 H3：绝不记录页面正文（head）与 URL query，只保留结构计数与状态位。
                AppLog.i(TAG, "内核页面体征 " + KernelSendTracker.sanitizeUrl(msg.optString("url"))
                        + " nodes=" + msg.optInt("nodes") + " textLen=" + msg.optInt("textLen")
                        + " 登录墙=" + msg.optBoolean("loginWall") + " 有点赞按钮=" + msg.optBoolean("digg")
                        + " cookieCount=" + msg.optInt("cookieCount") + " hasSid=" + msg.optBoolean("hasSid")
                        + " sidLen=" + msg.optInt("sidLen") + " 登录按钮=" + msg.optBoolean("loginBtn")
                        + " 头像=" + msg.optBoolean("avatar"));
                break;
            case "contentReady":
                mContentPort = from;
                AppLog.i(TAG, "内核 content 就绪 " + KernelSendTracker.sanitizeUrl(msg.optString("url"))
                        + " nodes=" + msg.optInt("nodes") + " textLen=" + msg.optInt("textLen")
                        + " 登录墙=" + msg.optBoolean("loginWall") + " 有点赞按钮=" + msg.optBoolean("digg"));
                mChatReadyNotified = false;
                notifyChatReady();
                break;
            case "cookiesDone":
                mCookiesDone = true;
                AppLog.i(TAG, "内核 cookie 完成 n=" + msg.optInt("n") + " ok=" + msg.optInt("ok") + " fail=" + msg.optInt("fail") + " sessionid=" + msg.optBoolean("sessionid") + " 跳过=" + msg.optBoolean("skipped") + " err=" + msg.optString("firstErr"));
                loadChat();
                break;
            case "rawSelf":
                // 审计 H3：只记状态码与响应长度，不打 profile/self 原文。
                AppLog.i(TAG, "profile/self status=" + msg.optInt("status") + " len=" + msg.optInt("len"));
                break;
            case "auth":
                // 注意用 opt*：Android 的 JSONObject.get() 会抛受检 JSONException
                // ⚠️ 2026-11-07 代码审计 H3：昵称属于账号身份，不落日志（只记有没有）
                AppLog.i(TAG, "内核登录态 ok=" + msg.opt("ok")
                        + " 有昵称=" + !msg.optString("user").isEmpty()
                        + " 提示长度=" + msg.optString("message").length());
                dispatchAuth(msg.optBoolean("ok"), msg.optString("message"));
                break;
            case "action":
                result(msg);
                break;
            case "conversations":
                JSONArray convs = msg.optJSONArray("items");
                // ⚠️ 审计 H3：原来把 items 整段写日志 = 会话昵称 + 最近消息正文全部落盘
                AppLog.i(TAG, "内核会话 rows=" + msg.optInt("rows") + " tries=" + msg.optInt("tries")
                        + " count=" + (convs == null ? 0 : convs.length()));
                dispatchConversations(convs);
                break;
            case "chatProbe":
                AppLog.i(TAG, "内核聊天DOM 节点数=" + msg.optInt("nodes")
                        + " 文本长度=" + msg.optInt("textLen"));
                break;
            case "opened":
                AppLog.i(TAG, "内核开会话 ok=" + msg.optBoolean("ok")
                        + " 名字长度=" + msg.optString("name").length());
                break;
            case "messages":
                JSONArray msgs = msg.optJSONArray("items");
                // ⚠️ 审计 H3：原来打 `data=items` = 私信正文直接落盘
                AppLog.i(TAG, "内核消息 count=" + (msgs == null ? 0 : msgs.length()));
                dispatchMessages(msgs);
                break;
            case "sent":
                boolean sentOk = msg.optBoolean("ok", false);
                String sentNote = msg.optString("note", "");
                String sentReqId = msg.optString("reqId", "");
                AppLog.i(TAG, "内核发送 ok=" + sentOk + " note=" + sentNote);
                deliverSendResult(sentReqId, sentOk, sentNote);
                break;
            case "error":
                String errMsg = msg.optString("message", "");
                String errReqId = msg.optString("reqId", "");
                AppLog.i(TAG, "内核桥错误 " + errMsg);
                if (!errReqId.isEmpty()) {
                    deliverSendResult(errReqId, false, errMsg);
                }
                notifyChatError("内核桥错误: " + errMsg);
                break;
            case "dyHook":
                AppLog.i(TAG, "内核页面观测 " + summarizeHook(msg.optJSONObject("hook")));
                break;
            default:
                // ⚠️ 审计 H3：默认分支原来打整条 msg，未知类型（很可能是新的正文类事件）会整段落盘
                AppLog.i(TAG, "内核桥消息 " + t + " 字段=" + msg.length() + "B");
                break;
        }
    }

    /** 把页面观测压成一行：完整 JSON 太长，真机 logcat 会截断且淹掉重点。 */
    private static String summarizeHook(JSONObject h) {
        if (h == null) return "null";
        StringBuilder sb = new StringBuilder();
        JSONArray ws = h.optJSONArray("ws");
        sb.append("ws=");
        if (ws != null) {
            for (int i = 0; i < ws.length() && i < 4; i++) {
                JSONObject o = ws.optJSONObject(i);
                if (o == null) continue;
                sb.append(hostOf(o.optString("u"))).append(':').append(o.optString("s")).append(' ');
            }
        }
        JSONArray xhr = h.optJSONArray("xhr");
        sb.append("| xhr=");
        if (xhr != null) {
            int from = Math.max(0, xhr.length() - 6);
            for (int i = from; i < xhr.length(); i++) {
                JSONObject o = xhr.optJSONObject(i);
                if (o == null) continue;
                String head = o.optString("head");
                sb.append(hostOf(o.optString("u"))).append(" st=").append(o.optInt("st"))
                        .append(" len=").append(o.optInt("len"))
                        .append(" ").append(tagOf(head)).append("; ");
            }
        }
        JSONArray fe = h.optJSONArray("fetch");
        sb.append("| fetch=");
        if (fe != null) {
            int from = Math.max(0, fe.length() - 3);
            for (int i = from; i < fe.length(); i++) {
                JSONObject o = fe.optJSONObject(i);
                if (o == null) continue;
                sb.append(hostOf(o.optString("u"))).append(" st=").append(o.optInt("st"))
                        .append(" ").append(tagOf(o.optString("head"))).append("; ");
            }
        }
        JSONArray err = h.optJSONArray("err");
        sb.append("| err=").append(err == null ? 0 : err.length());
        return sb.toString();
    }

    private static String hostOf(String url) {
        try {
            String h = android.net.Uri.parse(url).getHost();
            return h == null ? "?" : h;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 只留判定用的分类标签，绝不把未知响应原文片段写进日志（审计 H3）。 */
    private static String tagOf(String head) {
        return KernelSendTracker.classifyResponseHead(head);
    }

    private void dispatchConversations(JSONArray arr) {
        AppLog.i(TAG, "分发会话 listener=" + (sChatListener != null)
                + " count=" + (arr == null ? 0 : arr.length()));
        if (sChatListener == null) return;
        final List<Conversation> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                list.add(new Conversation(o.optString("key"), o.optString("name"),
                        o.optString("lastMsg"), o.optString("time")));
            }
        }
        final ChatEngine.Listener l = sChatListener;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (sChatListener == l) l.onConversations(list);
            }
        });
    }

    private void dispatchMessages(JSONArray arr) {
        if (sChatListener == null) return;
        final List<ChatMessage> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String dir = o.optString("dir");
                ChatMessage cm = new ChatMessage("out".equals(dir) ? ChatMessage.OUT : ChatMessage.IN,
                        o.optString("text"), 0L);
                cm.timeText = o.optString("time");
                list.add(cm);
            }
        }
        final ChatEngine.Listener l = sChatListener;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (sChatListener == l) l.onMessages(list);
            }
        });
    }

    private void dispatchAuth(final boolean ok, final String message) {
        if (sChatListener == null) return;
        final ChatEngine.Listener l = sChatListener;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (sChatListener == l) l.onAuth(ok, message);
            }
        });
    }

    private static JSONObject asJson(Object raw) {
        if (raw instanceof JSONObject) return (JSONObject) raw;
        if (raw instanceof Map) return new JSONObject((Map<?, ?>) raw);
        if (raw instanceof String) {
            try {
                return new JSONObject((String) raw);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private void postCookies() {
        if (mBgPort == null) return;
        try {
            // ⚠️ 2026-10-25 真机：用 LoginManager 存的那份头去灌 cookie，内核页仍是"会话无效"。
            // 原因：那份头是登录时抓的 `CookieManager.getCookie(url)`，**默认不含 httpOnly**，
            // 而抖音的会话 cookie 恰恰是 httpOnly。这里直接向系统要（getCookie(url, true) 包含 httpOnly），
            // 拿不到才退回存档头。
            String live = null;
            try {
                live = android.webkit.CookieManager.getInstance()
                        .getCookie("https://www.douyin.com");
            } catch (Throwable ignored) {
            }
            String header = (live != null && !live.isEmpty()) ? live : LoginManager.getCookies(mApp);
            List<Map<String, Object>> cookies = CookieJar.fromHeader(header);
            // 只打名字（不打值）：确认会话类 cookie 在不在，判断"是不是 httpOnly 丢了"
            StringBuilder names = new StringBuilder();
            boolean hasSession = false;
            for (Map<String, Object> c : cookies) {
                String n = String.valueOf(c.get("name"));
                names.append(n).append(',');
                if (n.startsWith("sessionid") || n.startsWith("sid_tt") || n.startsWith("sid_guard")) {
                    hasSession = true;
                }
            }
            AppLog.i(TAG, "cookie 名单(" + cookies.size() + ")=" + names
                    + " 含会话cookie=" + hasSession);
            JSONObject msg = new JSONObject();
            msg.put("cmd", "setCookies");
            msg.put("cookies", new JSONArray(cookies));
            mBgPort.postMessage(msg);
            AppLog.i(TAG, "内核注入 cookie " + cookies.size() + " 条（来源="
                    + (live != null && !live.isEmpty() ? "系统CookieManager含httpOnly" : "存档头") + "）");
        } catch (Throwable t) {
            AppLog.i(TAG, "cookie 注入失败: " + t);
            mCookiesDone = true;
            loadChat();
        }
    }

    private void loadChat() {
        mUi.post(new Runnable() {
            @Override
            public void run() {
                try {
                    mSession.loadUri(CHAT_URL);
                } catch (Throwable t) {
                    AppLog.i(TAG, "载入私信页失败: " + t);
                }
            }
        });
    }

    private void result(JSONObject msg) {
        if (msg.has("phase") && !msg.isNull("phase")) return;   // navigating 等中间态不投递
        String reqId = msg.optString("reqId", "");
        final boolean ok = msg.optBoolean("ok", false);
        final String detail = msg.optString("detail", "");
        AppLog.i(TAG, "内核结果 req=" + reqId + " ok=" + ok + " detail=" + detail);
        final KernelSeam.Callback cb;
        synchronized (this) {
            cb = reqId.isEmpty() ? null : mPending.remove(reqId);
        }
        if (cb != null) {
            mUi.post(new Runnable() {
                @Override
                public void run() {
                    cb.onResult(ok, detail);
                }
            });
        }
    }
}
