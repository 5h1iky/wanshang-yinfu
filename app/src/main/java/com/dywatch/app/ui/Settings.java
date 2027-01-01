package com.dywatch.app.ui;

// 全局 UI 设置（SharedPreferences 落盘）。放在这里是为了让"缩放/屏形/画质"这些
// 手表适配开关只有一处定义，别散到各 Activity 里各读各的。

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

public final class Settings {

    public static final String PREF = "ui_settings";

    /** 屏形：跟随系统判定 / 强制圆屏 / 强制方屏。圆屏内容要横向内缩，否则四角被裁。 */
    public static final int SHAPE_AUTO = 0, SHAPE_ROUND = 1, SHAPE_SQUARE = 2;
    /** 画质档：决定 DouyinApi 选码率时的偏好（省流量优先低分辨率，清晰档放开到 1080p）。 */
    public static final int Q_SAVE = 0, Q_BALANCED = 1, Q_CLEAR = 2;
    /** 播放页表冠动作：0=调音量（默认）/ 1=切上下条视频 / 2=关闭。 */
    public static final int CROWN_VOLUME = 0, CROWN_SWITCH = 1, CROWN_OFF = 2;
    /** 视频解码方式：0=自动(ExoPlayer硬解优先+异常自动切软解) / 1=强制硬解 / 2=强制软解 / 3=系统原生播放器。 */
    public static final int DECODER_AUTO = 0, DECODER_HARDWARE = 1,
            DECODER_SOFTWARE = 2, DECODER_SYSTEM = 3;

    private Settings() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 界面缩放系数：>1 表示控件更大。默认 1.0（按设备真实密度渲染）。 */
    public static float scale(Context c) {
        return WatchPreviewSpec.clampUiScale(sp(c).getFloat("ui_scale", 1.0f));
    }

    public static void setScale(Context c, float v) {
        sp(c).edit().putFloat("ui_scale", WatchPreviewSpec.clampUiScale(v)).apply();
    }

    /** 正文字号缩放系数（上限 1.6，与全局界面缩放独立叠加） */
    public static float fontScale(Context c) {
        float v = sp(c).getFloat("font_scale", 1.0f);
        if (v < 0.7f || v > 1.6f) return 1.0f;   // 脏数据兜底（改坏了不至于起不来）
        return v;
    }

    public static void setFontScale(Context c, float v) {
        sp(c).edit().putFloat("font_scale", v).apply();
    }

    /** 快捷回复条是否显示（新装默认关闭，已有偏好保持原值） */
    public static boolean quickReplyVisible(Context c) {
        return sp(c).getBoolean("quick_reply_visible", false);
    }

    public static void setQuickReplyVisible(Context c, boolean v) {
        sp(c).edit().putBoolean("quick_reply_visible", v).apply();
    }

    /** 首次升级一次性迁移：为已同意过免责声明且未显式保存该键的旧安装补写默认开启值 */
    public static void migrateQuickReplyDefaultOnce(Context c) {
        SharedPreferences p = sp(c);
        if (p.getBoolean("migrate_qr_default_080", false)) return;
        boolean hasOldData = com.dywatch.app.util.Disclaimer.isAccepted(c);
        SharedPreferences.Editor e = p.edit().putBoolean("migrate_qr_default_080", true);
        if (hasOldData && !p.contains("quick_reply_visible")) {
            e.putBoolean("quick_reply_visible", true);   // 老用户：保持原样（别拿走他已在用的东西）
        }
        e.apply();
    }

    /** 读取 4 个快捷回复槽位文案（聊天与评论共用，留空槽位自动隐藏） */
    public static String[] quickReplyTexts(Context c) {
        SharedPreferences p = sp(c);
        String[] raw = new String[QuickReplyTexts.SLOTS];
        for (int i = 1; i <= QuickReplyTexts.SLOTS; i++) {
            raw[i - 1] = p.getString(QuickReplyTexts.key(i), QuickReplyTexts.defaultOf(i));
        }
        return QuickReplyTexts.normalize(raw);
    }

    /** 改单个槽位（slot 从 1 开始；传空串 = 隐藏该按钮） */
    public static void setQuickReplyText(Context c, int slot, String text) {
        if (slot < 1 || slot > QuickReplyTexts.SLOTS) return;
        sp(c).edit().putString(QuickReplyTexts.key(slot), QuickReplyTexts.sanitize(text)).apply();
    }

