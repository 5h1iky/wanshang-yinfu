package com.dywatch.app.ui;

// 设置页：手表适配的开关集中在这。行由代码生成，值就地循环切换——
// 手表屏小手指粗，弹列表/拖滑条都难点准，"点一下换一档"最省事。

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dywatch.app.R;
import com.dywatch.app.feed.SeenStore;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.util.CrashShield;

public class SettingsActivity extends UiActivity {

    private LinearLayout mRoot;
    private TextView mBrowserCacheRow;
    private TextView mVideoCacheRow;
    private String mBrowserCacheText = "计算中…";
    private String mVideoCacheText = "计算中…";
    private volatile boolean mCacheBusy;

    private static final String[] SHAPE_NAMES = {"自动", "圆屏", "方屏"};
    private static final String[] QUALITY_NAMES = {"省流量", "平衡", "清晰"};
    private static final String[] FEED_CROWN_NAMES = {"调音量", "切上下视频", "关闭"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        setPageTitle("设置");
        mRoot = findViewById(R.id.ll_settings);
        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        buildRows();
        refreshCacheSizesAsync();
        // 进入设置页时静默刷新一次公告缓存
        com.dywatch.app.net.AnnounceStore.refreshInBackground(this, true, null);
    }

    private void buildRows() {
        mRoot.removeAllViews();
        section("界面与显示");
        // 手机端手表预览框开关（仅短边 > 640px 的手机/平板显示，真手表自动隐藏）
        if (UiScale.isPhoneHost(this)) {
            final int curPreset = Settings.watchPreviewPreset(this);
            row("手表预览框（手机调试）", WatchPreviewSpec.byId(curPreset).displayName, new Runnable() {
                @Override public void run() {
                    int next = nextWatchPreviewPreset(curPreset);
                    Settings.setWatchPreviewPreset(SettingsActivity.this, next);
                    toast("手表预览：" + WatchPreviewSpec.byId(next).displayName);
                    recreate();
                }
            });
        }
        // 界面缩放 / 字体大小改用 DyAdjustDialog 步进调节（-/+ 5%，一键恢复 100%），关面板后生效
        addScaleRow();
        addFontScaleRow();
        row("屏幕形状", SHAPE_NAMES[Settings.shapeMode(this)], new Runnable() {
            @Override public void run() {
                int next = (Settings.shapeMode(SettingsActivity.this) + 1) % 3;
                Settings.setShapeMode(SettingsActivity.this, next);
                toast("屏幕形状：" + SHAPE_NAMES[next]
                        + (next == Settings.SHAPE_ROUND ? "（横向内缩防裁切）" : ""));
                recreate();
            }
        });
        addPaddingRow(true);
        addPaddingRow(false);
        row("界面动画", Settings.animationsEnabled(this) ? "开启 · 转场与按压反馈" : "精简（关闭动画）",
                new Runnable() {
            @Override public void run() {
                boolean v = !Settings.animationsEnabled(SettingsActivity.this);
                Settings.setAnimationsEnabled(SettingsActivity.this, v);
                toast("界面动画：" + (v ? "开启" : "精简"));
                buildRows();
            }
        });

        section("播放与交互");
        row("刷视频入口", Settings.directFeedMode(this)
                ? "直达全屏连播" : "选片列表（推荐）", new Runnable() {
            @Override public void run() {
                boolean v = !Settings.directFeedMode(SettingsActivity.this);
                Settings.setDirectFeedMode(SettingsActivity.this, v);
                toast("刷视频入口：" + (v ? "直达全屏连播" : "选片列表"));
                buildRows();
            }
        });
        row("播放页表冠", FEED_CROWN_NAMES[Settings.feedCrownMode(this)], new Runnable() {
            @Override public void run() {
                int next = (Settings.feedCrownMode(SettingsActivity.this) + 1) % 3;
                Settings.setFeedCrownMode(SettingsActivity.this, next);
                toast("播放页表冠：" + FEED_CROWN_NAMES[next]);
                buildRows();
            }
        });
        row("视频画质", QUALITY_NAMES[Settings.qualityMode(this)] + " · " + qualityHint(), new Runnable() {
            @Override public void run() {
                int next = (Settings.qualityMode(SettingsActivity.this) + 1) % 3;
                Settings.setQualityMode(SettingsActivity.this, next);
                DouyinApi.sQuality = next;
                toast("视频画质：" + QUALITY_NAMES[next]);
                buildRows();
            }
        });
        row("右滑返回", onOff(Settings.swipeBackEnabled(this)) + " · 二级页任意处右滑退出", new Runnable() {
            @Override public void run() {
                boolean v = !Settings.swipeBackEnabled(SettingsActivity.this);
                Settings.setSwipeBackEnabled(SettingsActivity.this, v);
                toast("右滑返回：" + onOff(v));
                buildRows();
            }
        });
        row("评论自动续拉", onOff(Settings.commentAutoLoad(this)), new Runnable() {
            @Override public void run() {
                boolean v = !Settings.commentAutoLoad(SettingsActivity.this);
                Settings.setCommentAutoLoad(SettingsActivity.this, v);
                toast("评论自动续拉：" + onOff(v));
                buildRows();
            }
        });
        row("刷视频常亮", onOff(Settings.keepScreenOn(this)), new Runnable() {
            @Override public void run() {
                boolean v = !Settings.keepScreenOn(SettingsActivity.this);
                Settings.setKeepScreenOn(SettingsActivity.this, v);
                toast("刷视频常亮：" + onOff(v));
                buildRows();
            }
        });
        row("全屏手势", onOff(Settings.fullscreenGesture(this)) + " · 全屏双指缩放与拖动",
                new Runnable() {
            @Override public void run() {
                boolean v = !Settings.fullscreenGesture(SettingsActivity.this);
                Settings.setFullscreenGesture(SettingsActivity.this, v);
                toast("全屏手势：" + onOff(v));
                buildRows();
            }
        });
        row("表冠滚动", onOff(Settings.rotaryEnabled(this))
                + (Settings.rotaryEnabled(this) ? "" : " · 默认关，防部分手表双重滚动"), new Runnable() {
            @Override public void run() {
                boolean v = !Settings.rotaryEnabled(SettingsActivity.this);
                Settings.setRotaryEnabled(SettingsActivity.this, v);
                toast("表冠滚动：" + onOff(v));
                buildRows();
            }
        });
        // 表冠滚动开关作用于全站 RotaryScrollView 与 RotaryRecyclerView
        if (Settings.rotaryEnabled(this)) {
            row("表冠生效页面", "主屏/设置/关于/更新 · 列表页", null);
            row("表冠灵敏度", sensitivityLabel(), new Runnable() {
                @Override public void run() {
                    float v = nextSensitivity(Settings.rotarySensitivity(SettingsActivity.this));
                    Settings.setRotarySensitivity(SettingsActivity.this, v);
                    toast("表冠灵敏度：" + v + "x");
                    buildRows();
                }
            });
        }

        section("快捷回复");
        // 快捷回复条显隐开关（新装默认关闭）
        row("快捷回复条", onOff(Settings.quickReplyVisible(this)), new Runnable() {
            @Override public void run() {
                boolean v = !Settings.quickReplyVisible(SettingsActivity.this);
                Settings.setQuickReplyVisible(SettingsActivity.this, v);
                toast("快捷回复条：" + onOff(v));
                buildRows();
            }
        });
        // 编辑聊天与评论共用的 4 个快捷回复槽位
        row("快捷回复内容", QuickReplyTexts.summary(Settings.quickReplyTexts(this)), new Runnable() {
            @Override public void run() {
                QuickReplyEditDialog.show(SettingsActivity.this, new QuickReplyEditDialog.OnChanged() {
                    @Override public void onChanged() {
                        buildRows();   // 那一行的摘要跟着变
                    }
                });
            }
        });

        section("存储与清理");
        actionRow("清除「看过」记录", "重置推荐去重账本（可能再次刷到旧视频）", new Runnable() {
            @Override public void run() {
                DyDialog.show(SettingsActivity.this, new DyDialog.Opt()
                        .title("清除「看过」记录")
                        .body("确定清除全部已看过记录？清除后推荐流可能会重新出现看过的视频。")
                        .positive("确认清除", new Runnable() {
                            @Override public void run() {
                                SeenStore.clear(SettingsActivity.this);
                                toast("已清除看过记录");
                            }
                        })
                        .negative("取消", null));
            }
        });
        actionRow("清除浏览记录", "清掉「我的」页看过列表（不影响推荐去重）", new Runnable() {
            @Override public void run() {
                DyDialog.show(SettingsActivity.this, new DyDialog.Opt()
                        .title("清除浏览记录")
                        .body("确定清空「我的 → 看过」里的全部本地浏览记录？")
                        .positive("确认清除", new Runnable() {
                            @Override public void run() {
                                com.dywatch.app.feed.HistoryStore.clear(SettingsActivity.this);
                                toast("已清除浏览记录");
                            }
                        })
                        .negative("取消", null));
            }
        });
        actionRow("重建私信补丁缓存", "内核过旧时会改写抖音私信脚本；改坏了点这里重来", new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() {
                    @Override public void run() {
                        new com.dywatch.app.chat.JsPatchCache(
                                new java.io.File(getCacheDir(), "js_patch")).clear();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!isFinishing() && !isDestroyed()) {
                                    toast("已清除，下次进聊天会重新改写");
                                }
                            }
                        });
                    }
                }, "settings-clear-jspatch").start();
            }
        });
        mBrowserCacheRow = row("清理网页/内核缓存",
                mBrowserCacheText + "（旧内核/网页缓存，不影响登录）", new Runnable() {
            @Override public void run() {
                if (mCacheBusy) return;
                mCacheBusy = true;
                toast("正在清理网页缓存…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final long freed = com.dywatch.app.util.CacheManager
                                .clearBrowserCache(SettingsActivity.this);
                        mCacheBusy = false;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                toast("已清理 " + com.dywatch.app.util.CacheManager.formatSize(freed));
                                refreshCacheSizesAsync();
                            }
                        });
                    }
                }, "settings-clear-browser").start();
            }
        });
        mVideoCacheRow = row("清空视频缓存",
                mVideoCacheText + "（正在播放的那条会重下）", new Runnable() {
            @Override public void run() {
                if (mCacheBusy) return;
                mCacheBusy = true;
                toast("正在清空视频缓存…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final boolean ok = com.dywatch.app.cache.ProxyVideoCacheManager
                                .clearAllCache(SettingsActivity.this);
                        mCacheBusy = false;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                toast(ok ? "已清空视频缓存" : "部分文件没删掉，稍后再试");
                                refreshCacheSizesAsync();
                            }
                        });
                    }
                }, "settings-clear-video").start();
            }
        });
        section("诊断与关于");
        // 0.9.1 新增：聊天通道（原生 API / WebView DOM 或 kernel 内置内核）。
        // 默认走原生 API（更快、不依赖页面改版）；留这个开关是为了"某台设备/某个账号
        // 新链路出问题时，用户点一下就能回到旧通道"，不用等下一版。
        final boolean isKernelBuild = com.dywatch.app.kernel.KernelSeam.enabled();
        final String compatChannelLabel = isKernelBuild ? "内置内核（兼容）" : "网页抓取（兼容）";
        final String compatChannelShort = isKernelBuild ? "内置内核" : "网页抓取";
        row("聊天通道", Settings.nativeChatEnabled(this) ? "原生 API（推荐）" : compatChannelLabel,
                new Runnable() {
            @Override public void run() {
                boolean v = !Settings.nativeChatEnabled(SettingsActivity.this);
                Settings.setNativeChatEnabled(SettingsActivity.this, v);
                toast("聊天通道：" + (v ? "原生 API" : compatChannelShort) + "，重进聊天页生效");
                buildRows();
            }
        });
        if (isKernelBuild) {
            row("内核互动（实验）", Settings.kernelInteractionEnabled(this)
                    ? "优先 Gecko 内核" : "系统 WebView（推荐）", new Runnable() {
                @Override public void run() {
                    boolean v = !Settings.kernelInteractionEnabled(SettingsActivity.this);
                    Settings.setKernelInteractionEnabled(SettingsActivity.this, v);
                    toast("内核点赞/收藏：" + (v ? "已开启" : "已关闭"));
                    buildRows();
                }
            });
        }
        actionRow("检查更新", "查看公告与新版本下载地址", new Runnable() {
            @Override public void run() {
                startActivity(new android.content.Intent(SettingsActivity.this,
                        UpdateActivity.class));
            }
        });
        actionRow("诊断日志", "WebView 版本 / 上次崩溃 / 最近运行记录", new Runnable() {
            @Override public void run() {
                toast("正在整理诊断信息…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String body = "【WebView】" + webViewInfo()
                                + "\n【登录】" + (LoginManager.hasSession(SettingsActivity.this) ? "有会话" : "无")
                                + " · IM凭证 " + com.dywatch.app.chat.api.ImCreds.load(SettingsActivity.this).describe()
                                + "\n【屏幕】" + (Settings.isRound(SettingsActivity.this) ? "圆屏" : "方屏")
                                + "  缩放 " + Math.round(Settings.scale(SettingsActivity.this) * 100) + "%"
                                + "  字号 " + Math.round(Settings.fontScale(SettingsActivity.this) * 100) + "%"
                                + "  边距 " + Settings.paddingHPercent(SettingsActivity.this)
                                + "/" + Settings.paddingVPercent(SettingsActivity.this) + "%"
                                + "\n【看过记录】" + com.dywatch.app.feed.SeenStore.size(SettingsActivity.this) + " 条"
                                + "\n【网页缓存】" + com.dywatch.app.util.CacheManager
                                        .formatSize(com.dywatch.app.util.CacheManager
                                                .browserCacheSize(SettingsActivity.this))
                                + "\n【视频缓存】" + com.dywatch.app.cache.ProxyVideoCacheManager
                                        .formatSize(com.dywatch.app.cache.ProxyVideoCacheManager
                                                .cacheSize(SettingsActivity.this))
                                + "\n【上次崩溃】\n" + CrashShield.lastCrash(SettingsActivity.this)
                                + "\n【最近日志】\n" + AppLog.tailFromDisk(120);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                DyDialog.show(SettingsActivity.this, new DyDialog.Opt()
                                        .title("诊断日志")
                                        .body(body)
                                        .positive("关闭", null)
                                        .negative("免责声明", new Runnable() {
                                            @Override public void run() {
                                                com.dywatch.app.util.Disclaimer.show(SettingsActivity.this);
                                            }
                                        }));
                            }
                        });
                    }
                }, "settings-diag").start();
            }
        });
        actionRow("关于腕上音符", "版本 / GitHub / 作者主页 / 免责声明", new Runnable() {
            @Override
            public void run() {
                startActivity(new android.content.Intent(SettingsActivity.this,
                        AboutActivity.class));
            }
        });
        actionRow("退出登录", "清除本机保存的会话", new Runnable() {
            @Override public void run() {
                DyDialog.show(SettingsActivity.this, new DyDialog.Opt()
                        .title("退出登录")
                        .titleColor(R.color.danger)
                        .body("确定清除本机登录会话？退出后需重新扫码登录。")
                        .positive("确认退出", new Runnable() {
                            @Override public void run() {
                                LoginManager.clear(SettingsActivity.this);
                                toast("已退出登录");
                            }
                        })
                        .negative("取消", null));
            }
        });
        actionRow("恢复默认", "长按主屏标题 2.5 秒也可一键复位显示参数", new Runnable() {
            @Override public void run() {
                DyDialog.show(SettingsActivity.this, new DyDialog.Opt()
                        .title("恢复默认设置")
                        .body("将缩放、字号、屏形、边距、手势、画质和快捷回复全部恢复为默认值（不影响登录态）。")
                        .positive("确认恢复", new Runnable() {
                            @Override public void run() {
                                Settings.resetDisplayDefaults(SettingsActivity.this);
                                Settings.setWatchPreviewPreset(SettingsActivity.this, WatchPreviewSpec.PRESET_OFF);
                                Settings.setQualityMode(SettingsActivity.this, Settings.Q_SAVE);
                                Settings.setCommentAutoLoad(SettingsActivity.this, true);
                                Settings.setKeepScreenOn(SettingsActivity.this, true);
                                Settings.setSwipeBackEnabled(SettingsActivity.this, true);
                                Settings.setFullscreenGesture(SettingsActivity.this, true);
                                Settings.setRotaryEnabled(SettingsActivity.this, false);
                                Settings.setRotarySensitivity(SettingsActivity.this, 1.0f);
                                Settings.setQuickReplyVisible(SettingsActivity.this, false);
                                Settings.resetQuickReplyTexts(SettingsActivity.this);
                                DouyinApi.sQuality = Settings.Q_SAVE;
                                toast("已恢复默认");
                                recreate();
                            }
                        })
                        .negative("取消", null));
            }
        });
        // 版本号从包信息读 —— 原来这里硬编码 "v0.1.0"，而主屏那行早就改成读包版本了，
        // 于是设置页一直挂着 0.1.0（正是主屏注释里说要避免的"手写值随发版漂移"）。
        infoRow("腕上音符 v" + versionName()
                + "\n与抖音官方无关 · 仅供个人学习 · 风险自负");
    }

    /** 界面缩放行：步进面板（75%~135%，步进 5%，一键默认 100%），关面板后应用新密度。 */
    private void addScaleRow() {
        final int initPct = Math.round(Settings.scale(this) * 100f);
        final TextView tv = row("界面缩放", initPct + "% · 点开步进微调", null);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final int startPct = Math.round(Settings.scale(SettingsActivity.this) * 100f);
                final boolean[] changed = {false};
                DyAdjustDialog.show(SettingsActivity.this, "界面缩放", startPct,
                        5, 75, 135, 100, "%",
                        new DyAdjustDialog.OnValueChange() {
                            @Override public void onChange(int value) {
                                Settings.setScale(SettingsActivity.this, value / 100f);
                                changed[0] = value != startPct;
                                tv.setText("界面缩放\n" + value + "% · 点开步进微调");
                            }
                        },
                        new Runnable() {
                            @Override public void run() {
                                if (changed[0]) {
                                    toast("界面缩放：" + Math.round(Settings.scale(SettingsActivity.this) * 100f) + "%");
                                    recreate();
                                }
                            }
                        });
            }
        });
    }

    /** 字体大小行：只缩正文文字（80%~150%，步进 5%，一键默认 100%）。 */
    private void addFontScaleRow() {
        final int initPct = Math.round(Settings.fontScale(this) * 100f);
        final TextView tv = row("字体大小", initPct + "% · 仅缩放正文", null);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final int startPct = Math.round(Settings.fontScale(SettingsActivity.this) * 100f);
                final boolean[] changed = {false};
                DyAdjustDialog.show(SettingsActivity.this, "字体大小", startPct,
                        5, 80, 150, 100, "%",
                        new DyAdjustDialog.OnValueChange() {
                            @Override public void onChange(int value) {
                                Settings.setFontScale(SettingsActivity.this, value / 100f);
                                changed[0] = value != startPct;
                                tv.setText("字体大小\n" + value + "% · 仅缩放正文");
                            }
                        },
                        new Runnable() {
                            @Override public void run() {
                                if (changed[0]) {
                                    toast("字体大小：" + Math.round(Settings.fontScale(SettingsActivity.this) * 100f) + "%");
                                    recreate();
                                }
                            }
                        });
            }
        });
    }

    /** 手机手表预览框预设切换顺序：关 → 372×430 方表 → 466 圆表 → 320×380 → 410×502 → 关。 */
    private static int nextWatchPreviewPreset(int cur) {
        switch (cur) {
            case WatchPreviewSpec.PRESET_OFF: return WatchPreviewSpec.PRESET_372x430;
            case WatchPreviewSpec.PRESET_372x430: return WatchPreviewSpec.PRESET_466_ROUND;
            case WatchPreviewSpec.PRESET_466_ROUND: return WatchPreviewSpec.PRESET_320x380;
            case WatchPreviewSpec.PRESET_320x380: return WatchPreviewSpec.PRESET_410x502;
            default: return WatchPreviewSpec.PRESET_OFF;
        }
    }

    /** 打开屏幕边距步进调节面板（0~30%，步进 1%），实时保存并重放当前页内缩 */
    private void addPaddingRow(final boolean horizontal) {
        final String label = horizontal ? "横向边距" : "纵向边距";
        final TextView tv = row(label, percentLabel(paddingOf(horizontal)), null);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DyAdjustDialog.show(SettingsActivity.this, label, paddingOf(horizontal),
                        1, 0, 30, "%", new DyAdjustDialog.OnValueChange() {
                            @Override
                            public void onChange(int value) {
                                int h = horizontal ? value : Settings.paddingHPercent(SettingsActivity.this);
                                int vv = horizontal ? Settings.paddingVPercent(SettingsActivity.this) : value;
                                Settings.setPaddingPercent(SettingsActivity.this, h, vv);
                                applyPageInsets();                                  // 实时预览
                                tv.setText(label + "\n" + percentLabel(value));
                            }
                        });
            }
        });
    }

    private int paddingOf(boolean horizontal) {
        return horizontal ? Settings.paddingHPercent(this) : Settings.paddingVPercent(this);
    }

    /** 读本机包版本号（与 MainActivity.versionName 同一口径：都以包信息为准） */
    private String versionName() {
        try {
            return String.valueOf(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    private void refreshCacheSizesAsync() {
        new Thread(new Runnable() {
            @Override public void run() {
                final String browserText = com.dywatch.app.util.CacheManager.formatSize(
                        com.dywatch.app.util.CacheManager.browserCacheSize(SettingsActivity.this));
                final String videoText = com.dywatch.app.cache.ProxyVideoCacheManager.formatSize(
                        com.dywatch.app.cache.ProxyVideoCacheManager.cacheSize(SettingsActivity.this));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        mBrowserCacheText = browserText;
                        mVideoCacheText = videoText;
                        if (mBrowserCacheRow != null) {
                            mBrowserCacheRow.setText("清理网页/内核缓存\n"
                                    + mBrowserCacheText + "（旧内核/网页缓存，不影响登录）");
                        }
                        if (mVideoCacheRow != null) {
                            mVideoCacheRow.setText("清空视频缓存\n"
                                    + mVideoCacheText + "（正在播放的那条会重下）");
                        }
                    }
                });
            }
        }, "settings-cache-size").start();
    }

    /** WebView 运行时版本：兼容 Android 5.x–7.x AOSP/OEM/Chrome 多种内核包 */
    private String webViewInfo() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null) return pi.packageName + " v" + pi.versionName;
            }
            String ver = com.dywatch.app.chat.JsPatchInterceptor.detectWebViewVersion(this);
            return ver != null && !ver.isEmpty() ? "Chrome/" + ver : "未检测到";
        } catch (Throwable t) {
            return "检测失败(" + t.getClass().getSimpleName() + ")";
        }
    }

    private String qualityHint() {
        int q = Settings.qualityMode(this);
        return q == Settings.Q_SAVE ? "540p" : (q == Settings.Q_BALANCED ? "720p" : "1080p");
    }

    /** 边距档位提示：0 就是铺满（真正的档位/步进已移到调节面板，见 addPaddingRow） */
    private static String percentLabel(int v) {
        return v == 0 ? "0%（铺满）" : v + "%";
    }

    private static final float[] SENSITIVITY = {0.5f, 1.0f, 2.0f, 3.0f};

    private static float nextSensitivity(float cur) {
        for (int i = 0; i < SENSITIVITY.length; i++) {
            if (Math.abs(SENSITIVITY[i] - cur) < 0.01f) return SENSITIVITY[(i + 1) % SENSITIVITY.length];
        }
        return 1.0f;
    }

    private String sensitivityLabel() {
        return Settings.rotarySensitivity(this) + "x（转一格滚多少）";
    }

    private static String onOff(boolean b) { return b ? "开" : "关"; }

    /** 设置分组标题：小号、次要色，只负责把长列表分段。 */
    private void section(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_caption));
        tv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_secondary));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(dp(6), dp(8), dp(6), dp(2));
        mRoot.addView(tv);
    }

    /** 普通设置行；onClick 为 null 时只建行不接线（边距行要自己拿到 TextView 做实时刷新） */
    private TextView row(String label, String value, Runnable onClick) {
        return addBase(label + "\n" + value, onClick);
    }

    private void actionRow(String label, String sub, Runnable onClick) {
        addBase(label + "\n" + sub, onClick);
    }

    private void infoRow(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_caption));
        tv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_faint));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(14), dp(12), dp(14));
        mRoot.addView(tv);
    }

    private TextView addBase(String text, final Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_body));
        tv.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_primary));
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        tv.setMinimumHeight(dp(48));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setBackgroundResource(R.drawable.bg_settings_row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(6));
        tv.setLayoutParams(lp);
        if (onClick != null) {
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onClick.run(); }
            });
        }
        mRoot.addView(tv);
        return tv;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private void toast(String s) {
        UiToast.show(this, s);
    }
}
