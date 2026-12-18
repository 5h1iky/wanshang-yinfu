package com.dywatch.app.feed;

// 源自 DKVideoPlayer demo 的 TikTok2Activity（Apache-2.0，Copyright Doikki）——
// 官方推荐的仿抖音实现：VerticalViewPager 上下滑 + AndroidVideoCache 预加载 + 单播放器复用。
// 本项目改写：数据源接入真实 Feed（当前为实测 JSON 固件，M2 数据层接通后换接口）。
// License: Apache-2.0（见 lib/LICENSE-DKVideoPlayer.txt）

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import com.dywatch.app.ui.UiActivity;
import androidx.viewpager.widget.ViewPager;

import com.dywatch.app.R;
import com.dywatch.app.cache.PreloadManager;
import com.dywatch.app.util.AppLog;
import com.dywatch.app.widget.VerticalViewPager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import xyz.doikki.videoplayer.player.VideoView;

public class FeedActivity extends UiActivity implements FeedAdapter.ActionListener {

    /** 当前播放位置 */
    private int mCurPos;
    /**
     * 外部直接塞一批视频来播（「我的」页点喜欢/看过条目时用）。
     * 传了就不自己拉 feed——那批就是本次要刷的全部内容。
     */
    public static final String EXTRA_VIDEO_LIST = "video_list";
    public static final String EXTRA_START_INDEX = "start_index";
    /** 可选：所选列表的后续分页；不传时保留旧版固定列表行为。 */
    public static final String EXTRA_VIDEO_SOURCE = "video_source";
    private VideoSource mSource;
    /** 预置列表模式：不再自动拉推荐流；有 mSource 时仍按原列表翻页。 */
    private boolean mPresetMode;
    /** 应用级缓存：重进页面直接放上次刷到的视频（固件只在真冷启动垫场，杜绝"每次进来都是那 2 条老视频"） */
    private static final List<FeedVideo> sCache = new ArrayList<>();
    private com.dywatch.app.net.DouyinApi mApi;
    /** 全局单例引擎（互动用；懒取，见 engineAction） */
    private com.dywatch.app.chat.ChatEngine mEngine;
    /**
     * 连续多少页"全是看过的内容"。
     *
     * 2026-10-02（代码审计 L5）：老实现每遇到一页全看过的就 300ms 后再拉一页，**没有次数上限**，
     * 而且这一路上既不收转圈也不给任何交代——服务端要是持续返回已看过的内容，
     * 就是"转圈不停 + 静默无限翻页"（用户看到的是卡住，实际在一直耗流量）。
     */
    private int mEmptyPages;
    /** 自动补拉的上限（一页 2~5 条，5 页≈十几条都看过了就停，别无限刷） */
    private static final int MAX_EMPTY_PAGES = 5;
    private volatile boolean mLoading;
    private final List<FeedVideo> mVideoList = new ArrayList<>();
    private FeedAdapter mAdapter;
    private VerticalViewPager mViewPager;
    private PreloadManager mPreloadManager;
    private TikTokController mController;
    private VideoView mVideoView;
    /** 全屏控制层（退出/进度/旋转 + 全屏手势）——挂在播放器容器里，跟着一起进全屏 */
    private FullscreenControlView mFullscreenView;
    /** 全屏状态（跟播放器实际状态同步；由 onPlayerStateChanged 维护） */
    private boolean mFullscreen;
    /** 当前 item 的 TikTokView（全屏时它其实被盖住了，但要同步"进/退全屏"的图标状态） */
    private TikTokView mCurTikTokView;

    /** 当前播放的**原始地址**（走代理时它是被代理的源址，用于降级重播） */
    private String mPlayingRawUrl = "";
    /** 当前这条是否走的是本地代理地址 */
    private boolean mPlayingViaProxy;
    /** 本条是否已经试过一次「代理失败 → 直连重播」（只试一次，防死循环） */
    private boolean mProxyFallbackTried;
    /** 播放代次：换条后旧播放器迟到的 ERROR 不再误重播 */
    private int mPlayToken;
    /**
     * 页面生命周期代次：onDestroy 后所有网络/延时/preload 回调统一失效。
     * （网络线程的 runOnUiThread 不受 removeCallbacks 约束，必须靠代次兜住。）
     */
    private final PlaybackLifecycle mLifecycle = new PlaybackLifecycle();
    /** 播放页统一的主线程延时入口，onDestroy 一次性清空（含 startPlay 重试、自动补拉） */
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    /** 当前是否 onResume~onPause 之间；缓冲结束回调据此阻止后台出声 */
    private boolean mActivityVisible;
    /** 本次暂停是否由切后台/锁屏引起（回前台才自动续播，不把用户手动暂停拉起来） */
    private boolean mPausedForBackground;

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
        // onCreate→onResume 之间可能已经有 post 的 startPlay 执行；先按“可见”处理，
        // 真正的 onPause 会把标志置 false，避免首帧被误判成后台起播而暂停。
        mActivityVisible = true;
        setContentView(R.layout.activity_feed);
        installKernelDebugButton();
        initViewPager();
        initVideoView();
        mPreloadManager = PreloadManager.getInstance(this);

        java.io.Serializable source = getIntent().getSerializableExtra(EXTRA_VIDEO_SOURCE);
        if (source instanceof VideoSource) mSource = (VideoSource) source;

        // 「我的」页可能直接塞一批视频来播（喜欢/看过列表点进来）
        @SuppressWarnings("unchecked")
        java.io.Serializable extra = getIntent().getSerializableExtra(EXTRA_VIDEO_LIST);
        if (extra instanceof java.util.ArrayList) {
            java.util.List<FeedVideo> preset = (java.util.List<FeedVideo>) extra;
            if (!preset.isEmpty()) {
                mPresetMode = true;
                mVideoList.clear();
                mVideoList.addAll(preset);
                mAdapter.notifyDataSetChanged();
                final int start = Math.max(0, Math.min(
                        getIntent().getIntExtra(EXTRA_START_INDEX, 0), preset.size() - 1));
                mViewPager.setCurrentItem(start, false);
                com.dywatch.app.util.AppLog.i("feed", "预置列表播放 " + preset.size()
                        + " 条，从 #" + start + " 开始");
                startPlay(start);
                wireBack();
                return;
            }
        }

