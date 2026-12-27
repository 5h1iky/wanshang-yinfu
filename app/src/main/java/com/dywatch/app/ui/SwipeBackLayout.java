package com.dywatch.app.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.SeekBar;

import androidx.annotation.NonNull;

/**
 * 无物理返回键手表专用二级页右滑跟手返回容器（借鉴 LumiClass GestureSubScreenContainer）。
 *
 * 交互约束：
 *  1. 仅在「向右横滑明显大于纵滑」且触点下方子控件无法向左滚动时接管，不抢列表纵滚与横滚胶囊条；
 *  2. 拖动期间页面跟手右移并轻微降透明；超过阈值或快速右甩则平滑退场并回调 onSwipeBack；
 *  3. 支持按设置实时关闭，不影响主屏与播放页。
 */
public class SwipeBackLayout extends FrameLayout {

    public interface OnSwipeBackListener {
        void onSwipeBack();
    }

    private final int mTouchSlop;
    private final int mMinFlingVelocity;
    private boolean mSwipeEnabled = true;
    private boolean mDragging;
    private boolean mDismissing;
    private boolean mMultiTouchBlocked;
    private int mActivePointerId = MotionEvent.INVALID_POINTER_ID;
    private float mDownX, mDownY;
    private VelocityTracker mVelocity;
    private OnSwipeBackListener mListener;

    public SwipeBackLayout(@NonNull Context context) {
        super(context);
        ViewConfiguration vc = ViewConfiguration.get(context);
        mTouchSlop = vc.getScaledTouchSlop();
        mMinFlingVelocity = vc.getScaledMinimumFlingVelocity() * 4;
    }

    public void setSwipeEnabled(boolean enabled) {
        mSwipeEnabled = enabled;
        if (!enabled && mDragging) {
            mDragging = false;
            resetPosition();
        }
    }

    public void setOnSwipeBackListener(OnSwipeBackListener listener) {
        mListener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!mSwipeEnabled || mDismissing || getChildCount() == 0) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN || ev.getPointerCount() > 1) {
            mMultiTouchBlocked = true;
            mDragging = false;
            mActivePointerId = MotionEvent.INVALID_POINTER_ID;
            recycleVelocity();
            return false;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                mMultiTouchBlocked = false;
                mActivePointerId = ev.getPointerId(0);
                mDownX = ev.getX(0);
                mDownY = ev.getY(0);
                mDragging = false;
                recycleVelocity();
                mVelocity = VelocityTracker.obtain();
                mVelocity.addMovement(ev);
                break;
            case MotionEvent.ACTION_MOVE: {
                if (mMultiTouchBlocked || mActivePointerId == MotionEvent.INVALID_POINTER_ID) {
                    return false;
                }
                int idx = ev.findPointerIndex(mActivePointerId);
                if (idx < 0) return false;
                if (mVelocity != null) mVelocity.addMovement(ev);
                float x = ev.getX(idx);
                float y = ev.getY(idx);
                float dx = x - mDownX;
                float dy = y - mDownY;
                if (dx > mTouchSlop && dx > Math.abs(dy) * 1.45f) {
                    if (!canChildScrollRightSwipeConflict(this, (int) x, (int) y)) {
                        mDragging = true;
                        mDownX = x;
                        return true;
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mDragging = false;
                mMultiTouchBlocked = false;
                mActivePointerId = MotionEvent.INVALID_POINTER_ID;
                recycleVelocity();
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!mSwipeEnabled || mDismissing || !mDragging) return super.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN || ev.getPointerCount() > 1) {
            mDragging = false;
            mMultiTouchBlocked = true;
            mActivePointerId = MotionEvent.INVALID_POINTER_ID;
            recycleVelocity();
            View child = getChildAt(0);
            if (child != null) animateBack(child);
            return true;
        }
        if (mVelocity != null) mVelocity.addMovement(ev);
        View child = getChildAt(0);
        if (child == null) return false;
        int idx = mActivePointerId == MotionEvent.INVALID_POINTER_ID
                ? 0 : ev.findPointerIndex(mActivePointerId);
        if (idx < 0) idx = 0;

        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                float dx = Math.max(0f, ev.getX(idx) - mDownX);
                applyOffset(child, dx);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dx = Math.max(0f, ev.getX(idx) - mDownX);
                float vx = 0f;
                if (mVelocity != null) {
                    mVelocity.computeCurrentVelocity(1000);
                    vx = mVelocity.getXVelocity();
                }
                recycleVelocity();
                mDragging = false;
                mActivePointerId = MotionEvent.INVALID_POINTER_ID;

                float density = getResources().getDisplayMetrics().density;
                float threshold = Math.max(54f * density, getWidth() * 0.24f);
                boolean shouldFinish = action == MotionEvent.ACTION_UP
                        && (dx >= threshold || (dx > 28f * density && vx >= mMinFlingVelocity));
                if (shouldFinish) {
                    animateDismiss(child);
                } else {
                    animateBack(child);
                }
                return true;
            }
            default:
                return true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        recycleVelocity();
        super.onDetachedFromWindow();
    }

    private void applyOffset(View child, float dx) {
        child.setTranslationX(dx);
        float w = Math.max(1f, getWidth());
        float progress = Math.min(0.42f, dx / (w * 1.2f));
        child.setAlpha(1f - progress);
    }

    private void animateDismiss(final View child) {
        mDismissing = true;
        float targetX = Math.max(getWidth(), 320);
        child.animate()
                .translationX(targetX)
                .alpha(0.35f)
                .setDuration(140)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (mListener != null) mListener.onSwipeBack();
                    }
                })
                .start();
    }

    private void animateBack(View child) {
        child.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(150)
                .start();
    }

    private void resetPosition() {
        View child = getChildAt(0);
        if (child != null) {
            child.animate().cancel();
            child.setTranslationX(0f);
            child.setAlpha(1f);
        }
    }

    private void recycleVelocity() {
        if (mVelocity != null) {
            mVelocity.recycle();
            mVelocity = null;
        }
    }

    /** 检查触点下是否有横向可滚子视图（SeekBar / HorizontalScrollView 等），避免抢手势。 */
    private static boolean canChildScrollRightSwipeConflict(View v, int x, int y) {
        if (v instanceof SeekBar) return true;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int sx = v.getScrollX();
            int sy = v.getScrollY();
            for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                View child = vg.getChildAt(i);
                if (child.getVisibility() != VISIBLE) continue;
                int cx = x + sx;
                int cy = y + sy;
                if (cx >= child.getLeft() && cx < child.getRight()
                        && cy >= child.getTop() && cy < child.getBottom()) {
                    if (canChildScrollRightSwipeConflict(child, cx - child.getLeft(), cy - child.getTop())) {
                        return true;
                    }
                }
            }
        }
        return v.canScrollHorizontally(-1);
    }
}
