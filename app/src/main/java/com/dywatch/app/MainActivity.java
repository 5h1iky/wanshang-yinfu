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

import com.dywatch.app.login.LoginActivity;
import com.dywatch.app.login.LoginManager;

/**
 * 腕上音符（dywatch）—— 主屏入口：登录状态 + 功能入口。
 */
public class MainActivity extends UiActivity {

    /**
     * 公告闸门（软件内问题 ①）：免责声明通过前一律为 false。
     * 说明：声明是红线且不可取消，公告是可延后的信息 → 只能 声明 → 公告 串行。
     */
    private boolean announceGateOpen;
    /** 发现新版本后暂存版本号，点击状态栏直达更新页。 */
    private String mPendingUpdateVersion;
    private final Handler mHoldHandler = new Handler(Looper.getMainLooper());
    private final Runnable mResetDisplayTask = new Runnable() {
        @Override public void run() {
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

        // 一次性设置迁移（必须早于任何设置读取；0.8.0 起：快捷回复条默认值变更的兜底，见 Settings）
        com.dywatch.app.ui.Settings.migrateQuickReplyDefaultOnce(this);

        // 首启强制免责声明（红线 #2：内嵌 + 确认）
        // ⚠️ 弹窗串行化（软件内问题 ①）：**声明通过后才弹公告**。
        // 老写法是 showIfNeeded(this, null) + 紧接着 setupAnnounce()——两个弹窗同时发起，
        // 首启时公告盖在声明上（用户看到"两个弹窗叠一起"）。声明是红线且不可取消，
        // 公告是可延后的信息 → 顺序只能是 声明 → 公告。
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
                        startActivity(new Intent(MainActivity.this, LoginActivity.class));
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
            // 方案 F：版本行兼做关于页入口（主屏一级位已满 2×2，用最轻的方式加入口）
            about.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this,
                            com.dywatch.app.ui.AboutActivity.class));
                }
            });
        }

        findViewById(R.id.btn_login).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, LoginActivity.class));
            }
        });

        findViewById(R.id.btn_feed).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 参考系（哔哩终端）：先进入推荐选片列表，点具体视频才进全屏；
                // 不再一按“刷视频”就自动播放。
                startActivity(new Intent(MainActivity.this,
                        com.dywatch.app.ui.BrowseActivity.class));
            }
        });

        findViewById(R.id.btn_chat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 用户设计：会话列表 → 选人 → 进会话
                startActivity(new Intent(MainActivity.this, com.dywatch.app.chat.ConvListActivity.class));
            }
        });

        findViewById(R.id.btn_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.dywatch.app.ui.SettingsActivity.class));
            }
        });

        findViewById(R.id.btn_notice).setOnClickListener(v ->
                startActivity(new Intent(this, com.dywatch.app.ui.NoticeActivity.class)));

        findViewById(R.id.btn_mine).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.dywatch.app.ui.MineActivity.class));
            }
        });

        // 手表硬件适配 §10：显式退出（无手势/无按键设备不靠返回键循环退出）
        findViewById(R.id.btn_exit).setOnClickListener(new View.OnClickListener() {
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
     * 公告（Cloudflare 三件之①）：**弹窗**形态（2026-09-30 用户拍板，banner 太不起眼）。
     * 口径：启动时拉一次 + 进设置页拉一次；有未读公告才弹；任何关闭都记 lastReadId（不反复打扰）；
     * 拉不到就静默。缓存里的公告回到主屏也能立刻弹（设置页拉到的新公告不用等下次启动）。
     *
     * ⚠️ 串行化（软件内问题 ①）：`announceGateOpen` 由免责声明的 onAccepted 置位。
     * 下面两处都要判——**异步回调（网络回来）也要挡**，否则声明还开着的时候公告就冒出来了。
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
                if (!announceGateOpen) return;   // 期间声明若被放弃（Activity 已结束）也不再弹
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
