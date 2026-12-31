package com.dywatch.app.login;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.chat.api.CredExtractor;
import com.dywatch.app.chat.api.ImCreds;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.Rows;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * 手机端「同步登录到手表」两步引导页。
 *
 * 第 1 步：引导用户在手机大屏完成抖音网页登录（无强制放大二维码遮罩，支持验证码/密码/扫码），
 *         并后台顺手提取 IM 发送凭证；
 * 第 2 步：扫码（纯 Java ZXing 零 .so）或自动发现局域网手表 + 输入 6 位配对码，
 *         点对点直传会话至手表完成登录。
 */
public class SyncToWatchActivity extends UiActivity {

    private static final String TAG = "login";
    private static final int REQ_PHONE_LOGIN = 4101;
    private static final int REQ_SCAN_QR = 4102;

    private TextView mStep1Badge;
    private TextView mStep1Desc;
    private TextView mPhoneLoginBtn;
    private View mStep2Card;
    private TextView mScanBtn;
    private TextView mRescanBtn;
    private LinearLayout mWatchListBox;
    private TextView mToggleManualBtn;
    private EditText mManualHostEt;
    private EditText mPinEt;
    private TextView mSyncPinBtn;
    private TextView mStatusTv;

    private final List<LanPairDiscovery.DiscoveredWatch> mWatches = new ArrayList<>();
    private LanPairDiscovery.DiscoveredWatch mSelectedWatch;
    private boolean mManualMode;
    private boolean mScanning;
    private boolean mSyncing;
    private CredExtractor mCredPrewarmer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sync_watch);
        setPageTitle("同步登录到手表");

        mStep1Badge = findViewById(R.id.tv_sync_step1_badge);
        mStep1Desc = findViewById(R.id.tv_sync_step1_desc);
        mPhoneLoginBtn = findViewById(R.id.btn_sync_phone_login);
        mStep2Card = findViewById(R.id.card_sync_step2);
        mScanBtn = findViewById(R.id.btn_sync_scan_qr);
        mRescanBtn = findViewById(R.id.btn_sync_rescan);
        mWatchListBox = findViewById(R.id.ll_discovered_watches);
        mToggleManualBtn = findViewById(R.id.btn_sync_toggle_manual);
        mManualHostEt = findViewById(R.id.et_sync_manual_host);
        mPinEt = findViewById(R.id.et_sync_pin);
        mSyncPinBtn = findViewById(R.id.btn_sync_by_pin);
        mStatusTv = findViewById(R.id.tv_sync_status);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        PressScale.attach(mPhoneLoginBtn);
        mPhoneLoginBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchPhoneLogin(); }
        });

        PressScale.attach(mScanBtn);
        mScanBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!ensurePhoneLoggedIn()) return;
                if (mSyncing) return;
                startActivityForResult(new Intent(SyncToWatchActivity.this, QrScanActivity.class),
                        REQ_SCAN_QR);
            }
        });

        PressScale.attach(mRescanBtn);
        mRescanBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scanNearbyWatches(); }
        });

        mToggleManualBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                mManualMode = !mManualMode;
                mManualHostEt.setVisibility(mManualMode ? View.VISIBLE : View.GONE);
                mToggleManualBtn.setText(mManualMode
                        ? "收起手动输入 ▴" : "没搜到？手动输入手表局域网地址 ▾");
            }
        });

        PressScale.attach(mSyncPinBtn);
        mSyncPinBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submitPinSync(); }
        });

        refreshLoginState();
        scanNearbyWatches();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLoginState();
    }

    private void launchPhoneLogin() {
        cancelCredPrewarmer();
        Intent it = new Intent(this, LoginActivity.class);
        it.putExtra(LoginActivity.EXTRA_RETURN_ONLY, true);
        startActivityForResult(it, REQ_PHONE_LOGIN);
    }

    private void cancelCredPrewarmer() {
        if (mCredPrewarmer != null) {
            mCredPrewarmer.destroy();
            mCredPrewarmer = null;
        }
    }

    private boolean ensurePhoneLoggedIn() {
        if (LoginManager.hasSession(this) && LoginManager.isVerified(this)) {
            return true;
        }
        UiToast.show(this, "请先完成第 1 步：在手机上登录抖音");
        launchPhoneLogin();
        return false;
    }

    private void refreshLoginState() {
        boolean ready = LoginManager.hasSession(this) && LoginManager.isVerified(this);
        if (ready) {
            mStep1Badge.setText("已登录");
            mStep1Badge.setTextColor(ContextCompat.getColor(this, R.color.accent));
            mStep1Badge.setBackgroundResource(R.drawable.bg_player_accent_pill);
            mStep1Desc.setText("手机已登录抖音，可直接同步给手表（聊天发送凭证也将自动一并同步）。");
            mPhoneLoginBtn.setText("切换其他抖音账号");
            mPhoneLoginBtn.setBackgroundResource(R.drawable.bg_tab_pill);
            mPhoneLoginBtn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            mStep2Card.setAlpha(1f);
            prewarmImCredsIfNeeded();
        } else {
            mStep1Badge.setText("待登录");
            mStep1Badge.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            mStep1Badge.setBackgroundResource(R.drawable.bg_tab_pill);
            mStep1Desc.setText("支持手机号验证码、密码或扫码登录，登录成功后自动返回此页。");
            mPhoneLoginBtn.setText("在手机上登录抖音");
            mPhoneLoginBtn.setBackgroundResource(R.drawable.bg_player_accent_pill);
            mPhoneLoginBtn.setTextColor(ContextCompat.getColor(this, R.color.accent));
            mStep2Card.setAlpha(0.72f);
        }
    }

    /** 手机已登录时后台静默预提取 IM 凭证（约 0.8s），让老手表同步后即可直接发私信 */
    private void prewarmImCredsIfNeeded() {
        if (mCredPrewarmer != null || ImCreds.load(this).fresh()) return;
        final CredExtractor ex = new CredExtractor(this);
        mCredPrewarmer = ex;
        ex.extract(new CredExtractor.Callback() {
            @Override
            public void onResult(boolean ok, ImCreds creds, String why) {
                if (mCredPrewarmer == ex) mCredPrewarmer = null;
                AppLog.i(TAG, "手机端预提取 IM 凭证结果 ok=" + ok);
            }
        });
    }

    private void scanNearbyWatches() {
        if (mScanning) return;
        mScanning = true;
        mRescanBtn.setText("搜索中…");
        renderWatchList(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<LanPairDiscovery.DiscoveredWatch> found = LanPairDiscovery.scan(1400);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        mScanning = false;
                        mRescanBtn.setText("重新搜索");
                        mWatches.clear();
                        mWatches.addAll(found);
                        if (mWatches.isEmpty()) {
                            mSelectedWatch = null;
                        } else if (mSelectedWatch == null || !containsWatch(mSelectedWatch)) {
                            mSelectedWatch = mWatches.get(0);
                        }
                        renderWatchList(false);
                    }
                });
            }
        }, "lan-pair-scan").start();
    }

    private boolean containsWatch(LanPairDiscovery.DiscoveredWatch target) {
        if (target == null) return false;
        for (LanPairDiscovery.DiscoveredWatch w : mWatches) {
            if (target.key().equals(w.key())) return true;
        }
        return false;
    }

    private void renderWatchList(boolean scanning) {
        mWatchListBox.removeAllViews();
        if (scanning && mWatches.isEmpty()) {
            mWatchListBox.addView(makeEmptyTip("正在局域网搜索等待登录的手表…"));
            return;
        }
        if (mWatches.isEmpty()) {
            mWatchListBox.addView(makeEmptyTip(
                    "暂未发现手表：请先在手表打开「登录 → 手机同步登录」，或直接点上方扫码"));
            return;
        }
        for (int i = 0; i < mWatches.size(); i++) {
            final LanPairDiscovery.DiscoveredWatch w = mWatches.get(i);
            boolean selected = mSelectedWatch != null && mSelectedWatch.key().equals(w.key());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackgroundResource(selected
                    ? R.drawable.bg_player_accent_pill : R.drawable.bg_tab_pill);
            int ph = Rows.dp(this, 12);
            int pv = Rows.dp(this, 9);
            row.setPadding(ph, pv, ph, pv);

            TextView tv = new TextView(this);
            tv.setText("⌚ " + w.deviceName + "  (" + w.host + ")");
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.accent : R.color.text_primary));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.t_caption));
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tag = new TextView(this);
            tag.setText(selected ? "已选中" : "选择");
            tag.setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.accent : R.color.text_muted));
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            row.addView(tag);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = Rows.dp(this, 6);
            row.setLayoutParams(lp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mSelectedWatch = w;
                    renderWatchList(false);
                }
            });
            mWatchListBox.addView(row);
        }
    }

    private TextView makeEmptyTip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setLineSpacing(0f, 1.25f);
        tv.setPadding(Rows.dp(this, 4), Rows.dp(this, 6), Rows.dp(this, 4), Rows.dp(this, 6));
        return tv;
    }

    private void submitPinSync() {
        if (!ensurePhoneLoggedIn() || mSyncing) return;
        String pin = mPinEt.getText() == null ? "" : mPinEt.getText().toString().trim();
        if (pin.replaceAll("\\s+", "").length() != 6) {
            showStatus("请输入手表屏幕上的 6 位数字配对码", true);
            mPinEt.requestFocus();
            return;
        }
        String host;
        int port;
        if (mManualMode && mManualHostEt.getText() != null
                && !mManualHostEt.getText().toString().trim().isEmpty()) {
            InetSocketAddress addr = LanSyncClient.parseHostPort(mManualHostEt.getText().toString());
            if (addr == null) {
                showStatus("地址格式无效，请输入手表显示的 局域网IP:端口", true);
                return;
            }
            host = addr.getHostString();
            port = addr.getPort();
        } else if (mSelectedWatch != null) {
            host = mSelectedWatch.host;
            port = mSelectedWatch.port;
        } else {
            showStatus("尚未发现手表，请先点「重新搜索」、扫码或展开手动输入地址", true);
            return;
        }
        performSync(host, port, null, pin);
    }

    private void performSync(final String host, final int port,
                             final String token, final String pin) {
        if (mSyncing) return;
        final String cookies = LoginManager.getCookies(this);
        if (cookies == null || !cookies.contains("sessionid=")) {
            showStatus("手机端登录会话缺失，请先重新登录", true);
            return;
        }
        ImCreds local = ImCreds.load(this);
        final LanCookieServer.SyncedImCreds credsPayload = local.complete()
                ? new LanCookieServer.SyncedImCreds(
                        local.ecPrivateKey, local.ticket, local.tsSign,
                        local.clientCert, local.serverCert)
                : null;

        mSyncing = true;
        setSyncControlsEnabled(false);
        showStatus("正在连接手表并发送登录态，请保持手表配对页开启…", false);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final LanSyncClient.SyncResult res = (token != null)
                        ? LanSyncClient.syncByToken(host, port, token, cookies, credsPayload)
                        : LanSyncClient.syncByPin(host, port, pin, cookies, credsPayload);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        mSyncing = false;
                        setSyncControlsEnabled(true);
                        if (res.ok) {
                            String extra = res.syncedIm ? "（含聊天发送凭证）" : "";
                            showStatus("同步成功！手表已完成登录" + extra + "，现在可以去手表刷视频了。", false);
                            UiToast.show(SyncToWatchActivity.this, "手表同步登录成功");
                            if (mPinEt != null) mPinEt.setText("");
                        } else {
                            String err = res.error.isEmpty() ? "同步失败，请重试" : res.error;
                            showStatus("同步未成功：" + err, true);
                        }
                    }
                });
            }
        }, "lan-sync-send").start();
    }

    private void setSyncControlsEnabled(boolean enabled) {
        mScanBtn.setEnabled(enabled);
        mScanBtn.setAlpha(enabled ? 1f : 0.55f);
        mSyncPinBtn.setEnabled(enabled);
        mSyncPinBtn.setAlpha(enabled ? 1f : 0.55f);
    }

    private void showStatus(String msg, boolean error) {
        mStatusTv.setText(msg);
        mStatusTv.setTextColor(ContextCompat.getColor(this,
                error ? R.color.accent : R.color.text_primary));
        mStatusTv.setVisibility(View.VISIBLE);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PHONE_LOGIN) {
            if (resultCode == RESULT_OK) {
                cancelCredPrewarmer();
            }
            refreshLoginState();
            if (resultCode == RESULT_OK) {
                UiToast.show(this, "手机已登录，现在可以扫码或输配对码同步给手表");
                scanNearbyWatches();
            }
        } else if (requestCode == REQ_SCAN_QR && resultCode == RESULT_OK && data != null) {
            String qrText = data.getStringExtra(QrScanActivity.EXTRA_QR_TEXT);
            LanSyncClient.PairingTarget target = LanSyncClient.parsePairingQr(qrText);
            if (target == null) {
                showStatus("二维码不是有效的手表配对码，请重新扫描", true);
                return;
            }
            performSync(target.host, target.port, target.token, null);
        }
    }

    @Override
    protected void onDestroy() {
        if (mCredPrewarmer != null) {
            mCredPrewarmer.destroy();
            mCredPrewarmer = null;
        }
        super.onDestroy();
    }
}
