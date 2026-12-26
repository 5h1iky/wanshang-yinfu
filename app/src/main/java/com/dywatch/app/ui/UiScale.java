package com.dywatch.app.ui;

// 全局界面密度缩放与手机端手表预览等效密度包装。
// 遵循 px = dp * (densityDpi / 160)，放大界面时乘以 scale；正文字号缩放由 Fonts 独立处理。

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;

public final class UiScale {

    private UiScale() {}

    /**
     * 读取未被 Activity 覆写的宿主屏幕原始 DisplayMetrics（物理像素宽高与原始密度）。
     * 用于判定是否为手机宿主、以及按原始像素绘制手表预览框的外壳控制栏。
     */
    public static DisplayMetrics hostMetrics(Context context) {
        DisplayMetrics sys = Resources.getSystem().getDisplayMetrics();
        if (sys != null && sys.widthPixels > 0 && sys.heightPixels > 0) {
            return sys;
        }
        return context.getApplicationContext().getResources().getDisplayMetrics();
    }

    /** 判断当前运行设备是否为手机/平板宿主（短边 > 640px）。 */
    public static boolean isPhoneHost(Context context) {
        DisplayMetrics hm = hostMetrics(context);
        return WatchPreviewSpec.isPhoneHost(hm.widthPixels, hm.heightPixels);
    }

    /** 计算当前上下文的预览框几何与目标 densityDpi。 */
    public static WatchPreviewSpec.Metrics computeMetrics(Context context) {
        DisplayMetrics hm = hostMetrics(context);
        int preset = Settings.watchPreviewPreset(context);
        float scale = Settings.scale(context);
        return WatchPreviewSpec.compute(preset, hm.widthPixels, hm.heightPixels, hm.densityDpi, scale);
    }

    /**
     * 在 Activity#attachBaseContext 里调用：super.attachBaseContext(UiScale.wrap(this, newBase))。
     */
    public static Context wrap(android.app.Activity activity, Context base) {
        WatchPreviewSpec.Metrics m = computeMetrics(base);
        int baseDpi = base.getResources().getDisplayMetrics().densityDpi;
        if (baseDpi <= 0) return base;
        if (!m.active && Math.abs(Settings.scale(base) - 1f) < 0.005f) {
            return base;
        }
        if (Math.abs(m.targetDensityDpi - baseDpi) <= 1) {
            return base;
        }

        Configuration c = new Configuration(base.getResources().getConfiguration());
        c.densityDpi = m.targetDensityDpi;
        try {
            return base.createConfigurationContext(c);
        } catch (Exception e) {
            // 个别 ROM 对覆写密度有怪行为，宁可退回原始配置也不能让页面起不来
            return base;
        }
    }
}
