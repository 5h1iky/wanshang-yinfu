package com.dywatch.app.chat.api;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.dywatch.app.chat.JsPatchInterceptor;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.dywatch.app.web.SecureWebViewClient;
import com.dywatch.app.web.TouchShield;
import com.dywatch.app.web.WebViewBaseline;

import org.json.JSONObject;

/**
 * 临时无头 WebView 凭证提取器（两阶段加速）：
 *
 * 1. 先加载同源极轻量页面（www.douyin.com/robots.txt），若本地 IndexedDB secure-store
 *    已存在完整 SDK 凭证，通常在 0.5 秒内即可完成读取并销毁；
 * 2. 若本地存储尚无凭证（如全新扫码/粘贴登录后首次发消息），自动将隐藏 WebView 挂载到宿主最底层并
 *    加载 www.douyin.com/chat 触发官方安全 SDK 初始化，定时轮询直到取齐凭证后立即摘除销毁。
 */
public final class CredExtractor {

    private static final String TAG = "imcred";
    private static final String BRIDGE_NAME = "DyCred";
    private static final String PROBE_URL = "https://www.douyin.com/robots.txt";
    private static final String INIT_URL = "https://www.douyin.com/chat";
    private static final long TIMEOUT_MS = 28_000L;
    private static final long PROBE_FALLBACK_MS = 4_000L;

    public interface Callback {
        /** ok=false 时 why 为面向用户的简短原因（不含敏感凭证内容） */
        void onResult(boolean ok, ImCreds creds, String why);
    }

    private final Context mCtx;
    private final Activity mHost;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private WebView mWeb;
    private FrameLayout mShield;
    private JsPatchInterceptor mJsPatch;
    private Callback mCb;
    private volatile String mBridgeToken = "";
    private boolean mDone;
    private boolean mPolling;
    private boolean mInInitPhase;
    private long mStartedAt;

    private final Runnable mTimeout = new Runnable() {
        @Override
        public void run() {
            if (mDone) return;
            AppLog.i(TAG, "凭证提取总超时（阶段=" + (mInInitPhase ? "chat初始化" : "快速探测") + "）");
            finish(false, null, "读取凭证超时");
        }
    };

    private final Runnable mProbeFallback = new Runnable() {
        @Override
        public void run() {
            if (mDone || mInInitPhase) return;
            AppLog.i(TAG, "快速探测超时，转入 /chat 初始化安全存储");
            enterInitPhase();
        }
    };

    private final Runnable mPoll = new Runnable() {
        @Override
        public void run() {
            if (mDone || mWeb == null) {
                mPolling = false;
                return;
            }
            long elapsed = SystemClock.elapsedRealtime() - mStartedAt;
            if (CredExtractionPolicy.decide(false, elapsed, TIMEOUT_MS)
                    == CredExtractionPolicy.Decision.TIMEOUT) {
                mPolling = false;
                finish(false, null, "读取凭证超时");
                return;
            }
            try {
                mWeb.evaluateJavascript(buildExtractJs(mBridgeToken), null);
            } catch (Throwable t) {
                mPolling = false;
                finish(false, null, "读取凭证失败");
                return;
            }
            if (mInInitPhase) {
                mMain.postDelayed(this, 1500L);
            } else {
                mPolling = false;
            }
        }
    };

    public CredExtractor(Context ctx) {
        mHost = (ctx instanceof Activity) ? (Activity) ctx : null;
        mCtx = ctx.getApplicationContext();
    }

