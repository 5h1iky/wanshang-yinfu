package com.dywatch.app.feed;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import com.dywatch.app.chat.ChatEngine;
import com.dywatch.app.chat.CommentActivity;
import com.dywatch.app.chat.api.ImCreds;
import com.dywatch.app.kernel.KernelSeam;
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;
import com.dywatch.app.sign.Signer;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.ui.UserActivity;
import com.dywatch.app.util.AppLog;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 刷视频页互动控制器。
 *
 * 负责点赞、收藏、评论入口、复制分享链接与作者主页跳转，
 * 维护在途去重、乐观更新与失败回滚，以及页面销毁时向单例引擎注销回调防止内存泄漏。
 */
final class FeedInteractionController {

    interface Host {
        boolean isAlive();
    }

    private static final String TAG = "feed";
    private static final long ACTION_UNLOCK_TIMEOUT_MS = 30_000L;
    /** 原生点赞尚缺 x-tt-session-dtrait 与完整浏览器请求头对齐，暂默认关闭以避免 status=8/触发重登 */
    private static final boolean ENABLE_NATIVE_DIGG = false;

    private final Activity mActivity;
    private final Host mHost;
    private final Map<String, String> mActionsInFlight = new HashMap<>();
    private final Handler mActionTimeout = new Handler(Looper.getMainLooper());
    private ChatEngine mEngine;
    private DouyinApi mApi;
    private String mSelfUid = "";
    private boolean mDestroyed;

    FeedInteractionController(Activity activity, Host host) {
        mActivity = activity;
        mHost = host;
    }

