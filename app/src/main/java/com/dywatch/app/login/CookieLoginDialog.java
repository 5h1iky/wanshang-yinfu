package com.dywatch.app.login;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.sign.Signer;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 粘贴 Cookie 登录浮窗。
 *
 * 流程：
 * 1. 支持一键从系统剪贴板读取或手动粘贴；
 * 2. 由 {@link CookiePasteParser} 清洗并校验必需的 sessionid；
 * 3. 在后台线程经 {@link DouyinApi#fetchSelfIdentity()} 向服务端验真后才原子写入本机。
 *    全程不向日志输出任何 Cookie 原文、uid 或昵称。
 */
public final class CookieLoginDialog {

    private static final String TAG = "login";

    private CookieLoginDialog() {}

    public static void show(final Activity act, final Runnable onLoginSuccess) {
        if (act == null || act.isFinishing()) return;

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_cookie_login, null);
        final EditText et = content.findViewById(R.id.et_cookie_input);
        final TextView tvStatus = content.findViewById(R.id.tv_cookie_status);
        final TextView btnPaste = content.findViewById(R.id.btn_cookie_paste);
        final TextView btnClear = content.findViewById(R.id.btn_cookie_clear);
        final TextView btnCancel = content.findViewById(R.id.btn_cookie_cancel);
        final TextView btnVerify = content.findViewById(R.id.btn_cookie_verify);

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(Window.FEATURE_NO_TITLE);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        final AtomicBoolean dismissed = new AtomicBoolean(false);
        final AtomicBoolean verifying = new AtomicBoolean(false);
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                dismissed.set(true);
            }
        });

        PressScale.attach(btnPaste);
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String clip = readClipboard(act);
                if (clip.isEmpty()) {
                    showStatus(act, tvStatus, "剪贴板里没有可用文本", true);
                    return;
                }
                et.setText(clip);
                et.setSelection(et.getText().length());
                CookiePasteParser.ParseResult preview = CookiePasteParser.parse(clip);
                if (preview.ok) {
                    showStatus(act, tvStatus,
                            "已粘贴（识别到 " + preview.keyCount + " 个字段），点「验证并登录」继续", false);
                } else {
                    showStatus(act, tvStatus, preview.errorMessage, true);
                }
            }
        });

        PressScale.attach(btnClear);
        btnClear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (verifying.get()) return;
                et.setText("");
                tvStatus.setVisibility(View.GONE);
            }
        });

        PressScale.attach(btnCancel);
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });

        PressScale.attach(btnVerify);
        btnVerify.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (verifying.get()) return;
                String raw = et.getText() == null ? "" : et.getText().toString();
                final CookiePasteParser.ParseResult parsed = CookiePasteParser.parse(raw);
                if (!parsed.ok) {
                    showStatus(act, tvStatus, parsed.errorMessage, true);
                    return;
                }

                verifying.set(true);
                btnVerify.setEnabled(false);
                btnVerify.setAlpha(0.55f);
                btnVerify.setText("验证中…");
                showStatus(act, tvStatus, "正在向抖音验证会话（共 " + parsed.keyCount + " 个字段）…", false);

                new Thread(new Runnable() {
                    @Override public void run() {
                        final String finalErr = verifyCookieOnline(act, parsed.cookieHeader);
                        act.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                verifying.set(false);
                                if (dismissed.get() || act.isFinishing() || act.isDestroyed()) return;
                                btnVerify.setEnabled(true);
                                btnVerify.setAlpha(1f);
                                btnVerify.setText("验证并登录");
                                if (finalErr != null) {
                                    showStatus(act, tvStatus, finalErr, true);
                                    return;
                                }
                                LoginManager.applyPastedSession(act, parsed.cookieHeader);
                                AppLog.i(TAG, "Cookie 登录验证通过（字段数=" + parsed.keyCount + "）");
                                dlg.dismiss();
                                UiToast.show(act, "Cookie 登录成功");
                                if (onLoginSuccess != null) onLoginSuccess.run();
                            }
                        });
                    }
                }, "cookie-login-verify").start();
            }
        });

        dlg.show();
        if (w != null) {
            int screenW = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            w.setLayout((int) (screenW * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static void showStatus(Activity act, TextView tv, String msg, boolean error) {
        tv.setText(msg);
        tv.setTextColor(ContextCompat.getColor(act, error ? R.color.accent : R.color.text_secondary));
        tv.setVisibility(View.VISIBLE);
    }

    private static String readClipboard(Context ctx) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence cs = clip.getItemAt(0).coerceToText(ctx);
            return cs == null ? "" : cs.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 在后台线程调用 profile/self 在线验真 Cookie；返回 null 表示通过，否则返回友好错误文案 */
    static String verifyCookieOnline(Context ctx, String cookieHeader) {
        try {
            DouyinApi api = new DouyinApi(new Signer(Arrays.asList(
                    readAsset(ctx, "sign/utils.js"),
                    readAsset(ctx, "sign/sm3.js"),
                    readAsset(ctx, "sign/vm_decode.js"))));
            api.setSessionCookie(cookieHeader);
            api.ensureTtwid();
            DouyinApi.SelfIdentity id = api.fetchSelfIdentity();
            if (id == null || id.uid.isEmpty()) {
                return "会话无效或已过期，请重新复制最新 Cookie";
            }
            return null;
        } catch (Exception e) {
            AppLog.i(TAG, "Cookie 在线验证失败: " + e.getClass().getSimpleName());
            return DouyinApi.friendlyMessage(e);
        }
    }

    private static String readAsset(Context ctx, String path) throws IOException {
        try (InputStream in = ctx.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