        loadFixtureOrCache(); // 冷启动=固件垫场；有缓存=直接放上次的视频（不闪老面孔）
        // 四态反馈：先给"加载中"。首屏要等 Rhino 签名 + 拉流，手表上几秒纯黑屏
        // 会被当成坏了——旧版只有失败/没有更多两态，加载过程没有任何交代。
        showHint("正在拉取视频…");
        loadFeed();           // 主源：原生 tab/feed（实测 2026-09-26：PC 推荐页换条时调的就是这个 endpoint，10 屏 55 条零重复）
        wireBack();
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!isAlive()) return;
                startPlay(0);
            }
        });
    }

    /** 页面仍未销毁且没有正在结束。所有跨线程回调的第一道闸。 */
    private boolean isAlive() {
        return !mLifecycle.isDestroyed() && !isFinishing() && !isDestroyed();
    }

    /** 指定代次仍然有效（捕获后经过线程切换/延时，再校验一次）。 */
    private boolean isAlive(int generation) {
        return mLifecycle.isValid(generation) && !isFinishing() && !isDestroyed();
    }

    /** 返回键已收进播放面板（TikTokView 的点击暂停界面），不再常驻画面。 */
    private void wireBack() {
        // 页面级返回逻辑统一走 onBack()：全屏时先退全屏，否则退出播放页。
    }

    @Override
    public void onBack() {
        if (mVideoView != null && mVideoView.isFullScreen()) {
            exitFullscreen();
        } else {
            finish();
        }
    }

    /**
     * 四态反馈统一出口：有事说事，没事收起来——刷视频页全屏，
     * 提示行常驻会一直压在画面上。
     */
    private void showHint(String text) {
        android.widget.TextView hint = findViewById(R.id.tv_feed_hint);
        if (hint == null) return;
        hint.setText(text);
        hint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        android.widget.TextView hint = findViewById(R.id.tv_feed_hint);
        if (hint != null) hint.setVisibility(View.GONE);
    }

    /** 网络优先加载真实 Feed（M2 数据层），失败回退固件。分页：抖音每页只回 2~5 条 */
    private void loadFeed() {
        loadMore(true);
    }

    /** 懒建 DouyinApi（签名 JS + 登录态 + 持久游标）；只在后台线程调 */
    private com.dywatch.app.net.DouyinApi ensureApi() throws Exception {
        if (mApi != null) return mApi;
        java.util.List<String> js = java.util.Arrays.asList(
                readAll(getAssets().open("sign/utils.js")),
                readAll(getAssets().open("sign/sm3.js")),
                readAll(getAssets().open("sign/vm_decode.js")));
        mApi = new com.dywatch.app.net.DouyinApi(new com.dywatch.app.sign.Signer(js));
        // 画质偏好来自设置页
        com.dywatch.app.net.DouyinApi.sQuality = com.dywatch.app.ui.Settings.qualityMode(this);
        // 带登录态拉流（个性化推荐）与互动身份
        mApi.setSessionCookie(com.dywatch.app.login.LoginManager.getCookies(this));
        // 翻页游标持久化：从上次进度继续（否则每次进页面都拉第1页=同样视频）
        mApi.setRefreshIndex(getSharedPreferences("feed_state", MODE_PRIVATE).getInt("refresh_index", 0));
        return mApi;
    }

    private void loadMore(final boolean first) {
        if (mPresetMode) {
            loadMoreFromSource();
            return;
        }
        // 页面已经在关：别再起新的网络请求（补拉的延时任务会走到这里）
        if (!isAlive()) return;
        if (mLoading) return;
        mLoading = true;
        final int generation = mLifecycle.capture();
        // 首屏要等签名 + 拉流（手表上更久），内容区正中给个在转的圈
        if (first) com.dywatch.app.ui.Loading.show(this, true);
        com.dywatch.app.util.AppLog.i("feed", "拉取下一页（已 " + mVideoList.size() + " 条）");
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!mLifecycle.isValid(generation)) return;
                try {
                    final java.util.List<FeedVideo> list = ensureApi().fetchFeed(10);
                    // 游标落盘 + 登录态标记进日志（验证个性化）
                    getSharedPreferences("feed_state", MODE_PRIVATE).edit()
                            .putInt("refresh_index", mApi.getRefreshIndex()).apply();
                    com.dywatch.app.util.AppLog.i("feed", "本页拿到 " + list.size() + " 条（游标="
                            + mApi.getRefreshIndex() + " 登录态=" + com.dywatch.app.login.LoginManager.hasSession(FeedActivity.this) + "）");
                    // 封面/头像是否真的解析出来了：这两个字段以前都是坏的（封面被拼成播放端点、
                    // 头像压根没解析），光看"拉到几条"完全看不出来——必须单独记账才能验证。
                    int cov = 0, ava = 0;
                    for (FeedVideo v : list) {
                        if (v.coverUrl != null && !v.coverUrl.isEmpty()) cov++;
                        if (v.authorAvatar != null && !v.authorAvatar.isEmpty()) ava++;
                    }
                    com.dywatch.app.util.AppLog.i("feed", "本页封面 " + cov + "/" + list.size()
                            + " 条、作者头像 " + ava + "/" + list.size() + " 条");
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive(generation)) return;
                            mLoading = false;
                            // 列表里若还混着固件/缓存项（URL 是几小时甚至上次会话烤的，签名早过期→必死链），
                            // 首批真数据到货就整批换掉，否则播放器会一直卡在 #0 那个放不出画面的垫场项上。
                            boolean hasStale = false;
                            for (FeedVideo v : mVideoList) {
                                if (v.awemeId == null || v.awemeId.isEmpty()) { hasStale = true; break; }
                            }
                            int added = applyNewItems(list, first || hasStale);
                            com.dywatch.app.util.AppLog.i("feed", "新面孔 " + added + "/" + list.size()
                                    + " 条（共 " + mVideoList.size() + "）");
                            // notifyDataSetChanged 会重建页面视图 → 无条件重挂当前播放
                            startPlay(mViewPager.getCurrentItem());
                            if (list.isEmpty()) {
                                mEmptyPages = 0;
                                showHint("没有更多了");
                                com.dywatch.app.ui.Loading.show(FeedActivity.this, false);
                            } else if (added == 0) {
                                // 本页全是看过的内容 → 自动补拉下一页（有上限，见 MAX_EMPTY_PAGES）
                                mEmptyPages++;
                                com.dywatch.app.util.AppLog.i("feed", "本页全为看过内容，自动补拉（第 "
                                        + mEmptyPages + "/" + MAX_EMPTY_PAGES + " 页）");
                                if (mEmptyPages >= MAX_EMPTY_PAGES) {
                                    // 到顶：必须收圈 + 明确交代。老实现这里什么都不做，
                                    // 用户看到的是"转圈永远不停、流量一直在跑"。
                                    com.dywatch.app.util.AppLog.i("feed", "连续 " + MAX_EMPTY_PAGES
                                            + " 页全为看过内容，停止自动补拉");
                                    showHint("这一批都看过了，稍后再来");
                                    com.dywatch.app.ui.Loading.show(FeedActivity.this, false);
                                } else {
                                    mMainHandler.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (!isAlive(generation)) return;
                                            loadMore(false);
                                        }
                                    }, 300);
                                }
                            } else {
                                mEmptyPages = 0;
                                // 有内容就不占画面（全屏刷视频，提示行压在画面上很碍事）
                                clearHint();
                                com.dywatch.app.ui.Loading.show(FeedActivity.this, false);
                            }
                        }
                    });
                } catch (Exception e) {
                    com.dywatch.app.util.AppLog.i("feed", "网络加载失败: " + e);
                    final String err = String.valueOf(e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive(generation)) return;
                            mLoading = false;
                            mEmptyPages = 0;   // 失败就重新开始计数，别把上一次的失败算进上限
                            com.dywatch.app.ui.Loading.show(FeedActivity.this, false);
                            if (first) loadFixtureOrCache();
                            showHint((first ? "网络加载失败，已回退内置数据。\n" : "翻页失败: ") + err);
                        }
                    });
                }
            }
        }, "feed-load").start();
    }

    /** 来源流追加：不能经过推荐流的“已看过”过滤，更不能替换成推荐内容。 */
    private void loadMoreFromSource() {
        loadMoreFromSource(0);
    }

    /**
     * @param emptyPages 已连续拿到的"全重复页"数量（见下）
     *
     * ⚠️ 2026-11-07 审计 M9：原来"一页全是重复"就直接收工 —— 而列表没变长，
     *    用户滚到底也很难再触发下一次 onPageSelected，后面的内容永远到不了。
     *    现在对空页做**有上限的连续补拉**，并检测游标是否前进（游标不动就停，防死循环）。
     */
    private void loadMoreFromSource(final int emptyPages) {
        if (mSource == null || !mSource.hasMore || mLoading || !isAlive()) return;
        mLoading = true;
        final int generation = mLifecycle.capture();
        new Thread(() -> {
            if (!mLifecycle.isValid(generation)) return;
            try {
                final int sizeBefore = mVideoList.size();
                final java.util.List<FeedVideo> page = mSource.next(ensureApi());
                runOnUiThread(() -> {
                    if (!isAlive(generation)) return;
                    mLoading = false;
                    java.util.List<FeedVideo> fresh = new java.util.ArrayList<>();
                    for (FeedVideo v : page) {
                        boolean duplicate = false;
                        for (FeedVideo old : mVideoList) {
                            if (old.awemeId.equals(v.awemeId)) { duplicate = true; break; }
                        }
                        if (!duplicate) fresh.add(v);
                    }
                    mVideoList.addAll(fresh);
                    mAdapter.notifyDataSetChanged();
                    startPlay(mViewPager.getCurrentItem());
                    AppLog.i("feed", "来源流续拉 +" + fresh.size() + "（本页 " + page.size() + " 条），共 "
                            + mVideoList.size() + "，hasMore=" + mSource.hasMore
                            + (emptyPages > 0 ? "，连续重复页=" + (emptyPages + 1) : ""));
                    if (!fresh.isEmpty()) {
                        mEmptyPages = 0;
                        return;
                    }
                    // 拿到的全是重复（或空页）
                    if (!mSource.hasMore) {
                        showHint("没有更多了");
                        return;
                    }
                    // 游标没前进 = 服务端在重复吐同一页 → 停，别无限请求
                    boolean cursorStuck = mVideoList.size() == sizeBefore && page.isEmpty() && emptyPages >= 1;
                    if (cursorStuck || emptyPages + 1 >= MAX_EMPTY_PAGES) {
                        showHint("没有更多了");
                        AppLog.i("feed", "来源流连续 " + (emptyPages + 1) + " 页无新内容，停止续拉");
                        return;
                    }
                    // 预算内补拉下一页（稍微延迟，别把读接口打满）
                    mMainHandler.postDelayed(() -> {
                        if (!isAlive(generation)) return;
                        loadMoreFromSource(emptyPages + 1);
                    }, 600);
                });
            } catch (Exception e) {
                AppLog.i("feed", "来源流翻页失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (!isAlive(generation)) return;
                    mLoading = false;
                    showHint(com.dywatch.app.net.DouyinApi.friendlyMessage(e));
                });
            }
        }, "source-feed-load").start();
    }

    private void initVideoView() {
        mVideoView = new VideoView(this);
        mVideoView.setLooping(true);
        // 竖屏视频居中裁剪、横屏默认显示（demo 的 TikTokRenderView 行为）
        mVideoView.setRenderViewFactory(TikTokRenderViewFactory.create());
        mController = new TikTokController(this);
        mVideoView.setVideoController(mController);

        // 全屏控制层（软件内问题 ⑤）：作为"非游离"组件挂进 controller（false = 视图交给 controller 管理），
        // 这样它就在 mPlayerContainer 内部 → 进全屏时跟着容器一起搬到 DecorView，不会被留在 ViewPager 里。
        // 它自己只在 PLAYER_FULL_SCREEN 时可见（见 FullscreenControlView.onPlayerStateChanged），
        // 所以非全屏时对信息流零影响（包括触摸）。
        mFullscreenView = new FullscreenControlView(this);
        mController.addControlComponent(mFullscreenView, false);
        mFullscreenView.setListener(new FullscreenControlView.Listener() {
            @Override public void onExitFullscreen() {
                exitFullscreen();
            }

            @Override public void onRotate() {
                toggleRotation();
            }
        });
        // 渲染视图每次换条会重建，所以给"取"的入口而不是缓存一个引用
        mFullscreenView.setRenderTargetProvider(new FullscreenControlView.RenderTargetProvider() {
            @Override public View get() {
                return mVideoView == null ? null : mVideoView.getRenderView();
            }
        });
        // 播放器状态全量落日志（真机教训：拉流失败被静默吞掉=只显封面，无日志根本查不出）
        mVideoView.addOnStateChangeListener(new VideoView.OnStateChangeListener() {
            @Override
            public void onPlayerStateChanged(int playerState) {
                if (mLifecycle.isDestroyed()) return;
                com.dywatch.app.util.AppLog.i("feed", "播放器状态: " + playerStateName(playerState));
                // 全屏状态跟**实际**走（软件内问题 ⑤）：进全屏的不一定是我们点的那个键——
                // dkplayer 的传感器监听在横屏时也会自动进全屏（见 BaseVideoController.onOrientationLandscape）。
                // 所以内缩清零 / 图标 / 缩放复位都挂在这里，而不是只挂在按钮回调里。
                boolean full = playerState == VideoView.PLAYER_FULL_SCREEN;
                if (full != mFullscreen) {
                    mFullscreen = full;
                    if (full) {
                        getWindow().getDecorView().getRootView().setPadding(0, 0, 0, 0);
                        if (getOverlayHost() != null) getOverlayHost().setPadding(0, 0, 0, 0);
                    } else {
                        applyPageInsets();                                  // 按设置重放圆屏内缩
                        if (mFullscreenView != null) mFullscreenView.resetZoom();
                    }
                    if (mCurTikTokView != null) mCurTikTokView.setFullscreenState(full);
                    com.dywatch.app.util.AppLog.i("feed", "全屏状态变更："
                            + (full ? "进入（内缩清零）" : "退出（内缩已重放）"));
                }
            }

            @Override
            public void onPlayStateChanged(int playState) {
                if (mLifecycle.isDestroyed()) return;
                com.dywatch.app.util.AppLog.i("feed", "播放状态: " + playerStateName(playState));
                if (playState == VideoView.STATE_PLAYING && mPlayingViaProxy) {
                    com.dywatch.app.cache.ProxyVideoCacheManager.noteProxyPlaybackSuccess();
                }
                // 页面已经不可见（Home/锁屏/被全屏页面盖住）：缓冲结束后绝不能让声音自己响起来。
                // 这里再兜一次，覆盖 onPause 时还在 PREPARING、之后才真正开始播放的情况。
                if (!mActivityVisible
                        && (playState == VideoView.STATE_PLAYING || playState == VideoView.STATE_BUFFERING)) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (mLifecycle.isDestroyed() || mActivityVisible || mVideoView == null) return;
                            mPausedForBackground = true;
                            mVideoView.pause();
                            com.dywatch.app.util.AppLog.i("feed", "页面不可见，拦截后台起播");
                        }
                    });
                }
                if (playState == VideoView.STATE_ERROR) {
                    // dkplayer 的 STATE_ERROR(-1) 只走这条回调（BaseVideoView.setPlayState），
                    // 不会出现在 onPlayerStateChanged（那里只有 PLAYER_NORMAL/FULL_SCREEN/TINY_SCREEN）。
                    // post 一拍再重播：避免在状态分发里同步 release()/setUrl() 造成重入。
                    final int token = mPlayToken;
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive() || token != mPlayToken) return;   // 页面销毁/用户已经滑走
                            if (!fallbackToDirectPlay()) {
                                com.dywatch.app.util.AppLog.i("feed", "播放失败且无法降级，等用户滑动");
                            }
                        }
                    });
                }
            }
        });
    }

    /**
     * 播放失败的兜底降级（缓存链路的最后一层）。
     *
     * 触发条件：这一条本来走的是代理，且还没降级过。
     * 做法：停掉这条的预加载、删掉坏缓存（既然播不出来，它就是坏的——不删的话
     * 下次 getPlayUrl 看到它已过 256KB 门槛，还会把播放送回代理），改直连重播一次。
     *
     * 为什么必须有这一层：代理地址是本机 127.0.0.1 上的一个小服务，失败模式很多——
     * 缓存写到一半断了、源站拒绝续传、端口被系统回收、磁盘写满……这些都不是内容的问题，
     * 直连大概率能播。没有这一层，用户看到的就是"这个视频打不开"。
     *
     * ⚠️ 只降级一次：直连还失败就说明确实是内容/网络的问题，再试只会死循环重播。
     */
    private boolean fallbackToDirectPlay() {
        if (!isAlive() || !mPlayingViaProxy || mProxyFallbackTried || mPlayingRawUrl.isEmpty()) return false;
        mProxyFallbackTried = true;
        final String rawUrl = mPlayingRawUrl;
        // ⚠️ 2026-11-07：release() 前必须抓住当前位置。老实现 release → setUrl → start
        // 会从 0 重播，用户看到的正是「播到一半失败后，再点播放又从开头开始/后半段永远打不开」。
        final long resumePosition = mVideoView == null ? 0 : mVideoView.getCurrentPosition();
        com.dywatch.app.util.AppLog.i("feed", "代理播放失败 → 删掉坏缓存，改直连重播，恢复位置 "
                + (resumePosition / 1000) + "s");
        // 先停预加载：否则删完缓存，后台任务可能立刻把同一个坏文件写回来
        if (mPreloadManager != null) mPreloadManager.removePreloadTask(rawUrl);
        com.dywatch.app.cache.ProxyVideoCacheManager.evict(this, rawUrl);
        com.dywatch.app.cache.ProxyVideoCacheManager.noteProxyPlaybackFailure();
        try {
            mVideoView.release();
            // 删完坏缓存后由 getPlayUrl 重新决定：缓存已不够门槛，它会自然给出直连
            String retryUrl = mPreloadManager == null ? rawUrl : mPreloadManager.getPlayUrl(rawUrl);
            mPlayingViaProxy = !retryUrl.equals(rawUrl);
            mVideoView.setUrl(retryUrl, com.dywatch.app.net.DouyinApi.playHeaders());
            // setUrl 会清零续播位置，这里显式恢复到出错瞬间的位置
            if (resumePosition > 0) {
                mVideoView.skipPositionWhenPlay(
                        (int) Math.min(Integer.MAX_VALUE, resumePosition));
            }
            // release() 会走 STATE_IDLE → 控制器摘掉 isDissociate=true 的组件（TikTokView 就是），
            // 重播前必须重新挂上，否则这条的按钮/进度不再跟播放状态同步。
            if (mCurTikTokView != null) {
                mController.addControlComponent(mCurTikTokView, true);
            }
            mVideoView.start();
            if (!mActivityVisible) {
                // 后台发生的降级重播也不能出声：PREPARING 阶段先记暂停意图。
                mPausedForBackground = true;
                mVideoView.pause();
            }
        } catch (Throwable e) {
            com.dywatch.app.util.AppLog.i("feed", "降级重播失败：" + e);
        }
        return true;
    }

    private static String playerStateName(int s) {
        switch (s) {
            case VideoView.STATE_IDLE: return "IDLE";
            case VideoView.STATE_PREPARING: return "PREPARING(缓冲中)";
            case VideoView.STATE_PREPARED: return "PREPARED";
            case VideoView.STATE_PLAYING: return "PLAYING(首帧已渲染)";
            case VideoView.STATE_PAUSED: return "PAUSED";
            case VideoView.STATE_BUFFERING: return "BUFFERING";
            case VideoView.STATE_BUFFERED: return "BUFFERED";
            case VideoView.STATE_PLAYBACK_COMPLETED: return "COMPLETED";
            case VideoView.STATE_ERROR: return "ERROR(播放失败)";
            default: return "state=" + s;
        }
    }

    /**
     * 内核构建专用：右上角放一个小按钮，点一下把内核（GeckoView）那层视图显示出来，再点收回。
     *
     * 为什么需要：内核层平时是全透明的，用户根本看不到里面渲染成什么样。排查"页面空白/登录墙/
     * 被风控降级"时，亲眼看一眼比十行日志有用。webview 构建里 KernelSeam.enabled()==false，
     * 这个方法直接返回，不装按钮。
     */
    private void installKernelDebugButton() {
        boolean debuggable = (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!com.dywatch.app.kernel.KernelSeam.enabled() || !debuggable) {
            return;
        }
        final android.widget.TextView btn = new android.widget.TextView(this);
        btn.setText("内核");
        btn.setTextSize(12);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundColor(0x99000000);
        btn.setPadding(20, 10, 20, 10);
        final boolean[] shown = {false};
        btn.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                shown[0] = !shown[0];
                com.dywatch.app.kernel.KernelSeam.debugVisible(FeedActivity.this, shown[0]);
                btn.setText(shown[0] ? "收回" : "内核");
                btn.bringToFront();   // 内核层被提到最前时会把按钮盖住，这里再把按钮提回来
                android.widget.Toast.makeText(FeedActivity.this,
                        shown[0] ? "显示内核页面（点「收回」返回）" : "已收回内核页面",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        try {
            android.view.ViewGroup root = findViewById(android.R.id.content);
            if (root == null) {
                return;
            }
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            lp.topMargin = 10;
            lp.rightMargin = 10;
            root.addView(btn, lp);
        } catch (Throwable t) {
            com.dywatch.app.util.AppLog.i("kernel", "内核调试按钮添加失败: " + t);
        }
    }

    private void initViewPager() {
        mViewPager = findViewById(R.id.vvp);
        mViewPager.setOffscreenPageLimit(3);
        mAdapter = new FeedAdapter(mVideoList, this);
        mViewPager.setAdapter(mAdapter);
        mViewPager.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mViewPager.setOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {

            private int mCurItem;
            private boolean mIsReverseScroll;

            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                if (position == mCurItem) {
                    return;
                }
                mIsReverseScroll = position < mCurItem;
            }

            @Override
            public void onPageSelected(final int position) {
                if (position == mCurPos) return;
                final int generation = mLifecycle.capture();
                final int playToken = mPlayToken;
                // 等 ViewPager populate 完成（新页实例化）再挂播放器。
                // ⚠️ 2026-11-07：post 期间用户可能又滑走/页面可能销毁，回调必须校验
                // 代次、播放代次和「当前仍是这一页」，否则旧页的播放器会抢挂到新页上。
                mMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!isAlive(generation) || playToken != mPlayToken) return;
                        if (mViewPager == null || mViewPager.getCurrentItem() != position) return;
                        startPlay(position);
                    }
                });
                // 快到底时预取下一页
                if ((!mPresetMode || mSource != null) && position >= mVideoList.size() - 2) {
                    loadMore(false);
                }
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (!isAlive() || mPreloadManager == null) return;
                if (state == VerticalViewPager.SCROLL_STATE_DRAGGING) {
                    mCurItem = mViewPager.getCurrentItem();
                }
                if (state == VerticalViewPager.SCROLL_STATE_IDLE) {
                    mPreloadManager.resumePreload(mCurPos, mIsReverseScroll);
                } else {
                    mPreloadManager.pausePreload(mCurPos, mIsReverseScroll);
                }
            }
        });
    }

    private void startPlay(int position) {
        startPlay(position, 0);
    }

    /**
     * 挂载播放器到指定页。两个真机踩过的坑：
     * ① notifyDataSetChanged 会重建当前页视图、冲掉已挂的播放器 → 数据变更后必须重挂；
     * ② onPageSelected 时新页可能尚未实例化 → 找不到视图不能静默放弃，要重试。
     */
    private void startPlay(final int position, final int attempt) {
        if (!isAlive() || mViewPager == null) return;
        if (position < 0 || position >= mVideoList.size()) return;
        // 旧页的延时重试/迟到的 onPageSelected 不允许抢当前页的播放器
        if (mViewPager.getCurrentItem() != position) return;
        final FeedVideo pending = mVideoList.get(position);
        if (pending.playUrl.isEmpty() && !pending.awemeId.isEmpty()) {
            resolveAndPlayDetail(position, pending.awemeId);
            return;
        }
        if (pending.playUrl.isEmpty()) {
            showHint("这条视频没有可用播放地址");
            return;
        }
        int count = mViewPager.getChildCount();
        for (int i = 0; i < count; i++) {
            View itemView = mViewPager.getChildAt(i);
            FeedAdapter.ViewHolder viewHolder = (FeedAdapter.ViewHolder) itemView.getTag();
            if (viewHolder != null && viewHolder.mPosition == position) {
                mPlayToken++;
                mPausedForBackground = false;
                mVideoView.release();
                if (mVideoView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) mVideoView.getParent()).removeView(mVideoView);
                }

                FeedVideo video = mVideoList.get(position);
                // 播放即记账（真正的"看过"信号，喂给 SeenStore 做跨会话去重）
                if (video.awemeId != null && !video.awemeId.isEmpty()) {
                    SeenStore.markSeen(this, java.util.Collections.singletonList(video.awemeId));
                    // 同一件事的第二个用途：给「我的」页的"看过"列表留一份可读记录
                    // （去重账本只存 id，显示要标题和封面，所以另存一份）
                    HistoryStore.mark(this, video.awemeId, video.title, video.coverUrl);
                }
                String playUrl = mPreloadManager.getPlayUrl(video.playUrl);
                // 记下降级重播需要的三样东西（见 fallbackToDirectPlay）
                mPlayingRawUrl = video.playUrl;
                mPlayingViaProxy = !playUrl.equals(video.playUrl);
                mProxyFallbackTried = false;
                mVideoView.setUrl(playUrl, com.dywatch.app.net.DouyinApi.playHeaders());
                mController.addControlComponent(viewHolder.mTikTokView, true);
                // 全屏入口接线（每个 item 的 TikTokView 都要接：换条后拿到的是新的实例）
                viewHolder.mTikTokView.setOnFullscreenClickListener(new TikTokView.OnFullscreenClick() {
                    @Override public void onFullscreenClick() {
                        if (mVideoView.isFullScreen()) {
                            exitFullscreen();
                        } else {
                            enterFullscreen();
                        }
                    }
                });
                viewHolder.mTikTokView.setFullscreenState(mVideoView.isFullScreen());
                mCurTikTokView = viewHolder.mTikTokView;
                viewHolder.mPlayerContainer.addView(mVideoView, 0);
                mVideoView.start();
                // ⚠️ 页面已不可见（Home/锁屏/被别的页面盖住）才走到这里：绝不允许出声。
                // start() 后仍处 PREPARING，pause() 会记下暂停意图，首帧渲染时真正停住；
                // 回到 onResume 只恢复「因切后台而暂停」的，用户手动暂停的不会被拉起来。
                if (!mActivityVisible) {
                    mPausedForBackground = true;
                    mVideoView.pause();
                    com.dywatch.app.util.AppLog.i("feed", "页面不可见，本次起播改为静默挂起");
                }
                mCurPos = position;
                com.dywatch.app.util.AppLog.i("feed", "开始播放 #" + position + " " + playUrl.substring(0, Math.min(40, playUrl.length())));
                return;
            }
        }
        // 页面视图还没实例化/刚被重建 → 延时重试
        if (attempt < 6) {
            com.dywatch.app.util.AppLog.i("feed", "页视图未就绪，重试挂载 #" + position + " (第" + attempt + "次)");
            final int tokenAtSchedule = mPlayToken;
            mMainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    // 页面销毁 / 用户滑走 / 已有新的挂载成功 → 本次重试作废
                    if (!isAlive() || tokenAtSchedule != mPlayToken) return;
                    if (mViewPager == null || mViewPager.getCurrentItem() != position) return;
                    startPlay(position, attempt + 1);
                }
            }, 250);
        } else {
            com.dywatch.app.util.AppLog.i("feed", "挂载失败，放弃 #" + position);
        }
    }

    /** 「看过」/通知只带 aweme_id：滑到该条时单条换址，不一次并发打一批。 */
    private final java.util.Set<String> mDetailInFlight = new java.util.HashSet<>();
    private void resolveAndPlayDetail(final int position, final String awemeId) {
        if (!mDetailInFlight.add(awemeId)) return;
        final int generation = mLifecycle.capture();
        showHint("正在取回播放地址…");
        new Thread(() -> {
            if (!mLifecycle.isValid(generation)) return;
            try {
                final FeedVideo full = ensureApi().fetchDetail(awemeId);
                runOnUiThread(() -> {
                    if (!isAlive(generation)) return;
                    mDetailInFlight.remove(awemeId);
                    for (int i = 0; i < mVideoList.size(); i++) {
                        if (awemeId.equals(mVideoList.get(i).awemeId)) {
                            mVideoList.set(i, full);
                            break;
                        }
                    }
                    mAdapter.notifyDataSetChanged();
                    clearHint();
                    // 用户在取址期间滑走了：只更新数据，不抢当前页的播放器
                    if (mViewPager != null && mViewPager.getCurrentItem() == position) {
                        startPlay(position);
                    }
                });
            } catch (Exception e) {
                AppLog.i("feed", "详情换址失败: " + e.getClass().getSimpleName());
                runOnUiThread(() -> {
                    if (!isAlive(generation)) return;
                    mDetailInFlight.remove(awemeId);
                    showHint(com.dywatch.app.net.DouyinApi.friendlyMessage(e));
                });
            }
        }, "detail-resolve").start();
    }

    /**
     * 真冷启动的垫场数据（M2 时代的接口快照）。
     *
     * ⚠️ 2026-09-27 复盘：固件里的签名播放 URL 几小时就过期（代码注释自己写着"必死链"），
     * 而真冷启动如今已极少走到这里——首屏失败会 showHint"网络加载失败"并自动重试，
     * 垫几条黑屏死链反而是负体验。所以改成**空列表 + 提示**，不再读死链固件。
     * （固件文件保留在 assets 里，等哪天要做"离线演示模式"再启用。）
     */
    private void loadFixture() {
        applyNewItems(new java.util.ArrayList<FeedVideo>(), false);
        showHint("正在连接网络，首次加载需要几秒…");
    }

    /**
     * 列表变更单一入口：过滤（看过/重复）→ 入列 → 记账 → 缓存同步 → 通知。
     * ⚠️ 所有对 mVideoList 的批量改动必须走这里（真机教训：散落多处的列表改动
     * 难审计，4 次 IndexOutOfBounds 闪退即源于变更与回收的竞态）。
     * @return 实际新增条数
     */
    private int applyNewItems(java.util.List<FeedVideo> incoming, boolean replace) {
        // 先算后换（原子语义）：accepted 全部算妥才动列表——杜绝"清空后全被过滤=空屏"
        java.util.List<FeedVideo> accepted = new java.util.ArrayList<>();
        java.util.List<String> acceptedIds = new java.util.ArrayList<>();
        for (FeedVideo v : incoming) {
            if (SeenStore.isSeen(this, v.awemeId)) continue;
            boolean dup = false;
            // replace=整批换血，无需比对旧列表；append=连旧列表一起去重
            if (!replace) {
                for (FeedVideo old : mVideoList) {
                    if (old.awemeId != null && old.awemeId.equals(v.awemeId)) { dup = true; break; }
                }
            }
            if (!dup) {
                for (FeedVideo a : accepted) {
                    if (a.awemeId != null && a.awemeId.equals(v.awemeId)) { dup = true; break; }
                }
            }
            if (!dup) {
                accepted.add(v);
                acceptedIds.add(v.awemeId);
            }
        }
        if (replace && accepted.isEmpty()) {
            // 整批都是看过的内容 → 保持现状不空屏，交由调用方补拉
            com.dywatch.app.util.AppLog.i("feed", "整批为看过内容，保持现状待补拉");
            return 0;
        }
        if (replace) mVideoList.clear();
        mVideoList.addAll(accepted);
        // ⚠️ 2026-11-07 审计 M4：**不要**在这里批量 markSeen。
        //    原来整页十几条在"接受"时就全记成已看过，用户只看第一条就退出，
        //    剩下十几条下次被过滤掉 → 表现为"推荐总是不够看/一直空翻页"。
        //    真正的记账在 startPlay 里（确实开始播放那一条才算看过）。
        //    这里只清 acceptedIds 的引用，避免"没用变量"的误解——下面缓存仍要用 mVideoList。
        acceptedIds.clear();
        // 应用级缓存：重进页面直接接着放（不再闪固件老视频）
        if (!mVideoList.isEmpty()) {
            sCache.clear();
            sCache.addAll(mVideoList);
        }
        mAdapter.notifyDataSetChanged();
        return accepted.size();
    }

    /** 进页面垫场：有应用级缓存=放上次刷到的视频（不闪老面孔）；真冷启动才用固件 */
    private void loadFixtureOrCache() {
        if (!sCache.isEmpty()) {
            // 缓存回放=恢复现状（这些都已记账），不走"新面孔"过滤
            mVideoList.clear();
            mVideoList.addAll(sCache);
            mAdapter.notifyDataSetChanged();
            com.dywatch.app.util.AppLog.i("feed", "载入缓存 " + mVideoList.size() + " 条");
            return;
        }
        loadFixture();
    }

    private static String readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---- 互动（操作栏）：乐观更新 + 后台直写（用户已授权直写尝试，KICK 则重登）----

    @Override
    public void onLike(final FeedVideo video, final FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            android.widget.Toast.makeText(this, "示例视频不支持互动", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean target = !video.liked;
        if (actionBusy("like", video.awemeId)) return;
        video.liked = target;
        video.diggCount += target ? 1 : -1;
        if (video.diggCount < 0) video.diggCount = 0;
        FeedAdapter.bindActions(holder, video);
        AppLog.i("feed", "点赞 " + (target ? "＋1" : "取消") + " aweme=" + video.awemeId);
        engineAction("like", video, holder, target, true);
    }

    @Override
    public void onComment(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            android.widget.Toast.makeText(this, "示例视频没有评论", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Intent it = new Intent(this, com.dywatch.app.chat.CommentActivity.class);
        it.putExtra(com.dywatch.app.chat.CommentActivity.EXTRA_AWEME_ID, video.awemeId);
        startActivity(it);
    }

    @Override
    public void onCollect(final FeedVideo video, final FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            android.widget.Toast.makeText(this, "示例视频不支持互动", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean target = !video.collected;
        if (actionBusy("collect", video.awemeId)) return;
        video.collected = target;
        FeedAdapter.bindActions(holder, video);
        AppLog.i("feed", "收藏 " + (target ? "收藏" : "取消") + " aweme=" + video.awemeId);
        engineAction("collect", video, holder, target, false);
    }

    /**
     * 分享（2026-09-27 补做）。
     *
     * 实现取舍：手表上没有几个能接收 ACTION_SEND 的应用，弹系统分享面板大概率是
     * "无应用可处理"——所以这里落成「复制作品链接到剪贴板」，这是手表上真正可用的分享路径：
     * 复制后到手机上粘贴即可发给别人。零风控、零依赖、任何设备都成立。
     * （若之后要"分享给私信好友"，那是另一件事：需要会话选择器 + 引擎发送，见工作日志待办。）
     */
    @Override
    public void onShare(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            android.widget.Toast.makeText(this, "示例视频没有分享链接", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String url = "https://www.douyin.com/video/" + video.awemeId;
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                android.widget.Toast.makeText(this, "本机没有剪贴板服务", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            cm.setPrimaryClip(android.content.ClipData.newPlainText("抖音作品链接", url));
            // 手表屏窄，toast 只报结果，不把整条 URL 铺出来
            android.widget.Toast.makeText(this, "链接已复制，去手机粘贴分享", android.widget.Toast.LENGTH_SHORT).show();
            AppLog.i("feed", "分享=复制链接 aweme=" + video.awemeId + " url=" + url);
        } catch (Throwable t) {
            // 个别 ROM 的剪贴板服务会抛（权限/厂商改），不能让分享把页面搞崩
            AppLog.i("feed", "分享失败：" + t);
            android.widget.Toast.makeText(this, "复制失败：" + t.getClass().getSimpleName(),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 点作者头像 → 进主页。作者主页是纯只读（作品列表 + 用户信息），
     * 走原生 API 直连，不动 WebView 引擎。
     */
    @Override
    public void onAvatar(FeedVideo video) {
        if (video.authorSecUid == null || video.authorSecUid.isEmpty()) {
            android.widget.Toast.makeText(this, "拿不到作者信息（示例视频不支持）",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Intent it = new Intent(this, com.dywatch.app.ui.UserActivity.class);
        it.putExtra(com.dywatch.app.ui.UserActivity.EXTRA_SEC_UID, video.authorSecUid);
        it.putExtra(com.dywatch.app.ui.UserActivity.EXTRA_NAME, video.authorName);
        startActivity(it);
        AppLog.i("feed", "进作者主页 " + video.authorName);
    }

    /**
     * 同一条视频的同一个互动在途时不接受第二次。必须在"乐观翻转"之前拦：翻转发生在
     * 调用 engineAction 之前，拦在里面会留下翻了却没人回滚的 UI（桥侧 __inFlight
     * 只挡 JS 那层，挡不住这里已经翻掉的显示）。
     *
     * ⚠️ 2026-09-27 修：原先是一个 String 单槽（mActionBusy = "like:xxx"），
     * 于是「同一条视频先点赞、再收藏」会把槽覆盖成 "collect:xxx"，
     * 而点赞那条的 30s 兜底定时器判的是 endsWith(":"+awemeId) —— 它会把**收藏**的
     * 在途标记提前清掉，收藏就能被重复提交。改成按 key 独立记账。
     *
     * ⚠️ 2026-10-02 修（代码审计 M17）：值从"布尔"变成**请求号**。
     * 原因是引擎侧的回调槽也被第二次互动顶掉了：点赞的结果会被当成收藏的结果处理
     * （弹错 toast、回滚错的状态），而收藏的结果谁都收不到、只能等 30 秒兜底，
     * 界面上留下"看着已收藏、其实没收藏"的假状态。现在每次互动带一个请求号，
     * 引擎按请求号把结果投回本次调用自己的闭包，互不干扰。
     */
    private final java.util.Map<String, String> mActionsInFlight = new java.util.HashMap<>();

    /** 互动超时兜底专用 Handler：onDestroy 一次性清空，免得定时器抱着已销毁的页面不放 */
    private final android.os.Handler mActionTimeout = new android.os.Handler(android.os.Looper.getMainLooper());

    private boolean actionBusy(String kind, String awemeId) {
        String key = kind + ":" + awemeId;
        if (mActionsInFlight.containsKey(key)) {
            android.widget.Toast.makeText(this, "上一次操作还在进行中…", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        }
        return false;
    }

    /**
     * 互动走 WebView 引擎（全局单例复用，用户方案：一个 web 走天下）：
     * 引擎打开该视频的网页、点页面自带的赞/藏按钮——页面 SDK 承担全部签名/风控，零 KICK 风险。
     * 乐观更新 + 失败回滚。
     */
    private void engineAction(final String kind, final FeedVideo video, final FeedAdapter.ViewHolder holder,
                              final boolean target, final boolean isLike) {
        if (mEngine == null) mEngine = com.dywatch.app.chat.ChatEngine.getInstance(this, null);
        final com.dywatch.app.chat.ChatEngine engine = mEngine;
        final String awemeId = video.awemeId;
        final String key = kind + ":" + awemeId;
        com.dywatch.app.chat.ChatEngine.ActionListener cb = new com.dywatch.app.chat.ChatEngine.ActionListener() {
            @Override
            public void onActionResult(String action, boolean ok, String detail) {
                mActionsInFlight.remove(key);
                // 页面已经在关（用户在等结果的几秒里退出了）：回调和超时都别再动 UI
                if (!isAlive()) return;
                if (ok) {
                    android.widget.Toast.makeText(FeedActivity.this,
                            isLike ? (target ? "已点赞" : "已取消点赞") : (target ? "已收藏" : "已取消收藏"),
                            android.widget.Toast.LENGTH_SHORT).show();
                } else {
                    if (isLike) {
                        video.liked = !target;
                        video.diggCount += target ? -1 : 1;
                    } else {
                        video.collected = !target;
                    }
                    FeedAdapter.bindActions(holder, video);
                    android.widget.Toast.makeText(FeedActivity.this,
                            "操作失败（" + detail + "）", android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        };
        // ---- 内核构建（kernel flavor）：点赞/收藏按开关路由至 GeckoView 引擎 ----
        // 默认关闭（设置 → 内核互动（实验））：原生私信开启时避免仅因点赞就拉起 GeckoView 占内存；
        // 内核不可用（未就绪/扩展没连上）时返回 null → 自动回落 WebView 引擎，用户无感。
        if (com.dywatch.app.kernel.KernelSeam.enabled()
                && com.dywatch.app.ui.Settings.kernelInteractionEnabled(this)) {
            String kreq = com.dywatch.app.kernel.KernelSeam.action(this, kind, awemeId, target,
                    new com.dywatch.app.kernel.KernelSeam.Callback() {
                        @Override
                        public void onResult(boolean ok, String detail) {
                            cb.onActionResult(kind, ok, detail);
                        }
                    });
            if (kreq != null) {
                mActionsInFlight.put(key, kreq);
                armActionTimeout(key);
                AppLog.i("feed", "互动交给内核（Gecko） req=" + kreq + " " + kind);
                return;
            }
        }

        String reqId = isLike ? engine.likeVideo(awemeId, target, cb)
                : engine.collectVideo(awemeId, target, cb);
        mActionsInFlight.put(key, reqId);
        // 桥没回音（页面异常/被吞）时不能把互动按钮永久锁死。只清自己这一条 key。
        //
        // ⚠️ 2026-10-02 真机实测修正：这里**只解锁，不撤销回调登记**。
        // 第一版我在超时时顺手调了 engine.cancelAction(reqId)，结果真机上一次真实的点赞是这样：
        //   点击 → 引擎跳 /video/<id> → 等页面就绪 → 点击 → 4 轮复查 → **34 秒**后才回报 ok=true，
        // 而 30 秒的兜底先到，把登记撤了 → 日志变成"互动结果无接收方（reqId=r1）"，
        // 用户**永远等不到"已点赞"**（成功也静默、失败也不回滚）。
        // 也就是说：慢一点的成功会被我们自己丢掉。现在超时只解锁按钮，迟到的结果照样投递
        // （页面若已销毁，回调里的 isFinishing/isDestroyed 会拦住 UI 操作）。
        armActionTimeout(key);
    }

    /** 互动超时兜底（WebView 与内核两条路共用）：只解锁按钮，不撤销回调登记 */
    private void armActionTimeout(final String key) {
        mActionTimeout.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mActionsInFlight.remove(key) != null) {
                    AppLog.i("feed", "互动超时解锁按钮（结果仍会投递） " + key);
                }
            }
        }, 30000);
    }

    /** 刷视频要常亮：手表抬腕亮屏时长有限，不常亮会看着看着黑屏（设置里可关） */
    @Override
    protected boolean keepScreenOnWhileVisible() {
        return true;
    }

    // ---------- 全屏（软件内问题 ⑤，2026-10-01）----------

    /**
     * 进全屏（软件内问题 ⑤，2026-10-01）。
     *
     * ① `mController.enterFullscreen()` 把播放器容器搬到 DecorView 并转横屏——搬完之后
     *    ViewPager 再也收不到事件，所以"全屏里加缩放手势"对信息流手势是**零回归**的
     *    （方案 §5.2 的关键收益，也是不必去改 2700 行 ViewPager 的原因）；
     * ② 内缩清零 / 图标 / 缩放复位统一在 onPlayerStateChanged 里做（传感器自动全屏也走那条路）。
     */
    private void enterFullscreen() {
        if (mVideoView == null || mVideoView.isFullScreen()) return;
        mController.enterFullscreen();
        com.dywatch.app.util.AppLog.i("feed", "点全屏键 → 进入全屏");
    }

    /** 退全屏：转回竖屏 + 内缩按设置重放（都在 dkplayer/状态回调里完成） */
    private void exitFullscreen() {
        if (mVideoView == null || !mVideoView.isFullScreen()) return;
        mController.exitFullscreen();
        com.dywatch.app.util.AppLog.i("feed", "点退出全屏");
    }

    /**
     * 全屏里手动旋转。手表屏 372×430：横屏视频在竖屏里只占 **48.6%** 高，转成横屏后能到 **65.1%**
     * （方案 §5.1 的实测数字）。
     *
     * ⚠️ 真机实测（2026-10-01）：dkplayer 的传感器监听**在全屏时是开着的**——把表转成横屏拿，
     *    它会自动转过去（`BaseVideoController.onOrientationLandscape`）。所以这里做成"手动覆盖"：
     *    直接读当前 requestedOrientation 决定往哪边翻，不自己维护一个可能和现实不符的布尔值。
     *    （反过来它不会自动转回竖屏：`onOrientationPortrait` 要求 `mEnableOrientation`，默认关。）
     */
    private void toggleRotation() {
        int cur = getRequestedOrientation();
        boolean toLandscape = cur != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        setRequestedOrientation(toLandscape
                ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        // 尺寸变了 → 缩放/平移的夹取范围也变了，复位免得画面跑偏
        if (mFullscreenView != null) mFullscreenView.resetZoom();
        com.dywatch.app.util.AppLog.i("feed", "全屏旋转：" + (toLandscape ? "横屏" : "竖屏"));
    }

    /** 全屏时返回键先退全屏（用户多半只是想回信息流，不是想退出页面） */
    @Override
    public void onBackPressed() {
        if (mVideoView != null && mVideoView.isFullScreen()) {
            exitFullscreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mActivityVisible = true;
        // 只恢复「确实是切后台导致的暂停」；用户手动暂停的，回前台不能擅自播起来。
        if (mVideoView != null && mPausedForBackground) {
            mPausedForBackground = false;
            mVideoView.resume();
        }
        // 预加载跟着页面可见性走（审计 L6/L8）：后台时整队停，回来时把没预热好的补齐
        if (mPreloadManager != null) mPreloadManager.resumeAll();
        com.dywatch.app.chat.ChatEngine.attachTo(this);
    }

    @Override
    protected void onPause() {
        mActivityVisible = false;
        super.onPause();
        com.dywatch.app.chat.ChatEngine.detachFrom(this);
        // ⚠️ 原来只停了播放器：预加载队列不管，用户按 Home 走后还在继续下（每条最多 1MB）
        if (mPreloadManager != null) mPreloadManager.pauseAll();
        pauseForBackground();
    }

    @Override
    protected void onStop() {
        // onPause 到 onStop 之间播放器可能刚好从 PREPARING 变成 PLAYING（例如弱网首帧），
        // 再兜一次，保证退到后台一定没有声音。
        pauseForBackground();
        super.onStop();
    }

    /**
     * 切后台/锁屏时暂停。缓冲中也要 pause（老 BaseVideoView.pause 在缓冲态会 no-op，
     * 缓冲结束后声音会继续在后台响）；PREPARING 阶段由 BaseVideoView 记为暂停意图，
     * 首帧渲染时再真正 pause。
     */
    private void pauseForBackground() {
        if (mVideoView == null) return;
        int state = mVideoView.getCurrentPlayState();
        if (state == VideoView.STATE_PLAYING
                || state == VideoView.STATE_BUFFERING
                || state == VideoView.STATE_BUFFERED
                || state == VideoView.STATE_PREPARING
                || state == VideoView.STATE_PREPARED) {
            mPausedForBackground = true;
            mVideoView.pause();
        }
    }

    @Override
    protected void onDestroy() {
        // 先让所有代次失效 + 清空延时任务，再 release；迟到的网络/播放器回调会被 isAlive 拦住。
        mLifecycle.destroy();
        mMainHandler.removeCallbacksAndMessages(null);
        mActionTimeout.removeCallbacksAndMessages(null);
        mPlayToken++;
        // ⚠️ 2026-10-02 修（代码审计 H5）：引擎是**进程单例**，互动回调里抓着本页的
        // video/holder/this。退出刷视频页时不主动注销，回调会一直挂在引擎上，
        // 整棵信息流视图树（含每个 item 的封面、播放器容器）跟着单例活到进程结束。
        if (mEngine != null) {
            for (String reqId : mActionsInFlight.values()) {
                mEngine.cancelAction(reqId);
            }
        }
        mActionsInFlight.clear();
        if (mVideoView != null) mVideoView.release();
        if (mPreloadManager != null) mPreloadManager.removeAllPreloadTask();
        super.onDestroy();
    }
}
