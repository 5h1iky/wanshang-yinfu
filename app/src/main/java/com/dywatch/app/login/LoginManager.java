package com.dywatch.app.login;

// 登录会话本地存储与跨内核同步工具。
// 会话仅存本机 SharedPreferences 与 WebView CookieManager，绝不上传或写入日志；
// 启动引擎前幂等回写备份 Cookie，退出登录时全链路彻底清理。

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import com.dywatch.app.chat.ChatEngine;
import com.dywatch.app.util.AppLog;

import java.util.HashSet;
import java.util.Set;

public final class LoginManager {

    private static final String PREF = "dywatch_session";
    private static final String KEY_COOKIES = "cookies";
    private static final String KEY_VERIFIED = "verified";
    /** 会话 cookie 适用域（保存时即从该 URL 取得，回写同域） */
    private static final String COOKIE_URL = "https://www.douyin.com/";

    private LoginManager() {}

    public static void saveCookies(Context ctx, String cookieHeader) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_COOKIES, cookieHeader).apply();
        // 立即落盘 WebView cookie（否则进程被杀时 CookieStore 可能没刷盘 = 会话丢失）
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
    }

    public static String getCookies(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        return sp.getString(KEY_COOKIES, "");
    }

    /** 是否已登录（有 sessionid 即认为有会话；有效性由服务端探测判定，过期走无痛重登） */
    public static boolean hasSession(Context ctx) {
        String c = getCookies(ctx);
        return c.contains("sessionid=");
    }

    /** 会话验证标记：仅当 profile/self 返回有效 uid 后才置为 true */
    public static void setVerified(Context ctx, boolean ok) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_VERIFIED, ok).apply();
    }

    public static boolean isVerified(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_VERIFIED, false);
    }

    /** 判断服务端错误文案是否明确代表登录会话已失效（排除普通网络抖动/超时） */
    public static boolean isSessionExpiredMessage(String message) {
        if (message == null || message.isEmpty()) return false;
        String lower = message.toLowerCase(java.util.Locale.US);
        return message.contains("登录状态已失效")
                || message.contains("登录已失效")
                || message.contains("会话无效")
                || lower.contains("unexepcted session length")
                || lower.contains("unexpected session length");
    }

    /** 服务端明确返回会话失效时将本地 verified 标记回写为 false，避免主页继续显示已登录 */
    public static void markSessionExpired(Context ctx, String reason) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (!sp.getBoolean(KEY_VERIFIED, false)) return;
        sp.edit().putBoolean(KEY_VERIFIED, false).apply();
        AppLog.i("login", "会话已失效，已标记需重登: " + (reason == null ? "" : reason));
    }

    /**
     * 把备份 cookie 回写 WebView CookieStore（幂等；只补缺失键）。
     * 返回补齐的键数量，0 = 无需动作或无备份。
     */
    public static int restoreToCookieManager(Context ctx) {
        String backup = getCookies(ctx);
        if (backup == null || backup.length() == 0) return 0;
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            Set<String> existing = new HashSet<>();
            String cur = cm.getCookie(COOKIE_URL);
            if (cur != null) {
                for (String p : cur.split(";")) {
                    int i = p.indexOf('=');
                    if (i > 0) existing.add(p.substring(0, i).trim());
                }
            }
            int filled = 0;
            for (String p : backup.split(";")) {
                int i = p.indexOf('=');
                if (i <= 0) continue;
                String name = p.substring(0, i).trim();
                if (name.length() == 0 || existing.contains(name)) continue;
                cm.setCookie(COOKIE_URL, withDouyinDomain(p.trim()));
                filled++;
            }
            if (filled > 0) {
                cm.flush();
                AppLog.i("login", "会话 cookie 已回写 WebView（补 " + filled + " 个键）");
            }
            return filled;
        } catch (Exception e) {
            AppLog.i("login", "cookie 回写失败: " + e);
            return 0;
        }
    }

    /**
     * 退出登录：同步清理本地会话备份、WebView Cookie 与 WebStorage、IM 凭证、
     * 聊天静态缓存、单例网页引擎及 kernel 变体会话数据目录。
     */
    /** 为回写的 Cookie 补全 Domain=.douyin.com 与 Path=/，确保子域请求共享登录态 */
    static String withDouyinDomain(String cookiePair) {
        if (cookiePair == null || cookiePair.isEmpty()) return cookiePair;
        String lower = cookiePair.toLowerCase(java.util.Locale.US);
        StringBuilder sb = new StringBuilder(cookiePair);
        if (!lower.contains("domain=")) sb.append("; Domain=.douyin.com");
        if (!lower.contains("path=")) sb.append("; Path=/");
        return sb.toString();
    }

    /**
     * 清理上一账号残留的运行时凭证与缓存（供网页扫码新登录与粘贴 Cookie 换号共用）。
     */
    private static void clearPreviousAccountRuntime(Context ctx, boolean clearWebStorage,
                                                    boolean clearGeckoCookies) {
        try {
            com.dywatch.app.net.NetClients.clearCachedTtwid();
        } catch (Throwable ignored) {}
        try {
            com.dywatch.app.chat.api.ImCreds.clear(ctx);
        } catch (Throwable ignored) {}
        try {
            ChatEngine.resetForLogout();
        } catch (Throwable ignored) {}
        try {
            com.dywatch.app.chat.ChatCache.clearAll();
        } catch (Throwable ignored) {}
        if (clearWebStorage) {
            try {
                android.webkit.WebStorage.getInstance().deleteAllData();
            } catch (Throwable ignored) {}
        }
        if (clearGeckoCookies) {
            clearKernelSession(ctx);
        } else {
            resetKernelChatOnly(ctx);
        }
    }

    /**
     * 网页扫码登录校验通过后落盘会话，并清理旧账号残留的 IM 凭证、内存缓存与内核会话。
     */
    public static void applyWebLoginSession(Context ctx, String cookieHeader) {
        if (ctx == null || cookieHeader == null || cookieHeader.isEmpty()) return;
        clearPreviousAccountRuntime(ctx, false, true);
        saveCookies(ctx, cookieHeader);
        setVerified(ctx, true);
    }

    /**
     * 内核（GeckoView）登录校验通过后落盘会话：保留 Gecko 内刚刚登录成功的新 Cookie，
     * 仅释放旧聊天会话，并同步将新会话写入本地存储与系统 WebView CookieManager 以便备用通道复用。
     */
    public static void applyKernelLoginSession(Context ctx, String cookieHeader) {
        if (ctx == null || cookieHeader == null || cookieHeader.isEmpty()) return;
        clearPreviousAccountRuntime(ctx, true, false);

        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit()
                .putString(KEY_COOKIES, cookieHeader)
                .putBoolean(KEY_VERIFIED, true)
                .apply();

        try {
            final CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            final String headerCopy = cookieHeader;
            cm.removeAllCookies(new android.webkit.ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean ignored) {
                    writeCookiesToManager(cm, headerCopy);
                }
            });
        } catch (Throwable t) {
            AppLog.i("login", "内核登录同步 WebView Cookie 失败: " + t.getClass().getSimpleName());
        }
    }

    /**
     * 粘贴 Cookie 登录成功后原子替换当前会话：
     * 清理旧账号残留的 IM 凭证、WebStorage 与缓存、写入新会话并同步覆写 WebView CookieManager。
     */
    public static void applyPastedSession(Context ctx, String cookieHeader) {
        if (ctx == null || cookieHeader == null || cookieHeader.isEmpty()) return;
        clearPreviousAccountRuntime(ctx, true, true);

        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit()
                .putString(KEY_COOKIES, cookieHeader)
                .putBoolean(KEY_VERIFIED, true)
                .apply();

        try {
            final CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            final String headerCopy = cookieHeader;
            cm.removeAllCookies(new android.webkit.ValueCallback<Boolean>() {
                @Override
                public void onReceiveValue(Boolean ignored) {
                    writeCookiesToManager(cm, headerCopy);
                }
            });
        } catch (Throwable t) {
            AppLog.i("login", "粘贴 Cookie 同步 WebView 失败: " + t.getClass().getSimpleName());
        }
    }

    private static void writeCookiesToManager(CookieManager cm, String cookieHeader) {
        try {
            int written = 0;
            for (String p : cookieHeader.split(";")) {
                int i = p.indexOf('=');
                if (i <= 0) continue;
                String name = p.substring(0, i).trim();
                if (name.isEmpty()) continue;
                cm.setCookie(COOKIE_URL, withDouyinDomain(p.trim()));
                written++;
            }
            cm.flush();
            AppLog.i("login", "粘贴 Cookie 会话已写入（共 " + written + " 个键）");
        } catch (Throwable t) {
            AppLog.i("login", "粘贴 Cookie 回写 WebView 失败: " + t.getClass().getSimpleName());
        }
    }

    public static void clear(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
        try {
            com.dywatch.app.net.NetClients.clearCachedTtwid();
        } catch (Throwable ignored) {}

        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);   // API 21+；本应用只会访问抖音域，整体清掉即可
            cm.flush();
            AppLog.i("login", "退出登录：已清除 WebView cookie");
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：清 WebView cookie 失败 " + t);
        }
        try {
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：清 WebStorage 失败 " + t);
        }
        // 清除本地保存的 IM 发送凭证（EC 私钥与 ticket）
        try {
            com.dywatch.app.chat.api.ImCreds.clear(ctx);
            AppLog.i("login", "退出登录：已清除 IM 发送凭证");
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：清 IM 凭证失败 " + t);
        }
        try {
            ChatEngine.resetForLogout();
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：重置聊天引擎失败 " + t);
        }
        // 清除进程内聊天静态缓存与 kernel 变体会话
        try {
            com.dywatch.app.chat.ChatCache.clearAll();
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：清聊天缓存失败 " + t);
        }
        clearKernelSession(ctx);
    }

    /**
     * kernel 变体的会话清理（反射调用，webview 变体里没有那些类）。
     *
     * 清三样：Gecko 的 cookie / site data、内置扩展写进去的 cookie、常驻的 GeckoRuntime。
     * 任何一步失败都只记日志——退出登录的主目标是"cookie 与备份没了"，内核是尽力而为。
     */
    private static void resetKernelChatOnly(Context ctx) {
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.GeckoKernel");
            c.getMethod("resetChatOnly", Context.class).invoke(null, ctx);
        } catch (ClassNotFoundException e) {
            // webview 变体：没有内核，正常
        } catch (Throwable t) {
            AppLog.i("login", "内核登录重置旧聊天会话失败: " + t.getClass().getSimpleName());
        }
    }

    private static void clearKernelSession(Context ctx) {
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.GeckoKernel");
            c.getMethod("clearSession", Context.class).invoke(null, ctx);
            AppLog.i("login", "退出登录：已清 kernel 会话");
        } catch (ClassNotFoundException e) {
            // webview 变体：没有内核，正常
        } catch (Throwable t) {
            AppLog.i("login", "退出登录：清 kernel 会话失败 " + t);
        }
    }
}
