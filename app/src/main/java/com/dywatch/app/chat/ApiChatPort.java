package com.dywatch.app.chat;

// 原生 HTTP IM 通道实现。
//
// 会话列表、历史消息与发送默认直连 imapi；仅在发送/拉历史缺少有效签名凭证时，
// 通过临时无头 WebView（CredExtractor）提取一次凭证并立即销毁（缓存 30 分钟）。

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import com.dywatch.app.R;
import com.dywatch.app.chat.api.ConvResolver;
import com.dywatch.app.chat.api.CredExtractor;
import com.dywatch.app.chat.api.ImApi;
import com.dywatch.app.chat.api.ImCreds;
import com.dywatch.app.chat.api.ImModels;
import com.dywatch.app.chat.api.ImSend;
import com.dywatch.app.chat.api.ImUserInfo;
import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Conversation;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ApiChatPort implements ChatPort {

    private static final String TAG = "apichat";

    /** 读接口有限频：轮询间隔不能被 UI 的 5s 拉得太密（ImApi 内部还有 3s 硬节流） */
    private static final long CONV_CACHE_MS = 4000L;

    /**
     * 发送总超时：首次发送可能要等临时 WebView 提取凭证（CredExtractor 上限 20s），
     * 再加 HTTP connect/read（10s/20s），所以给 55s。宁可慢一点，也不要提前解锁
     * 让用户重试造成重复发送。
     */
    private static final long SEND_TIMEOUT_MS = 55_000L;

    private final Activity mActivity;
    private final ChatEngine.Listener mOuter;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mIo = Executors.newSingleThreadExecutor();

    private ImApi mApi;
    private ImSend mSender;
    private ImUserInfo mUserInfo;
    /** 当前会话（进聊天页时由 openConversation 设；volatile：IO 线程写、主线程读） */
    private volatile String mConvId;
    private volatile long mConvShortId;
    private volatile String mConvTicket;
    /** 打开会话的代次：快速返回/重进时旧请求不能覆盖新会话 */
    private volatile long mConvSeq;
    /** 当前会话最近一次成功拿到的消息（用于历史与去重） */
    private final List<ImModels.Msg> mMsgs = new ArrayList<>();
    /** 昵称缓存：sec_uid → 昵称（会话列表渲染用） */
    private final java.util.Map<String, String> mNick = new java.util.HashMap<>();
    /** 凭证提取中的回调队列（同时只跑一个提取器） */
    private CredExtractor mExtracting;
    private final List<Runnable> mCredWaiters = new ArrayList<>();
    private boolean mDestroyed;

    // ---- 发送状态机（主线程读写；IO 线程只读 volatile 快照） ----
    private volatile boolean mSending;
    private volatile long mSendSeq;
    private SendCallback mSendCb;
    private String mSendText = "";

    private final Runnable mSendTimeout = new Runnable() {
        @Override
        public void run() {
            if (!mSending) return;
            long seq = mSendSeq;
            AppLog.i(TAG, "发送超时（seq=" + seq + "）");
            finishSend(seq, false, "发送超时（网络/凭证无回应，请重试）");
        }
    };

    ApiChatPort(Activity activity, ChatEngine.Listener listener) {
        mActivity = activity;
        mOuter = listener;
        String cookie = LoginManager.getCookies(activity);
        mApi = new ImApi()
                .setCookie(cookie)
                .setScreen(viewportW(), viewportH());
        mSender = new ImSend().setCookie(cookie);
        mUserInfo = new ImUserInfo();
    }

    private int viewportW() {
        try {
            return mActivity.getResources().getConfiguration().screenWidthDp;
        } catch (Throwable t) {
            return 393;
        }
    }

    private int viewportH() {
        try {
            return mActivity.getResources().getConfiguration().screenHeightDp;
        } catch (Throwable t) {
            return 873;
        }
    }

    // ---------- ChatPort ----------

    @Override
    public void ensureImHome() {
        // 原生通道没有"页面"，归位是空动作。就绪回调仍要发一次，
        // 否则 UI 的 onEngineReady 分支（打开会话 / 开始轮询）永远不会触发。
        mMain.post(new Runnable() {
            @Override
            public void run() {
                if (mDestroyed) return;
                if (mOuter != null) mOuter.onEngineReady();
            }
        });
    }

    @Override
    public void rebind() {
        // 没有页面监听者需要重绑；但 cookie 可能被刷新过 → 同步一次
        String cookie = LoginManager.getCookies(mActivity);
        mApi.setCookie(cookie);
        if (mSender != null) mSender.setCookie(cookie);
    }

    @Override
    public void attach(Activity activity) {
        // 原生通道不需要挂宿主视图
    }

    @Override
    public void detach(Activity activity) {
        // 同上
    }

    @Override
    public void fetchConversations() {
        final long started = System.currentTimeMillis();
        mIo.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ImApi.Init init = mApi.init();
                    if (!init.ok()) {
                        handleInitError("会话列表", init.error);
                        return;
                    }
                    fillNicknames(init.convs);

                    final List<Conversation> out = new ArrayList<>();
                    for (ImModels.Conv c : convs(init)) {
                        // key 直接用 conversation_id：跨页面/跨刷新稳定，不再建 name→id 的静态表。
                        String dn = c.displayName();
                        out.add(new Conversation(
                                c.id,
                                dn,
                                summaryOf(c.lastText()),
                                timeTextOf(c.lastTimeMs())));
                    }
                    AppLog.i(TAG, "会话 " + out.size() + " 个（" + (System.currentTimeMillis() - started) + "ms）");
                    mMain.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!mDestroyed && mOuter != null) mOuter.onConversations(out);
                        }
                    });
                    // 顺手校验登录态：能拉到列表就是有效会话（比再打一个接口可靠）
                    mMain.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!mDestroyed && mOuter != null) mOuter.onAuth(true, "");
                        }
                    });
                } catch (Throwable t) {
                    postError("会话列表: " + friendly(t));
                }
            }
        });
    }

    private static List<ImModels.Conv> convs(ImApi.Init init) {
        return init.convs;
    }

    @Override
    public boolean isConvListAuthoritative() {
        // init 成功即代表服务端权威结果：0 条就是真实 0 会话，不能再套 DOM 的“卡在会话数据”诊断。
        return true;
    }

    /** 批量补全联系人昵称（init 响应仅含 uid/sec_uid，列表、打开会话与历史复用同一逻辑） */
    private void fillNicknames(List<ImModels.Conv> list) {
        List<String> secs = new ArrayList<>();
        for (ImModels.Conv c : list) {
            if (!c.peerSecUid.isEmpty()) {
                String hit = mNick.get(c.peerSecUid);
                if (hit != null) c.nickname = hit;
                else secs.add(c.peerSecUid);
            }
        }
        if (secs.isEmpty()) return;
        try {
            String cookie = LoginManager.getCookies(mActivity);
            java.util.Map<String, ImUserInfo.Profile> p =
                    mUserInfo.fetch(cookie, ImUserInfo.uifidFromCookie(cookie), secs);
            for (ImModels.Conv c : list) {
                ImUserInfo.Profile prof = p.get(c.peerSecUid);
                if (prof != null && prof.nickname != null && !prof.nickname.isEmpty()) {
                    c.nickname = prof.nickname;
                    mNick.put(c.peerSecUid, prof.nickname);
                }
            }
        } catch (Throwable t) {
            // 昵称缺失不该阻断列表（退化成显示 uid）
            AppLog.i(TAG, "昵称补全失败（不阻断）: " + t.getClass().getSimpleName());
        }
    }

    private volatile String mPendingConvKey;
    private volatile String mPendingConvName;
    private volatile boolean mOpeningConv;

    @Override
    public void fetchMessages() {
        final String convId = mConvId;
        if (convId == null || convId.isEmpty()) {
            // 首次进入会话偶发网络失败时，随 5 秒轮询自动重连，避免页面永久转圈
            String key = mPendingConvKey;
            String name = mPendingConvName;
            if (!mOpeningConv && ((key != null && !key.isEmpty()) || (name != null && !name.isEmpty()))) {
                openConversation(key, name);
            }
            return;
        }
        mIo.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ImApi.Init init = mApi.init();
                    if (!init.ok()) {
                        if (convId.equals(mConvId)) handleInitError("消息", init.error);
                        return;
                    }
                    // ⚠️ 会话可能在这期间被切换：旧请求的结果绝不能投到新会话。
                    if (!convId.equals(mConvId)) return;
                    ImModels.Conv c = init.find(convId);
                    if (c == null) {
                        // 会话不在本次列表里（可能被删/退群）：给空而不是报错
                        postMessages(new ArrayList<ChatMessage>());
                        return;
                    }
                    // ticket 会轮换：每次都用最新的（发送要用）
                    mConvShortId = c.shortId;
                    mConvTicket = c.ticket;

                    mMsgs.clear();
                    mMsgs.addAll(c.recent);
                    postMessages(toUi(c.recent, init.selfUid));
                } catch (Throwable t) {
                    if (convId.equals(mConvId)) postError("消息: " + friendly(t));
                }
            }
        });
    }

    @Override
    public void openConversation(final String name) {
        openConversation(null, name);
    }

    /** 按稳定 conversation_id 精确打开会话，名称仅作唯一精确匹配兜底，禁止模糊前缀匹配 */
    @Override
    public void openConversation(final String key, final String name) {
        mPendingConvKey = key;
        mPendingConvName = name;
        mOpeningConv = true;
        final long seq = ++mConvSeq;
        mIo.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ImApi.Init init = mApi.init();
                    if (!init.ok()) {
                        if (seq == mConvSeq) handleInitError("打开会话", init.error);
                        return;
                    }
                    if (seq != mConvSeq) return;   // 已切到别的会话，旧请求作废
                    fillNicknames(init.convs);
                    if (seq != mConvSeq) return;

                    ImModels.Conv hit = ConvResolver.resolve(init.convs, key, name);
                    if (hit == null) {
                        if (seq == mConvSeq) postError("找不到该会话，请返回列表刷新");
                        return;
                    }
                    mConvId = hit.id;
                    mConvShortId = hit.shortId;
                    mConvTicket = hit.ticket;
                    mMsgs.clear();
                    mMsgs.addAll(hit.recent);
                    AppLog.i(TAG, "进入会话 short=" + hit.shortId + " recent=" + hit.recent.size());
                    postMessages(toUi(hit.recent, init.selfUid));
                    // 进聊天页即在后台预提取发送凭证，避免用户点发送时干等 10~20 秒
                    if (!ImCreds.load(mActivity).fresh()) {
                        extractCredsThen(null);
                    }
                } catch (Throwable t) {
                    if (seq == mConvSeq) postError("打开会话: " + friendly(t));
                } finally {
                    if (seq == mConvSeq) mOpeningConv = false;
                }
            }
        });
    }

    @Override
    public boolean sendText(final String text, final SendCallback cb) {
        if (mDestroyed) return false;
        if (text == null || text.trim().isEmpty()) return false;
        final String convId = mConvId;
        final long shortId = mConvShortId;
        final String ticket = mConvTicket;
        if (convId == null || convId.isEmpty()) {
            // 还没进会话：明确告诉 UI 这次没发（不要显示气泡）
            postError("还没进入会话，无法发送");
            return false;
        }
        // 单飞锁：重复点击/上层漏了防重时，绝不再发第二条
        if (mSending) {
            AppLog.i(TAG, "发送被单飞锁拒绝（上一条仍在途）");
            if (cb != null) cb.onSendResult(false, "上一条还在发送中，请稍候", text);
            return false;
        }
        mSending = true;
        final long seq = ++mSendSeq;
        mSendCb = cb;
        mSendText = text;
        mMain.removeCallbacks(mSendTimeout);
        mMain.postDelayed(mSendTimeout, SEND_TIMEOUT_MS);
        AppLog.i(TAG, "发送开始 seq=" + seq + " short=" + shortId);

        // 凭证：先用缓存，过期/缺失则临时提一次（提取要几秒，先让 UI 知道"在发"）
        ImCreds creds = ImCreds.load(mActivity);
        if (creds.fresh()) {
            doSend(seq, text, creds, convId, shortId, ticket);
            return true;
        }
        extractCredsThen(new Runnable() {
            @Override
            public void run() {
                if (!isCurrentSend(seq)) return;   // 等凭证期间已超时/页面销毁
                ImCreds fresh = ImCreds.load(mActivity);
                if (!fresh.complete()) {
                    finishSend(seq, false, "发送凭证获取失败（请打开一次私信页后重试）");
                    return;
                }
                doSend(seq, text, fresh, convId, shortId, ticket);
            }
        });
        return true;
    }

    private boolean isCurrentSend(long seq) {
        return !mDestroyed && mSending && seq == mSendSeq;
    }

    /**
     * 发送唯一终态：只有当前在途请求能结束；旧请求的迟到回调直接丢弃。
     * 主线程调用（Handler / mMain.post / CredExtractor 回调）。
     */
    private void finishSend(long seq, boolean ok, String detail) {
        if (!isCurrentSend(seq)) {
            AppLog.i(TAG, "忽略迟到发送回调 seq=" + seq + "（当前=" + mSendSeq + "）");
            return;
        }
        mSending = false;
        mMain.removeCallbacks(mSendTimeout);
        SendCallback cb = mSendCb;
        String text = mSendText;
        mSendCb = null;
        mSendText = "";
        if (cb != null) cb.onSendResult(ok, detail == null ? "" : detail, text);
    }

    private void doSend(final long seq, final String text, final ImCreds creds,
                        final String convId, final long shortId, final String ticket) {
        mIo.execute(new Runnable() {
            @Override
            public void run() {
                // 排队期间可能已超时/切换页面；不要再多发一条已作废的消息。
                if (!isCurrentSend(seq)) return;
                try {
                    mSender.setCookie(LoginManager.getCookies(mActivity));
                    final ImSend.Result r = mSender.sendText(convId, shortId, ticket, creds, text);
                    AppLog.i(TAG, "发送 " + r);
                    mMain.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isCurrentSend(seq)) return;   // 迟到结果不改下一次发送状态
                            if (r.ok) {
                                applyRotatedConvTicket(convId, r.newTicket);
                                finishSend(seq, true, "");
                                if (mOuter != null) mOuter.onAuth(true, "");
                                // 立刻刷新一次，让服务端真数据替换本地回声，同时把会话 ticket 刷到最新
                                fetchMessages();
                            } else if (!r.decision.isEmpty()) {
                                finishSend(seq, false, "发送被服务端拦截（" + r.decision + "）");
                            } else {
                                finishSend(seq, false,
                                        "发送失败: " + (r.message.isEmpty() ? ("code " + r.code) : r.message));
                            }
                        }
                    });
                } catch (Throwable t) {
                    final String why = friendly(t);
                    AppLog.i(TAG, "发送异常: " + why);
                    mMain.post(new Runnable() {
                        @Override
                        public void run() {
                            finishSend(seq, false, "发送失败: " + why);
                        }
                    });
                }
            }
        });
    }

    /**
     * 采用发送响应里的轮换 ticket（f9）。
     *
     * 只更新本进程内当前会话的 f7 会话 ticket，不写 ImCreds：
     * ImCreds.ticket 是 ticket-guard HMAC 的账号级材料，f9 语义未在 proto 中确认，
     * 写错会让所有后续发送签名失败（甚至 KICK）。会话 ticket 每轮 init 都会刷新，
     * 这里只在形态可信时短暂采用。
     */
    private void applyRotatedConvTicket(String convId, String candidate) {
        if (candidate == null || candidate.isEmpty()) return;
        if (convId == null || !convId.equals(mConvId)) return;
        String next = ImSend.nextConvTicket(mConvTicket, candidate);
        if (next.equals(mConvTicket)) {
            AppLog.i(TAG, "发送响应的 f9 不像会话 ticket，忽略");
            return;
        }
        mConvTicket = next;
        AppLog.i(TAG, "会话 ticket 已按发送响应轮换（len=" + next.length() + "）");
    }

    @Override
    public boolean isPatchApplied() {
        // 原生通道不需要 JS 语法补丁 —— 恒 true，让提示状态机直接跳过"内核过旧"分支
        return true;
    }

    @Override
    public void reloadIm() {
        // 网络恢复：重新拉一次（原生通道没有可重载的页面）
        fetchConversations();
    }

    @Override
    public void setListenerDetached(ChatEngine.Listener listener) {
        mDestroyed = true;
        mSending = false;
        mSendSeq++;
        mSendCb = null;
        mSendText = "";
        mMain.removeCallbacks(mSendTimeout);
        mMain.removeCallbacksAndMessages(null);
        if (mExtracting != null) {
            try {
                mExtracting.destroy();
            } catch (Throwable ignored) {
            }
            mExtracting = null;
        }
        mCredWaiters.clear();
        mIo.shutdownNow();
    }

    /** 历史消息上翻（供未来的"加载更多"用；当前 UI 还没接） */
    void loadMoreHistory() {
        if (mConvId == null || mMsgs.isEmpty()) return;
        final long before = mMsgs.get(0).indexInConversation;
        final String convId = mConvId;
        final long shortId = mConvShortId;
        mIo.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    List<ImModels.Msg> older = mApi.history(convId, shortId, before);
                    if (older.isEmpty() || !convId.equals(mConvId)) return;
                    mMsgs.addAll(0, older);
                    postMessages(toUi(mMsgs, 0));
                } catch (Throwable t) {
                    AppLog.i(TAG, "历史加载失败: " + friendly(t));
                }
            }
        });
    }

    // ---------- 凭证提取 ----------

    /**
     * 需要一个"新鲜凭证"时调它。同一个实例内并发请求会排队，只跑一次提取。
     */
    private void extractCredsThen(final Runnable then) {
        mMain.post(new Runnable() {
            @Override
            public void run() {
                if (mDestroyed) return;
                if (then != null) mCredWaiters.add(then);
                if (mExtracting != null) return;   // 已在提取，等它完成
                AppLog.i(TAG, "开始提取发送凭证（临时 WebView）");
                final CredExtractor ex = new CredExtractor(mActivity);
                mExtracting = ex;
                ex.extract(new CredExtractor.Callback() {
                    @Override
                    public void onResult(boolean ok, ImCreds creds, String why) {
                        mExtracting = null;
                        if (!ok) AppLog.i(TAG, "凭证提取失败: " + why);
                        List<Runnable> todo = new ArrayList<>(mCredWaiters);
                        mCredWaiters.clear();
                        for (Runnable r : todo) {
                            try {
                                r.run();
                            } catch (Throwable t) {
                                AppLog.i(TAG, "凭证等待回调异常: " + friendly(t));
                            }
                        }
                    }
                });
            }
        });
    }

    // ---------- 结果投递 ----------

    private void postMessages(final List<ChatMessage> list) {
        mMain.post(new Runnable() {
            @Override
            public void run() {
                if (!mDestroyed && mOuter != null) mOuter.onMessages(list);
            }
        });
    }

    private void handleInitError(String scene, String err) {
        if (LoginManager.isSessionExpiredMessage(err)) {
            LoginManager.markSessionExpired(mActivity, "im_init");
            mMain.post(new Runnable() {
                @Override
                public void run() {
                    if (!mDestroyed && mOuter != null) {
                        mOuter.onAuth(false, "登录状态已失效，请重新登录");
                    }
                }
            });
            postError(scene + ": 登录状态已失效，请重新登录");
            return;
        }
        postError(scene + ": " + err);
    }

    private void postError(final String msg) {
        AppLog.i(TAG, msg);
        mMain.post(new Runnable() {
            @Override
            public void run() {
                if (!mDestroyed && mOuter != null) mOuter.onEngineError(msg);
            }
        });
    }

    /**
     * 模型 → UI 模型。UI 侧要求 **新→旧**（ChatActivity.onMessages 会反转）。
     *
     * 方向优先用解析阶段算好的 {@code m.direction}（来自协议：sender == selfUid）；
     * selfUid 缺省时才用这里传进来的兜底值。
     */
    private List<ChatMessage> toUi(List<ImModels.Msg> msgs, long selfUid) {
        List<ChatMessage> out = new ArrayList<>();
        for (int i = msgs.size() - 1; i >= 0; i--) {
            ImModels.Msg m = msgs.get(i);
            if (!m.isVisible()) continue;
            int dir = m.direction;
            if (selfUid != 0 && m.senderUid != 0) {
                dir = m.senderUid == selfUid ? ChatMessage.OUT : ChatMessage.IN;
            }
            ChatMessage cm = new ChatMessage(dir, m.text, m.timeMs);
            cm.timeText = timeTextOf(m.timeMs);
            cm.type = m.type;
            cm.imageUrls.addAll(m.imageUrls);
            cm.originImageUrls.addAll(m.originImageUrls);
            cm.isSticker = m.isSticker;
            cm.shareAwemeId = m.shareAwemeId;
            cm.shareAuthor = m.shareAuthor;
            out.add(cm);
        }
        return out;
    }

    private String summaryOf(String text) {
        if (text == null) return "";
        String t = text.replaceAll("\\s+", " ").trim();
        return t.length() > 40 ? t.substring(0, 40) + "…" : t;
    }

    /**
     * 相对时间文案（与 WebView 通道拿到的 DOM 文案口径相近）：
     * 今天 → HH:mm；昨天 → "昨天"；更早 → MM-dd。
     * ⚠️ 用本地时区，不引 java.time（minSdk 21 没有）。
     */
    private String timeTextOf(long ms) {
        if (ms <= 0) return "";
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(ms);
        boolean sameDay = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR);
        if (sameDay) {
            return String.format(java.util.Locale.US, "%02d:%02d",
                    t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        }
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        boolean yesterday = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR);
        if (yesterday) return "昨天";
        return String.format(java.util.Locale.US, "%02d-%02d",
                t.get(java.util.Calendar.MONTH) + 1, t.get(java.util.Calendar.DAY_OF_MONTH));
    }

    private static String friendly(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
