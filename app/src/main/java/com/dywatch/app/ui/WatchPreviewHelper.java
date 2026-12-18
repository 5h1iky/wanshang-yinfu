package com.dywatch.app.ui;

import android.app.Activity;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;

/**
 * 手机端手表预览外壳（借鉴 LumiClass WatchViewportContainer，纯 View 零额外依赖）。
 *
 * 所有外壳控制栏（顶部退出条 + 底部预设切换条）均按宿主屏幕原始密度绘制，
 * 因此框内任意调整界面缩放（75%~135%）都不会把外层控制按钮撑变形或挤出屏幕。
 */
final class WatchPreviewHelper {

    static final class WrapResult {
        final View rootView;
        final FrameLayout viewport;
        final WatchPreviewSpec.Metrics metrics;

        WrapResult(View rootView, FrameLayout viewport, WatchPreviewSpec.Metrics metrics) {
            this.rootView = rootView;
            this.viewport = viewport;
            this.metrics = metrics;
        }
    }

    private WatchPreviewHelper() {}

    static WrapResult wrap(final Activity act, View pageView, WatchPreviewSpec.Metrics metrics) {
        DisplayMetrics host = UiScale.hostMetrics(act);
        final float hd = host.density > 0f ? host.density : 2f;

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(0xFF0A0A0D); // 不透明底：遮住挂在 android.R.id.content 下的 ChatEngine WebView
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        int padH = hdp(hd, 12);
        int padTop = hdp(hd, 10);
        int padBottom = hdp(hd, 12);
        root.setPadding(padH, padTop, padH, padBottom);

        // 1. 顶部信息 + 一键退出预览
        LinearLayout topBar = new LinearLayout(act);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout infoCol = new LinearLayout(act);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(act);
        tvTitle.setText("手表预览 · " + metrics.preset.displayName);
        tvTitle.setTextColor(0xFFEBE0E2);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, hdp(hd, 13));
        tvTitle.setSingleLine(true);

        int scalePct = Math.round(Settings.scale(act) * 100f);
        int fontPct = Math.round(Settings.fontScale(act) * 100f);
        TextView tvSub = new TextView(act);
        tvSub.setText("缩放 " + scalePct + "% · 字号 " + fontPct + "% · 边距 "
                + Settings.paddingHPercent(act) + "/" + Settings.paddingVPercent(act) + "%");
        tvSub.setTextColor(0xA6EBE0E2);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_PX, hdp(hd, 11));
        tvSub.setSingleLine(true);

        infoCol.addView(tvTitle);
        infoCol.addView(tvSub);
        topBar.addView(infoCol);

        TextView btnExit = makeHostPill(act, hd, "退出预览", false, 0xFF26262C, 0xFFEBE0E2, 0x44EBE0E2);
        btnExit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Settings.setWatchPreviewPreset(act, WatchPreviewSpec.PRESET_OFF);
                act.recreate();
            }
        });
        topBar.addView(btnExit);
        root.addView(topBar);

        // 2. 中间居中表壳 + 表盘视口
        FrameLayout centerArea = new FrameLayout(act);
        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        centerLp.topMargin = hdp(hd, 8);
        centerLp.bottomMargin = hdp(hd, 8);
        centerArea.setLayoutParams(centerLp);

        int bezelPad = hdp(hd, 8);
        final boolean isRound = metrics.preset.round;
        final float outerRadius = isRound ? (metrics.boxWidthPx + bezelPad * 2) / 2f : hdp(hd, 28);
        final float innerRadius = isRound ? metrics.boxWidthPx / 2f : hdp(hd, 22);

        FrameLayout bezel = new FrameLayout(act);
        FrameLayout.LayoutParams bezelLp = new FrameLayout.LayoutParams(
                metrics.boxWidthPx + bezelPad * 2,
                metrics.boxHeightPx + bezelPad * 2);
        bezelLp.gravity = Gravity.CENTER;
        bezel.setLayoutParams(bezelLp);
        bezel.setPadding(bezelPad, bezelPad, bezelPad, bezelPad);

        GradientDrawable bezelBg = new GradientDrawable();
        bezelBg.setColor(0xFF17171C);
        bezelBg.setCornerRadius(outerRadius);
        bezelBg.setStroke(Math.max(2, hdp(hd, 1.5f)), 0x55EBE0E2);
        bezel.setBackground(bezelBg);

        FrameLayout viewport = new FrameLayout(act);
        FrameLayout.LayoutParams vpLp = new FrameLayout.LayoutParams(
                metrics.boxWidthPx, metrics.boxHeightPx);
        vpLp.gravity = Gravity.CENTER;
        viewport.setLayoutParams(vpLp);
        viewport.setBackgroundColor(ContextCompat.getColor(act, R.color.bg_base));
        viewport.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                if (isRound) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                } else {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), innerRadius);
                }
            }
        });
        viewport.setClipToOutline(true);

        if (pageView.getParent() instanceof ViewGroup) {
            ((ViewGroup) pageView.getParent()).removeView(pageView);
        }
        viewport.addView(pageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        bezel.addView(viewport);
        centerArea.addView(bezel);
        root.addView(centerArea);

        // 3. 底部快捷尺寸预设条
        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);
        hsv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout presetRow = new LinearLayout(act);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER);
        presetRow.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));

        int accentColor = ContextCompat.getColor(act, R.color.accent);
        int activeBg = ContextCompat.getColor(act, R.color.tab_active_bg);

        for (final WatchPreviewSpec.Preset p : WatchPreviewSpec.ALL_PRESETS) {
            boolean selected = p.id == metrics.preset.id;
            TextView chip = makeHostPill(
                    act, hd, p.shortLabel, selected,
                    selected ? activeBg : 0xFF1D1D22,
                    selected ? accentColor : 0xCCebe0e2,
                    selected ? accentColor : 0x26FFFFFF);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(hdp(hd, 3), 0, hdp(hd, 3), 0);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (p.id == metrics.preset.id) return;
                    Settings.setWatchPreviewPreset(act, p.id);
                    act.recreate();
                }
            });
            presetRow.addView(chip);
        }

        hsv.addView(presetRow);
        root.addView(hsv);

        return new WrapResult(root, viewport, metrics);
    }

    private static TextView makeHostPill(Activity act, float hd, String label, boolean bold,
                                         int fillColor, int textColor, int strokeColor) {
        TextView tv = new TextView(act);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, hdp(hd, 11.5f));
        tv.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(hdp(hd, 11), hdp(hd, 7), hdp(hd, 11), hdp(hd, 7));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fillColor);
        bg.setCornerRadius(hdp(hd, 14));
        bg.setStroke(Math.max(1, hdp(hd, 1)), strokeColor);
        tv.setBackground(bg);
        return tv;
    }

    private static int hdp(float hostDensity, float dp) {
        return Math.max(1, Math.round(dp * hostDensity));
    }
}
