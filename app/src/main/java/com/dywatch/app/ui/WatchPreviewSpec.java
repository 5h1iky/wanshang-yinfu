package com.dywatch.app.ui;

/**
 * 手机端手表预览框的纯几何与密度计算（零 Android 依赖，可直接 JVM 单测）。
 *
 * 思路借鉴 LumiClass WatchViewportContainer：
 *   1. 仅当宿主屏幕短边 > 640px（手机/平板）且用户主动开启预设时生效，真手表永不触发；
 *   2. 预览框按宿主宽 86%、高 66% 等比缩放居中显示，手指好点、一眼看清；
 *   3. 联动计算等效 densityDpi，使框内逻辑宽 = designWidthDp / uiScale，
 *      确保折行、卡片露出条数与圆表裁切比例和真手表 1:1 对齐。
 */
public final class WatchPreviewSpec {

    public static final int PRESET_OFF = 0;
    public static final int PRESET_320x380 = 1;
    public static final int PRESET_372x430 = 2;
    public static final int PRESET_410x502 = 3;
    public static final int PRESET_466_ROUND = 4;

    public static final int PHONE_SHORT_SIDE_THRESHOLD_PX = 640;

    public static final class Preset {
        public final int id;
        public final String displayName;
        public final String shortLabel;
        public final int widthPx;
        public final int heightPx;
        public final boolean round;
        public final float designWidthDp;

        Preset(int id, String displayName, String shortLabel,
               int widthPx, int heightPx, boolean round, float designWidthDp) {
            this.id = id;
            this.displayName = displayName;
            this.shortLabel = shortLabel;
            this.widthPx = widthPx;
            this.heightPx = heightPx;
            this.round = round;
            this.designWidthDp = designWidthDp;
        }
    }

    public static final Preset[] ALL_PRESETS = {
            new Preset(PRESET_OFF, "关闭（手机全屏）", "全屏", 0, 0, false, 0f),
            new Preset(PRESET_320x380, "320×380 小方表", "320×380", 320, 380, false, 256f),
            new Preset(PRESET_372x430, "372×430 方表", "372×430", 372, 430, false, 275f),
            new Preset(PRESET_410x502, "410×502 大方表", "410×502", 410, 502, false, 292f),
            new Preset(PRESET_466_ROUND, "466×466 圆表", "圆466", 466, 466, true, 280f),
    };

    public static final class Metrics {
        public final boolean active;
        public final Preset preset;
        public final int boxWidthPx;
        public final int boxHeightPx;
        public final int targetDensityDpi;

        Metrics(boolean active, Preset preset, int boxWidthPx, int boxHeightPx, int targetDensityDpi) {
            this.active = active;
            this.preset = preset;
            this.boxWidthPx = boxWidthPx;
            this.boxHeightPx = boxHeightPx;
            this.targetDensityDpi = targetDensityDpi;
        }
    }

    private WatchPreviewSpec() {}

    public static Preset byId(int id) {
        for (Preset p : ALL_PRESETS) {
            if (p.id == id) return p;
        }
        return ALL_PRESETS[0];
    }

    /** 仅当设备短边像素 > 640px 时判定为手机/平板宿主；真手表（≤ 502px）永不触发预览框。 */
    public static boolean isPhoneHost(int hostWidthPx, int hostHeightPx) {
        if (hostWidthPx <= 0 || hostHeightPx <= 0) return false;
        return Math.min(hostWidthPx, hostHeightPx) > PHONE_SHORT_SIDE_THRESHOLD_PX;
    }

    /** 归一化用户界面缩放倍率，防止脏值把界面缩放锁死。 */
    public static float clampUiScale(float scale) {
        if (Float.isNaN(scale) || Float.isInfinite(scale) || scale <= 0f) return 1.0f;
        if (scale < 0.70f) return 0.70f;
        return Math.min(scale, 1.40f);
    }

    /**
     * 计算当前宿主屏下的预览框像素尺寸与等效 densityDpi。
     *
     * @param presetId    预设 id（PRESET_OFF..PRESET_466_ROUND）
     * @param hostW       宿主物理宽（px）
     * @param hostH       宿主物理高（px）
     * @param hostDpi     宿主原始 densityDpi
     * @param uiScale     用户设置的界面缩放（>1 表示控件更大）
     */
    public static Metrics compute(int presetId, int hostW, int hostH, int hostDpi, float uiScale) {
        Preset preset = byId(presetId);
        float scale = clampUiScale(uiScale);
        int safeHostDpi = hostDpi > 0 ? hostDpi : 160;
        if (preset.id == PRESET_OFF || !isPhoneHost(hostW, hostH)) {
            int dpi = clampDpi(Math.round(safeHostDpi * scale));
            return new Metrics(false, ALL_PRESETS[0], hostW, hostH, dpi);
        }

        float maxAvailW = hostW * 0.86f;
        float maxAvailH = hostH * 0.66f;
        float fit = Math.min(maxAvailW / preset.widthPx, maxAvailH / preset.heightPx);
        fit = Math.max(0.8f, Math.min(fit, 3.0f));

        int boxW = Math.max(240, Math.round(preset.widthPx * fit));
        int boxH = Math.max(240, Math.round(preset.heightPx * fit));
        if (boxW > hostW) boxW = hostW;
        if (boxH > hostH) boxH = hostH;

        float baseDensity = boxW / preset.designWidthDp;
        int targetDpi = clampDpi(Math.round(baseDensity * scale * 160f));
        return new Metrics(true, preset, boxW, boxH, targetDpi);
    }

    private static int clampDpi(int dpi) {
        if (dpi < 100) return 100;
        return Math.min(dpi, 960);
    }
}
