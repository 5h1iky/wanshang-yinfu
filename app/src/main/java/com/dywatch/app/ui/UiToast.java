package com.dywatch.app.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;

/**
 * 应用内单实例轻提示胶囊（借鉴 LumiClass ToastOverlayBanner）。
 *
 * 解决系统 Toast 在手表上的三个老痛点：
 *  1. 连续点开关时会排队弹十几秒 → 这里新提示立刻覆盖旧提示，不排队；
 *  2. 圆屏下巴或预览框里系统 Toast 位置飘逸/被裁切 → 挂在当前视口容器底部居中，自动避让；
 *  3. 不同 ROM 浅灰底突兀 → 统一深色胶囊 + 细描边，和全站风格一致。
 */
public final class UiToast {

    private static final int TAG_ID = R.id.tag_ui_toast_holder;
    private static final long DISPLAY_MS = 1700L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UiToast() {}

    public static void show(Context ctx, CharSequence text) {
        if (ctx == null || text == null || text.length() == 0) return;
        if (ctx instanceof UiActivity) {
            final UiActivity act = (UiActivity) ctx;
            if (act.isFinishing() || act.isDestroyed()) return;
            if (Looper.myLooper() != Looper.getMainLooper()) {
                MAIN.post(new Runnable() {
                    @Override public void run() { showInUiActivity(act, text); }
                });
            } else {
                showInUiActivity(act, text);
            }
            return;
        }
        if (ctx instanceof Activity && (((Activity) ctx).isFinishing())) return;
        Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show();
    }

    private static void showInUiActivity(UiActivity act, CharSequence text) {
        if (act.isFinishing() || act.isDestroyed()) return;
        ViewGroup host = act.getOverlayHost();
        if (host == null) {
            Toast.makeText(act, text, Toast.LENGTH_SHORT).show();
            return;
        }

        Holder holder = (Holder) host.getTag(TAG_ID);
        if (holder == null || holder.view.getParent() != host) {
            TextView tv = createView(act);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            int marginH = Rows.dp(act, 14);
            int marginBottom = Rows.dp(act, Settings.isRound(act) || act.isWatchPreviewRound() ? 22 : 14);
            lp.setMargins(marginH, 0, marginH, marginBottom);
            tv.setLayoutParams(lp);
            tv.setVisibility(View.GONE);
            host.addView(tv);
            holder = new Holder(tv);
            host.setTag(TAG_ID, holder);
        }

        final Holder h = holder;
        h.view.removeCallbacks(h.hideTask);
        h.view.animate().cancel();
        h.view.setText(text);
        h.view.bringToFront();
        if (h.view.getVisibility() != View.VISIBLE) {
            h.view.setAlpha(0f);
            h.view.setVisibility(View.VISIBLE);
        }
        h.view.animate().alpha(1f).setDuration(130).start();
        h.view.postDelayed(h.hideTask, DISPLAY_MS);
    }

    private static TextView createView(Context ctx) {
        TextView tv = new TextView(ctx);
        tv.setClickable(false);
        tv.setFocusable(false);
        tv.setMaxLines(2);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.getResources().getDimension(R.dimen.t_caption));
        int ph = Rows.dp(ctx, 12);
        int pv = Rows.dp(ctx, 6);
        tv.setPadding(ph, pv, ph, pv);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE1F1F22);
        bg.setCornerRadius(Rows.dp(ctx, 14));
        bg.setStroke(Math.max(1, Rows.dp(ctx, 1)), 0x44EBE0E2);
        tv.setBackground(bg);
        tv.setElevation(Rows.dp(ctx, 8));
        return tv;
    }

    private static final class Holder {
        final TextView view;
        final Runnable hideTask;

        Holder(final TextView view) {
            this.view = view;
            this.hideTask = new Runnable() {
                @Override public void run() {
                    view.animate()
                            .alpha(0f)
                            .setDuration(180)
                            .withEndAction(new Runnable() {
                                @Override public void run() {
                                    view.setVisibility(View.GONE);
                                }
                            })
                            .start();
                }
            };
        }
    }
}
