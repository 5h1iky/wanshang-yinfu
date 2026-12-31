package com.dywatch.app.ui;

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
import com.dywatch.app.login.LoginManager;
import com.dywatch.app.net.DouyinApi;

/**
 * 刷视频「内容源与频道分区」手表全视口 2 列大磁贴抽屉。
 *
 * 复用 QuickNavOverlay 视觉语言，避免在 275dp 手表顶栏强塞第 5/6 个按钮：
 * 上方 2 张大卡切「综合推荐 / 关注动态」，下方 2 列大热区切频道分区，底部支持一键刷新。
 */
final class FeedSourceDialog {

    interface Listener {
        void onPickRecommend();
        void onPickFollow();
        void onPickChannel(DouyinApi.ChannelOption channel);
        void onRefreshCurrent();
    }

    private FeedSourceDialog() {}

    static void show(final UiActivity act, final String currentKey, final Listener listener) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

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
        int side = Rows.dp(act, round ? 20 : 12);
        int vert = Rows.dp(act, round ? 18 : 12);
        root.setPadding(side, vert, side, vert);

        // 顶部标题与关闭按钮
        LinearLayout topBar = new LinearLayout(act);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = Rows.dp(act, 8);
        topBar.setLayoutParams(topLp);

        TextView title = new TextView(act);
        title.setText("切换内容源与频道");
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

        int gap = Rows.dp(act, 6);
        boolean loggedIn = LoginManager.hasSession(act);

        // 主内容源（2 列大卡：综合推荐 / 关注动态）
        LinearLayout primaryRow = new LinearLayout(act);
        primaryRow.setOrientation(LinearLayout.HORIZONTAL);
        View recTile = makePrimaryTile(act, "综合推荐", "猜你喜欢",
                "recommend".equals(currentKey), () -> {
                    dlg.dismiss();
                    if (listener != null) listener.onPickRecommend();
                });
        View followTile = makePrimaryTile(act, "关注动态",
                loggedIn ? "关注博主新作" : "需先登录",
                "follow".equals(currentKey), () -> {
                    dlg.dismiss();
                    if (listener != null) listener.onPickFollow();
                });
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, Rows.dp(act, 50), 1f);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, Rows.dp(act, 50), 1f);
        p2.setMarginStart(gap);
        primaryRow.addView(recTile, p1);
        primaryRow.addView(followTile, p2);
        root.addView(primaryRow);

        TextView secLabel = new TextView(act);
        secLabel.setText("频道分区");
        secLabel.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        secLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = Rows.dp(act, 7);
        secLp.bottomMargin = Rows.dp(act, 5);
        root.addView(secLabel, secLp);

        // 2 列频道磁贴
        DouyinApi.ChannelOption[] channels = DouyinApi.CHANNELS;
        for (int i = 0; i < channels.length; i += 2) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = gap;
            row.setLayoutParams(rlp);

            for (int col = 0; col < 2; col++) {
                int idx = i + col;
                if (idx >= channels.length) break;
                final DouyinApi.ChannelOption ch = channels[idx];
                View tile = makeChannelTile(act, ch.name, ch.sub,
                        ("channel:" + ch.tagId).equals(currentKey), () -> {
                            dlg.dismiss();
                            if (listener != null) listener.onPickChannel(ch);
                        });
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, Rows.dp(act, 40), 1f);
                if (col > 0) tlp.setMarginStart(gap);
                row.addView(tile, tlp);
            }
            root.addView(row);
        }

        // 底部刷新当前列表胶囊
        TextView btnRefresh = new TextView(act);
        btnRefresh.setText("↻ 刷新当前列表");
        btnRefresh.setGravity(Gravity.CENTER);
        btnRefresh.setTextColor(ContextCompat.getColor(act, R.color.accent));
        btnRefresh.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        btnRefresh.setTypeface(null, Typeface.BOLD);
        btnRefresh.setBackgroundResource(R.drawable.bg_player_accent_pill);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Rows.dp(act, 34));
        refLp.topMargin = Rows.dp(act, 8);
        btnRefresh.setLayoutParams(refLp);
        PressScale.attach(btnRefresh);
        btnRefresh.setOnClickListener(v -> {
            dlg.dismiss();
            if (listener != null) listener.onRefreshCurrent();
        });
        root.addView(btnRefresh);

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

    private static View makePrimaryTile(UiActivity act, String title, String sub,
                                        boolean active, Runnable onClick) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        box.setPadding(Rows.dp(act, 8), Rows.dp(act, 6), Rows.dp(act, 8), Rows.dp(act, 6));
        box.setBackground(tileBg(act, active));

        TextView tvTitle = new TextView(act);
        tvTitle.setText(title);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_body));
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(ContextCompat.getColor(act,
                active ? R.color.accent : R.color.text_primary));
        box.addView(tvTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvSub = new TextView(act);
        tvSub.setText(sub);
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
        box.setOnClickListener(v -> onClick.run());
        return box;
    }

    private static View makeChannelTile(UiActivity act, String name, String sub,
                                        boolean active, Runnable onClick) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setClickable(true);
        box.setFocusable(true);
        int ph = Rows.dp(act, 10);
        box.setPadding(ph, 0, ph, 0);
        box.setBackground(tileBg(act, active));

        TextView tvName = new TextView(act);
        tvName.setText(name);
        tvName.setSingleLine(true);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_body));
        tvName.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tvName.setTextColor(ContextCompat.getColor(act,
                active ? R.color.accent : R.color.text_primary));
        box.addView(tvName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvSub = new TextView(act);
        tvSub.setText(sub.split("/")[0]);
        tvSub.setSingleLine(true);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tvSub.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        box.addView(tvSub);

        PressScale.attach(box);
        box.setOnClickListener(v -> onClick.run());
        return box;
    }

    private static GradientDrawable tileBg(UiActivity act, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(act, active ? R.color.tab_active_bg : R.color.bg_card));
        bg.setCornerRadius(Rows.dp(act, 12));
        bg.setStroke(Math.max(1, Rows.dp(act, 1)),
                active ? ContextCompat.getColor(act, R.color.accent_dim) : 0x24EBE0E2);
        return bg;
    }
}
