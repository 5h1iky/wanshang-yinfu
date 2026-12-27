package com.dywatch.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.dywatch.app.R;

/**
 * 评论长按复制浮窗（参考哔哩终端 {@code CopyTextActivity} 设计）。
 *
 * 默认提供「复制全部」一键复制到剪贴板；展开「按范围选」后可用起止索引
 * 及 {@code <}/{@code >} 按钮（长按直达首尾）精准截取部分文字，适配小屏手表。
 */
public final class CopyTextDialog {

    private CopyTextDialog() {}

    public static void show(Context ctx, @Nullable String content) {
        final Activity act = unwrapActivity(ctx);
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        final String text = content == null ? "" : content;
        if (TextUtils.isEmpty(text)) {
            UiToast.show(act, "这条内容没有可复制的文字");
            return;
        }

        final View view = act.getLayoutInflater().inflate(R.layout.dialog_copy_text, null);
        final EditText etContent = view.findViewById(R.id.et_copy_content);
        final View rangePanel = view.findViewById(R.id.copy_range_panel);
        final TextView btnToggle = view.findViewById(R.id.btn_copy_toggle_range);
        final EditText etBegin = view.findViewById(R.id.et_copy_begin);
        final EditText etEnd = view.findViewById(R.id.et_copy_end);
        final TextView btnCopySelected = view.findViewById(R.id.btn_copy_selected);
        final TextView btnCopyAll = view.findViewById(R.id.btn_copy_all);
        final TextView btnClose = view.findViewById(R.id.btn_copy_close);

        final int maxLen = text.length();
        etContent.setText(text);
        etContent.setSelection(0, maxLen);
        etBegin.setText("0");
        etEnd.setText(String.valueOf(maxLen));

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(view);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        final boolean[] syncing = {false};
        final Runnable applySelection = new Runnable() {
            @Override
            public void run() {
                if (syncing[0]) return;
                int start = clampIndex(parseIndex(etBegin, 0), maxLen);
                int end = clampIndex(parseIndex(etEnd, maxLen), maxLen);
                if (start > end) {
                    int tmp = start;
                    start = end;
                    end = tmp;
                }
                syncing[0] = true;
                try {
                    etContent.setSelection(start, end);
                } catch (Exception ignored) {
                } finally {
                    syncing[0] = false;
                }
            }
        };

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { applySelection.run(); }
        };
        etBegin.addTextChangedListener(watcher);
        etEnd.addTextChangedListener(watcher);

        etContent.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus || syncing[0]) return;
                syncing[0] = true;
                try {
                    etBegin.setText(String.valueOf(clampIndex(etContent.getSelectionStart(), maxLen)));
                    etEnd.setText(String.valueOf(clampIndex(etContent.getSelectionEnd(), maxLen)));
                } finally {
                    syncing[0] = false;
                }
            }
        });

        wireStepper(view.findViewById(R.id.btn_begin_left), etBegin, -1, maxLen, 0);
        wireStepper(view.findViewById(R.id.btn_begin_right), etBegin, 1, maxLen, maxLen);
        wireStepper(view.findViewById(R.id.btn_end_left), etEnd, -1, maxLen, 0);
        wireStepper(view.findViewById(R.id.btn_end_right), etEnd, 1, maxLen, maxLen);

        PressScale.attach(btnToggle);
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = rangePanel.getVisibility() != View.VISIBLE;
                rangePanel.setVisibility(show ? View.VISIBLE : View.GONE);
                btnToggle.setText(show ? "收起选区" : "按范围选");
                if (show) {
                    applySelection.run();
                }
            }
        });

        PressScale.attach(btnCopySelected);
        btnCopySelected.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int start = clampIndex(parseIndex(etBegin, 0), maxLen);
                int end = clampIndex(parseIndex(etEnd, maxLen), maxLen);
                if (start > end) {
                    int tmp = start;
                    start = end;
                    end = tmp;
                }
                if (start == end) {
                    UiToast.show(act, "请先选择有效的字符范围");
                    return;
                }
                copyToClipboard(act, text.substring(start, end));
                UiToast.show(act, "已复制选中内容");
                dlg.dismiss();
            }
        });

        PressScale.attach(btnCopyAll);
        btnCopyAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard(act, text);
                UiToast.show(act, "已复制全部");
                dlg.dismiss();
            }
        });

        PressScale.attach(btnClose);
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        if (w != null) {
            int vw = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout((int) (vw * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static void wireStepper(View btn, final EditText target, final int delta,
                                    final int maxLen, final int longClickValue) {
        if (btn == null) return;
        PressScale.attach(btn);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int next = clampIndex(parseIndex(target, 0) + delta, maxLen);
                target.setText(String.valueOf(next));
            }
        });
        btn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                target.setText(String.valueOf(longClickValue));
                return true;
            }
        });
    }

    /** 写入系统剪贴板 */
    public static void copyToClipboard(Context ctx, String str) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("dywatch", str == null ? "" : str));
            }
        } catch (Throwable ignored) {}
    }

    private static int parseIndex(EditText et, int fallback) {
        try {
            String raw = et.getText() == null ? "" : et.getText().toString().trim();
            return raw.isEmpty() ? fallback : Integer.parseInt(raw);
        } catch (Exception e) {
            return fallback;
        }
    }

    static int clampIndex(int value, int maxLen) {
        if (value < 0) return 0;
        return Math.min(value, Math.max(0, maxLen));
    }

    @Nullable
    private static Activity unwrapActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }
}
