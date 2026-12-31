package com.dywatch.app.chat;

// 私信会话列表页：展示会话摘要并按选定会话进入聊天页。

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dywatch.app.ui.UiActivity;

import com.dywatch.app.R;
import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.chat.model.Conversation;
import com.dywatch.app.util.AppLog;

import java.util.List;

public class ConvListActivity extends UiActivity implements ChatEngine.Listener {

    private androidx.recyclerview.widget.RecyclerView mConvs;
    private com.dywatch.app.ui.RowAdapter mAdapter;
    private TextView mHint;
    private ChatPort mEngine;
    private int mEmptyRetries;
    /** 登录态是否已确认（onAuth ok=true 后置起） */
    private boolean mAuthed;
    /** 私信页是否已加载完成（onEngineReady 后置起） */
    private boolean mPageReady;
    /** 本页打开时刻：首屏预算（LegacyKernel.FIRST_LOAD_BUDGET_MS）从这一刻算起 */
    private long mOpenedAt;
    /** 空列表自动重试的上限（之后不再加新请求，但"加载中"的提示与转圈继续） */
    private static final int MAX_EMPTY_RETRIES = 8;
    /** 进度刷新间隔（见 mTick 的注释） */
    private static final long TICK_MS = 5000L;
    /** 是否已经有会话内容（有内容就不再刷"正在拉取"） */
    private boolean mHasContent;
    /** 是否已经拿到**可信**的列表结果（非空，或原生接口确认 0 条） */
    private boolean mListSettled;
    /** 原生接口已确认"真实 0 会话"（不是 DOM 还没渲染出来） */
    private boolean mConfirmedEmpty;
    /** 终态提示是否已给过（避免每 5 秒重复写一遍同一句） */
    private boolean mTerminalShown;
    /** 上一次心跳时是否断网：用于"网络恢复 → 重启首屏预算"（否则文案承诺的"自动继续"是空话） */
    private boolean mWasOffline;