    /** 恢复出厂文案：把 4 个键删掉（删掉即回到默认值，不给老用户留脏数据） */
    public static void resetQuickReplyTexts(Context c) {
        SharedPreferences.Editor e = sp(c).edit();
        for (int i = 1; i <= QuickReplyTexts.SLOTS; i++) e.remove(QuickReplyTexts.key(i));
        e.apply();
    }

    public static int shapeMode(Context c) {
        return sp(c).getInt("shape_mode", SHAPE_AUTO);
    }

    public static void setShapeMode(Context c, int v) {
        sp(c).edit().putInt("shape_mode", v).apply();
    }

    /** 当前到底算不算圆屏：手动覆盖优先，否则问系统。 */
    public static boolean isRound(Context c) {
        int mode = shapeMode(c);
        if (mode == SHAPE_ROUND) return true;
        if (mode == SHAPE_SQUARE) return false;
        int roundBits = c.getResources().getConfiguration().screenLayout
                & Configuration.SCREENLAYOUT_ROUND_MASK;
        return roundBits == Configuration.SCREENLAYOUT_ROUND_YES;
    }

    /**
     * 页面边距百分比（圆屏适配的真正手段，参考 BiliClient）。
     * 比"猜 round/square 然后套一套固定值"通用——每块表的圆形裁切深度不一样，
     * 让用户自己调 0~30% 才收得住；开关只负责填一组合理默认值。
     */
    public static int paddingHPercent(Context c) {
        int def = isRound(c) ? 5 : 0;
        return clampPercent(sp(c).getInt("padding_h_percent", def));
    }

    public static int paddingVPercent(Context c) {
        int def = isRound(c) ? 3 : 0;
        return clampPercent(sp(c).getInt("padding_v_percent", def));
    }

    public static void setPaddingPercent(Context c, int h, int v) {
        sp(c).edit()
                .putInt("padding_h_percent", clampPercent(h))
                .putInt("padding_v_percent", clampPercent(v))
                .apply();
    }

    /** 将边距百分比限制在合法区间 [0, 30] */
    private static int clampPercent(int p) {
        if (p < 0) return 0;
        return Math.min(p, 30);
    }

    /** 默认走省流量档：手表屏 1.4 寸看不出 720/1080 的差别，但解码功耗和流量是实打实的。 */
    public static int qualityMode(Context c) {
        return sp(c).getInt("quality_mode", Q_SAVE);
    }

    public static void setQualityMode(Context c, int v) {
        sp(c).edit().putInt("quality_mode", v).apply();
    }

    /** 视频解码模式：默认自动（ExoPlayer 硬解优先，硬件解码异常时自动回退系统软解）。 */
    public static int decoderMode(Context c) {
        int raw = sp(c).getInt("decoder_mode", DECODER_AUTO);
        return (raw < DECODER_AUTO || raw > DECODER_SYSTEM) ? DECODER_AUTO : raw;
    }

    public static void setDecoderMode(Context c, int mode) {
        int safe = (mode < DECODER_AUTO || mode > DECODER_SYSTEM) ? DECODER_AUTO : mode;
        sp(c).edit().putInt("decoder_mode", safe).apply();
    }

    /** 评论滚到底自动续拉（关掉就退回"点按钮加载"） */
    public static boolean commentAutoLoad(Context c) {
        return sp(c).getBoolean("comment_autoload", true);
    }

    public static void setCommentAutoLoad(Context c, boolean v) {
        sp(c).edit().putBoolean("comment_autoload", v).apply();
    }

    /** 刷视频时保持屏幕常亮（手表抬腕亮屏有限，不常亮会看着看着黑屏） */
    public static boolean keepScreenOn(Context c) {
        return sp(c).getBoolean("keep_screen_on", true);
    }

    public static void setKeepScreenOn(Context c, boolean v) {
        sp(c).edit().putBoolean("keep_screen_on", v).apply();
    }

    /**
     * 表冠滚动：默认关。有的手表表冠本来就能靠焦点导航滚动，我们再抢一次事件会双重滚，
     * 提供独立开关与灵敏度配置，按需启用。
     */
    public static boolean rotaryEnabled(Context c) {
        return sp(c).getBoolean("rotary_enabled", false);
    }

