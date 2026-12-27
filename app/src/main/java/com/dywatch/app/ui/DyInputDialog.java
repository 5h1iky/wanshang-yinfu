package com.dywatch.app.ui;

// 深色自绘单行输入弹窗，用于自定义快捷回复文案等短文本输入场景。

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import com.dywatch.app.R;

public final class DyInputDialog {

    /** 结果回调（只在点「保存」时触发；空串是合法结果 = 该槽位留空） */
    public interface OnText {
        void onText(String text);
    }

    private DyInputDialog() {}

    /**
     * @param title    标题（如"第 1 个快捷回复"）
     * @param initial  初始文本
     * @param maxLen   最大长度（超出直接截断，避免手表上撑破细条）
     * @param hint     输入框 hint / 说明（可为空）
     */
    public static void show(final Activity act, String title, String initial, final int maxLen,
                            String hint, final OnText cb) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_input, null);
        final TextView tvTitle = content.findViewById(R.id.input_title);
        final EditText et = content.findViewById(R.id.input_et);
        final TextView tvHint = content.findViewById(R.id.input_hint);
        final TextView btnOk = content.findViewById(R.id.input_ok);
        final TextView btnCancel = content.findViewById(R.id.input_cancel);

        tvTitle.setText(title);
        if (hint == null || hint.isEmpty()) {
            tvHint.setVisibility(View.GONE);
        } else {
            tvHint.setText(hint);
        }
        et.setHint("留空 = 不显示这个按钮");
        if (initial != null) {
            et.setText(initial);
            et.setSelection(et.getText().length());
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
            // 仅使用 ADJUST_RESIZE，避免收回全屏输入法后自动重新弹出遮挡按钮
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        btnOk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String text = et.getText() == null ? "" : et.getText().toString();
                dlg.dismiss();
                if (cb != null) cb.onText(QuickReplyTexts.sanitize(text));
            }
        });
        // 兼容手表全屏输入法：IME_ACTION_DONE 与弹窗「保存」按钮均触发保存回调
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                // 只认真正表示"完成"的动作（别的回调——例如 IME 自己的杂项事件——一律忽略）
                boolean done = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO
                        || (e != null && e.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                            && e.getAction() == android.view.KeyEvent.ACTION_UP);
                if (done) {
                    btnOk.performClick();   // 手表上 IME 的动作键比点按钮好按
                    return true;
                }
                return false;
            }
        });

        final Runnable showImeTask = new Runnable() {
            @Override public void run() {
                if (!dlg.isShowing() || act.isFinishing() || act.isDestroyed()) return;
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) act.getSystemService(
                                android.content.Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(et, 0);
            }
        };
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                et.removeCallbacks(showImeTask);
            }
        });

        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        Window win = dlg.getWindow();
        if (win != null) {
            int screenW = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            win.setLayout((int) (screenW * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        et.requestFocus();
        et.postDelayed(showImeTask, 300);
    }
}
