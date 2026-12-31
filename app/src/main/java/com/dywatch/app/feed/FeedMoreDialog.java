package com.dywatch.app.feed;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.Rows;
import com.dywatch.app.ui.Settings;
import com.dywatch.app.ui.UiActivity;

/**
 * 播放页「⋯」2 列大磁贴操作抽屉。
 *
 * 将点赞、收藏、保存视频/当前图、相似推荐、看同合集与分享链接统一收纳，
 * 让手表右侧操作栏精简为仅 3 项（头像 / 评论 / ⋯），不遮挡画面且零圆屏裁切。
 */
final class FeedMoreDialog {

    interface Listener {
        void onToggleLike(Runnable refreshUi);
        void onToggleCollect(Runnable refreshUi);
        void onSaveMedia();
        void onRelated();
        void onOpenMix();
        void onShare();
    }

    private FeedMoreDialog() {}

    static void show(final UiActivity act, final FeedVideo video, final Listener listener) {
        if (act == null || act.isFinishing() || act.isDestroyed() || video == null) return;

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(0xEB08080B);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        boolean round = Settings.isRound(act) || act.isWatchPreviewRound();
        int side = Rows.dp(act, round ? 20 : 14);
        int vert = Rows.dp(act, round ? 18 : 12);
        root.setPadding(side, vert, side, vert);

        // 顶部极简标题与关闭圆键
        LinearLayout topBar = new LinearLayout(act);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = Rows.dp(act, 10);
        topBar.setLayoutParams(topLp);

        TextView title = new TextView(act);
        title.setText(video.authorName == null || video.authorName.isEmpty()
                ? "作品操作" : "@" + video.authorName);
        title.setSingleLine(true);
        title.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        title.setTypeface(null, Typeface.BOLD);
        topBar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView close = new ImageView(act);
        int closeSize = Rows.dp(act, 28);
        int closePad = Rows.dp(act, 7);
        close.setPadding(closePad, closePad, closePad, closePad);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(ContextCompat.getColor(act, R.color.text_muted));
        close.setBackgroundResource(R.drawable.bg_player_glass_circle);
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> dlg.dismiss());
        topBar.addView(close, new LinearLayout.LayoutParams(closeSize, closeSize));
        root.addView(topBar);

        int gap = Rows.dp(act, 8);
        int tileH = Rows.dp(act, 56);

        // 第 1 行：点赞 / 收藏（点击后就地更新选中状态，方便连续点选）
        LinearLayout row1 = makeRow(act, 0);
        final TileHolder likeTile = makeTile(act,
                video.liked ? "已点赞" : "点赞",
                FeedVideo.formatCount(video.diggCount),
                R.drawable.ic_heart, video.liked);
        final TileHolder collectTile = makeTile(act,
                video.collected ? "已收藏" : "收藏",
                video.collectCount > 0 ? FeedVideo.formatCount(video.collectCount) : "",
                R.drawable.ic_star, video.collected);
        final Runnable refreshLike = new Runnable() {
            @Override
            public void run() {
                if (!dlg.isShowing() || act.isFinishing() || act.isDestroyed()) return;
                refreshTile(act, likeTile,
                        video.liked ? "已点赞" : "点赞",
                        FeedVideo.formatCount(video.diggCount), video.liked);
            }
        };
        final Runnable refreshCollect = new Runnable() {
            @Override
            public void run() {
                if (!dlg.isShowing() || act.isFinishing() || act.isDestroyed()) return;
                refreshTile(act, collectTile,
                        video.collected ? "已收藏" : "收藏",
                        video.collectCount > 0 ? FeedVideo.formatCount(video.collectCount) : "",
                        video.collected);
            }
        };
        likeTile.box.setOnClickListener(v -> {
            if (listener != null) listener.onToggleLike(refreshLike);
            refreshLike.run();
        });
        collectTile.box.setOnClickListener(v -> {
            if (listener != null) listener.onToggleCollect(refreshCollect);
            refreshCollect.run();
        });
        addPair(row1, likeTile.box, collectTile.box, tileH, gap);
        root.addView(row1);

        // 第 2 行：保存视频（或保存图片） / 相似推荐
        LinearLayout row2 = makeRow(act, gap);
        TileHolder saveTile = makeTile(act,
                video.isPhotoPost ? "保存当前图" : "保存视频",
                "存到相册",
                R.drawable.ic_play, false);
        TileHolder relatedTile = makeTile(act,
                "相似推荐",
                "刷同类型",
                R.drawable.ic_home, false);
        saveTile.box.setOnClickListener(v -> {
            dlg.dismiss();
            if (listener != null) listener.onSaveMedia();
        });
        relatedTile.box.setOnClickListener(v -> {
            dlg.dismiss();
            if (listener != null) listener.onRelated();
        });
        addPair(row2, saveTile.box, relatedTile.box, tileH, gap);
        root.addView(row2);