    public static void setRotaryEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("rotary_enabled", v).apply();
    }

    /** 表冠灵敏度：0=不接管，越大一格滚得越多 */
    public static float rotarySensitivity(Context c) {
        return rotaryEnabled(c) ? sp(c).getFloat("rotary_sens", 1.0f) : 0f;
    }

    public static void setRotarySensitivity(Context c, float v) {
        sp(c).edit().putFloat("rotary_sens", v).apply();
    }

    /**
     * 原生 API 聊天通道（0.9.1，默认开）。
     *
     * 开：会话列表 / 消息 / 发送走 imapi 原生 HTTP（快、省内存、不受页面改版影响）；
     * 关：回到旧的 WebView DOM 抓取通道。
     *
     * ⚠️ 为什么做成可关：新链路第一次大规模上车，万一某个账号的协议细节不一致，
     *    用户点一下就能回到旧通道，不用等下一版。这是灰度期该有的退路。
     */
    public static boolean nativeChatEnabled(Context c) {
        return sp(c).getBoolean("native_chat", true);
    }

    public static void setNativeChatEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("native_chat", v).apply();
    }

    /**
     * 内核变体（kernel flavor）的点赞/收藏实验开关（默认关）。
     *
     * 在原生私信默认开启的情况下，若点赞/收藏无条件优先走 Gecko，用户只刷视频也会因为点一次赞
     * 拉起整套 GeckoView 进程（占用数百 MB 内存）。默认保持走稳定 WebView 引擎，需验证内核互动时再手动打开。
     */
    public static boolean kernelInteractionEnabled(Context c) {
        return sp(c).getBoolean("kernel_interaction", false);
    }

    public static void setKernelInteractionEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("kernel_interaction", v).apply();
    }

    /** 全屏双指缩放与平移手势开关（默认开启） */
    public static boolean fullscreenGesture(Context c) {
        return sp(c).getBoolean("fullscreen_gesture", true);
    }

    public static void setFullscreenGesture(Context c, boolean v) {
        sp(c).edit().putBoolean("fullscreen_gesture", v).apply();
    }

    /**
     * 二级页任意位置右滑返回（借鉴 LumiClass GestureSubScreenContainer，默认开）。
     * 避免无物理返回键手表每次都要伸手点左上角返回箭头；不需要的用户可在设置里关闭。
     */
    public static boolean swipeBackEnabled(Context c) {
        return sp(c).getBoolean("swipe_back_enabled", true);
    }

    public static void setSwipeBackEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("swipe_back_enabled", v).apply();
    }

    /**
     * 手机端手表预览框预设（默认 0=关闭）。
     * 仅在宿主屏幕短边 > 640px 的手机/平板上生效，真手表上永不激活。
     */
    public static int watchPreviewPreset(Context c) {
        int raw = sp(c).getInt("watch_preview_preset", WatchPreviewSpec.PRESET_OFF);
        return WatchPreviewSpec.byId(raw).id;
    }

    public static void setWatchPreviewPreset(Context c, int preset) {
        sp(c).edit().putInt("watch_preview_preset", WatchPreviewSpec.byId(preset).id).apply();
    }

    /** 界面切换与微交互动画开关（默认开启，老手表可切为精简关闭）。 */
    public static boolean animationsEnabled(Context c) {
        return sp(c).getBoolean("ui_animations", true);
    }

    public static void setAnimationsEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("ui_animations", v).apply();
    }

    /** 刷视频主入口模式：false=先进选片列表（默认），true=直达全屏沉浸连播。 */
    public static boolean directFeedMode(Context c) {
        return sp(c).getBoolean("direct_feed_mode", false);
    }

    public static void setDirectFeedMode(Context c, boolean v) {
        sp(c).edit().putBoolean("direct_feed_mode", v).apply();
    }

    /** 播放页表冠动作（默认调媒体音量，支持切上下条或关闭）。 */
    public static int feedCrownMode(Context c) {
        int raw = sp(c).getInt("feed_crown_mode", CROWN_VOLUME);
        return (raw < CROWN_VOLUME || raw > CROWN_OFF) ? CROWN_VOLUME : raw;
    }

    public static void setFeedCrownMode(Context c, int mode) {
        int safe = (mode < CROWN_VOLUME || mode > CROWN_OFF) ? CROWN_VOLUME : mode;
        sp(c).edit().putInt("feed_crown_mode", safe).apply();
    }

    /** 一键重置全部显示参数（缩放/字号/屏形/边距），供主屏长按 2.5s 防锁死与设置页共用。 */
    public static void resetDisplayDefaults(Context c) {
        sp(c).edit()
                .putFloat("ui_scale", 1.0f)
                .putFloat("font_scale", 1.0f)
                .putInt("shape_mode", SHAPE_AUTO)
                .remove("padding_h_percent")
                .remove("padding_v_percent")
                .apply();
    }
}
