package com.dywatch.app.ui;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 列表滚动联动副栏折叠控制器。
 *
 * 用于「刷视频选片 / 我的 / 通知 / 作者主页」等带二级 Tab 或信息栏的页面：
 * 向下浏览列表时平滑折叠副栏以释放 ~40–50dp 手表可视面积，轻回拉或回顶时立刻平滑展开。
 */
public final class CollapsibleSubHeader {

    private final View mSubHeader;
    private final int mDownThresholdPx;
    private final int mUpThresholdPx;
    private int mFullHeight;
    private int mAccumDy;
    private boolean mCollapsed;
    private ValueAnimator mAnim;

    private CollapsibleSubHeader(View subHeader) {
        mSubHeader = subHeader;
        mDownThresholdPx = Rows.dp(subHeader.getContext(), 28);
        mUpThresholdPx = Rows.dp(subHeader.getContext(), 14);
    }

    public static CollapsibleSubHeader attach(final RecyclerView rv, final View subHeader) {
        if (rv == null || subHeader == null) return null;
        final CollapsibleSubHeader ctrl = new CollapsibleSubHeader(subHeader);
        subHeader.post(new Runnable() {
            @Override public void run() {
                if (subHeader.getHeight() > 0) {
                    ctrl.mFullHeight = subHeader.getHeight();
                }
            }
        });
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                ctrl.onScrolled(recyclerView, dy);
            }
        });
        return ctrl;
    }

    public void expand() {
        if (mCollapsed) {
            mAccumDy = 0;
            animateTo(false);
        }
    }

    private void onScrolled(RecyclerView rv, int dy) {
        if (dy == 0) return;
        if (!mCollapsed && mSubHeader.getVisibility() == View.VISIBLE && mSubHeader.getHeight() > 0) {
            mFullHeight = mSubHeader.getHeight();
        }
        if (mFullHeight <= 0) return;

        if (!rv.canScrollVertically(-1)) {
            mAccumDy = 0;
            if (mCollapsed) animateTo(false);
            return;
        }
        if ((dy > 0 && mAccumDy < 0) || (dy < 0 && mAccumDy > 0)) {
            mAccumDy = 0;
        }
        mAccumDy += dy;
        if (!mCollapsed && mAccumDy >= mDownThresholdPx) {
            mAccumDy = 0;
            animateTo(true);
        } else if (mCollapsed && mAccumDy <= -mUpThresholdPx) {
            mAccumDy = 0;
            animateTo(false);
        }
    }

    private void animateTo(final boolean collapse) {
        mCollapsed = collapse;
        if (mAnim != null) {
            mAnim.cancel();
            mAnim = null;
        }
        if (collapse && mSubHeader.getVisibility() == View.VISIBLE && mSubHeader.getHeight() > 0) {
            mFullHeight = mSubHeader.getHeight();
        }
        final int startH = mSubHeader.getVisibility() == View.GONE ? 0 : mSubHeader.getHeight();
        final int endH = collapse ? 0 : mFullHeight;
        if (!Settings.animationsEnabled(mSubHeader.getContext())) {
            if (collapse) {
                applyHeight(0, 0f);
                mSubHeader.setVisibility(View.GONE);
            } else {
                mSubHeader.setVisibility(View.VISIBLE);
                applyHeight(ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            }
            return;
        }
        if (!collapse) mSubHeader.setVisibility(View.VISIBLE);
        mAnim = ValueAnimator.ofInt(startH, endH);
        mAnim.setDuration(collapse ? 150L : 170L);
        mAnim.setInterpolator(new DecelerateInterpolator());
        mAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                int h = (Integer) animation.getAnimatedValue();
                float alpha = mFullHeight > 0 ? Math.max(0f, Math.min(1f, (float) h / mFullHeight)) : 1f;
                applyHeight(h, alpha);
                if (collapse && h == 0) {
                    mSubHeader.setVisibility(View.GONE);
                }
            }
        });
        mAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (!mCollapsed && mSubHeader.getVisibility() == View.VISIBLE) {
                    // 展开完成后恢复 WRAP_CONTENT，避免后续异步显现的子栏（如作者页合集 Tab）被永久裁切
                    applyHeight(ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                }
            }
        });
        mAnim.start();
    }

    private void applyHeight(int heightPx, float alpha) {
        ViewGroup.LayoutParams lp = mSubHeader.getLayoutParams();
        if (lp != null) {
            lp.height = heightPx;
            mSubHeader.setLayoutParams(lp);
        }
        mSubHeader.setAlpha(alpha);
    }
}
