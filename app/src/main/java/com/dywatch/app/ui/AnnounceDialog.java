package com.dywatch.app.ui;

// 公告弹窗展示器：基于 DyDialog 展示未读且未过期公告，关闭即记为已读，同一时刻仅允许展示一个实例。

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import com.dywatch.app.R;
import com.dywatch.app.net.AnnounceApi;
import com.dywatch.app.net.AnnounceStore;

public final class AnnounceDialog {

    /** 防叠窗守卫：以 WeakReference 跟踪当前正在展示的公告弹窗 */
    private static boolean sShowing;
    private static java.lang.ref.WeakReference<Activity> sShowingOwner;

    private AnnounceDialog() {}

    /** 有未读公告就弹；没有则什么都不做（静默）；已有公告在显示时**不弹第二个** */
    public static void showIfPending(final Activity act) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        if (!claimShowingSlot(act)) return;

        final AnnounceApi.Announcement a = AnnounceStore.pending(act);
        if (a == null) {
            releaseShowingSlot();
            return;
        }

        String bodyText = a.text == null ? "" : a.text;
        final boolean hasLink = a.link != null && !a.link.isEmpty();
        if (hasLink) {
            bodyText = bodyText + (bodyText.isEmpty() ? "" : "\n\n") + a.link;
        }

        int titleColor = R.color.text_primary;
        if (AnnounceApi.LEVEL_DANGER.equals(a.level)) {
            titleColor = R.color.danger;
        } else if (AnnounceApi.LEVEL_WARN.equals(a.level)) {
            titleColor = R.color.accent;
        }

        DyDialog.Opt o = new DyDialog.Opt()
                .title(a.title)
                .body(bodyText)
                .titleColor(titleColor)
                .positive("知道了", null)
                .onDismiss(new Runnable() {
                    @Override public void run() {
                        releaseShowingSlot();   // 先放守卫，再记账
                        // 任何关闭方式都记已读——否则会反复弹（用户最烦这个）
                        AnnounceStore.markRead(act, a.id);
                        com.dywatch.app.util.AppLog.i("announce", "公告已关闭并记已读 id=" + a.id);
                    }
                });
        if (hasLink) {
            o.negative("查看详情", new Runnable() {
                @Override public void run() {
                    try {
                        // 二次校验仅放行 https 链接进入外部浏览器 Intent
                        android.net.Uri u = android.net.Uri.parse(a.link);
                        if (u == null || !"https".equalsIgnoreCase(u.getScheme())) {
                            android.widget.Toast.makeText(act, "链接不可用",
                                    android.widget.Toast.LENGTH_SHORT).show();
                            return;
                        }
                        act.startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception e) {
                        android.widget.Toast.makeText(act, "本机没有可打开链接的应用",
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
        android.app.Dialog dlg = DyDialog.show(act, o);
        if (dlg == null) {
            // 没弹成（Activity 已结束等）→ 必须放守卫，否则后续公告全被挡掉
            releaseShowingSlot();
            return;
        }
        com.dywatch.app.util.AppLog.i("announce", "弹出公告 id=" + a.id + " title=" + a.title);
    }

    /**
     * 抢占"正在显示"名额：返回 true 表示可以弹。
     * 旧持有者还活着 → false（这就是"重复弹/点两次"的防线）；
     * 旧持有者已结束（页面销毁但回调没来）→ 视为不再占用名额，放行。
     */
    private static boolean claimShowingSlot(Activity act) {
        if (sShowing) {
            Activity owner = sShowingOwner == null ? null : sShowingOwner.get();
            if (owner != null && !owner.isFinishing() && !owner.isDestroyed()) {
                com.dywatch.app.util.AppLog.i("announce", "已有公告在显示 → 跳过重复弹出");
                return false;
            }
            sShowing = false;
            sShowingOwner = null;
        }
        sShowing = true;
        sShowingOwner = new java.lang.ref.WeakReference<Activity>(act);
        return true;
    }

    private static void releaseShowingSlot() {
        sShowing = false;
        sShowingOwner = null;
    }
}
