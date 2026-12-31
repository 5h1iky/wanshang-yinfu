package com.dywatch.app.login;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.ui.Loading;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.dywatch.app.web.SecureWebViewClient;
import com.dywatch.app.web.WebOriginPolicy;
import com.dywatch.app.web.WebViewBaseline;

import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/**
 * 网页扫码登录页。
 *
 * 流程：
 * 1. 先预热主站获取设备 Cookie（ttwid 等）；
 * 2. 跳转抖音 SSO 二维码页并放大居中适配手表小屏；
 * 3. 轮询检测到 sessionid 后，直接通过原生 profile/self（及页内兜底）拿到有效 uid 后落盘登录态。
 */
public class LoginActivity extends UiActivity {

    private static final String TAG = "login";
    private static final String BRIDGE_NAME = "FitBridge";
    private static final String WARM_URL = "https://www.douyin.com/";
    private static final String LOGIN_URL =
            "https://sso.douyin.com/get_qrcode/?service=https%3A%2F%2Fwww.douyin.com"
                    + "&need_logo=false&aid=6383&account_sdk_source=web"
                    + "&qrcode_use_style=web_qrcode&language=zh";
    private static final String HOME_URL = "https://www.douyin.com/";

    private WebView mWebView;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final LoginVerifyGate mVerifyGate = new LoginVerifyGate();
    private volatile String mFitToken = "";
    private Runnable mVerifyTimeout;
    private boolean mDone;
    private boolean mWarmed;
    private boolean mResumed;
    private int mVerifyFails;

    /** 纯函数判定：预热完成且检测到 sessionid 即允许触发会话验真（不要求 WebView 必须跳回 www.douyin.com） */
    static boolean shouldStartVerify(boolean warmed, String cookies) {
        return warmed && cookies != null && cookies.contains("sessionid=");
    }

    private void schedulePoll(long delayMs) {
        mHandler.removeCallbacks(mCookiePoll);
        if (mResumed && !mDone && !isFinishing() && !isDestroyed() && mWebView != null) {
            mHandler.postDelayed(mCookiePoll, delayMs);
        }
    }

    /** 轮询查找动态生成的二维码并将其放大居中显示，适配手表小屏扫码 */
    private static String buildFitQrJs(String token) {
        String quotedToken = JSONObject.quote(token);
        return "(function(){try{"
                + "var tok=" + quotedToken + ";"
                + "var vw=document.documentElement.clientWidth;"
                + "var sw=document.documentElement.scrollWidth;"
                + "var bw=document.body?document.body.scrollWidth:0;"
                + "var wide=Math.max(sw,bw,vw);"
                + "var scale=Math.min(1,vw/wide);"
                + "function findQr(){var cands=document.querySelectorAll('img,canvas,div,span');"
                + "var best=null,ba=0;"
                + "for(var i=0;i<cands.length;i++){var e=cands[i];var r=e.getBoundingClientRect();"
                + "var a=r.width*r.height;if(a<=ba)continue;"
                + "var sq=Math.abs(r.width-r.height)/Math.max(r.width,1);"
                + "if(sq>=0.4||r.width<50)continue;"
                + "if(e.tagName==='IMG'||e.tagName==='CANVAS'){best=e;ba=a;continue;}"
                + "var bg=getComputedStyle(e).backgroundImage||'';"
                + "if(bg&&bg.indexOf('url(')===0){best=e;ba=a;}}"
                + "return best;}"
                + "function srcOf(e){if(!e)return '';"
                + "if(e.tagName==='CANVAS'&&e.toDataURL){try{return e.toDataURL();}catch(x){return '';}}"
                + "if(e.tagName==='IMG')return e.src||'';"
                + "var bg=getComputedStyle(e).backgroundImage||'';"
                + "var m=bg.match(/url\\(\"?'?([^\"')]+)/);return m?m[1]:'';}"
                + "var tries=0,timer=setInterval(function(){"
                + "tries++;var best=findQr();var src=srcOf(best);"
                + "if(src){clearInterval(timer);"
                + "document.documentElement.style.zoom='1';"
                + "var wrap=document.createElement('div');"
                + "wrap.style.cssText='position:fixed;left:0;top:0;right:0;bottom:0;background:#fff;"
                + "z-index:2147483647;display:flex;align-items:center;justify-content:center;';"
                + "var im=new Image();im.src=src;"
                + "im.style.cssText='width:84vw;height:84vw;max-width:82vh;max-height:82vh;';"
                + "wrap.appendChild(im);"
                + "wrap.onclick=function(){location.reload();};"
                + "document.body.appendChild(wrap);"
                + "if(window.FitBridge){FitBridge.report(tok,'vw='+vw+' s='+scale.toFixed(2)"
                + "+' qr=Y overlay=Y tries='+tries);}"
                + "return;}"
                + "if(tries>=27){"
                + "clearInterval(timer);"
                + "if(scale<0.999){document.documentElement.style.zoom=Math.floor(scale*100)+'%';}"
                + "if(window.FitBridge){FitBridge.report(tok,'vw='+vw+' s='+scale.toFixed(2)"
                + "+' qr=N overlay=N tries='+tries);}}"
                + "},300);"
                + "}catch(e){if(window.FitBridge){FitBridge.report(" + quotedToken + ",'ERR '+e);}}})();";
    }

