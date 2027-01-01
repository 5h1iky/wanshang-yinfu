package com.dywatch.app;

import android.app.Application;

import com.dywatch.app.util.AppLog;
import com.dywatch.app.util.CrashShield;

/** 全局初始化：日志 + 崩溃护盾（无 adb 环境的观测底座） */
public class DyApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // 全站配色按深色设计（bg_base #0E1418 等），主题是 Material3.DayNight——
        // 跟随系统会在浅色模式下把默认字色换成深色，配深色背景直接看不见。固定夜间。
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES);
        AppLog.init(this);
        CrashShield.install(this);
        // webview 变体不再使用 GeckoView：旧 kernel 版本留下的 qgahcyt6 缓存
        // 升级后可能残留较大体积，启动时在后台清理，不阻塞首屏。
        if (!"kernel".equals(BuildConfig.FLAVOR)) {
            new Thread(() -> {
                long freed = com.dywatch.app.util.CacheManager.clearLegacyGeckoCache(DyApp.this);
                if (freed > 0) {
                    AppLog.i("app", "清理旧内核缓存 "
                            + com.dywatch.app.util.CacheManager.formatSize(freed));
                }
            }, "legacy-cache").start();
        }
        // 会话 cookie 回写 WebView CookieStore（进程重启丢 cookie 的修复，见 LoginManager v2 注释）
        com.dywatch.app.login.LoginManager.restoreToCookieManager(this);
        // 同步已保存的视频画质偏好，确保冷启动后选片/搜索/主页等页面立即生效
        com.dywatch.app.net.DouyinApi.sQuality = com.dywatch.app.ui.Settings.qualityMode(this);
        // 统一挂载动态播放核心工厂（按设置实时切换 ExoPlayer 自动/硬解/软解或系统原生播放器）
        xyz.doikki.videoplayer.player.VideoViewManager.setConfig(
                xyz.doikki.videoplayer.player.VideoViewConfig.newBuilder()
                        .setPlayerFactory(com.dywatch.app.player.DyPlayerFactory.create())
                        .build());
        // 仅在可调试构建下开启 WebView 远程调试，release 构建自动关闭
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.webkit.WebView.setWebContentsDebuggingEnabled(true);
            AppLog.i("app", "WebView CDP 调试已开启（仅 debug 包）");
        }
        AppLog.i("app", "应用启动");
    }
}
