package com.dywatch.app.ui;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;

/**
 * 手表端轻量按压微缩反馈（1.0 → 0.96 → 1.0）。
 *
 * 仅做视觉缩放，不消费触摸事件，与现有 OnClickListener 完全兼容；遵循「界面动画」设置开关。
 */
public final class PressScale {

    private PressScale() {}

    @SuppressLint("ClickableViewAccessibility")
    public static void attach(final View view) {
        if (view == null) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (!Settings.animationsEnabled(v.getContext())) return false;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    v.animate().cancel();
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                }
                return false;
            }
        });
    }
}