    /** 页内兜底校验：当原生校验未通过且页面在抖音域时再试一次同域 fetch */
    private static String buildVerifyJs(String token) {
        String quotedToken = JSONObject.quote(token);
        return "(function(){try{"
                + "var tok=" + quotedToken + ";"
                + "fetch('https://www.douyin.com/aweme/v1/web/user/profile/self/"
                + "?device_platform=webapp&aid=6383&channel=channel_pc_web&version_code=170400"
                + "&cookie_enabled=true&platform=PC',{credentials:'include'})"
                + ".then(function(r){return r.json();})"
                + ".then(function(j){"
                + "if(j&&j.user&&j.user.uid){FitBridge.verify(tok,'OK|'+(j.user.nickname||''));}"
                + "else{FitBridge.verify(tok,'FAIL|status='+(j?j.status_code:'?'));}"
                + "}).catch(function(e){FitBridge.verify(tok,'ERR|'+e);});"
                + "}catch(e){FitBridge.verify(" + quotedToken + ",'ERR|'+e);}})();";
    }

    private void cancelVerifyTimeout() {
        if (mVerifyTimeout != null) {
            mHandler.removeCallbacks(mVerifyTimeout);
            mVerifyTimeout = null;
        }
    }

    private void scheduleVerifyTimeout(final String verifyToken) {
        cancelVerifyTimeout();
        mVerifyTimeout = new Runnable() {
            @Override
            public void run() {
                mVerifyTimeout = null;
                if (!mVerifyGate.expireIfActive(verifyToken)) return;
                AppLog.i(TAG, "会话校验超时，重置状态准备重试");
                if (!mDone && !isFinishing() && !isDestroyed() && mResumed) {
                    setHint("登录验证超时，正在自动重试…");
                    schedulePoll(500);
                }
            }
        };
        mHandler.postDelayed(mVerifyTimeout, LoginVerifyGate.DEFAULT_TIMEOUT_MS);
    }

