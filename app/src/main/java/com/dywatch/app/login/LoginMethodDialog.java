package com.dywatch.app.login;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.Rows;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiScale;
import com.dywatch.app.ui.WatchPreviewSpec;

/**
 * 可扩展登录方式选择浮窗。
 *
 * 所有登录入口统一调用 {@link #show(Activity, Runnable)}，后续新增其他登录方式
 * （例如原生扫码登录）只需在此注册新条目即可在全站入口同步生效。
 */
public final class LoginMethodDialog {

    private static final class Option {
        final String title;
        final String subtitle;
        final boolean accentTag;
        final String badge;
        final Action action;

        Option(String title, String subtitle, boolean accentTag, String badge, Action action) {
            this.title = title;
            this.subtitle = subtitle;
            this.accentTag = accentTag;
            this.badge = badge;
            this.action = action;
        }
    }

    private interface Action {
        void run(Activity act, Runnable onLoginSuccess);
    }

    private static final Option[] WATCH_OPTIONS = {
            new Option(
                    "网页扫码登录",
                    "手机抖音扫一扫 · 自动放大二维码适配手表",
                    true,
                    "默认",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            act.startActivity(new Intent(act, LoginActivity.class));
                        }
                    }),
            new Option(
                    "手机同步登录",
                    "手机装「腕上音符」扫码或输配对码一键同步",
                    true,
                    "推荐",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            LanCookieLoginDialog.show(act, onLoginSuccess);
                        }
                    }),
            new Option(
                    "粘贴 Cookie 登录",
                    "本机直接粘贴导入 · 无需网页内核",
                    false,
                    "备用",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            CookieLoginDialog.show(act, onLoginSuccess);
                        }
                    }),
    };

    private static final Option[] PHONE_OPTIONS = {
            new Option(
                    "网页登录抖音",
                    "手机大屏直接登录 · 支持验证码 / 密码 / 扫码",
                    true,
                    "默认",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            act.startActivity(new Intent(act, LoginActivity.class));
                        }
                    }),
            new Option(
                    "同步登录到手表",
                    "手机先登录，再扫码或输配对码一键传给手表",
                    true,
                    "配对",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            act.startActivity(new Intent(act, SyncToWatchActivity.class));
                        }
                    }),
            new Option(
                    "接收其他设备同步",
                    "本机显示二维码与配对码，接收局域网同步",
                    false,
                    "接收",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            LanCookieLoginDialog.show(act, onLoginSuccess);
                        }
                    }),
            new Option(
                    "粘贴 Cookie 登录",
                    "本机直接粘贴导入 · 无需网页内核",
                    false,
                    "备用",
                    new Action() {
                        @Override public void run(Activity act, Runnable onLoginSuccess) {
                            CookieLoginDialog.show(act, onLoginSuccess);
                        }
                    }),
    };

    private LoginMethodDialog() {}

    public static void show(final Activity act) {
        show(act, null);
    }

    public static void show(final Activity act, final Runnable onLoginSuccess) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_login_methods, null);
        final LinearLayout list = content.findViewById(R.id.login_picker_list);
        final TextView cancel = content.findViewById(R.id.login_picker_cancel);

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

        boolean phoneFull = UiScale.isPhoneHost(act)
                && Settings.watchPreviewPreset(act) == WatchPreviewSpec.PRESET_OFF;
        Option[] options = phoneFull ? PHONE_OPTIONS : WATCH_OPTIONS;
        for (int i = 0; i < options.length; i++) {
            final Option opt = options[i];
            View card = buildOptionCard(act, opt);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Rows.dp(act, 7);
            card.setLayoutParams(lp);
            PressScale.attach(card);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    opt.action.run(act, onLoginSuccess);
                }
            });
            list.addView(card);
        }

        PressScale.attach(cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });

        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        if (w != null) {
            int screenW = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout((int) (screenW * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static View buildOptionCard(Activity act, Option opt) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_settings_row);
        box.setClickable(true);
        box.setFocusable(true);
        int padH = Rows.dp(act, 12);
        int padV = Rows.dp(act, 10);
        box.setPadding(padH, padV, padH, padV);

        LinearLayout titleRow = new LinearLayout(act);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(act);
        tvTitle.setText(opt.title);
        tvTitle.setTextColor(ContextCompat.getColor(act, R.color.text_primary));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_body));
        tvTitle.setTypeface(null, Typeface.BOLD);
        titleRow.addView(tvTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (opt.badge != null && !opt.badge.isEmpty()) {
            TextView tvBadge = new TextView(act);
            tvBadge.setText(opt.badge);
            tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            tvBadge.setTextColor(ContextCompat.getColor(act,
                    opt.accentTag ? R.color.accent : R.color.text_muted));
            tvBadge.setBackgroundResource(opt.accentTag
                    ? R.drawable.bg_player_accent_pill : R.drawable.bg_tab_pill);
            int bh = Rows.dp(act, 7);
            int bv = Rows.dp(act, 2);
            tvBadge.setPadding(bh, bv, bh, bv);
            titleRow.addView(tvBadge);
        }
        box.addView(titleRow);

        TextView tvSub = new TextView(act);
        tvSub.setText(opt.subtitle);
        tvSub.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Rows.dp(act, 3);
        box.addView(tvSub, subLp);
        return box;
    }
}
