package com.dywatch.app;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;

import com.dywatch.app.login.LoginManager;
import com.dywatch.app.login.LoginMethodDialog;

/**
 * 腕上音符（dywatch）—— 主屏入口：登录状态 + 功能入口。
 */
public class MainActivity extends UiActivity {

    /** 免责声明确认闸门：确认通过后才放行公告弹窗，避免首启叠窗 */
    private boolean announceGateOpen;
    /** 发现新版本后暂存版本号，点击状态栏直达更新页。 */
    private String mPendingUpdateVersion;
    private final Handler mHoldHandler = new Handler(Looper.getMainLooper());
    private final Runnable mResetDisplayTask = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            Settings.resetDisplayDefaults(MainActivity.this);
            UiToast.show(MainActivity.this, "已恢复 100% 默认显示参数");
            recreate();
        }
    };

    @Override
    protected boolean enableSwipeBack() {
        return false;
    }

    @Override
    protected boolean enableQuickNav() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 一次性设置迁移（必须早于任何设置读取）
        com.dywatch.app.ui.Settings.migrateQuickReplyDefaultOnce(this);

        // 首启免责声明确认后才触发公告弹窗，保持弹窗串行
        com.dywatch.app.util.Disclaimer.showIfNeeded(this, new Runnable() {
            @Override public void run() {
                announceGateOpen = true;   // 声明已通过（或本来已同意过）→ 放行公告
                setupAnnounce();
            }
        });

        final TextView status = findViewById(R.id.tv_status);
        refreshStatus(status);
        if (status != null) {
            status.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mPendingUpdateVersion != null) {
                        startActivity(new Intent(MainActivity.this,
                                com.dywatch.app.ui.UpdateActivity.class));
                    } else if (!LoginManager.hasSession(MainActivity.this)
                            || !LoginManager.isVerified(MainActivity.this)) {
                        LoginMethodDialog.show(MainActivity.this, new Runnable() {
                            @Override public void run() {
                                refreshStatus(findViewById(R.id.tv_status));
                            }
                        });
                    }
                }
            });
        }
        // 防缩放锁死救生入口（借鉴 LumiClass）：长按主屏标题 2.5 秒一键恢复默认缩放/边距
        View titleView = findViewById(R.id.tv_title);
        if (titleView != null) {
            titleView.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent event) {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        mHoldHandler.removeCallbacks(mResetDisplayTask);
                        mHoldHandler.postDelayed(mResetDisplayTask, 2500L);
                    } else if (action == MotionEvent.ACTION_UP) {
                        mHoldHandler.removeCallbacks(mResetDisplayTask);
                        v.performClick();
                    } else if (action == MotionEvent.ACTION_CANCEL) {
                        mHoldHandler.removeCallbacks(mResetDisplayTask);
                    }
                    return true;
                }
            });
        }
        // 版本行读真实包版本号，杜绝手写值随发版漂移（v0.1.0 曾一直挂在 0.2.0 的包上）
        TextView about = findViewById(R.id.tv_about);
        if (about != null) {
            about.setText("v" + versionName());
            // 版本行兼作关于页入口
            about.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this,
                            com.dywatch.app.ui.AboutActivity.class));
                }
            });
        }

        View btnLogin = findViewById(R.id.btn_login);
        com.dywatch.app.ui.PressScale.attach(btnLogin);
        btnLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LoginMethodDialog.show(MainActivity.this, new Runnable() {
                    @Override public void run() {
                        refreshStatus(findViewById(R.id.tv_status));
                    }
                });
            }
        });

        View btnSyncWatch = findViewById(R.id.btn_sync_watch);
        if (btnSyncWatch != null) {
            boolean showPhoneSync = com.dywatch.app.ui.UiScale.isPhoneHost(this)
                    && Settings.watchPreviewPreset(this) == com.dywatch.app.ui.WatchPreviewSpec.PRESET_OFF;
            btnSyncWatch.setVisibility(showPhoneSync ? View.VISIBLE : View.GONE);
            com.dywatch.app.ui.PressScale.attach(btnSyncWatch);
            btnSyncWatch.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this,
                            com.dywatch.app.login.SyncToWatchActivity.class));
                }
            });
        }

        View btnFeed = findViewById(R.id.btn_feed);
        com.dywatch.app.ui.PressScale.attach(btnFeed);
        btnFeed.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Class<?> dest = Settings.directFeedMode(MainActivity.this)
                        ? com.dywatch.app.feed.FeedActivity.class
                        : com.dywatch.app.ui.BrowseActivity.class;
                startActivity(new Intent(MainActivity.this, dest));
            }
        });

        View btnChat = findViewById(R.id.btn_chat);
        com.dywatch.app.ui.PressScale.attach(btnChat);
        btnChat.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.dywatch.app.chat.ConvListActivity.class));
            }
        });

        View btnSettings = findViewById(R.id.btn_settings);
        com.dywatch.app.ui.PressScale.attach(btnSettings);
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.dywatch.app.ui.SettingsActivity.class));
            }
        });

        View btnNotice = findViewById(R.id.btn_notice);
        com.dywatch.app.ui.PressScale.attach(btnNotice);
        btnNotice.setOnClickListener(v ->
                startActivity(new Intent(this, com.dywatch.app.ui.NoticeActivity.class)));

        View btnMine = findViewById(R.id.btn_mine);
        com.dywatch.app.ui.PressScale.attach(btnMine);
        btnMine.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.dywatch.app.ui.MineActivity.class));
            }
        });

        View btnExit = findViewById(R.id.btn_exit);
        com.dywatch.app.ui.PressScale.attach(btnExit);
        btnExit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishAffinity();
            }
        });

        checkUpdateQuietly();
    }

    /** 读本机包版本号（更新检查与版本行共用同一个来源） */
    private String versionName() {
        try {
            return String.valueOf(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    /** 静默检查更新（M4）：有新版只在状态栏提示，不打扰 */
    private void checkUpdateQuietly() {
        final String current = versionName();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final com.dywatch.app.net.UpdateChecker.UpdateInfo info =
                        new com.dywatch.app.net.UpdateChecker().check(current);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (info != null) {
                            mPendingUpdateVersion = info.version;
                            refreshStatus(findViewById(R.id.tv_status));
                            com.dywatch.app.util.AppLog.i("update", "发现新版本 " + info.version);
                        }
                    }
                });
            }
        }, "update-check").start();
    }

    /** 诊断面板已收进设置页（并补了 WebView 版本/屏形/缩放/看过条数），主屏不再留重复入口 */

    /**
     * 公告弹窗调度：启动与进设置页拉取，仅展示未读公告；关闭即记录 lastReadId，拉取失败静默跳过。
     * 由 announceGateOpen 保证在免责声明通过后才弹出。
     */
    private void setupAnnounce() {
        if (!announceGateOpen) {
            com.dywatch.app.util.AppLog.i("announce", "声明未通过 → 本次不弹公告");
            return;
        }
        // 先用缓存判定（可能是设置页刚拉的），再后台刷新一次
        com.dywatch.app.ui.AnnounceDialog.showIfPending(this);
        com.dywatch.app.net.AnnounceStore.refreshInBackground(this, false, new Runnable() {
            @Override
            public void run() {
                if (!announceGateOpen || isFinishing() || isDestroyed()) return;
                com.dywatch.app.ui.AnnounceDialog.showIfPending(MainActivity.this);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus(findViewById(R.id.tv_status));
        // 引擎作本页隐藏子视图获得真视口（页面不透明背景盖住它）
        com.dywatch.app.chat.ChatEngine.attachTo(this);
    }

    @Override
    protected void onPause() {
        mHoldHandler.removeCallbacks(mResetDisplayTask);
        super.onPause();
        com.dywatch.app.chat.ChatEngine.detachFrom(this);
    }

    @Override
    protected void onDestroy() {
        mHoldHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void refreshStatus(TextView status) {
        if (status == null) return;
        TextView login = findViewById(R.id.lbl_login);
        TextView loginState = findViewById(R.id.lbl_login_state);
        String state;
        if (LoginManager.hasSession(this) && LoginManager.isVerified(this)) {
            state = "已登录";
        } else if (LoginManager.hasSession(this)) {
            state = "需重登";
        } else {
            state = "未登录";
        }
        if (mPendingUpdateVersion != null) {
            status.setText("发现新版本 " + mPendingUpdateVersion + " · 点此查看更新");
            status.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.accent));
        } else if (LoginManager.hasSession(this) && LoginManager.isVerified(this)) {
            status.setText("已登录 · 会话仅存本机");
            status.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_muted));
        } else if (LoginManager.hasSession(this)) {
            status.setText("会话待验证 · 点此重新扫码");
            status.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.accent));
        } else {
            status.setText("未登录 · 点下方“登录”扫码");
            status.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_muted));
        }
        if (login != null) login.setText("登录");
        if (loginState != null) loginState.setText(state);
    }
}
