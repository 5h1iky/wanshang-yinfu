package com.dywatch.app.chat;

// 手表聊天页：负责消息气泡列表、快捷回复及基于确定性发送状态机的消息收发。

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dywatch.app.ui.UiActivity;

import com.dywatch.app.R;
import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.util.AppLog;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ChatActivity extends UiActivity implements ChatEngine.Listener {

    /** 进入指定会话（ConvListActivity 传入稳定 key / 显示名） */
    public static final String EXTRA_CONV_KEY = "conv_key";
    public static final String EXTRA_CONV_NAME = "conv_name";

    /** 发送在途保护（防连点/迟到回调污染下一条） */
    private static final long SEND_TIMEOUT_MS = 60_000L;

    private androidx.recyclerview.widget.RecyclerView mMessages;
    private com.dywatch.app.ui.MessageAdapter mAdapter;
    private EditText mInput;
    private TextView mHint;
    private View mSendButton;
    private ChatPort mEngine;
    /** 上次渲染的末条消息指纹与条数：兼容 20 条固定窗口，防止新消息到达时不自动滚底 */
    private int mLastCount = -1;
    private String mLastTailSig = "";
    private boolean mFirstResume = true;
    /** 稳定会话 key（原生通道=conversation_id）；可能为 null（老 WebView 通道只有 name） */
    private String mConvKey;
    private String mConvName;
    /** 当前在途发送草稿：成功时清除，失败或超时时回填输入框 */
    private String mDraft;
    /** 本次发送的本地回声：失败时要撤回，不能留“已发送”假象 */
    private ChatMessage mLocalEcho;
    /** 发送状态机（纯逻辑，见 ChatSendGuard） */
    private final ChatSendGuard mSendGuard = new ChatSendGuard();
    /** 首屏预算（LegacyKernel.FIRST_LOAD_BUDGET_MS）从这一刻算起 */
    private long mOpenedAt;
    private final SimpleDateFormat mFmt = new SimpleDateFormat("HH:mm", Locale.US);
    private final android.os.Handler mPoll = new android.os.Handler(android.os.Looper.getMainLooper());
    private final android.os.Handler mUi = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mSendTimeout = new Runnable() {
        @Override
        public void run() {
            if (!mSendGuard.isSending()) return;
            long token = mSendGuard.currentToken();
            finishSend(token, false, "发送超时，请重试", mDraft == null ? "" : mDraft);
        }
    };
    private final Runnable mPollTask = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || mEngine == null) return;
            mEngine.fetchMessages();
            mPoll.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);
        setPageTitle("聊天");
        mOpenedAt = System.currentTimeMillis();   // 首屏预算起点（提示状态机用）

        mMessages = findViewById(R.id.rv_messages);
        mMessages.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        mAdapter = new com.dywatch.app.ui.MessageAdapter();
        mMessages.setAdapter(mAdapter);
        mInput = findViewById(R.id.et_input);
        mHint = findViewById(R.id.tv_chat_hint);
        mSendButton = findViewById(R.id.btn_send);
        // 输入框属于正文阅读面，跟随全局字号缩放
        com.dywatch.app.ui.Fonts.scale(mInput, R.dimen.t_body);
        mConvKey = getIntent().getStringExtra(EXTRA_CONV_KEY);
        mConvName = getIntent().getStringExtra(EXTRA_CONV_NAME);

        // 登录门：私信必须先登录（未登录时页面上没有聊天输入框，JS 桥必然找不到）
        if (com.dywatch.app.login.LoginManager.hasSession(this)) {
            mEngine = ChatPorts.create(this, this);
            hint(mConvName == null ? "聊天通道启动中…" : ("打开会话: " + mConvName + "…"));
            com.dywatch.app.ui.Loading.show(this, true);
            // 引擎可能被上一次互动留在视频页 → 先归位（导航完成后经 onEngineReady 再开会话）
            if (mEngine != null) mEngine.ensureImHome();
        } else {
            mEngine = null;
            hint("请先登录再聊天（主屏→登录→扫码）");
        }

        mSendButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendCurrent();
            }
        });
        updateSendButtonState();
        mInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { updateSendButtonState(); }
        });

        // 手表硬件适配 §10：可见返回键（不依赖系统手势/按键）
        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        // 绑定可自定义 4 槽位快捷回复条（传入 Activity 根视图以便控制整条显隐，留空槽位自动隐藏）
        com.dywatch.app.ui.QuickReply.wire(this,
                com.dywatch.app.ui.Settings.quickReplyTexts(this),
                new com.dywatch.app.ui.QuickReply.Pick() {
                    @Override
                    public void onPick(String t) {
                        // 快捷回复也走同一条发送状态机：在途防重、失败撤回气泡、恢复输入。
                        // 不覆盖用户已经打好的草稿（clearInput=false）。
                        submitSend(t, false);
                    }
                });

        AppLog.i("chat", "聊天页打开");
    }

    private void sendCurrent() {
        String text = mInput.getText() == null ? "" : mInput.getText().toString().trim();
        if (TextUtils.isEmpty(text)) return;
        if (mSendGuard.isSending()) {
            hint("上一条还在发送中…");
            return;
        }
        submitSend(text, true);
    }

    /**
     * 发送状态机：获取在途锁 -> 暂存草稿并插入本地回声 -> 交由通道发送；
     * 发送拒绝、失败或超时均撤回本地回声并回填草稿。
     *
     * @param clearInput true 表示手动发送并清空输入框；false 表示快捷回复保留原草稿
     * @return true 表示通道已受理；false 表示未能发送
     */
    private boolean submitSend(final String text, boolean clearInput) {
        if (TextUtils.isEmpty(text)) return false;
        if (mSendGuard.isSending()) {
            hint("上一条还在发送中…");
            return false;
        }
        if (mEngine == null) {
            hint("未登录，不能发送（主屏→登录→扫码）");
            return false;
        }

        final long token = mSendGuard.begin();
        if (token == 0L) {
            hint("上一条还在发送中…");
            return false;
        }
        mDraft = text;
        if (clearInput && mInput != null) mInput.setText("");

        final ChatMessage echo = new ChatMessage(ChatMessage.OUT, text, System.currentTimeMillis());
        mLocalEcho = echo;
        appendLocal(echo);
        hint("发送中…");
        setSendingUi(true);

        boolean accepted;
        try {
            accepted = mEngine.sendText(text, new ChatPort.SendCallback() {
                @Override
                public void onSendResult(boolean ok, String detail, String text2) {
                    if (isFinishing() || isDestroyed()) return;
                    finishSend(token, ok, detail, text2 == null ? text : text2);
                }
            });
        } catch (Throwable t) {
            accepted = false;
            AppLog.i("chat", "发送调用异常: " + t.getClass().getSimpleName());
        }
        AppLog.i("chat", "发送提交 textLen=" + text.length() + " accepted=" + accepted
                + " channel=" + (mEngine == null ? "null" : mEngine.getClass().getSimpleName()));

        if (!accepted) {
            finishSend(token, false, "通道还没就绪，消息未发出", text);
            return false;
        }
        // 只有仍在途才挂超时；同步回调已经结束的情况不要留下多余定时器。
        if (mSendGuard.isCurrent(token)) mUi.postDelayed(mSendTimeout, SEND_TIMEOUT_MS);
        return true;
    }

    /**
     * 发送唯一终态。token 不匹配 = 迟到/重复回调，直接丢弃，绝不改下一条发送的状态。
     */
    private void finishSend(long token, boolean ok, String detail, String text) {
        if (!mSendGuard.finish(token)) return;
        mUi.removeCallbacks(mSendTimeout);
        setSendingUi(false);

        if (ok) {
            // 成功：不额外动作（下一次拉取会用服务端数据整批替换本地回声）
            mDraft = null;
            mLocalEcho = null;
            clearHint();
            return;
        }

        // 失败：撤回假气泡 + 回填原文（用户不用重打一遍）
        if (mLocalEcho != null) {
            mAdapter.remove(mLocalEcho);
            mLocalEcho = null;
        }
        String draft = mDraft == null ? text : mDraft;
        mDraft = null;
        restoreDraft(draft);
        hint("⚠ " + (detail == null || detail.isEmpty() ? "发送失败" : detail));
    }

    /** 失败/超时把草稿放回输入框；用户已经重新打字就不覆盖他的新内容。 */
    private void restoreDraft(String draft) {
        if (draft == null || draft.isEmpty() || mInput == null) return;
        if (mInput.getText() != null && mInput.getText().length() > 0) return;
        mInput.setText(draft);
        mInput.setSelection(mInput.getText().length());
    }

    private void setSendingUi(boolean sending) {
        updateSendButtonState();
    }

    private void updateSendButtonState() {
        if (mSendButton == null) return;
        String text = mInput == null || mInput.getText() == null
                ? "" : mInput.getText().toString().trim();
        boolean canSend = !mSendGuard.isSending() && !text.isEmpty();
        mSendButton.setEnabled(canSend);
        mSendButton.setAlpha(canSend ? 1f : 0.38f);
    }

    /**
     * 本地回声：刚发出的消息先显示出来（等桥 5s 轮询回来才有真数据，那之前不能空白）。
     * 走追加而不是塞进 mAll——下一次 onMessages 会以服务端数据整批替换，
     * 这里加的东西自然会被覆盖，不会重复。
     */
    private void appendLocal(ChatMessage msg) {
        java.util.List<ChatMessage> one = new java.util.ArrayList<>();
        one.add(msg);
        mAdapter.appendLocal(one);
        scrollToBottomIfChanged(mAdapter.size(), tailSignature(msg));
    }

    /** 发送失败/未登录等提示：只在有事时占一行，通道正常就让位给消息 */
    private void hint(String text) {
        if (mHint == null) return;
        mHint.setText(text);
        mHint.setVisibility(View.VISIBLE);
    }

    private void clearHint() {
        if (mHint != null) mHint.setVisibility(View.GONE);
    }

    private static String tailSignature(ChatMessage m) {
        if (m == null) return "";
        return m.direction + "|" + m.timeMs + "|" + (m.timeText == null ? "" : m.timeText)
                + "|" + (m.text == null ? "" : m.text) + "|" + m.imageUrls.size();
    }

    /**
     * 滚到底部：消息数增长或满 20 条窗口内末条消息指纹发生变化时滚动，避免静态轮询反复把用户拉回底部。
     */
    private void scrollToBottomIfChanged(int newCount, String tailSig) {
        if (mMessages == null) return;
        boolean changed = newCount > mLastCount
                || (newCount > 0 && !tailSig.isEmpty() && !tailSig.equals(mLastTailSig));
        mLastCount = newCount;
        mLastTailSig = tailSig;
        if (!changed) return;
        mMessages.post(new Runnable() {
            @Override
            public void run() {
                int n = mAdapter.getItemCount();
                if (n > 0 && !isFinishing() && !isDestroyed()) mMessages.scrollToPosition(n - 1);
            }
        });
    }

    // ---- ChatEngine.Listener ----

    @Override
    public void onEngineReady() {
        // getInstance 可能同步回调（此时 mEngine 尚未赋值），延后到主线程队尾执行并校验存活态
        mUi.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                if (mEngine != null) {
                    boolean hasKey = mConvKey != null && !mConvKey.isEmpty();
                    boolean hasName = mConvName != null && !mConvName.isEmpty();
                    if (hasKey || hasName) {
                        mEngine.openConversation(mConvKey, mConvName);
                    }
                }
                startPolling();
            }
        });
    }

    private void startPolling() {
        if (isFinishing() || isDestroyed() || mEngine == null) return;
        mPoll.removeCallbacks(mPollTask);
        mPoll.postDelayed(mPollTask, 1500);
    }

    @Override
    public void onMessages(List<ChatMessage> list) {
        if (isFinishing() || isDestroyed()) return;
        // 桥返回新→旧，页面按旧→新显示
        java.util.List<ChatMessage> ordered = new java.util.ArrayList<>();
        for (int i = list.size() - 1; i >= 0; i--) ordered.add(list.get(i));
        // 发送在途期间保留本地回声气泡与“发送中…”提示，避免 5s 轮询提前抹除
        if (mSendGuard.isSending() && mLocalEcho != null) {
            ordered.add(mLocalEcho);
        }
        mAdapter.submitList(ordered);
        if (!mSendGuard.isSending()) {
            clearHint();
        }
        com.dywatch.app.ui.Loading.show(this, false);
        ChatMessage tail = ordered.isEmpty() ? null : ordered.get(ordered.size() - 1);
        scrollToBottomIfChanged(ordered.size(), tailSignature(tail));
    }

    @Override
    public void onConversations(List<com.dywatch.app.chat.model.Conversation> list) {
        // 聊天页顺带收到会话数：不占提示行（通道正常时不该有常驻提示）
        AppLog.i("chat", "会话 " + list.size() + " 个");
    }

    @Override
    public void onComments(List<com.dywatch.app.chat.model.Comment> list) {
        // 聊天页不消费评论
    }

    @Override
    public void onCommentsMore(List<com.dywatch.app.chat.model.Comment> list, boolean atEnd) {
        // 聊天页不消费评论
    }

    @Override
    public void onAuth(boolean ok, String message) {
        // 仅记录脱敏后的登录状态，不输出账号昵称
        AppLog.i("chat", "登录态: ok=" + ok + (ok ? "（已带昵称）" : " " + BridgeLog.safeText(message)));
        // 登录正常时隐藏提示行以节省表盘高度
        if (!ok) {
            hint("⚠ " + message);
            com.dywatch.app.ui.Loading.show(this, false);
        }
    }

    /** 引擎预热中属于正常等待态，展示加载进度而非错误提示 */
    @Override
    public void onEngineWaiting(String why) {
        if (System.currentTimeMillis() - mOpenedAt < LegacyKernel.FIRST_LOAD_BUDGET_MS) {
            hint(LegacyKernel.progressHint(false, 1));
            com.dywatch.app.ui.Loading.show(this, true);
        }
    }

    /** 首屏预算内将初始化期异常降级为等待提示（原始错误记入日志），超预算后展示终态 */
    @Override
    public void onEngineError(String err) {
        AppLog.i("chat", "通道异常: " + err);
        if (System.currentTimeMillis() - mOpenedAt < LegacyKernel.FIRST_LOAD_BUDGET_MS) {
            hint(LegacyKernel.progressHint(false, 1));
            com.dywatch.app.ui.Loading.show(this, true);
            return;
        }
        hint("通道异常: " + err);
        com.dywatch.app.ui.Loading.show(this, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mEngine != null) {
            mEngine.attach(this);
            mEngine.rebind();
            if (mFirstResume) {
                mFirstResume = false;
            } else {
                startPolling();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mEngine != null) mEngine.detach(this);
        mPoll.removeCallbacks(mPollTask);
    }

    @Override
    protected void onDestroy() {
        mPoll.removeCallbacksAndMessages(null);
        mUi.removeCallbacksAndMessages(null);
        mSendGuard.cancel();
        mDraft = null;
        mLocalEcho = null;
        ChatPort engine = mEngine;
        mEngine = null;
        super.onDestroy();
        if (engine != null) engine.setListenerDetached(this);
    }
}
