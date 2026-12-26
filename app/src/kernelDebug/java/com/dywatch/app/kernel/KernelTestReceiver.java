package com.dywatch.app.kernel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import com.dywatch.app.BuildConfig;
import com.dywatch.app.util.AppLog;

/**
 * kernel 变体本地调试广播入口（仅编译进 kernelDebug 与 kernelDevdiag，不包含在 kernelRelease 中）。
 *
 * 需配合 signature 级自定义权限 {@code com.dywatch.app.permission.KERNEL_TEST} 使用：
 * {@code adb shell am broadcast -a com.dywatch.app.KERNEL_TEST --es kind like --es id <awemeId> --ez want true}
 */
public class KernelTestReceiver extends BroadcastReceiver {

    private static final String PERM = "com.dywatch.app.permission.KERNEL_TEST";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;

        if (!BuildConfig.DEBUG) {
            AppLog.i("kernel", "非调试构建已忽略测试广播");
            return;
        }
        if (!isTrustedCaller(context)) {
            AppLog.i("kernel", "调试广播调用方权限不足，已拒绝");
            return;
        }

        String kind = intent.getStringExtra("kind");
        String id = intent.getStringExtra("id");
        String name = intent.getStringExtra("name");
        String text = intent.getStringExtra("text");
        boolean want = intent.getBooleanExtra("want", true);
        if (kind == null) {
            AppLog.i("kernel", "调试广播缺少参数 kind");
            return;
        }
        if (kind.startsWith("chat")) {
            GeckoKernel.chat(context, kind, name == null ? "" : name, text == null ? "" : text);
            return;
        }
        if (id == null) {
            AppLog.i("kernel", "调试广播缺少参数 id");
            return;
        }
        AppLog.i("kernel", "调试广播触发 " + kind + " aweme=" + id + " want=" + want);
        String reqId = KernelSeam.action(context, kind, id, want, new KernelSeam.Callback() {
            @Override
            public void onResult(boolean ok, String detail) {
                AppLog.i("kernel", "调试广播结果 ok=" + ok + " detail=" + detail);
            }
        });
        AppLog.i("kernel", "调试广播下发 reqId=" + reqId
                + (reqId == null ? "（内核未就绪，已回落）" : ""));
    }

    private boolean isTrustedCaller(Context ctx) {
        try {
            return ctx.checkCallingOrSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }
}