    /** 异步提取一次凭证；回调在主线程触发，完成后自动摘除并销毁 WebView */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public void extract(final Callback cb) {
        mCb = cb;
        mDone = false;
        mPolling = false;
        mInInitPhase = false;
        mStartedAt = SystemClock.elapsedRealtime();
        mBridgeToken = BridgeToken.generate();
        mJsPatch = new JsPatchInterceptor(mCtx);

        mWeb = new WebView(mCtx);
        WebSettings s = mWeb.getSettings();
        WebViewBaseline.hardenSettings(s);
        s.setDatabaseEnabled(true);
        s.setBlockNetworkImage(true);
        s.setLoadsImagesAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setUserAgentString(ImUserInfo.UA);
        mWeb.addJavascriptInterface(new Bridge(), BRIDGE_NAME);

        // 凭证读取仅需 www.douyin.com 同源存储，进一步收窄桥注入范围
        mWeb.setWebViewClient(new SecureWebViewClient(TAG, new String[]{"www.douyin.com"}) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return mJsPatch == null ? null : mJsPatch.intercept(req);
            }

            @Override
            protected void onTrustedPageFinished(WebView view, String url) {
                if (mDone) return;
                if (!mInInitPhase) {
                    mMain.removeCallbacks(mProbeFallback);
                    AppLog.i(TAG, "快速探测页已就绪，读取同源安全存储");
                    mMain.removeCallbacks(mPoll);
                    mMain.post(mPoll);
                    return;
                }
                if (!mPolling) {
                    mPolling = true;
                    mMain.postDelayed(mPoll, 800L);
                }
            }

            @Override
            protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
                finish(false, null, "网页进程异常退出");
                return true;
            }
        });

        LoginManager.restoreToCookieManager(mCtx);
        AppLog.i(TAG, "开始快速探测同源安全存储");
        try {
            mWeb.loadUrl(PROBE_URL);
        } catch (Throwable t) {
            finish(false, null, "无法打开网页（" + t.getClass().getSimpleName() + "）");
            return;
        }

        mMain.postDelayed(mProbeFallback, PROBE_FALLBACK_MS);
        mMain.postDelayed(mTimeout, TIMEOUT_MS);
    }

    /** 阶段 2：本地尚无完整凭证时，挂到宿主底层并打开 /chat 让抖音安全 SDK 写入 secure-store */
    private void enterInitPhase() {
        if (mDone || mInInitPhase || mWeb == null) return;
        mInInitPhase = true;
        mMain.removeCallbacks(mProbeFallback);
        attachBehindHost();
        try {
            mWeb.loadUrl(INIT_URL);
        } catch (Throwable t) {
            finish(false, null, "无法打开私信页初始化凭证");
            return;
        }
        // 不死等 window.onload（SPA 长连接可能拖慢完成事件），2.5 秒起即周期探测
        mPolling = true;
        mMain.removeCallbacks(mPoll);
        mMain.postDelayed(mPoll, 2500L);
    }

    private void attachBehindHost() {
        if (mHost == null || mHost.isFinishing() || mHost.isDestroyed() || mWeb == null) return;
        if (mShield != null && mShield.getParent() != null) return;
        try {
            ViewGroup content = mHost.findViewById(android.R.id.content);
            if (content == null) return;
            TouchShield shield = new TouchShield(mHost);
            shield.addView(mWeb, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            content.addView(shield, 0, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            mShield = shield;
        } catch (Throwable t) {
            AppLog.i(TAG, "隐藏挂载失败，继续无头运行: " + t.getClass().getSimpleName());
        }
    }

    /** 主动销毁（宿主页提前退出时调用，防止泄漏） */
    public void destroy() {
        mDone = true;
        mCb = null;
        mPolling = false;
        mBridgeToken = "";
        mMain.removeCallbacks(mPoll);
        mMain.removeCallbacks(mProbeFallback);
        mMain.removeCallbacks(mTimeout);
        destroyWeb();
    }

    private void finish(boolean ok, ImCreds creds, String why) {
        if (mDone) return;
        mDone = true;
        mPolling = false;
        mBridgeToken = "";
        mMain.removeCallbacks(mPoll);
        mMain.removeCallbacks(mProbeFallback);
        mMain.removeCallbacks(mTimeout);
        destroyWeb();
        Callback cb = mCb;
        mCb = null;
        if (cb != null) cb.onResult(ok, creds, why);
    }

    private void destroyWeb() {
        final FrameLayout shield = mShield;
        mShield = null;
        if (shield != null) {
            try {
                if (shield.getParent() instanceof ViewGroup) {
                    ((ViewGroup) shield.getParent()).removeView(shield);
                }
                shield.removeAllViews();
            } catch (Throwable ignored) {
            }
        }
        final WebView w = mWeb;
        mWeb = null;
        WebViewBaseline.safeDestroy(w, TAG, BRIDGE_NAME);
    }

    private final class Bridge {
        @JavascriptInterface
        public void result(String token, final String json) {
            if (!BridgeToken.matches(mBridgeToken, token)) {
                AppLog.i(TAG, "桥令牌不符，已忽略凭证结果回调");
                return;
            }
            mMain.post(new Runnable() {
                @Override
                public void run() {
                    onJsResult(json);
                }
            });
        }

        @JavascriptInterface
        public void fail(String token, final String why) {
            if (!BridgeToken.matches(mBridgeToken, token)) {
                AppLog.i(TAG, "桥令牌不符，已忽略凭证失败回调");
                return;
            }
            mMain.post(new Runnable() {
                @Override
                public void run() {
                    AppLog.i(TAG, "页面报告读取失败: " + (why == null ? "" : why));
                    if (!mInInitPhase) {
                        enterInitPhase();
                        return;
                    }
                    if (CredExtractionPolicy.decide(false,
                            SystemClock.elapsedRealtime() - mStartedAt, TIMEOUT_MS)
                            == CredExtractionPolicy.Decision.TIMEOUT) {
                        finish(false, null, why == null ? "读取凭证超时" : why);
                    }
                }
            });
        }
    }

    private void onJsResult(String json) {
        if (mDone) return;
        ImCreds c;
        try {
            c = new ImCreds();
            c.ecPrivateKey = pick(json, "priv");
            c.ticket = pick(json, "ticket");
            c.tsSign = pick(json, "tssign");
            c.clientCert = pick(json, "client");
            c.serverCert = pick(json, "server");
            c.extractedAt = System.currentTimeMillis();
        } catch (Throwable t) {
            AppLog.i(TAG, "凭证解析失败（继续等待重试）");
            return;
        }

        long elapsed = SystemClock.elapsedRealtime() - mStartedAt;
        CredExtractionPolicy.Decision d =
                CredExtractionPolicy.decide(c.complete(), elapsed, TIMEOUT_MS);
        if (d == CredExtractionPolicy.Decision.COMPLETE) {
            c.save(mCtx);
            AppLog.i(TAG, "凭证已提取（" + elapsed + "ms） " + c.describe());
            finish(true, c, "");
            return;
        }
        if (!mInInitPhase) {
            AppLog.i(TAG, "快速探测未命中完整凭证: " + c.describe() + "，转入 /chat 初始化");
            enterInitPhase();
            return;
        }
        if (d == CredExtractionPolicy.Decision.TIMEOUT) {
            AppLog.i(TAG, "凭证不完整且已到总超时: " + c.describe());
            finish(false, null, "读取凭证超时");
            return;
        }
        AppLog.i(TAG, "凭证初始化中（继续重试）: " + c.describe());
    }

    private static String pick(String json, String key) {
        return ImSend.jsonString(json, key);
    }

    /**
     * 只读读取 IndexedDB secure-store 与 localStorage 服务端证书并通过令牌化桥回传。
     * 每条记录为双层 JSON 字符串，私钥以 PEM 明文存储。
     */
    private static String buildExtractJs(String token) {
        String quotedToken = JSONObject.quote(token == null ? "" : token);
        return "(function(){"
                + "if(!window.DyCred){return;}"
                + "if(location.hostname!=='www.douyin.com'){return;}"
                + "var tok=" + quotedToken + ";"
                + "function odb(n){return new Promise(function(res,rej){"
                + "  var r=indexedDB.open(n);"
                + "  r.onupgradeneeded=function(ev){"
                + "    if(ev&&ev.oldVersion===0){try{r.transaction.abort();}catch(x){}}"
                + "  };"
                + "  r.onsuccess=function(){res(r.result)};"
                + "  r.onerror=function(){rej(r.error)};});}"
                + "function getAll(db,st){return new Promise(function(res){"
                + "  try{var tx=db.transaction(st,'readonly');var o=tx.objectStore(st);var k=o.getAll();"
                + "    k.onsuccess=function(){res(k.result)};k.onerror=function(){res([])};}catch(e){res([])}});}"
                + "function q(s){return JSON.stringify(s==null?'':String(s));}"
                + "try{"
                + "  var out={priv:'',ticket:'',tssign:'',client:'',server:''};"
                + "  try{"
                + "    var sc0=localStorage.getItem('security-sdk/s_sdk_server_cert_key');"
                + "    if(sc0){var so0=JSON.parse(sc0);out.server=so0.cert||'';}"
                + "  }catch(e){}"
                + "  odb('secure-store').then(function(db){"
                + "    db.onversionchange=function(){try{db.close();}catch(x){}};"
                + "    return getAll(db,'cryptvalues').then(function(vals){"
                + "      try{db.close();}catch(x){}"
                + "      (vals||[]).forEach(function(s){"
                + "        try{"
                + "          var o=(typeof s==='string')?JSON.parse(s):s;"
                + "          var d=(typeof o.data==='string')?JSON.parse(o.data):o.data;"
                + "          if(!d){return;}"
                + "          if(d.ec_privateKey){out.priv=d.ec_privateKey;}"
                + "          if(d.ticket){out.ticket=d.ticket;out.tssign=d.ts_sign||'';out.client=d.client_cert||'';}"
                + "        }catch(e){}"
                + "      });"
                + "      DyCred.result(tok,'{\"priv\":'+q(out.priv)+',\"ticket\":'+q(out.ticket)"
                + "        +',\"tssign\":'+q(out.tssign)+',\"client\":'+q(out.client)"
                + "        +',\"server\":'+q(out.server)+'}');"
                + "    });"
                + "  }).catch(function(e){"
                + "    try{DyCred.result(tok,'{\"priv\":\"\",\"ticket\":\"\",\"tssign\":\"\",\"client\":\"\",\"server\":'+q(out.server)+'}');}"
                + "    catch(x){DyCred.fail(tok,'网页里找不到安全存储');}"
                + "  });"
                + "}catch(e){"
                + "  try{DyCred.fail(tok,'读取凭证异常');}catch(x){}"
                + "}"
                + "})();";
    }
}