    private final class FitBridge {
        @android.webkit.JavascriptInterface
        public void report(String token, String info) {
            if (!BridgeToken.matches(mFitToken, token)) {
                AppLog.i(TAG, "桥令牌不符，已忽略适配回调");
                return;
            }
            AppLog.i(TAG, "页面适配: " + info);
            final boolean hasOverlay = info != null && info.contains("overlay=Y");
            final boolean gaveUp = info != null && info.contains("overlay=N");
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (mDone || isFinishing() || isDestroyed()
                            || mVerifyGate.isInFlight() || mVerifyFails > 0) {
                        return;
                    }
                    if (hasOverlay) {
                        setHint("请用手机抖音「扫一扫」登录（点二维码可刷新）");
                    } else if (gaveUp) {
                        setHint("请用手机抖音「扫一扫」登录；若二维码太小，可点页面刷新重试");
                    }
                }
            });
        }

        @android.webkit.JavascriptInterface
        public void verify(final String token, final String result) {
            if (!mVerifyGate.matchesActiveToken(token)) {
                AppLog.i(TAG, "校验令牌不符或已过期，已忽略登录校验回调");
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    onVerifyResult(token, result, null);
                }
            });
        }
    }

    /** 后台线程通过原生 OkHttp 校验会话，不受 WebView 停留在 sso.douyin.com 或跨域限制影响 */
    private void verifySessionNative(final String verifyToken, final String snapshotCookies) {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String result;
                boolean canFallbackWebView = false;
                try {
                    DouyinApi api = NetClients.createDouyinApiWithCookie(app, snapshotCookies);
                    api.ensureTtwid();
                    DouyinApi.SelfIdentity id = api.fetchSelfIdentity();
                    if (id != null && !id.uid.isEmpty()) {
                        result = "OK|native";
                    } else {
                        result = "FAIL|empty_uid";
                        canFallbackWebView = true;
                    }
                } catch (Exception e) {
                    AppLog.i(TAG, "原生会话校验异常: " + e.getClass().getSimpleName());
                    if (e instanceof UnknownHostException || e instanceof SocketTimeoutException) {
                        result = "ERR|net";
                    } else {
                        result = "FAIL|" + e.getClass().getSimpleName();
                        canFallbackWebView = true;
                    }
                }
                final String finalResult = result;
                final boolean fallback = canFallbackWebView;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (mDone || isFinishing() || isDestroyed()
                                || !mVerifyGate.matchesActiveToken(verifyToken)) {
                            return;
                        }
                        if (fallback && mWebView != null
                                && WebOriginPolicy.isAllowedBridgeUrl(mWebView.getUrl())) {
                            AppLog.i(TAG, "原生校验未通过，尝试页内校验兜底");
                            mWebView.evaluateJavascript(buildVerifyJs(verifyToken), null);
                            return;
                        }
                        onVerifyResult(verifyToken, finalResult, snapshotCookies);
                    }
                });
            }
        }, "login-verify").start();
    }

    private void onVerifyResult(String token, String result, String verifiedCookies) {
        if (mDone || isFinishing() || isDestroyed() || !mVerifyGate.complete(token)) return;
        cancelVerifyTimeout();
        if (!mResumed) return;
        String r = result == null ? "" : result;
        if (r.startsWith("OK")) {
            mDone = true;
            try {
                CookieManager.getInstance().flush();
            } catch (Throwable ignored) {}
            String latest = CookieManager.getInstance().getCookie(HOME_URL);
            String finalCookies = (latest != null && latest.contains("sessionid="))
                    ? latest : verifiedCookies;
            LoginManager.applyWebLoginSession(LoginActivity.this, finalCookies);
            AppLog.i(TAG, "会话校验通过，登录完成");
            startActivity(new android.content.Intent(LoginActivity.this, FeedActivity.class));
            finish();
            return;
        }
        if (r.startsWith("ERR|")) {
            setHint("暂时无法验证，请检查网络，稍后自动重试");
        } else if (++mVerifyFails >= 5) {
            setHint("登录尚未完成，请按页面提示验证或刷新二维码重扫");
        } else {
            setHint("正在确认登录状态…");
        }
        schedulePoll(2500);
    }

    private final Runnable mCookiePoll = new Runnable() {
        @Override
        public void run() {
            if (!mResumed || mDone || isFinishing() || isDestroyed() || mWebView == null) return;
            String cookies = CookieManager.getInstance().getCookie(HOME_URL);
            if (shouldStartVerify(mWarmed, cookies)) {
                String verifyToken = mVerifyGate.begin(SystemClock.elapsedRealtime());
                if (verifyToken != null) {
                    setHint("正在验证登录状态…");
                    AppLog.i(TAG, "检测到 sessionid，开始会话校验 host="
                            + WebOriginPolicy.safeHost(mWebView.getUrl()));
                    scheduleVerifyTimeout(verifyToken);
                    verifySessionNative(verifyToken, cookies);
                }
            }
            schedulePoll(2000);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        setPageTitle("登录");

        mWebView = findViewById(R.id.login_webview);
        mWebView.addJavascriptInterface(new FitBridge(), BRIDGE_NAME);
        WebSettings s = mWebView.getSettings();
        WebViewBaseline.hardenSettings(s);
        // 宽视口确保加载桌面扫码流，而非移动端手机号登录页
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setUserAgentString(DouyinApi.UA);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(mWebView, true);

        mWebView.setWebViewClient(new SecureWebViewClient(TAG) {
            @Override
            protected void onTrustedPageFinished(WebView view, String url) {
                if (mDone || isFinishing() || isDestroyed() || view != mWebView) return;
                AppLog.i(TAG, "页面加载完成 host=" + WebOriginPolicy.safeHost(url));
                Loading.show(LoginActivity.this, false);
                if (!mWarmed && url.contains("douyin.com") && !url.contains("sso.")) {
                    mWarmed = true;
                    setHint("正在打开登录页…");
                    mWebView.loadUrl(LOGIN_URL);
                    return;
                }
                if (url.contains("sso.")) {
                    mFitToken = BridgeToken.generate();
                    if (!mVerifyGate.isInFlight()) {
                        setHint("请用手机抖音「扫一扫」登录（页面上的二维码）");
                        view.evaluateJavascript(buildFitQrJs(mFitToken), null);
                    }
                    schedulePoll(1000);
                } else {
                    // 扫码确认后已跳回主站：立即检查新会话，不再叠加二维码放大层
                    schedulePoll(200);
                }
            }

            @Override
            protected void onNonBridgePageFinished(WebView view, String url) {
                if (mDone || isFinishing() || isDestroyed() || view != mWebView) return;
                Loading.show(LoginActivity.this, false);
                schedulePoll(1500);
            }

            @Override
            protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
                mHandler.removeCallbacks(mCookiePoll);
                cancelVerifyTimeout();
                mVerifyGate.reset();
                mFitToken = "";
                WebViewBaseline.safeDestroy(view, TAG, BRIDGE_NAME);
                mWebView = null;
                Loading.show(LoginActivity.this, false);
                setHint("登录页面被系统回收，请返回后重新进入");
                return true;
            }
        });

        setHint("正在准备登录…");
        Loading.show(this, true);
        // 仅当 WebView 内残留旧 sessionid 时先清理，避免旧会话抢先通过校验或干扰扫码页
        String existingCookies = cm.getCookie(HOME_URL);
        if (existingCookies != null && existingCookies.contains("sessionid=")) {
            try {
                android.webkit.WebStorage.getInstance().deleteAllData();
            } catch (Throwable ignored) {}
            cm.removeAllCookies(new ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean ignored) {
                    try { cm.flush(); } catch (Throwable ignored2) {}
                    if (!mDone && !isFinishing() && !isDestroyed() && mWebView != null) {
                        mWebView.loadUrl(WARM_URL);
                    }
                }
            });
        } else {
            mWebView.loadUrl(WARM_URL);
        }

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    private void setHint(String text) {
        android.widget.TextView hint = findViewById(R.id.tv_login_hint);
        if (hint != null) hint.setText(text);
    }

    @Override
    protected void onPause() {
        mResumed = false;
        super.onPause();
        mHandler.removeCallbacks(mCookiePoll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
        mVerifyGate.expireIfStale(SystemClock.elapsedRealtime());
        schedulePoll(1000);
    }

    @Override
    protected void onDestroy() {
        mDone = true;
        mFitToken = "";
        cancelVerifyTimeout();
        mVerifyGate.reset();
        super.onDestroy();
        mHandler.removeCallbacks(mCookiePoll);
        WebViewBaseline.safeDestroy(mWebView, TAG, BRIDGE_NAME);
        mWebView = null;
    }
}
