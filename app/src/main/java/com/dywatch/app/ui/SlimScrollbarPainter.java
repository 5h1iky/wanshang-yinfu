package com.dywatch.app.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * 2.5dp 极细自动淡隐滚动进度条（借鉴 LumiClass WatchSlimScrollbar，兼容 minSdk 21）。
 *
 * 解决全站 scrollbars="none" 后手表小屏用户看不出页面还能往下滚的问题：
 *  - 页面初始可滚时短闪 1.3s 提示可滚动；
 *  - 滚动时实时贴右侧边缘绘制极细圆角滑块，停止滚动后平滑淡隐；
 *  - 零额外 View 层级，直接画在容器 dispatchDraw 上，minSdk 21~36 表现完全一致。
 */
final class SlimScrollbarPainter {

    private static final long HOLD_MS = 800L;
    private static final long FADE_MS = 380L;
    private static final int MAX_ALPHA = 150;

    private final View mHost;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private long mLastActiveAt;
    private boolean mVisible;

    SlimScrollbarPainter(View host) {
        mHost = host;
        mPaint.setColor(0xFFEBE0E2);
        mPaint.setStyle(Paint.Style.FILL);
    }

    /** 滚动或页面刚打开时唤醒滚动条，之后自动淡隐。 */
    void awaken() {
        mLastActiveAt = SystemClock.uptimeMillis();
        mVisible = true;
        mHost.postInvalidateOnAnimation();
    }

    void draw(Canvas canvas, int width, int height, int scrollX, int scrollY,
              int range, int offset, int extent) {
        if (!mVisible || width <= 0 || height <= 0) return;
        if (range <= extent + 4 || extent <= 0) {
            mVisible = false;
            return;
        }

        long elapsed = SystemClock.uptimeMillis() - mLastActiveAt;
        int alpha;
        if (elapsed <= HOLD_MS) {
            alpha = MAX_ALPHA;
            mHost.postInvalidateDelayed(60);
        } else if (elapsed < HOLD_MS + FADE_MS) {
            float t = 1f - (elapsed - HOLD_MS) / (float) FADE_MS;
            alpha = Math.max(0, Math.round(MAX_ALPHA * t));
            mHost.postInvalidateOnAnimation();
        } else {
            mVisible = false;
            return;
        }

        float density = mHost.getResources().getDisplayMetrics().density;
        float barW = Math.max(2f, 2.5f * density);
        float marginEnd = 2f * density;
        float padV = 6f * density;
        float trackH = height - padV * 2f;
        if (trackH <= barW * 2f) return;

        float thumbH = Math.max(18f * density, trackH * (extent / (float) range));
        if (thumbH > trackH) thumbH = trackH;
        float maxOffset = Math.max(1, range - extent);
        float ratio = Math.max(0f, Math.min(1f, offset / maxOffset));
        float top = scrollY + padV + (trackH - thumbH) * ratio;
        float right = scrollX + width - marginEnd;
        float left = right - barW;

        mPaint.setAlpha(alpha);
        mRect.set(left, top, right, top + thumbH);
        canvas.drawRoundRect(mRect, barW / 2f, barW / 2f, mPaint);
    }
}
