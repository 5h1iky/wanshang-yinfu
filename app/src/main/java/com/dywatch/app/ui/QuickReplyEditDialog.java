package com.dywatch.app.ui;

// 快捷回复 4 槽位编辑弹窗：逐行唤起单行输入弹窗修改，留空即隐藏对应按钮，支持一键恢复默认。

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;

import com.dywatch.app.R;

public final class QuickReplyEditDialog {

    /** 面板关闭时回调（调用方刷新设置页那一行的摘要） */
    public interface OnChanged {
        void onChanged();
    }

    private static final int[] ROW_IDS = {R.id.qre1, R.id.qre2, R.id.qre3, R.id.qre4};

    private QuickReplyEditDialog() {}

    public static void show(final Activity act, final OnChanged cb) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_quickreply, null);
        final TextView[] rows = new TextView[ROW_IDS.length];
        for (int i = 0; i < ROW_IDS.length; i++) {
            rows[i] = content.findViewById(ROW_IDS[i]);
        }

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(Window.FEATURE_NO_TITLE);
        }

        // 每行的显示与点击都在这里接：改完立刻回填这一行（不必关面板重开）
        final Runnable render = new Runnable() {
            @Override public void run() {
                String[] texts = Settings.quickReplyTexts(act);
                for (int i = 0; i < rows.length; i++) {
                    String t = texts[i];
                    rows[i].setText((i + 1) + ". "
                            + (QuickReplyTexts.isEmpty(t) ? "（留空 · 该按钮隐藏）" : t));
                }
            }
        };
        render.run();

        for (int i = 0; i < rows.length; i++) {
            final int slot = i + 1;
            rows[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String[] cur = Settings.quickReplyTexts(act);
                    DyInputDialog.show(act, "第 " + slot + " 个快捷回复", cur[slot - 1],
                            QuickReplyTexts.MAX_LEN, null, new DyInputDialog.OnText() {
                                @Override public void onText(String text) {
                                    Settings.setQuickReplyText(act, slot, text);
                                    com.dywatch.app.util.AppLog.i("settings", "快捷回复 #" + slot
                                            + " 已更新 len=" + text.length());
                                    render.run();
                                    if (cb != null) cb.onChanged();
                                }
                            });
                }
            });
        }

        content.findViewById(R.id.qre_reset).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Settings.resetQuickReplyTexts(act);
                render.run();
                if (cb != null) cb.onChanged();
                android.widget.Toast.makeText(act, "已恢复默认文案",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        content.findViewById(R.id.qre_done).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                if (cb != null) cb.onChanged();
            }
        });

        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        Window win = dlg.getWindow();
        if (win != null) {
            int screenW = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            int width = (int) (screenW * 0.92f);

            // 按当前可用显示区高度限制弹窗最大高度（90%），小屏或大字号下由内层 ScrollView 滚动
            android.graphics.Rect usable = new android.graphics.Rect();
            win.getDecorView().getWindowVisibleDisplayFrame(usable);
            int available = usable.height();
            if (available <= 0) {
                available = act instanceof UiActivity
                        ? ((UiActivity) act).getViewportHeightPx()
                        : act.getResources().getDisplayMetrics().heightPixels;
            }
            if (act instanceof UiActivity && ((UiActivity) act).isWatchPreviewActive()) {
                available = Math.min(available, ((UiActivity) act).getViewportHeightPx());
            }
            int maxHeight = Math.max(1, (int) (available * 0.90f));

            content.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int desired = content.getMeasuredHeight();
            int height = desired > 0 ? Math.min(desired, maxHeight) : maxHeight;
            win.setLayout(width, height);
        }
    }
}
