package com.dywatch.app.kernel;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.WebOriginPolicy;

import org.json.JSONObject;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.StorageController;

/**
 * kernel 变体专属登录宿主：直接在内置 GeckoView 中承载抖音网页登录，
 * 复用进程唯一 GeckoRuntime 与内置扩展完成二维码全屏适配与含 httpOnly 的完整 Cookie 提取。
 */
public final class KernelLoginHost implements KernelSeam.LoginController,
        GeckoKernel.LoginBridgeListener {

    private static final String TAG = "login-kernel";

    private final Activity mActivity;
    private final ViewGroup mContainer;
    private final KernelSeam.LoginCallback mCallback;
    private final Handler mUi = new Handler(Looper.getMainLooper());

    private GeckoView mView;
    private GeckoSession mSession;
    private volatile String mCurrentUrl = "";
    private volatile boolean mDestroyed;
    private volatile boolean mPendingCookieSnapshot;
    private String mPendingLoginOp;

    public KernelLoginHost(Activity activity, ViewGroup container,
                           KernelSeam.LoginCallback callback) {
        mActivity = activity;
        mContainer = container;
        mCallback = callback;
    }

    @Override
    public void start(final String warmUrl, boolean watchQrMode) {
        if (mDestroyed) return;
        try {
            final GeckoRuntime runtime = GeckoKernel.acquireRuntimeForLogin(mActivity, this);
            mSession = new GeckoSession(new GeckoSessionSettings.Builder()
                    .userAgentOverride(DouyinApi.UA)
                    .build());
            mSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
                @Override
                public void onLocationChange(GeckoSession session, String url) {
                    if (url != null && !url.isEmpty()) {
                        mCurrentUrl = url;
                    }
                }

                @Override
                public GeckoResult<AllowOrDeny> onLoadRequest(
                        GeckoSession session, LoadRequest request) {
                    String uri = request == null ? null : request.uri;
                    if (WebOriginPolicy.isAllowedMainFrameUrl(uri)
                            || WebOriginPolicy.isAboutBlank(uri)) {
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                    }
                    AppLog.i(TAG, "内核登录拦截非白名单导航 host=" + WebOriginPolicy.safeHost(uri));
                    return GeckoResult.fromValue(AllowOrDeny.DENY);
                }

                @Override
                public GeckoResult<GeckoSession> onNewSession(GeckoSession session, String uri) {
                    return GeckoResult.fromValue(null);
                }
            });
            mSession.setProgressDelegate(new GeckoSession.ProgressDelegate() {
                @Override
                public void onPageStart(GeckoSession session, String url) {
                    if (url != null && !url.isEmpty()) {
                        mCurrentUrl = url;
                    }
                }

                @Override
                public void onPageStop(GeckoSession session, boolean success) {
                    if (mDestroyed || mCallback == null) return;
                    final String url = mCurrentUrl == null ? "" : mCurrentUrl;
                    if (url.isEmpty() || WebOriginPolicy.isAboutBlank(url)) return;
                    final boolean trusted = WebOriginPolicy.isAllowedBridgeUrl(url);
                    mUi.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!mDestroyed && mCallback != null) {
                                mCallback.onPageFinished(url, trusted);
                            }
                        }
                    });
                }
            });
            mSession.setContentDelegate(new GeckoSession.ContentDelegate() {
                @Override
                public void onCrash(GeckoSession session) {
                    AppLog.i(TAG, "内核登录会话异常崩溃");
                    notifyUnavailable("内核页面异常，已切换备用通道");
                }

                @Override
                public void onKill(GeckoSession session) {
                    AppLog.i(TAG, "内核登录进程被系统回收");
                    notifyUnavailable("内核进程被回收，已切换备用通道");
                }
            });

            mSession.open(runtime);
            mView = new GeckoView(mActivity);
            mView.setSession(mSession);
            mContainer.addView(mView, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // 进入登录页前清空旧账号残留站点数据，避免旧 sessionid 抢跑或干扰扫码页
            final boolean[] loaded = {false};
            final Runnable loadWarm = new Runnable() {
                @Override
                public void run() {
                    if (loaded[0] || mDestroyed || mSession == null) return;
                    loaded[0] = true;
                    AppLog.i(TAG, "内核登录开始加载预热页");
                    mSession.loadUri(warmUrl);
                }
            };
            mUi.postDelayed(loadWarm, 1200L);
            try {
                runtime.getStorageController()
                        .clearData(StorageController.ClearFlags.ALL)
                        .then(new GeckoResult.OnValueListener<Void, Void>() {
                            @Override
                            public GeckoResult<Void> onValue(Void value) {
                                mUi.post(loadWarm);
                                return null;
                            }
                        }, new GeckoResult.OnExceptionListener<Void>() {
                            @Override
                            public GeckoResult<Void> onException(Throwable e) {
                                mUi.post(loadWarm);
                                return null;
                            }
                        });
            } catch (Throwable t) {
                loadWarm.run();
            }
        } catch (Throwable t) {
            AppLog.i(TAG, "内核登录初始化失败: " + t.getClass().getSimpleName());
            notifyUnavailable("内核启动失败");
        }
    }

    @Override
    public void loadUrl(String url) {
        if (mDestroyed || mSession == null || url == null || url.isEmpty()) return;
        mCurrentUrl = url;
        mSession.loadUri(url);
    }

    @Override
    public void runWatchFitQr() {
        sendLoginOp("fitQr");
    }

    @Override
    public void runPhonePan() {
        sendLoginOp("phonePan");
    }

    @Override
    public void removeQrOverlay() {
        sendLoginOp("removeOverlay");
    }

    @Override
    public void requestCookiesSnapshot() {
        if (mDestroyed) return;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("cmd", "getCookies");
            cmd.put("reqId", String.valueOf(System.currentTimeMillis()));
            if (!GeckoKernel.postBgCommand(cmd)) {
                mPendingCookieSnapshot = true;
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onResume() {
        if (!mDestroyed && mSession != null) {
            try { mSession.setActive(true); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onPause() {
        if (!mDestroyed && mSession != null) {
            try { mSession.setActive(false); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        mPendingLoginOp = null;
        mPendingCookieSnapshot = false;
        mUi.removeCallbacksAndMessages(null);
        GeckoKernel.releaseLoginListener(this);
        final GeckoView v = mView;
        final GeckoSession s = mSession;
        mView = null;
        mSession = null;
        try {
            if (v != null) {
                v.setSession(null);
                if (v.getParent() instanceof ViewGroup) {
                    ((ViewGroup) v.getParent()).removeView(v);
                }
            }
        } catch (Throwable ignored) {}
        try {
            if (s != null) s.close();
        } catch (Throwable ignored) {}
    }

    // ---- GeckoKernel.LoginBridgeListener ----

    @Override
    public void onBgPortReady() {
        if (mDestroyed) return;
        String op = mPendingLoginOp;
        if (op != null) {
            mPendingLoginOp = null;
            sendLoginOp(op);
        }
        if (mPendingCookieSnapshot) {
            mPendingCookieSnapshot = false;
            requestCookiesSnapshot();
        }
    }

    @Override
    public void onCookiesCleared() {
        // 清空回调由 start() 的 StorageController 流程接管，此处留空
    }

    @Override
    public void onCookiesSnapshot(final String cookieHeader) {
        if (mDestroyed || mCallback == null) return;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (!mDestroyed && mCallback != null) {
                    mCallback.onCookiesSnapshot(cookieHeader == null ? "" : cookieHeader);
                }
            }
        });
    }

    @Override
    public void onLoginFitReport(final String info) {
        if (mDestroyed || mCallback == null) return;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (!mDestroyed && mCallback != null) {
                    mCallback.onFitReport(info == null ? "" : info);
                }
            }
        });
    }

    private void sendLoginOp(String op) {
        if (mDestroyed || op == null) return;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("cmd", "loginCmd");
            cmd.put("op", op);
            if (!GeckoKernel.postBgCommand(cmd)) {
                mPendingLoginOp = op;
            }
        } catch (Throwable ignored) {
        }
    }

    private void notifyUnavailable(final String reason) {
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (!mDestroyed && mCallback != null) {
                    mCallback.onKernelUnavailable(reason);
                }
            }
        });
    }
}
