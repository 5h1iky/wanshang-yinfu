package com.dywatch.app.login;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.kernel.KernelSeam;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.net.NetClients;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiScale;
import com.dywatch.app.ui.WatchPreviewSpec;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.dywatch.app.web.SecureWebViewClient;
import com.dywatch.app.web.WebOriginPolicy;
import com.dywatch.app.web.WebViewBaseline;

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
    /** 传入 true 时登录成功仅返回 RESULT_OK，供「手机同步登录手表」引导页无缝衔接 */
    public static final String EXTRA_RETURN_ONLY = "return_only";
    private static final String BRIDGE_NAME = "FitBridge";
    private static final String WARM_URL = "https://www.douyin.com/";
    private static final String LOGIN_URL =
            "https://sso.douyin.com/get_qrcode/?service=https%3A%2F%2Fwww.douyin.com"
                    + "&need_logo=false&aid=6383&account_sdk_source=web"
                    + "&qrcode_use_style=web_qrcode&language=zh";
    private static final String HOME_URL = "https://www.douyin.com/";

    private WebView mWebView;
    private KernelSeam.LoginController mKernelLogin;
    private String mKernelCurrentUrl = "";
    private String mKernelLatestCookies = "";
    private View mPrepareMask;
    private TextView mStageText;
    private ProgressBar mStageProgress;
    private View mShowWebBtn;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final LoginVerifyGate mVerifyGate = new LoginVerifyGate();
    private volatile String mFitToken = "";
    private Runnable mVerifyTimeout;
    private final Runnable mRevealEscapeTask = new Runnable() {
        @Override
        public void run() {
            if (mDone || isFinishing() || isDestroyed()) return;
            if (mPrepareMask != null && mPrepareMask.getVisibility() == View.VISIBLE
                    && mShowWebBtn != null) {
                mShowWebBtn.setVisibility(View.VISIBLE);
            }
        }
    };
    private final Runnable mForceHideMaskTask = new Runnable() {
        @Override
        public void run() {
            if (mDone || isFinishing() || isDestroyed()) return;
            hidePrepareMask("已超时自动揭幕");
        }
    };
    private boolean mDone;
    private boolean mWarmed;
    private boolean mResumed;
    private boolean mReturnOnly;
    private boolean mWatchQrMode;
    private int mVerifyFails;

    @Override
    protected boolean enableSwipeBack() {
        return false;
    }

    /** 判断 Cookie 串中是否存在非空 sessionid 键 */
    static boolean hasSessionIdCookie(String cookies) {
        if (cookies == null || cookies.isEmpty()) return false;
        for (String part : cookies.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            if ("sessionid".equals(part.substring(0, eq).trim())) {
                if (!part.substring(eq + 1).trim().isEmpty()) return true;
            }
        }
        return false;
    }

    /** 纯函数判定：预热完成且检测到有效 sessionid 即允许触发会话验真 */
    static boolean shouldStartVerify(boolean warmed, String cookies) {
        return warmed && hasSessionIdCookie(cookies);
    }

    /** 纯函数判定：预热完成且尚未进入登录验真/拿到 sessionid 时，应对当前登录页执行二维码全屏放大 */
    static boolean shouldRunFitQr(boolean warmed, boolean verifyInFlight, String cookies) {
        return warmed && !verifyInFlight && !hasSessionIdCookie(cookies);
    }

    /** 纯函数判定：仅真实手表或开启手表预览框时启用二维码全屏放大，手机全屏直接展示完整网页登录 */
    static boolean shouldUseWatchQrOverlay(boolean isPhoneHost, boolean watchPreviewActive) {
        return !isPhoneHost || watchPreviewActive;
    }

    /**
     * 手机全屏模式适配桌面登录页：
     * 保持 viewport 为设备真实宽度，利用 body 的 CSS transform:scale 建立包含块，
     * 使抖音居中/fixed 定位的 800px 桌面登录卡在 WebView 与 GeckoView 下均完整落入屏内（零左/顶裁切），
     * 同时保留系统级双指缩放与四向拖动。
     */
    private static final String PHONE_ENABLE_PAN_JS =
            "(function(){try{"
                    + "function fitPhone(){"
                    + "var vp=document.querySelector('meta[name=\"viewport\"]');"
                    + "if(!vp){vp=document.createElement('meta');vp.name='viewport';"
                    + "(document.head||document.documentElement).appendChild(vp);}"
                    + "vp.setAttribute('content','width=device-width,initial-scale=1,"
                    + "minimum-scale=0.5,maximum-scale=3,user-scalable=yes');"
                    + "var vw=window.innerWidth||document.documentElement.clientWidth||360;"
                    + "var vh=window.innerHeight||document.documentElement.clientHeight||640;"
                    + "var needW=860;"
                    + "var s=Math.min(1,Math.max(0.3,vw/needW));"
                    + "var needH=Math.max(680,Math.ceil(vh/s));"
                    + "var st=document.getElementById('dywatch-pan-fix');"
                    + "if(!st){st=document.createElement('style');st.id='dywatch-pan-fix';"
                    + "(document.head||document.documentElement).appendChild(st);}"
                    + "if(s<0.98){"
                    + "st.textContent='html{width:100%!important;height:100%!important;"
                    + "overflow:auto!important;touch-action:pan-x pan-y pinch-zoom!important;}'"
                    + "+'body{width:'+needW+'px!important;min-width:'+needW+'px!important;"
                    + "height:'+needH+'px!important;min-height:'+needH+'px!important;"
                    + "margin:0!important;padding:0!important;position:relative!important;"
                    + "transform-origin:0 0!important;transform:scale('+s.toFixed(4)+')!important;"
                    + "overflow:visible!important;}';"
                    + "}else{"
                    + "st.textContent='html,body{overflow:auto!important;height:auto!important;"
                    + "min-height:100%!important;touch-action:pan-x pan-y pinch-zoom!important;}';"
                    + "}"
                    + "document.documentElement.style.zoom='';"
                    + "window.scrollTo(0,0);"
                    + "}"
                    + "fitPhone();setTimeout(fitPhone,500);setTimeout(fitPhone,1400);"
                    + "}catch(x){}})();";

    private static final String REMOVE_QR_OVERLAY_JS =
            "(function(){var w=document.getElementById('dywatch-qr-wrap');"
                    + "if(w&&w.parentNode)w.parentNode.removeChild(w);})();";

    private void schedulePoll(long delayMs) {
        mHandler.removeCallbacks(mCookiePoll);
        if (mResumed && !mDone && !isFinishing() && !isDestroyed()
                && (mWebView != null || mKernelLogin != null)) {
            mHandler.postDelayed(mCookiePoll, delayMs);
        }
    }

    /** 纯 Java 转义 JS 字符串字面量，避免单测依赖 Android org.json stub */
    static String quoteJsString(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\u2028': sb.append("\\u2028"); break;
                case '\u2029': sb.append("\\u2029"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(java.util.Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** 轮询查找动态生成的二维码并将其放大居中显示，扫码或弹出安全验证时自动撤除遮罩 */
    static String buildFitQrJs(String token) {
        String quotedToken = quoteJsString(token);
        return "(function(){try{"
                + "var tok=" + quotedToken + ";"
                + "if(window.__dyQrTimer){clearInterval(window.__dyQrTimer);window.__dyQrTimer=0;}"
                + "window.__dyQrManualOff=false;"
                + "var vw=document.documentElement.clientWidth;"
                + "var sw=document.documentElement.scrollWidth;"
                + "var bw=document.body?document.body.scrollWidth:0;"
                + "var wide=Math.max(sw,bw,vw);"
                + "var scale=Math.min(1,vw/wide);"
                + "function isQrBox(r){return r&&r.width>=50&&r.height>=50"
                + "&&Math.abs(r.width-r.height)/Math.max(r.width,1)<0.4;}"
                + "function isVisibleBox(e,minSz){if(!e)return false;"
                + "var cs=getComputedStyle(e);"
                + "if(cs.display==='none'||cs.visibility==='hidden'||parseFloat(cs.opacity)===0)return false;"
                + "var r=e.getBoundingClientRect();return r&&r.width>=minSz&&r.height>=minSz;}"
                + "function hasVerifyUi(){"
                + "var v=document.getElementById('uc-second-verify');"
                + "if(isVisibleBox(v,40))return true;"
                + "var list=document.querySelectorAll("
                + "'[id*=\"second-verify\"],[id*=\"second_verify\"],[id*=\"captcha\"],"
                + "[class*=\"captcha\"],iframe[src*=\"verify\"],iframe[src*=\"captcha\"]');"
                + "for(var i=0;i<list.length;i++){if(isVisibleBox(list[i],60))return true;}"
                + "return false;}"
                + "function hasScanConfirmUi(){"
                + "var d=document.getElementById('douyin_login_comp_scan_code_avatar_desc_id');"
                + "return isVisibleBox(d,10);}"
                + "function srcOf(e){if(!e)return '';"
                + "if(e.tagName==='CANVAS'&&e.toDataURL){try{return e.toDataURL();}catch(x){return '';}}"
                + "if(e.tagName==='IMG')return e.src||'';"
                + "var bg=getComputedStyle(e).backgroundImage||'';"
                + "var m=bg.match(/url\\(\"?'?([^\"')]+)/);return m?m[1]:'';}"
                + "function pickLargest(list,needBg){var best=null,ba=0;"
                + "for(var i=0;i<list.length;i++){var e=list[i];"
                + "if(e.id==='dywatch-qr-img'||e.id==='dywatch-qr-wrap')continue;"
                + "var r=e.getBoundingClientRect();"
                + "if(!isQrBox(r))continue;"
                + "var a=r.width*r.height;if(a<=ba)continue;"
                + "if(needBg){var bg=getComputedStyle(e).backgroundImage||'';"
                + "if(!bg||bg.indexOf('url(')!==0)continue;}"
                + "if(!srcOf(e))continue;"
                + "best=e;ba=a;}"
                + "return best;}"
                + "function findQr(){"
                + "var direct=document.querySelectorAll("
                + "'img[aria-label*=\"二维码\"],img[alt*=\"二维码\"],"
                + "#animate_qrcode_container img,#douyin_login_comp_scan_code img,"
                + "img[src^=\"data:image/\"]');"
                + "var e=pickLargest(direct,false);if(e)return e;"
                + "e=pickLargest(document.querySelectorAll('img,canvas'),false);if(e)return e;"
                + "return pickLargest(document.querySelectorAll('div,span'),true);}"
                + "function removeWrap(){var w=document.getElementById('dywatch-qr-wrap');"
                + "if(w&&w.parentNode)w.parentNode.removeChild(w);}"
                + "function enableFreePan(){"
                + "try{var vp=document.querySelector('meta[name=\"viewport\"]');"
                + "if(vp){vp.setAttribute('content','width=device-width,initial-scale=1,"
                + "minimum-scale=0.5,maximum-scale=3,user-scalable=yes');}"
                + "if(!document.getElementById('dywatch-pan-fix')){"
                + "var st=document.createElement('style');st.id='dywatch-pan-fix';"
                + "st.textContent='html,body{overflow:auto!important;height:auto!important;"
                + "min-height:100%!important;touch-action:pan-x pan-y pinch-zoom!important;}';"
                + "(document.head||document.documentElement).appendChild(st);}}catch(x){}}"
                + "function showWrap(src){"
                + "document.documentElement.style.zoom='1';"
                + "var wrap=document.getElementById('dywatch-qr-wrap');"
                + "if(!wrap){wrap=document.createElement('div');"
                + "wrap.id='dywatch-qr-wrap';"
                + "wrap.style.cssText='position:fixed;left:0;top:0;right:0;bottom:0;background:#fff;"
                + "z-index:2147483647;display:flex;flex-direction:column;align-items:center;"
                + "justify-content:center;';"
                + "var im=new Image();im.id='dywatch-qr-img';"
                + "im.style.cssText='width:82vw;height:82vw;max-width:74vh;max-height:74vh;';"
                + "im.onclick=function(ev){if(ev&&ev.stopPropagation)ev.stopPropagation();location.reload();};"
                + "var raw=document.createElement('div');"
                + "raw.textContent='查看原页面 / 验证界面';"
                + "raw.style.cssText='margin-top:12px;padding:6px 14px;border-radius:16px;background:#f0f0f0;"
                + "color:#555;font-size:13px;';"
                + "raw.onclick=function(ev){if(ev&&ev.stopPropagation)ev.stopPropagation();"
                + "window.__dyQrManualOff=true;removeWrap();enableFreePan();"
                + "if(window.FitBridge){FitBridge.report(tok,'state=manual_raw');}};"
                + "wrap.appendChild(im);wrap.appendChild(raw);"
                + "document.body.appendChild(wrap);}"
                + "var imgEl=document.getElementById('dywatch-qr-img');"
                + "if(imgEl&&imgEl.src!==src)imgEl.src=src;}"
                + "var tries=0,miss=0,phase='init',curSrc='',timer=setInterval(function(){"
                + "if(window.__dyQrManualOff)return;"
                + "if(hasVerifyUi()){removeWrap();enableFreePan();miss=0;"
                + "if(phase!=='verify'){phase='verify';"
                + "document.documentElement.style.zoom='1';"
                + "if(window.FitBridge){FitBridge.report(tok,'state=verify');}}"
                + "return;}"
                + "if(hasScanConfirmUi()){removeWrap();enableFreePan();miss=0;"
                + "if(phase!=='scanned'){phase='scanned';"
                + "if(window.FitBridge){FitBridge.report(tok,'state=scanned');}}"
                + "return;}"
                + "var best=findQr();var src=srcOf(best);"
                + "if(src){miss=0;showWrap(src);"
                + "if(phase!=='overlay'||src!==curSrc){curSrc=src;phase='overlay';"
                + "if(window.FitBridge){FitBridge.report(tok,'vw='+vw+' s='+scale.toFixed(2)"
                + "+' qr=Y overlay=Y tries='+(tries+1));}}"
                + "return;}"
                + "if(phase==='overlay'){miss++;"
                + "if(miss>=2){removeWrap();enableFreePan();phase='hidden';"
                + "if(window.FitBridge){FitBridge.report(tok,'state=qr_gone');}}"
                + "return;}"
                + "if(phase==='init'){tries++;"
                + "if(tries>=50){clearInterval(timer);window.__dyQrTimer=0;enableFreePan();"
                + "if(scale<0.999){document.documentElement.style.zoom=Math.floor(scale*100)+'%';}"
                + "if(window.FitBridge){FitBridge.report(tok,'vw='+vw+' s='+scale.toFixed(2)"
                + "+' qr=N overlay=N tries='+tries);}}}"
                + "},350);window.__dyQrTimer=timer;"
                + "}catch(e){if(window.FitBridge){FitBridge.report(" + quotedToken + ",'ERR '+e);}}})();";
    }

    /** 页内兜底校验：当原生校验未通过且页面在抖音域时再试一次同域 fetch */
    static String buildVerifyJs(String token) {
        String quotedToken = quoteJsString(token);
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
            handleFitReport(info);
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

    private void handleFitReport(String info) {
        AppLog.i(TAG, "页面适配: " + info);
        final boolean hasOverlay = info != null && info.contains("overlay=Y");
        final boolean gaveUp = info != null && info.contains("overlay=N");
        final boolean needVerify = info != null && info.contains("state=verify");
        final boolean scanned = info != null
                && (info.contains("state=scanned") || info.contains("state=qr_gone"));
        final boolean manualRaw = info != null && info.contains("state=manual_raw");
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mDone || isFinishing() || isDestroyed()
                        || mVerifyGate.isInFlight() || mVerifyFails > 0) {
                    return;
                }
                if (needVerify) {
                    hidePrepareMask("弹出二次安全验证");
                    setHint("抖音要求二次安全验证，可自由滑动缩放完成验证");
                } else if (scanned) {
                    hidePrepareMask("已扫码待确认");
                    setHint("已扫码：请在手机确认登录，或按页面提示完成验证");
                } else if (manualRaw) {
                    hidePrepareMask("手动切原页");
                    setHint("已切换原页面，可自由滑动或双指缩放操作");
                } else if (hasOverlay) {
                    hidePrepareMask("二维码全屏就绪");
                    setHint("请用手机抖音「扫一扫」登录（点二维码可刷新）");
                } else if (gaveUp) {
                    hidePrepareMask("未检出二维码回退原页");
                    setHint("请用手机抖音「扫一扫」登录（可自由滑动缩放页面）");
                }
            }
        });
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
                        if (fallback && mKernelLogin == null && mWebView != null
                                && isSameOriginHome(mWebView.getUrl())) {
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
            if (mKernelLogin != null) {
                String finalCookies = hasSessionIdCookie(mKernelLatestCookies)
                        ? mKernelLatestCookies : verifiedCookies;
                mKernelLogin.destroy();
                mKernelLogin = null;
                LoginManager.applyKernelLoginSession(LoginActivity.this, finalCookies);
                AppLog.i(TAG, "内核会话校验通过，登录完成");
            } else {
                try {
                    CookieManager.getInstance().flush();
                } catch (Throwable ignored) {}
                String latest = CookieManager.getInstance().getCookie(HOME_URL);
                String finalCookies = hasSessionIdCookie(latest) ? latest : verifiedCookies;
                LoginManager.applyWebLoginSession(LoginActivity.this, finalCookies);
                AppLog.i(TAG, "会话校验通过，登录完成");
            }
            if (mReturnOnly) {
                setResult(RESULT_OK);
            } else {
                startActivity(new android.content.Intent(LoginActivity.this, FeedActivity.class));
            }
            finish();
            return;
        }
        if (r.startsWith("ERR|") && !isNonNetworkJsError(r)) {
            setHint("暂时无法验证，请检查网络，稍后自动重试");
        } else if (++mVerifyFails >= 3) {
            if (mKernelLogin != null) {
                mKernelLogin.removeQrOverlay();
            } else if (mWebView != null) {
                mWebView.evaluateJavascript(REMOVE_QR_OVERLAY_JS, null);
            }
            setHint("登录尚未完成，请按页面提示验证或刷新二维码重扫");
        } else {
            setHint("正在确认登录状态…");
        }
        schedulePoll(2500);
    }

    /** 仅当前页与 profile/self 同源（www.douyin.com）时才允许走页内 fetch 兜底，避免 sso 跨域报错 */
    private static boolean isSameOriginHome(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            return "https".equalsIgnoreCase(u.getScheme())
                    && "www.douyin.com".equalsIgnoreCase(u.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isNonNetworkJsError(String r) {
        return r.contains("TypeError") || r.contains("ReferenceError")
                || r.contains("SyntaxError") || r.contains("SecurityError");
    }

    private final Runnable mCookiePoll = new Runnable() {
        @Override
        public void run() {
            if (!mResumed || mDone || isFinishing() || isDestroyed()) return;
            if (mKernelLogin != null) {
                mKernelLogin.requestCookiesSnapshot();
                schedulePoll(2000);
                return;
            }
            if (mWebView == null) return;
            String cookies = CookieManager.getInstance().getCookie(HOME_URL);
            handlePolledCookies(cookies, mWebView.getUrl());
            schedulePoll(2000);
        }
    };

    private void handlePolledCookies(String cookies, String currentUrl) {
        if (!mResumed || mDone || isFinishing() || isDestroyed()) return;
        if (shouldStartVerify(mWarmed, cookies)) {
            String verifyToken = mVerifyGate.begin(SystemClock.elapsedRealtime());
            if (verifyToken != null) {
                setHint("正在验证登录状态…");
                AppLog.i(TAG, "检测到 sessionid，开始会话校验 host="
                        + WebOriginPolicy.safeHost(currentUrl));
                scheduleVerifyTimeout(verifyToken);
                verifySessionNative(verifyToken, cookies);
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        mReturnOnly = getIntent().getBooleanExtra(EXTRA_RETURN_ONLY, false);
        boolean previewOn = Settings.watchPreviewPreset(this) != WatchPreviewSpec.PRESET_OFF;
        mWatchQrMode = shouldUseWatchQrOverlay(UiScale.isPhoneHost(this), previewOn);
        setPageTitle(mWatchQrMode ? "登录" : "登录抖音");

        mWebView = findViewById(R.id.login_webview);
        mPrepareMask = findViewById(R.id.login_prepare_mask);
        mStageText = findViewById(R.id.tv_login_stage);
        mStageProgress = findViewById(R.id.pb_login_progress);
        mShowWebBtn = findViewById(R.id.btn_login_show_web);
        if (mShowWebBtn != null) {
            mShowWebBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hidePrepareMask("用户手动查看网页");
                }
            });
        }

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        updatePrepareStage(KernelSeam.enabled() ? "正在启动内置内核…" : "正在连接抖音…", 25);
        mHandler.postDelayed(mRevealEscapeTask, 6_000L);
        mHandler.postDelayed(mForceHideMaskTask, 12_000L);

        if (KernelSeam.enabled() && tryStartKernelLogin()) {
            return;
        }
        initWebViewLogin();
    }

    /** kernel 变体优先将登录页直接挂载在内置 GeckoView 内运行，失败时无感回落系统 WebView */
    private boolean tryStartKernelLogin() {
        if (mWebView == null || !(mWebView.getParent() instanceof ViewGroup)) return false;
        ViewGroup host = (ViewGroup) mWebView.getParent();
        KernelSeam.LoginController ctrl = KernelSeam.attachLoginView(
                this, host, new KernelSeam.LoginCallback() {
                    @Override
                    public void onPageFinished(String url, boolean trusted) {
                        if (mDone || isFinishing() || isDestroyed() || mKernelLogin == null) return;
                        mKernelCurrentUrl = url == null ? "" : url;
                        AppLog.i(TAG, "内核登录页加载完成 host=" + WebOriginPolicy.safeHost(url));
                        if (!trusted) {
                            hidePrepareMask("内核风控验证页直接展示");
                            setHint("请按页面提示完成安全验证（可自由滑动缩放）");
                            schedulePoll(1500);
                            return;
                        }
                        if (!mWarmed) {
                            mWarmed = true;
                            if (url != null && url.contains("douyin.com")
                                    && !url.contains("sso.") && !url.contains("/login_page")) {
                                updatePrepareStage(
                                        mWatchQrMode ? "正在获取登录二维码…" : "正在打开抖音登录页…", 60);
                                mKernelLogin.loadUrl(LOGIN_URL);
                                return;
                            }
                        }
                        if (shouldRunFitQr(mWarmed, mVerifyGate.isInFlight(), mKernelLatestCookies)) {
                            if (mWatchQrMode) {
                                updatePrepareStage("正在适配手表屏幕…", 85);
                                mKernelLogin.runWatchFitQr();
                            } else {
                                mKernelLogin.runPhonePan();
                                hidePrepareMask("内核手机大屏直接展示官方登录页");
                                setHint(mReturnOnly
                                        ? "请完成抖音登录（验证码 / 密码 / 扫码均可），成功后自动返回同步"
                                        : "请完成抖音登录（支持验证码 / 密码 / 扫码），完成后自动进入");
                            }
                            schedulePoll(1000);
                        } else {
                            hidePrepareMask("已有待验会话");
                            schedulePoll(300);
                        }
                    }

                    @Override
                    public void onFitReport(String info) {
                        handleFitReport(info);
                    }

                    @Override
                    public void onCookiesSnapshot(String cookieHeader) {
                        if (mDone || isFinishing() || isDestroyed() || mKernelLogin == null) return;
                        mKernelLatestCookies = cookieHeader == null ? "" : cookieHeader;
                        handlePolledCookies(mKernelLatestCookies, mKernelCurrentUrl);
                    }

                    @Override
                    public void onKernelUnavailable(String reason) {
                        if (mDone || isFinishing() || isDestroyed()) return;
                        AppLog.i(TAG, "内核登录降级回落系统 WebView: " + reason);
                        if (mKernelLogin != null) {
                            mKernelLogin.destroy();
                            mKernelLogin = null;
                        }
                        mWarmed = false;
                        mKernelLatestCookies = "";
                        if (mWebView != null) {
                            mWebView.setVisibility(View.VISIBLE);
                            initWebViewLogin();
                        }
                    }
                });
        if (ctrl == null) return false;
        mKernelLogin = ctrl;
        mWebView.setVisibility(View.GONE);
        AppLog.i(TAG, "使用内置内核承载登录页");
        ctrl.start(WARM_URL, mWatchQrMode);
        return true;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void initWebViewLogin() {
        if (mWebView == null || mDone || isFinishing() || isDestroyed()) return;
        mWebView.addJavascriptInterface(new FitBridge(), BRIDGE_NAME);
        WebSettings s = mWebView.getSettings();
        WebViewBaseline.hardenSettings(s);
        // 宽视口确保加载桌面扫码流，并允许验证弹窗期自由双指缩放与四向拖拽
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setUserAgentString(DouyinApi.UA);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(mWebView, true);

        mWebView.setWebViewClient(new SecureWebViewClient(TAG) {
            @Override
            protected void onTrustedPageFinished(WebView view, String url) {
                if (mDone || isFinishing() || isDestroyed() || view != mWebView) return;
                AppLog.i(TAG, "页面加载完成 host=" + WebOriginPolicy.safeHost(url));
                if (!mWarmed) {
                    mWarmed = true;
                    if (url.contains("douyin.com")
                            && !url.contains("sso.") && !url.contains("/login_page")) {
                        updatePrepareStage(mWatchQrMode ? "正在获取登录二维码…" : "正在打开抖音登录页…", 60);
                        mWebView.loadUrl(LOGIN_URL);
                        return;
                    }
                }
                String cookies = CookieManager.getInstance().getCookie(HOME_URL);
                if (shouldRunFitQr(mWarmed, mVerifyGate.isInFlight(), cookies)) {
                    if (mWatchQrMode) {
                        updatePrepareStage("正在适配手表屏幕…", 85);
                        mFitToken = BridgeToken.generate();
                        view.evaluateJavascript(buildFitQrJs(mFitToken), null);
                    } else {
                        view.evaluateJavascript(PHONE_ENABLE_PAN_JS, null);
                        hidePrepareMask("手机大屏直接展示官方登录页");
                        setHint(mReturnOnly
                                ? "请完成抖音登录（验证码 / 密码 / 扫码均可），成功后自动返回同步"
                                : "请完成抖音登录（支持验证码 / 密码 / 扫码），完成后自动进入");
                    }
                    schedulePoll(1000);
                } else {
                    hidePrepareMask("已有待验会话");
                    schedulePoll(200);
                }
            }

            @Override
            protected void onNonBridgePageFinished(WebView view, String url) {
                if (mDone || isFinishing() || isDestroyed() || view != mWebView) return;
                hidePrepareMask("风控验证页直接展示");
                setHint("请按页面提示完成安全验证（可自由滑动缩放）");
                schedulePoll(1500);
            }

            @Override
            protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
                mHandler.removeCallbacks(mCookiePoll);
                mHandler.removeCallbacks(mRevealEscapeTask);
                mHandler.removeCallbacks(mForceHideMaskTask);
                cancelVerifyTimeout();
                mVerifyGate.reset();
                mFitToken = "";
                WebViewBaseline.safeDestroy(view, TAG, BRIDGE_NAME);
                mWebView = null;
                hidePrepareMask("渲染进程回收");
                setHint("登录页面被系统回收，请返回后重新进入");
                return true;
            }
        });

        updatePrepareStage("正在连接抖音…", 25);
        // 仅当 WebView 内残留旧 sessionid 时先清理，避免旧会话抢先通过校验或干扰扫码页
        String existingCookies = cm.getCookie(HOME_URL);
        if (hasSessionIdCookie(existingCookies)) {
            try {
                android.webkit.WebStorage.getInstance().deleteAllData();
            } catch (Throwable ignored) {}
            cm.removeAllCookies(new ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean ignored) {
                    try { cm.flush(); } catch (Throwable ignored2) {}
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!mDone && !isFinishing() && !isDestroyed() && mWebView != null) {
                                mWebView.loadUrl(WARM_URL);
                            }
                        }
                    });
                }
            });
        } else {
            mWebView.loadUrl(WARM_URL);
        }
    }

    private void updatePrepareStage(String stage, int progress) {
        if (mStageText != null) mStageText.setText(stage);
        if (mStageProgress != null) mStageProgress.setProgress(progress);
    }

    private void hidePrepareMask(String reason) {
        mHandler.removeCallbacks(mRevealEscapeTask);
        mHandler.removeCallbacks(mForceHideMaskTask);
        if (mPrepareMask == null || mPrepareMask.getVisibility() != View.VISIBLE) return;
        AppLog.i(TAG, "隐藏登录预热遮罩: " + reason);
        if (mStageProgress != null) mStageProgress.setProgress(100);
        if (Settings.animationsEnabled(this)) {
            mPrepareMask.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override
                public void run() {
                    if (mPrepareMask != null) {
                        mPrepareMask.setVisibility(View.GONE);
                        mPrepareMask.setAlpha(1f);
                    }
                }
            }).start();
        } else {
            mPrepareMask.setVisibility(View.GONE);
        }
    }

    private void setHint(String text) {
        TextView hint = findViewById(R.id.tv_login_hint);
        if (hint != null) {
            hint.setText(text);
            hint.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onPause() {
        mResumed = false;
        super.onPause();
        mHandler.removeCallbacks(mCookiePoll);
        if (mKernelLogin != null) mKernelLogin.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumed = true;
        if (mKernelLogin != null) mKernelLogin.onResume();
        mVerifyGate.expireIfStale(SystemClock.elapsedRealtime());
        schedulePoll(1000);
    }

    @Override
    protected void onDestroy() {
        mDone = true;
        mFitToken = "";
        mHandler.removeCallbacks(mRevealEscapeTask);
        mHandler.removeCallbacks(mForceHideMaskTask);
        cancelVerifyTimeout();
        mVerifyGate.reset();
        if (mKernelLogin != null) {
            mKernelLogin.destroy();
            mKernelLogin = null;
        }
        super.onDestroy();
        mHandler.removeCallbacks(mCookiePoll);
        WebViewBaseline.safeDestroy(mWebView, TAG, BRIDGE_NAME);
        mWebView = null;
    }
}