    /** 每 5 秒刷新一次等待进度，确保无回调或断网时也能平滑过渡到终态提示 */
    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) return;
            if (mHint == null) return;
            // 网络恢复（上一次心跳还断着）→ 重启首屏预算、清掉终态，让"连上会自动继续"成为真话
            boolean up = networkUp();
            if (!up) {
                mWasOffline = true;
            } else if (mWasOffline) {
                mWasOffline = false;
                mTerminalShown = false;
                mOpenedAt = System.currentTimeMillis();
                AppLog.i("chat", "网络恢复 → 重启首屏预算 + 重载私信页");
                // ⚠️ 只重启预算不够：断网时 WebView 停在 Chromium 报错页，它不会自己重试
                if (mEngine != null) mEngine.reloadIm();
            }
            long waited = System.currentTimeMillis() - mOpenedAt;
            if (!mListSettled && !mTerminalShown) {
                boolean patched = mEngine != null && mEngine.isPatchApplied();
                LegacyKernel.Hint h = LegacyKernel.decideHint(
                        kernel(), mAuthed, mPageReady, mEmptyRetries, patched, waited, up, mConfirmedEmpty);
                if (h.loading) {
                    loadingHint(h.text);
                } else {
                    mTerminalShown = true;
                    terminalHint(h.text);
                    AppLog.i("chat", "首屏预算耗尽（已等 " + (waited / 1000) + "s，无内容）→ 终态: " + h.text);
                }
            }
            mHint.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_convlist);
        setPageTitle("会话");
        mOpenedAt = System.currentTimeMillis();

        mConvs = findViewById(R.id.rv_convs);
        mConvs.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        // 行点击 → 进会话（会话对象作为载荷带回）
        mAdapter = new com.dywatch.app.ui.RowAdapter(
                new com.dywatch.app.ui.RowAdapter.OnRowClick() {
                    @Override
                    public void onClick(Object payload) {
                        if (!(payload instanceof Conversation)) return;
                        Conversation c = (Conversation) payload;
                        Intent it = new Intent(ConvListActivity.this, ChatActivity.class);
                        // 稳定 key 优先（原生通道=conversation_id）；name 只用于显示/老通道兼容。
                        it.putExtra(ChatActivity.EXTRA_CONV_KEY, c.key);
                        it.putExtra(ChatActivity.EXTRA_CONV_NAME, c.name);
                        startActivity(it);
                    }
                });
        mConvs.setAdapter(mAdapter);
        mHint = findViewById(R.id.tv_convlist_hint);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        if (com.dywatch.app.login.LoginManager.hasSession(this)) {
            mEngine = ChatPorts.create(this, this);
            hint("正在加载会话…");
            setLoading(true);
            // 引擎可能被上一次互动留在视频页 → 先归位（导航完成后经 onEngineReady 再拉）
            if (mEngine != null) mEngine.ensureImHome();
            // 进度心跳：只在"有登录态、在等数据"时才有意义
            mHint.postDelayed(mTick, TICK_MS);
        } else {
            mEngine = null;
            hint("请先登录（主屏→登录→扫码）");
        }

        AppLog.i("chat", "会话列表页打开");
    }

    /** 检测当前网络连通性，避免断网时误报登录态失效；无法判断时默认按有网处理 */
    private boolean networkUp() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                return caps != null && caps.hasCapability(
                        android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    private LegacyKernel.Kernel kernel() {
        try {
            String ver = JsPatchInterceptor.detectWebViewVersion(this);
            String pkg = "";
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.content.pm.PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null && pi.packageName != null) pkg = pi.packageName;
            }
            if (ver == null || ver.isEmpty()) return null;
            return LegacyKernel.from(ver, pkg);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 加载小圆圈：转 = "正在取数据且还没结果"；一旦给出错误/终态提示就停，
     * 免得界面永远在转（用户看不出到底还在等还是已经失败）。
     */
    private void setLoading(boolean on) {
        com.dywatch.app.ui.Loading.show(this, on);
    }

    private boolean mFirstResume = true;
    private final android.os.Handler mUi = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override
    protected void onResume() {
        super.onResume();
        if (mEngine != null) {
            mEngine.attach(this);
            mEngine.rebind();
            if (mFirstResume) {
                mFirstResume = false;
            } else {
                mEngine.fetchConversations();
            }
            if (mHint != null && !mListSettled) {
                mHint.removeCallbacks(mTick);
                mHint.postDelayed(mTick, TICK_MS);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 离开会话列表（例如进入聊天页）时停掉心跳，避免后台断网重连触发 reloadIm 打断前台会话
        if (mHint != null) mHint.removeCallbacks(mTick);
        if (mEngine != null) mEngine.detach(this);
    }

    /** 提示行统一出口：无提示时隐藏，为列表腾出垂直空间 */
    private void hint(String text) {
        if (mHint == null) return;
        mHint.setText(text);
        mHint.setVisibility(android.view.View.VISIBLE);
    }

    /** 加载态提示：同步更新提示文案与加载指示器 */
    private void loadingHint(String text) {
        hint(text);
        setLoading(true);
    }

    /** 终态提示：说明卡在哪一步，并停下转圈（别再让用户空等） */
    private void terminalHint(String text) {
        hint(text);
        setLoading(false);
    }

    private void clearHint() {
        if (mHint != null) mHint.setVisibility(android.view.View.GONE);
    }

    private void render(List<Conversation> list) {
        if (list.isEmpty()) {
            // 原生 API 的 init 成功返回 0 条 = 服务端确认“真实 0 会话”。
            // 这时必须清掉旧行（否则旧会话还能点、可能点进已删除/已切换账号的会话），
            // 并且**不能**再套 DOM 的“卡在会话数据”诊断。
            if (mEngine != null && mEngine.isConvListAuthoritative()) {
                mEmptyRetries = 0;
                mHasContent = false;
                mListSettled = true;
                mConfirmedEmpty = true;
                mTerminalShown = true;
                setLoading(false);
                setPageTitle("会话 0");
                mAdapter.clear();
                hint(LegacyKernel.emptyHint().text);
                AppLog.i("chat", "会话列表：原生接口确认 0 个会话 → 空态");
                return;
            }

            mHasContent = false;
            mListSettled = false;
            mConfirmedEmpty = false;
            if (mTerminalShown) {
                // 终态已经给过（心跳那一路），引擎再来空结果也不用重复刷屏
                return;
            }
            // 首屏等待预算内只报中性进度，超预算后交由 LegacyKernel 输出分级诊断
            long waited = System.currentTimeMillis() - mOpenedAt;
            LegacyKernel.Kernel k = kernel();
            boolean patched = mEngine != null && mEngine.isPatchApplied();
            LegacyKernel.Hint h = LegacyKernel.decideHint(
                    k, mAuthed, mPageReady, mEmptyRetries, patched, waited, networkUp(), false);
            if (h.loading) {
                loadingHint(h.text);
            } else {
                mTerminalShown = true;
                terminalHint(h.text);
                if (LegacyKernel.isKernelDeadEnd(k, mEmptyRetries, patched)) {
                    // 补丁未生效 + 内核确实过旧：只说"慢"，不再说"无法加载"，也不再排重试
                    AppLog.i("chat", "私信很慢（内核偏旧，补丁未生效，已等 " + (waited / 1000) + "s）: " + h.text);
                    return;
                }
            }
            // 预算内继续自动重试；到底了（MAX_EMPTY_RETRIES）就不再加新请求，
            // 达到重试次数后仍保留桥脚本自身轮询，等待页面延迟渲染完成。
            mEmptyRetries++;
            if (mEmptyRetries <= MAX_EMPTY_RETRIES) {
                mUi.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (mEngine != null && !mTerminalShown && !isFinishing() && !isDestroyed()) {
                            mEngine.fetchConversations();
                        }
                    }
                }, 2500);
            }
            return;
        }
        mEmptyRetries = 0;
        mHasContent = true;
        mListSettled = true;
        mConfirmedEmpty = false;
        mTerminalShown = false;
        setLoading(false);
        // 计数折进页名，省掉常驻提示行——手表那点高度要留给会话本身
        setPageTitle("会话 " + list.size());
        clearHint();
        // 昵称 / 时间 / 最近消息三级分层展示
        java.util.List<com.dywatch.app.ui.RowAdapter.Item> items = new java.util.ArrayList<>();
        for (Conversation c : list) {
            items.add(new com.dywatch.app.ui.RowAdapter.Item(c.name, c.timeText, c.lastMsg, c));
        }
        mAdapter.submitList(items);
    }

    // ---- ChatEngine.Listener ----

    @Override
    public void onEngineReady() {
        mPageReady = true;
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                loadingHint("通道就绪，拉取会话…");
                if (mEngine != null) mEngine.fetchConversations();
            }
        });
    }

    /** 引擎预热等待回调：展示加载进度与转圈，不显示异常字样 */
    @Override
    public void onEngineWaiting(String why) {
        loadingHint(LegacyKernel.progressHint(false, mEmptyRetries + 1,
                System.currentTimeMillis() - mOpenedAt));
    }

    @Override
    public void onMessages(List<ChatMessage> list) {
        // 列表页不消费消息
    }

    @Override
    public void onConversations(List<Conversation> list) {
        AppLog.i("chat", "会话列表回调 n=" + list.size());
        render(list);
    }

    @Override
    public void onComments(List<Comment> list) {
        // 会话列表页不消费评论
    }

    @Override
    public void onCommentsMore(List<Comment> list, boolean atEnd) {
        // 会话列表页不消费评论
    }

    @Override
    public void onAuth(boolean ok, String message) {
        mAuthed = ok;
        if (!ok) {
            // 登录态已明确失效：立刻进入终态，停止自动重拉防止死循环请求风暴
            mTerminalShown = true;
            mUi.removeCallbacksAndMessages(null);
            terminalHint("⚠ " + message);
        }
    }

    /** 通道异常回调：首屏预算内降级为加载等待提示并将错误写入日志，超预算后展示终态 */
    @Override
    public void onEngineError(String err) {
        AppLog.i("chat", "会话列表异常: " + err);
        if (mTerminalShown) return;
        long waited = System.currentTimeMillis() - mOpenedAt;
        if (LegacyKernel.stillLoading(waited)) {
            loadingHint(LegacyKernel.progressHint(mPageReady, mEmptyRetries + 1, waited));
        } else {
            mTerminalShown = true;
            terminalHint("通道异常: " + err);
            return;
        }
        mEmptyRetries++;
        if (mEmptyRetries <= MAX_EMPTY_RETRIES) {
            mUi.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mEngine != null && !mTerminalShown && !isFinishing() && !isDestroyed()) {
                        mEngine.fetchConversations();
                    }
                }
            }, 3000);
        } else if (mEngine != null && mEngine.isConvListAuthoritative()) {
            // 原生直连通道重试耗尽后直接展示真实报错，不再空等 180 秒并误判为登录过期
            mTerminalShown = true;
            terminalHint("拉取会话失败：" + err);
        }
    }

    @Override
    protected void onDestroy() {
        if (mHint != null) mHint.removeCallbacks(mTick);
        mUi.removeCallbacksAndMessages(null);
        ChatPort engine = mEngine;
        mEngine = null;
        super.onDestroy();
        if (engine != null) engine.setListenerDetached(this);
    }
}
