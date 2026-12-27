package com.dywatch.app.kernel;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Process;

import com.dywatch.app.BuildConfig;
import com.dywatch.app.chat.BridgeLog;
import com.dywatch.app.util.AppLog;

/**
 * kernel 变体本地调试广播入口（仅编译进 kernelDebug 与 kernelDevdiag，不包含在 kernelRelease 中）。
 *
 * 广播发送方鉴权由清单 {@code android:permission="com.dywatch.app.permission.KERNEL_TEST"}
 *（signature 级）承担；API 34+ 叠加发送方 UID 复核（仅允许 shell/root 或本应用自身）。
 */
public class KernelTestReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;

        if (!BuildConfig.DEBUG) {
            AppLog.i("kernel", "非调试构建已忽略测试广播");
            return;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            int senderUid = getSentFromUid();
            if (senderUid != Process.INVALID_UID
                    && senderUid != Process.myUid()
                    && senderUid != Process.SHELL_UID
                    && senderUid != Process.ROOT_UID) {
                AppLog.i("kernel", "调试广播发送方不受信任，已拒绝");
                return;
            }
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
                AppLog.i("kernel", "调试广播结果 ok=" + ok + " detail=" + BridgeLog.safeText(detail));
            }
        });
        AppLog.i("kernel", "调试广播下发 reqId=" + reqId
                + (reqId == null ? "（内核未就绪，已回落）" : ""));
    }
}