    void onLike(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            UiToast.show(mActivity, "示例视频不支持互动");
            return;
        }
        boolean target = !video.liked;
        if (actionBusy("like", video.awemeId)) return;
        video.liked = target;
        video.diggCount += target ? 1 : -1;
        if (video.diggCount < 0) video.diggCount = 0;
        FeedAdapter.bindActions(holder, video);
        animateBounce(holder.mIvLike, target ? 1.32f : 0.88f, false);
        AppLog.i(TAG, "点赞 " + (target ? "+1" : "取消") + " aweme=" + video.awemeId);
        dispatchAction("like", video, holder, target, true);
    }

    void onCollect(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            UiToast.show(mActivity, "示例视频不支持互动");
            return;
        }
        boolean target = !video.collected;
        if (actionBusy("collect", video.awemeId)) return;
        video.collected = target;
        FeedAdapter.bindActions(holder, video);
        animateBounce(holder.mIvCollect, target ? 1.28f : 0.9f, target);
        AppLog.i(TAG, "收藏 " + (target ? "收藏" : "取消") + " aweme=" + video.awemeId);
        dispatchAction("collect", video, holder, target, false);
    }

    void onComment(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            UiToast.show(mActivity, "示例视频没有评论");
            return;
        }
        Intent it = new Intent(mActivity, CommentActivity.class);
        it.putExtra(CommentActivity.EXTRA_AWEME_ID, video.awemeId);
        mActivity.startActivity(it);
    }

    void onShare(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            UiToast.show(mActivity, "示例视频没有分享链接");
            return;
        }
        String url = "https://www.douyin.com/video/" + video.awemeId;
        try {
            ClipboardManager cm = (ClipboardManager)
                    mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                UiToast.show(mActivity, "本机没有剪贴板服务");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("抖音作品链接", url));
            UiToast.show(mActivity, "链接已复制，去手机粘贴分享");
            AppLog.i(TAG, "复制分享链接 aweme=" + video.awemeId);
        } catch (Throwable t) {
            AppLog.i(TAG, "分享失败: " + t.getClass().getSimpleName());
            UiToast.show(mActivity, "复制失败：" + t.getClass().getSimpleName());
        }
    }

    void onAvatar(FeedVideo video) {
        if (video.authorSecUid == null || video.authorSecUid.isEmpty()) {
            UiToast.show(mActivity, "拿不到作者信息");
            return;
        }
        Intent it = new Intent(mActivity, UserActivity.class);
        it.putExtra(UserActivity.EXTRA_SEC_UID, video.authorSecUid);
        it.putExtra(UserActivity.EXTRA_NAME, video.authorName);
        mActivity.startActivity(it);
        AppLog.i(TAG, "进入作者主页");
    }

    /** 点赞/收藏轻量弹性回弹反馈 */
    private void animateBounce(final View v, final float peakScale, final boolean twist) {
        if (v == null || !Settings.animationsEnabled(mActivity)) return;
        v.animate().cancel();
        v.setRotation(0f);
        v.animate()
                .scaleX(peakScale)
                .scaleY(peakScale)
                .rotation(twist ? 14f : 0f)
                .setDuration(110)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        v.animate()
                                .scaleX(0.94f)
                                .scaleY(0.94f)
                                .rotation(0f)
                                .setDuration(90)
                                .withEndAction(new Runnable() {
                                    @Override public void run() {
                                        v.animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                                    }
                                }).start();
                    }
                }).start();
    }

    void onResume() {
        ChatEngine.attachTo(mActivity);
    }

    void onPause() {
        ChatEngine.detachFrom(mActivity);
    }

    void onDestroy() {
        mDestroyed = true;
        mActionTimeout.removeCallbacksAndMessages(null);
        if (mEngine != null) {
            for (String reqId : mActionsInFlight.values()) {
                if (!reqId.startsWith("native:")) mEngine.cancelAction(reqId);
            }
        }
        mActionsInFlight.clear();
    }

    private boolean actionBusy(String kind, String awemeId) {
        String key = kind + ":" + awemeId;
        if (mActionsInFlight.containsKey(key)) {
            UiToast.show(mActivity, "上一次操作还在进行中…");
            return true;
        }
        return false;
    }

    private void dispatchAction(final String kind, final FeedVideo video,
                                final FeedAdapter.ViewHolder holder,
                                final boolean target, final boolean isLike) {
        final String awemeId = video.awemeId;
        final String key = kind + ":" + awemeId;
        final ChatEngine.ActionListener cb = new ChatEngine.ActionListener() {
            @Override
            public void onActionResult(String action, boolean ok, String detail) {
                mActionsInFlight.remove(key);
                if (!mHost.isAlive()) return;
                if (ok) {
                    UiToast.show(mActivity,
                            isLike ? (target ? "已点赞" : "已取消点赞")
                                    : (target ? "已收藏" : "已取消收藏"));
                } else {
                    if (isLike) {
                        video.liked = !target;
                        video.diggCount += target ? -1 : 1;
                    } else {
                        video.collected = !target;
                    }
                    FeedAdapter.bindActions(holder, video);
                    UiToast.show(mActivity, "操作失败（" + detail + "）");
                }
            }
        };

        if (ENABLE_NATIVE_DIGG && isLike && LoginManager.hasSession(mActivity)) {
            dispatchNativeLike(key, awemeId, target, cb);
            return;
        }

        dispatchWebAction(kind, key, awemeId, target, isLike, cb);
    }

    /** 点赞优先走原生 HTTP 接口；遇风控判定直接回滚，普通失败回落网页通道 */
    private void dispatchNativeLike(final String key, final String awemeId,
                                    final boolean target,
                                    final ChatEngine.ActionListener cb) {
        final String reqId = "native:like:" + System.currentTimeMillis();
        mActionsInFlight.put(key, reqId);
        armActionTimeout(key);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    DouyinApi api = ensureApi();
                    String uid = ensureSelfUid(api);
                    ImCreds creds = ImCreds.load(mActivity.getApplicationContext());
                    final DouyinApi.DiggResult res = api.diggVideo(awemeId, target, uid, creds);
                    if (res.ok) {
                        mActionTimeout.post(new Runnable() {
                            @Override public void run() { cb.onActionResult("like", true, ""); }
                        });
                        return;
                    }
                    if (!res.decision.isEmpty()) {
                        mActionTimeout.post(new Runnable() {
                            @Override public void run() { cb.onActionResult("like", false, "风控拦截"); }
                        });
                        return;
                    }
                    if (res.statusCode == 8 || res.statusCode == 2154) {
                        LoginManager.markSessionExpired(mActivity, "digg status=" + res.statusCode);
                        mActionTimeout.post(new Runnable() {
                            @Override public void run() {
                                cb.onActionResult("like", false, "登录已失效，请重新登录");
                            }
                        });
                        return;
                    }
                    AppLog.i(TAG, "原生点赞未成功，回落网页通道: " + res.message);
                } catch (Exception e) {
                    AppLog.i(TAG, "原生点赞异常，回落网页通道: " + e.getClass().getSimpleName());
                }
                mActionTimeout.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mDestroyed || !mHost.isAlive()) {
                            mActionsInFlight.remove(key);
                            return;
                        }
                        mActionsInFlight.remove(key);
                        dispatchWebAction("like", key, awemeId, target, true, cb);
                    }
                });
            }
        }, "feed-digg-api").start();
    }

    private void dispatchWebAction(final String kind, final String key,
                                   final String awemeId, final boolean target,
                                   final boolean isLike,
                                   final ChatEngine.ActionListener cb) {
        if (mEngine == null) mEngine = ChatEngine.getInstance(mActivity, null);
        if (KernelSeam.enabled() && Settings.kernelInteractionEnabled(mActivity)) {
            String kreq = KernelSeam.action(mActivity, kind, awemeId, target,
                    new KernelSeam.Callback() {
                        @Override
                        public void onResult(boolean ok, String detail) {
                            cb.onActionResult(kind, ok, detail);
                        }
                    });
            if (kreq != null) {
                mActionsInFlight.put(key, kreq);
                armActionTimeout(key);
                AppLog.i(TAG, "互动路由至内核 req=" + kreq + " " + kind);
                return;
            }
        }

        String reqId = isLike ? mEngine.likeVideo(awemeId, target, cb)
                : mEngine.collectVideo(awemeId, target, cb);
        mActionsInFlight.put(key, reqId);
        armActionTimeout(key);
    }

    private synchronized DouyinApi ensureApi() throws Exception {
        if (mApi == null) {
            android.content.Context app = mActivity.getApplicationContext();
            mApi = new DouyinApi(new Signer(Arrays.asList(
                    readAll(app.getAssets().open("sign/utils.js")),
                    readAll(app.getAssets().open("sign/sm3.js")),
                    readAll(app.getAssets().open("sign/vm_decode.js")))));
        }
        mApi.setSessionCookie(LoginManager.getCookies(mActivity.getApplicationContext()));
        return mApi;
    }

    private synchronized String ensureSelfUid(DouyinApi api) {
        if (!mSelfUid.isEmpty()) return mSelfUid;
        try {
            DouyinApi.SelfIdentity id = api.fetchSelfIdentity();
            if (id != null && id.uid != null) mSelfUid = id.uid.trim();
        } catch (Exception ignored) {
        }
        return mSelfUid;
    }

    private static String readAll(InputStream is) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            is.close();
        }
    }

    /** 超时仅解锁按钮，不撤销引擎侧回调登记，确保慢返回的终态仍可正确送达 */
    private void armActionTimeout(final String key) {
        mActionTimeout.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mActionsInFlight.remove(key) != null) {
                    AppLog.i(TAG, "互动超时解锁按钮 " + key);
                }
            }
        }, ACTION_UNLOCK_TIMEOUT_MS);
    }
}
