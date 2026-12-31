package com.dywatch.app.net;

import android.content.Context;

import com.dywatch.app.login.LoginManager;
import com.dywatch.app.sign.Signer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/**
 * 进程级共享网络与签名底座。
 *
 * 统一复用 OkHttp 连接池与 Dispatcher 线程池（默认挂载 {@link CookieHostGuard}），
 * 并按需懒加载进程唯一 Rhino {@link Signer} 与 {@link DouyinApi} 工厂，
 * 避免多页面重复初始化 JS 引擎与泄漏空闲线程池，降低 32 位低内存手表开销。
 */
public final class NetClients {

    private static volatile OkHttpClient sGuardedHttp;
    private static volatile Signer sSharedSigner;
    private static volatile String sCachedTtwid = "";

    private NetClients() {}

    /** 获取共享的带 {@link CookieHostGuard} 守卫的 OkHttpClient */
    public static OkHttpClient guardedHttp() {
        OkHttpClient c = sGuardedHttp;
        if (c == null) {
            synchronized (NetClients.class) {
                c = sGuardedHttp;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(15, TimeUnit.SECONDS)
                            .writeTimeout(10, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .addNetworkInterceptor(new CookieHostGuard())
                            .build();
                    sGuardedHttp = c;
                }
            }
        }
        return c;
    }

    /** 基于共享连接池派生自定义超时的受守卫客户端（不新建连接池与线程池） */
    public static OkHttpClient guardedHttpWithReadTimeout(long readTimeoutSec) {
        return guardedHttp().newBuilder()
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .build();
    }

    /** 进程级共享 Rhino 签名器（Signer 内置 synchronized 保护非线程安全的 Rhino scope） */
    public static Signer sharedSigner(Context ctx) throws IOException {
        Signer s = sSharedSigner;
        if (s != null) return s;
        synchronized (NetClients.class) {
            s = sSharedSigner;
            if (s == null) {
                Context app = ctx.getApplicationContext();
                s = new Signer(Arrays.asList(
                        readAsset(app, "sign/utils.js"),
                        readAsset(app, "sign/sm3.js"),
                        readAsset(app, "sign/vm_decode.js")));
                sSharedSigner = s;
            }
            return s;
        }
    }

    /** 创建复用共享 Signer 与共享连接池的 {@link DouyinApi} 实例，并同步当前会话 Cookie 与画质设置 */
    public static DouyinApi createDouyinApi(Context ctx) throws IOException {
        Context app = ctx.getApplicationContext();
        DouyinApi.sQuality = com.dywatch.app.ui.Settings.qualityMode(app);
        DouyinApi api = new DouyinApi(sharedSigner(app));
        api.setSessionCookie(LoginManager.getCookies(app));
        return api;
    }

    /** 创建使用指定临时 Cookie 的 {@link DouyinApi} 实例（供粘贴/局域网在线验真复用） */
    public static DouyinApi createDouyinApiWithCookie(Context ctx, String cookieHeader)
            throws IOException {
        DouyinApi api = new DouyinApi(sharedSigner(ctx));
        api.setSessionCookie(cookieHeader);
        return api;
    }

    static String cachedTtwid() {
        return sCachedTtwid;
    }

    static void cacheTtwid(String ttwid) {
        if (ttwid != null && !ttwid.isEmpty()) {
            sCachedTtwid = ttwid;
        }
    }

    /** 退出登录或换号时清空进程内缓存的 ttwid */
    public static void clearCachedTtwid() {
        sCachedTtwid = "";
    }

    private static String readAsset(Context ctx, String path) throws IOException {
        try (InputStream in = ctx.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
