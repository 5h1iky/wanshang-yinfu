package com.dywatch.app.ui;

// 手表小屏专用无焦点单行跑马灯文本视图。
// 滚动帧通过 canvas.drawText 直接绘制完整文本以避免系统 Layout 省略号截断，静止帧复用 super.onDraw。

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import androidx.appcompat.widget.AppCompatTextView;

public class MarqueeTextView extends AppCompatTextView implements Runnable {

    private static final int START_DELAY = 1200;   // 开头停顿
    private static final int END_DELAY = 1000;     // 末尾停顿（末段静止可读）
    private static final int STEP_DELAY = 40;      // 每步间隔
    private static final float STEP_DP = 1.2f;     // 每步滚动距离

    private float mStepPx;
    private float mOffset;
    private boolean mNeedScroll;
    private boolean mRunning;
    /** 位移终点：末尾字符右端贴视口右缘 */
    private float mLimit;
    /** 供验证用：末尾文字是否已停在视口内（日志取证） */
    private boolean mTailShown;
    /** 复用矩形：可见性判断每帧都要用，别每帧 new */
    private final android.graphics.Rect mVisibleRect = new android.graphics.Rect();
    /** 已离开视口（用于"只记一次状态变化"的日志取证） */
    private boolean mOffscreen;
    private final Runnable mResetTask = new Runnable() {
        @Override
        public void run() {
            if (!mRunning) return;
            mOffset = 0f;
            mTailShown = false;
            invalidate();
            removeCallbacks(MarqueeTextView.this);
            MarqueeTextView.this.postDelayed(MarqueeTextView.this, START_DELAY);
        }
    };

    /** 视图移出可见区域时的低频检测间隔（2Hz），避免离屏页持续高频重绘耗电 */
    private static final int OFFSCREEN_CHECK_DELAY = 500;

    public MarqueeTextView(Context c) {
        super(c);
        init(c);
    }

    public MarqueeTextView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init(c);
    }

    public MarqueeTextView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        init(c);
    }

    private void init(Context c) {
        mStepPx = STEP_DP * c.getResources().getDisplayMetrics().density;
        setSingleLine(true);
        // ⚠️ 不设任何 ellipsize：设了（尤其 MARQUEE）Layout 会截断文本，滚动画不出后半段
        setHorizontallyScrolling(false);
    }

    private float textWidth() {
        return getPaint().measureText(getText() == null ? "" : getText().toString());
    }

    private int availWidth() {
        return getMeasuredWidth() - getPaddingLeft() - getPaddingRight();
    }

    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        recalc();
    }

    /** 重算"要不要滚 / 滚多远"。文本、字号、宽度任一变化都来一遍。 */
    private void recalc() {
        float textW = textWidth();
        int avail = availWidth();
        mNeedScroll = textW > avail && avail > 0;
        mLimit = mNeedScroll ? (textW - avail) : 0;
        mOffset = 0f;
        mTailShown = false;
    }

    @Override
    protected void onTextChanged(CharSequence text, int start, int lengthBefore, int lengthAfter) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter);
        removeCallbacks(this);
        removeCallbacks(mResetTask);
        recalc();
        if (mNeedScroll && isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
            mRunning = true;
            postDelayed(this, START_DELAY);
        } else if (!mNeedScroll) {
            mRunning = false;
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw) {
            recalc();
            removeCallbacks(this);
            removeCallbacks(mResetTask);
            if (mNeedScroll && getWindowVisibility() == VISIBLE) {
                mRunning = true;
                postDelayed(this, START_DELAY);
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        start();
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        // 页面不可见就别滚了（刷视频页切走时省电）
        if (visibility == VISIBLE) start();
        else stop();
    }

    private void start() {
        if (mRunning) return;
        mRunning = true;
        mOffset = 0f;
        removeCallbacks(this);
        removeCallbacks(mResetTask);
        postDelayed(this, START_DELAY);
    }

    private void stop() {
        mRunning = false;
        removeCallbacks(this);
        removeCallbacks(mResetTask);
        mOffset = 0f;
        mTailShown = false;
        invalidate();
    }

    @Override
    public void run() {
        if (!mRunning) return;
        if (!mNeedScroll) {
            mRunning = false;   // 文本没超宽：不再自我调度，避免空转耗电
            return;
        }
        // 离屏页暂停高频绘制，滑回视口后自动恢复
        if (!isVisibleInViewport()) {
            if (!mOffscreen) {
                mOffscreen = true;
                com.dywatch.app.util.AppLog.i("marquee", "离开视口，暂停滚动");
            }
            removeCallbacks(this);
            postDelayed(this, OFFSCREEN_CHECK_DELAY);
            return;
        }
        if (mOffscreen) {
            mOffscreen = false;
            com.dywatch.app.util.AppLog.i("marquee", "回到视口，恢复滚动");
        }
        mOffset += mStepPx;
        if (mOffset >= mLimit) {
            // 滚到终点：末段完整贴视口右缘静止 → 停顿可读 → 弹回开头循环
            mOffset = mLimit;
            mTailShown = true;
            com.dywatch.app.util.AppLog.i("marquee", "末尾文字已停视口 offset="
                    + (int) mOffset + "/" + (int) mLimit
                    + " textW=" + (int) textWidth() + " avail=" + availWidth());
            invalidate();
            removeCallbacks(this);
            removeCallbacks(mResetTask);
            postDelayed(mResetTask, END_DELAY);
            return;
        }
        invalidate();
        postDelayed(this, STEP_DELAY);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        CharSequence text = getText();
        // 静止帧走父类绘制（行为与普通 TextView 一致）
        if (!mRunning || !mNeedScroll || mOffset == 0f || text == null || text.length() == 0) {
            super.onDraw(canvas);
            return;
        }
        // 滚动帧：自己 drawText，绕开 Layout 的 ellipsize 截断（三修核心）
        canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        float x = getPaddingLeft() - mOffset;
        float baseline = getBaseline();
        canvas.drawText(text, 0, text.length(), x, baseline, getPaint());
        canvas.restore();
    }

    /** 验证用：末尾文字是否已停在视口内（日志取证） */
    public boolean isTailShown() {
        return mTailShown;
    }

    /**
     * 这个 View 当前是否真的落在视口里（把祖先的滚动与裁剪都算进去）。
     * 拿不到 attach 信息 / 尺寸为 0 时按"不显示"处理——那种情况下滚动本来也没意义。
     */
    private boolean isVisibleInViewport() {
        if (getWidth() <= 0 || getHeight() <= 0) return false;
        if (!isShown()) return false;
        return getLocalVisibleRect(mVisibleRect);
    }
}