        // 第 3 行：有合集时显示「看同合集 + 分享链接」，无合集时全宽显示「分享链接」
        LinearLayout row3 = makeRow(act, gap);
        boolean hasMix = video.mixId != null && !video.mixId.isEmpty();
        if (hasMix) {
            String mixSub = (video.mixName == null || video.mixName.isEmpty())
                    ? "顺序追全集" : video.mixName;
            TileHolder mixTile = makeTile(act, "看同合集", mixSub, R.drawable.ic_folder, true);
            TileHolder shareTile = makeTile(act, "分享链接", "复制地址", R.drawable.ic_share, false);
            mixTile.box.setOnClickListener(v -> {
                dlg.dismiss();
                if (listener != null) listener.onOpenMix();
            });
            shareTile.box.setOnClickListener(v -> {
                dlg.dismiss();
                if (listener != null) listener.onShare();
            });
            addPair(row3, mixTile.box, shareTile.box, tileH, gap);
        } else {
            TileHolder shareTile = makeTile(act, "复制分享链接", "粘贴给好友", R.drawable.ic_share, false);
            shareTile.box.setOnClickListener(v -> {
                dlg.dismiss();
                if (listener != null) listener.onShare();
            });
            row3.addView(shareTile.box, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Rows.dp(act, 48)));
        }
        root.addView(row3);

        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dlg.setContentView(scroll);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        if (w != null) {
            w.setLayout(act.getViewportWidthPx(), act.getViewportHeightPx());
        }
    }

    private static final class TileHolder {
        final LinearLayout box;
        final ImageView icon;
        final TextView title;
        final TextView sub;

        TileHolder(LinearLayout box, ImageView icon, TextView title, TextView sub) {
            this.box = box;
            this.icon = icon;
            this.title = title;
            this.sub = sub;
        }
    }

    private static LinearLayout makeRow(UiActivity act, int topMargin) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        row.setLayoutParams(lp);
        return row;
    }

    private static void addPair(LinearLayout row, View left, View right, int height, int gap) {
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, height, 1f);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, height, 1f);
        l2.setMarginStart(gap);
        row.addView(left, l1);
        row.addView(right, l2);
    }

    private static TileHolder makeTile(UiActivity act, String title, String sub,
                                       int iconRes, boolean active) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        box.setPadding(Rows.dp(act, 8), Rows.dp(act, 6), Rows.dp(act, 8), Rows.dp(act, 6));

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER);

        ImageView iv = new ImageView(act);
        int sz = Rows.dp(act, 16);
        iv.setImageResource(iconRes);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(sz, sz);
        ilp.setMarginEnd(Rows.dp(act, 5));
        top.addView(iv, ilp);

        TextView tvTitle = new TextView(act);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_body));
        tvTitle.setTypeface(null, Typeface.BOLD);
        top.addView(tvTitle);
        box.addView(top);

        TextView tvSub = new TextView(act);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        tvSub.setGravity(Gravity.CENTER);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tvSub.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Rows.dp(act, 2);
        box.addView(tvSub, subLp);

        PressScale.attach(box);
        TileHolder holder = new TileHolder(box, iv, tvTitle, tvSub);
        refreshTile(act, holder, title, sub, active);
        return holder;
    }

    private static void refreshTile(UiActivity act, TileHolder h,
                                    String title, String sub, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(act, active ? R.color.tab_active_bg : R.color.bg_card));
        bg.setCornerRadius(Rows.dp(act, 13));
        bg.setStroke(Math.max(1, Rows.dp(act, 1)),
                active ? ContextCompat.getColor(act, R.color.accent_dim) : 0x24EBE0E2);
        h.box.setBackground(bg);

        int fg = ContextCompat.getColor(act, active ? R.color.accent : R.color.text_primary);
        h.title.setText(title);
        h.title.setTextColor(fg);
        h.icon.setColorFilter(fg);
        boolean hasSub = sub != null && !sub.isEmpty();
        h.sub.setText(hasSub ? sub : "");
        h.sub.setVisibility(hasSub ? View.VISIBLE : View.GONE);
    }
}
