package com.dywatch.app.chat.api;

// 原生 IM 发送所需签名凭证本地模型（来源为同源 IndexedDB secure-store 与 localStorage 服务端证书）。
// 属于账号级敏感数据：仅存本机 SharedPreferences、绝不写入日志，并在退出登录时随会话一同清除。

import android.content.Context;
import android.content.SharedPreferences;

public final class ImCreds {

    private static final String PREF = "dywatch_im_creds";
    private static final String K_PRIV = "ec_private_key";
    private static final String K_TICKET = "ticket";
    private static final String K_TS_SIGN = "ts_sign";
    private static final String K_CLIENT_CERT = "client_cert";
    private static final String K_SERVER_CERT = "server_cert";
    /** 提取时间戳（用于判断是否需要刷新） */
    private static final String K_AT = "extracted_at";

    /** 本地凭证缓存有效期（30 分钟），过期后由 CredExtractor 重新提取 */
    private static final long TTL_MS = 30 * 60 * 1000L;

    public String ecPrivateKey = "";
    public String ticket = "";
    public String tsSign = "";
    public String clientCert = "";
    public String serverCert = "";
    public long extractedAt;

    public boolean complete() {
        return !ecPrivateKey.isEmpty() && !ticket.isEmpty()
                && !tsSign.isEmpty() && !serverCert.isEmpty();
    }

    public boolean fresh() {
        return complete() && (System.currentTimeMillis() - extractedAt) < TTL_MS;
    }

    // ---- 读写 ----

    public static ImCreds load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        ImCreds c = new ImCreds();
        c.ecPrivateKey = sp.getString(K_PRIV, "");
        c.ticket = sp.getString(K_TICKET, "");
        c.tsSign = sp.getString(K_TS_SIGN, "");
        c.clientCert = sp.getString(K_CLIENT_CERT, "");
        c.serverCert = sp.getString(K_SERVER_CERT, "");
        c.extractedAt = sp.getLong(K_AT, 0L);
        return c;
    }

    public void save(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(K_PRIV, ecPrivateKey)
                .putString(K_TICKET, ticket)
                .putString(K_TS_SIGN, tsSign)
                .putString(K_CLIENT_CERT, clientCert)
                .putString(K_SERVER_CERT, serverCert)
                .putLong(K_AT, extractedAt)
                .apply();
    }

    /** 退出登录时调用（与 cookie 一起清） */
    public static void clear(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
    }

    /** 日志安全的自述：只说"有没有"，不说内容 */
    public String describe() {
        return "cred(priv=" + (ecPrivateKey.isEmpty() ? 0 : 1)
                + " ticket=" + ticket.length()
                + " tssign=" + tsSign.length()
                + " cert=" + (serverCert.isEmpty() ? 0 : 1)
                + " age=" + ((System.currentTimeMillis() - extractedAt) / 1000) + "s)";
    }
}
