package com.dywatch.app.chat.api;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import com.dywatch.app.login.LoginManager;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;
import com.dywatch.app.web.SecureWebViewClient;
import com.dywatch.app.web.WebViewBaseline;

import org.json.JSONObject;

/**
 * 临时无头 WebView 凭证提取器。
 *
 * 仅在发送消息或拉取历史需要原生签名票据、且本地凭证过期时唤醒一次：
 * 在同源（www.douyin.com）下只读提取 IndexedDB secure-store 与 localStorage 中的 SDK 凭证，
 * 提取完成或超时后立即销毁 WebView，避免常驻占用手表内存。
 */
public final class CredExtractor {

    private static final String TAG = "imcred";
    private static final String BRIDGE_NAME = "DyCred";
    private static final String URL = "https://www.douyin.com/";
    private static final long TIMEOUT_MS = 20_000L;

    public interface Callback {
        /** ok=false 时 why 为面向用户的简短原因（不含敏感凭证内容） */
        void onResult(boolean ok, ImCreds creds, String why);
    }

    private final Context mCtx;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private WebView mWeb;
    private Callback mCb;
    private volatile String mBridgeToken = "";
    private boolean mDone;
    private boolean mPolling;
    private long mStartedAt;

    private final Runnable mTimeout = new Runnable() {
        @Override
        public void run() {
            if (mDone) return;
            AppLog.i(TAG, "凭证提取总超时");
            finish(false, null, "读取凭证超时");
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
            mMain.postDelayed(this, 2500L);
        }
    };

    public CredExtractor(Context ctx) {
        mCtx = ctx.getApplicationContext();
    }

    /** 异步提取一次凭证；回调在主线程触发，完成后自动销毁 WebView */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public void extract(final Callback cb) {
        mCb = cb;
        mDone = false;
        mPolling = false;
        mStartedAt = SystemClock.elapsedRealtime();
        mBridgeToken = BridgeToken.generate();

        mWeb = new WebView(mCtx);
        WebSettings s = mWeb.getSettings();
        WebViewBaseline.hardenSettings(s);
        s.setDatabaseEnabled(true);
        s.setUserAgentString(ImUserInfo.UA);
        mWeb.addJavascriptInterface(new Bridge(), BRIDGE_NAME);

        // 凭证读取仅需 www.douyin.com 同源存储，进一步收窄桥注入范围
        mWeb.setWebViewClient(new SecureWebViewClient(TAG, new String[]{"www.douyin.com"}) {
            @Override
            protected void onTrustedPageFinished(WebView view, String url) {
                if (mDone || mPolling) return;
                mPolling = true;
                // IndexedDB 异步初始化，稍作延迟后轮询直到读到完整凭证或总超时
                mMain.postDelayed(mPoll, 1500L);
            }

            @Override
            protected boolean onWebRenderProcessGone(WebView view, boolean didCrash) {
                finish(false, null, "网页进程异常退出");
                return true;
            }
        });

        LoginManager.restoreToCookieManager(mCtx);
        try {
            mWeb.loadUrl(URL);
        } catch (Throwable t) {
            finish(false, null, "无法打开网页（" + t.getClass().getSimpleName() + "）");
            return;
        }

        mMain.postDelayed(mTimeout, TIMEOUT_MS);
    }

    /** 主动销毁（宿主页提前退出时调用，防止泄漏） */
    public void destroy() {
        mDone = true;
        mCb = null;
        mPolling = false;
        mBridgeToken = "";
        mMain.removeCallbacks(mPoll);
        mMain.removeCallbacks(mTimeout);
        destroyWeb();
    }

    private void finish(boolean ok, ImCreds creds, String why) {
        if (mDone) return;
        mDone = true;
        mPolling = false;
        mBridgeToken = "";
        mMain.removeCallbacks(mPoll);
        mMain.removeCallbacks(mTimeout);
        destroyWeb();
        Callback cb = mCb;
        mCb = null;
        if (cb != null) cb.onResult(ok, creds, why);
    }

    private void destroyWeb() {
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
                    AppLog.i(TAG, "页面报告读取失败（继续等待重试）: " + (why == null ? "" : why));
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
            AppLog.i(TAG, "凭证已提取 " + c.describe());
            finish(true, c, "");
            return;
        }
        if (d == CredExtractionPolicy.Decision.TIMEOUT) {
            AppLog.i(TAG, "凭证不完整且已到总超时: " + c.describe());
            finish(false, null, "读取凭证超时");
            return;
        }
        AppLog.i(TAG, "凭证不完整（继续重试）: " + c.describe());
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
                + "      try{"
                + "        var sc=localStorage.getItem('security-sdk/s_sdk_server_cert_key');"
                + "        if(sc){var so=JSON.parse(sc);out.server=so.cert||'';}"
                + "      }catch(e){}"
                + "      DyCred.result(tok,'{\"priv\":'+q(out.priv)+',\"ticket\":'+q(out.ticket)"
                + "        +',\"tssign\":'+q(out.tssign)+',\"client\":'+q(out.client)"
                + "        +',\"server\":'+q(out.server)+'}');"
                + "    });"
                + "  }).catch(function(e){"
                + "    try{DyCred.result(tok,'{\"priv\":\"\",\"ticket\":\"\",\"tssign\":\"\",\"client\":\"\",\"server\":\"\"}');}"
                + "    catch(x){DyCred.fail(tok,'网页里找不到安全存储');}"
                + "  });"
                + "}catch(e){"
                + "  try{DyCred.fail(tok,'读取凭证异常');}catch(x){}"
                + "}"
                + "})();";
    }
}
