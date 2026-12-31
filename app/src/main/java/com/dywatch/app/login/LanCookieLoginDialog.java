package com.dywatch.app.login;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.chat.api.ImCreds;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.Rows;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.web.BridgeToken;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 局域网扫码传 Cookie 登录浮窗。
 *
 * 在手表本机启动临时 HTTP 接收服务并生成配对二维码；用户使用同一局域网下的手机扫码打开网页，
 * 粘贴 Cookie 提交后由本机在线验真并原子落盘，成功后自动关闭服务与浮窗。
 * 全程不依赖系统 WebView 内核，日志绝不输出令牌或 Cookie 内容。
 */
public final class LanCookieLoginDialog {

    private static final String TAG = "login";
    private static final int TTL_SECONDS = 180;

    private LanCookieLoginDialog() {}

    public static void show(final Activity act, final Runnable onLoginSuccess) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_lan_cookie_login, null);
        final ImageView ivQr = content.findViewById(R.id.iv_lan_qr);
        final ProgressBar pb = content.findViewById(R.id.pb_lan_qr);
        final TextView tvCountdown = content.findViewById(R.id.tv_lan_countdown);
        final TextView tvPin = content.findViewById(R.id.tv_lan_pin);
        final TextView tvStatus = content.findViewById(R.id.tv_lan_status);
        final TextView tvHint = content.findViewById(R.id.tv_lan_hint);
        final TextView btnRefresh = content.findViewById(R.id.btn_lan_refresh);
        final TextView btnClose = content.findViewById(R.id.btn_lan_close);

        int vw = act instanceof UiActivity
                ? ((UiActivity) act).getViewportWidthPx()
                : act.getResources().getDisplayMetrics().widthPixels;
        int vh = act instanceof UiActivity
                ? ((UiActivity) act).getViewportHeightPx()
                : act.getResources().getDisplayMetrics().heightPixels;
        final int qrPx = Math.max(
                Rows.dp(act, 120),
                Math.min(Rows.dp(act, 176), (int) (Math.min(vw, vh) * 0.50f)));
        ViewGroup.LayoutParams qrLp = ivQr.getLayoutParams();
        qrLp.width = qrPx;
        qrLp.height = qrPx;
        ivQr.setLayoutParams(qrLp);

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            // 展示配对二维码期间保持常亮，避免扫码或手机粘贴过程中息屏
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        final Handler handler = new Handler(Looper.getMainLooper());
        final AtomicBoolean dismissed = new AtomicBoolean(false);
        final AtomicInteger generation = new AtomicInteger(0);
        final AtomicInteger remainSec = new AtomicInteger(TTL_SECONDS);
        final LanCookieServer[] serverRef = new LanCookieServer[1];
        final LanPairDiscovery.WatchResponder[] beaconRef = new LanPairDiscovery.WatchResponder[1];

        final Runnable[] tickerRef = new Runnable[1];
        tickerRef[0] = new Runnable() {
            @Override
            public void run() {
                if (dismissed.get() || act.isFinishing() || act.isDestroyed()) return;
                int left = remainSec.decrementAndGet();
                if (left <= 0) {
                    tvCountdown.setText("已过期");
                    tvCountdown.setTextColor(ContextCompat.getColor(act, R.color.accent));
                    stopServer(serverRef, beaconRef, "配对超时");
                    ivQr.setAlpha(0.28f);
                    if (tvPin != null) tvPin.setAlpha(0.35f);
                    showStatus(act, tvStatus, "配对码已过期，点「刷新」重新生成", true);
                    return;
                }
                tvCountdown.setText(left + "s");
                handler.postDelayed(this, 1000L);
            }
        };

        final Runnable startPairing = new Runnable() {
            @Override
            public void run() {
                if (dismissed.get() || act.isFinishing() || act.isDestroyed()) return;
                final int gen = generation.incrementAndGet();
                handler.removeCallbacks(tickerRef[0]);
                stopServer(serverRef, beaconRef, "刷新重开");

                ivQr.setImageDrawable(null);
                ivQr.setAlpha(1f);
                if (tvPin != null) {
                    tvPin.setVisibility(View.GONE);
                    tvPin.setAlpha(1f);
                }
                pb.setVisibility(View.VISIBLE);
                tvCountdown.setText(TTL_SECONDS + "s");
                tvCountdown.setTextColor(ContextCompat.getColor(act, R.color.accent));
                showStatus(act, tvStatus, "正在启动局域网接收通道…", false);
                tvHint.setText("手机打开「腕上音符 → 同步登录到手表」扫码或输配对码");
                btnRefresh.setText("刷新");

                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        LanAddressPicker.Candidate candidate = LanAddressPicker.pickBest();
                        if (candidate == null) {
                            postIfCurrent(handler, dismissed, act, generation, gen, new Runnable() {
                                @Override
                                public void run() {
                                    pb.setVisibility(View.GONE);
                                    tvCountdown.setText("无Wi-Fi");
                                    showStatus(act, tvStatus,
                                            "未检测到局域网 Wi-Fi，请连接后点「重试」", true);
                                    tvHint.setText("也支持连接手机热点或手表热点");
                                    btnRefresh.setText("重试");
                                }
                            });
                            return;
                        }

                        final String displayHost = candidate.address.getHostAddress();
                        final String token = BridgeToken.generate();
                        final LanCookieServer server = new LanCookieServer(
                                candidate.address,
                                displayHost,
                                token,
                                new LanCookieServer.SyncListener() {
                                    @Override
                                    public void onClientOpenedPage() {
                                        postIfCurrent(handler, dismissed, act, generation, gen,
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        showStatus(act, tvStatus,
                                                                "手机已连接，等待发送登录会话…", false);
                                                    }
                                                });
                                    }

                                    @Override
                                    public void onVerifying(final int keyCount) {
                                        postIfCurrent(handler, dismissed, act, generation, gen,
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        showStatus(act, tvStatus,
                                                                "已收到登录会话，正在联网验证…",
                                                                false);
                                                    }
                                                });
                                    }

                                    @Override
                                    public void onVerifyFailed(final String errorMessage) {
                                        postIfCurrent(handler, dismissed, act, generation, gen,
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        showStatus(act, tvStatus,
                                                                "验证未通过：" + errorMessage + "，请重试",
                                                                true);
                                                    }
                                                });
                                    }

                                    @Override
                                    public void onVerified(final String cookieHeader, final int keyCount) {
                                        onVerifiedWithCreds(cookieHeader, keyCount, null);
                                    }

                                    @Override
                                    public void onVerifiedWithCreds(final String cookieHeader,
                                                                    final int keyCount,
                                                                    final LanCookieServer.SyncedImCreds imCreds) {
                                        postIfCurrent(handler, dismissed, act, generation, gen,
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        handler.removeCallbacks(tickerRef[0]);
                                                        LoginManager.applyPastedSession(act, cookieHeader);
                                                        if (imCreds != null && imCreds.complete()) {
                                                            ImCreds local = new ImCreds();
                                                            local.ecPrivateKey = imCreds.ecPrivateKey;
                                                            local.ticket = imCreds.ticket;
                                                            local.tsSign = imCreds.tsSign;
                                                            local.clientCert = imCreds.clientCert;
                                                            local.serverCert = imCreds.serverCert;
                                                            local.extractedAt = System.currentTimeMillis();
                                                            local.save(act);
                                                        }
                                                        AppLog.i(TAG,
                                                                "手机同步登录成功（字段数=" + keyCount
                                                                        + " 含IM凭证=" + (imCreds != null) + "）");
                                                        dismissed.set(true);
                                                        dlg.dismiss();
                                                        UiToast.show(act, "同步登录成功");
                                                        if (onLoginSuccess != null) {
                                                            onLoginSuccess.run();
                                                        }
                                                    }
                                                });
                                    }

                                    @Override
                                    public void onStopped(final String reason) {
                                        if (reason != null && (reason.contains("异常") || reason.contains("错误次数过多"))) {
                                            LanPairDiscovery.WatchResponder b;
                                            synchronized (serverRef) {
                                                b = beaconRef[0];
                                                beaconRef[0] = null;
                                            }
                                            if (b != null) b.stop();
                                            postIfCurrent(handler, dismissed, act, generation, gen,
                                                    new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            handler.removeCallbacks(tickerRef[0]);
                                                            tvCountdown.setText("已关闭");
                                                            ivQr.setAlpha(0.28f);
                                                            if (tvPin != null) tvPin.setAlpha(0.35f);
                                                            showStatus(act, tvStatus, reason, true);
                                                        }
                                                    });
                                        }
                                    }
                                },
                                new LanCookieServer.CookieVerifier() {
                                    @Override
                                    public LanCookieServer.VerifyOutcome verify(
                                            CookiePasteParser.ParseResult parsed) {
                                        String err = CookieLoginDialog.verifyCookieOnline(
                                                act, parsed.cookieHeader);
                                        return err == null
                                                ? LanCookieServer.VerifyOutcome.success()
                                                : LanCookieServer.VerifyOutcome.failure(err);
                                    }
                                });

                        LanPairDiscovery.WatchResponder beacon = null;
                        try {
                            server.start();
                            beacon = new LanPairDiscovery.WatchResponder(
                                    displayHost, server.getPort(), Build.MODEL);
                            beacon.start();
                            final Bitmap qr = QrCode.toBitmap(server.getPairingUrl(), qrPx);
                            boolean stale;
                            synchronized (serverRef) {
                                stale = dismissed.get() || generation.get() != gen;
                                if (!stale) {
                                    serverRef[0] = server;
                                    beaconRef[0] = beacon;
                                }
                            }
                            if (stale) {
                                beacon.stop();
                                server.stop("界面已切换");
                                return;
                            }
                            postIfCurrent(handler, dismissed, act, generation, gen, new Runnable() {
                                @Override
                                public void run() {
                                    pb.setVisibility(View.GONE);
                                    ivQr.setImageBitmap(qr);
                                    if (tvPin != null) {
                                        tvPin.setText("配对码  " + server.getFormattedPin());
                                        tvPin.setVisibility(View.VISIBLE);
                                    }
                                    remainSec.set(TTL_SECONDS);
                                    tvCountdown.setText(TTL_SECONDS + "s");
                                    showStatus(act, tvStatus, "等待手机扫码或输配对码…", false);
                                    tvHint.setText("手机打开腕上音符→同步到手表 · " + server.getHostPort());
                                    handler.postDelayed(tickerRef[0], 1000L);
                                }
                            });
                        } catch (final Exception e) {
                            if (beacon != null) beacon.stop();
                            server.stop("启动失败");
                            AppLog.i(TAG, "局域网配对启动失败: " + e.getClass().getSimpleName());
                            postIfCurrent(handler, dismissed, act, generation, gen, new Runnable() {
                                @Override
                                public void run() {
                                    pb.setVisibility(View.GONE);
                                    showStatus(act, tvStatus,
                                            "启动失败：" + e.getClass().getSimpleName() + "，请点重试",
                                            true);
                                    btnRefresh.setText("重试");
                                }
                            });
                        }
                    }
                }, "lan-cookie-start").start();
            }
        };

        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                dismissed.set(true);
                generation.incrementAndGet();
                handler.removeCallbacks(tickerRef[0]);
                stopServer(serverRef, beaconRef, "浮窗关闭");
            }
        });

        PressScale.attach(btnRefresh);
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startPairing.run();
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
            w.setLayout((int) (vw * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        startPairing.run();
    }

    private static void postIfCurrent(Handler handler, AtomicBoolean dismissed, Activity act,
                                      AtomicInteger currentGen, int expectedGen, Runnable task) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (dismissed.get() || act.isFinishing() || act.isDestroyed()) return;
                if (currentGen.get() != expectedGen) return;
                task.run();
            }
        });
    }

    private static void stopServer(LanCookieServer[] ref,
                                   LanPairDiscovery.WatchResponder[] beaconRef, String reason) {
        LanCookieServer s;
        LanPairDiscovery.WatchResponder b;
        synchronized (ref) {
            s = ref[0];
            ref[0] = null;
            b = beaconRef[0];
            beaconRef[0] = null;
        }
        if (b != null) {
            b.stop();
        }
        if (s != null) {
            s.stop(reason);
        }
    }

    private static void showStatus(Activity act, TextView tv, String msg, boolean accent) {
        tv.setText(msg);
        tv.setTextColor(ContextCompat.getColor(act, accent ? R.color.accent : R.color.text_primary));
    }
}
