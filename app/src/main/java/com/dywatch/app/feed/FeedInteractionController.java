package com.dywatch.app.feed;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.dywatch.app.chat.ChatEngine;
import com.dywatch.app.chat.CommentActivity;
import com.dywatch.app.kernel.KernelSeam;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UserActivity;
import com.dywatch.app.util.AppLog;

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

    private final Activity mActivity;
    private final Host mHost;
    private final Map<String, String> mActionsInFlight = new HashMap<>();
    private final Handler mActionTimeout = new Handler(Looper.getMainLooper());
    private ChatEngine mEngine;

    FeedInteractionController(Activity activity, Host host) {
        mActivity = activity;
        mHost = host;
    }

    void onLike(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            Toast.makeText(mActivity, "示例视频不支持互动", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean target = !video.liked;
        if (actionBusy("like", video.awemeId)) return;
        video.liked = target;
        video.diggCount += target ? 1 : -1;
        if (video.diggCount < 0) video.diggCount = 0;
        FeedAdapter.bindActions(holder, video);
        AppLog.i(TAG, "点赞 " + (target ? "+1" : "取消") + " aweme=" + video.awemeId);
        dispatchAction("like", video, holder, target, true);
    }

    void onCollect(FeedVideo video, FeedAdapter.ViewHolder holder) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            Toast.makeText(mActivity, "示例视频不支持互动", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean target = !video.collected;
        if (actionBusy("collect", video.awemeId)) return;
        video.collected = target;
        FeedAdapter.bindActions(holder, video);
        AppLog.i(TAG, "收藏 " + (target ? "收藏" : "取消") + " aweme=" + video.awemeId);
        dispatchAction("collect", video, holder, target, false);
    }

    void onComment(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            Toast.makeText(mActivity, "示例视频没有评论", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent it = new Intent(mActivity, CommentActivity.class);
        it.putExtra(CommentActivity.EXTRA_AWEME_ID, video.awemeId);
        mActivity.startActivity(it);
    }

    void onShare(FeedVideo video) {
        if (video.awemeId == null || video.awemeId.isEmpty()) {
            Toast.makeText(mActivity, "示例视频没有分享链接", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = "https://www.douyin.com/video/" + video.awemeId;
        try {
            ClipboardManager cm = (ClipboardManager)
                    mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                Toast.makeText(mActivity, "本机没有剪贴板服务", Toast.LENGTH_SHORT).show();
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("抖音作品链接", url));
            Toast.makeText(mActivity, "链接已复制，去手机粘贴分享", Toast.LENGTH_SHORT).show();
            AppLog.i(TAG, "复制分享链接 aweme=" + video.awemeId);
        } catch (Throwable t) {
            AppLog.i(TAG, "分享失败: " + t.getClass().getSimpleName());
            Toast.makeText(mActivity, "复制失败：" + t.getClass().getSimpleName(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    void onAvatar(FeedVideo video) {
        if (video.authorSecUid == null || video.authorSecUid.isEmpty()) {
            Toast.makeText(mActivity, "拿不到作者信息（示例视频不支持）", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent it = new Intent(mActivity, UserActivity.class);
        it.putExtra(UserActivity.EXTRA_SEC_UID, video.authorSecUid);
        it.putExtra(UserActivity.EXTRA_NAME, video.authorName);
        mActivity.startActivity(it);
        AppLog.i(TAG, "进入作者主页");
    }

    void onResume() {
        ChatEngine.attachTo(mActivity);
    }

    void onPause() {
        ChatEngine.detachFrom(mActivity);
    }

    void onDestroy() {
        mActionTimeout.removeCallbacksAndMessages(null);
        if (mEngine != null) {
            for (String reqId : mActionsInFlight.values()) {
                mEngine.cancelAction(reqId);
            }
        }
        mActionsInFlight.clear();
    }

    private boolean actionBusy(String kind, String awemeId) {
        String key = kind + ":" + awemeId;
        if (mActionsInFlight.containsKey(key)) {
            Toast.makeText(mActivity, "上一次操作还在进行中…", Toast.LENGTH_SHORT).show();
            return true;
        }
        return false;
    }

    private void dispatchAction(final String kind, final FeedVideo video,
                                final FeedAdapter.ViewHolder holder,
                                final boolean target, final boolean isLike) {
        if (mEngine == null) mEngine = ChatEngine.getInstance(mActivity, null);
        final String awemeId = video.awemeId;
        final String key = kind + ":" + awemeId;
        final ChatEngine.ActionListener cb = new ChatEngine.ActionListener() {
            @Override
            public void onActionResult(String action, boolean ok, String detail) {
                mActionsInFlight.remove(key);
                if (!mHost.isAlive()) return;
                if (ok) {
                    Toast.makeText(mActivity,
                            isLike ? (target ? "已点赞" : "已取消点赞")
                                    : (target ? "已收藏" : "已取消收藏"),
                            Toast.LENGTH_SHORT).show();
                } else {
                    if (isLike) {
                        video.liked = !target;
                        video.diggCount += target ? -1 : 1;
                    } else {
                        video.collected = !target;
                    }
                    FeedAdapter.bindActions(holder, video);
                    Toast.makeText(mActivity, "操作失败（" + detail + "）", Toast.LENGTH_SHORT).show();
                }
            }
        };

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
