package com.dywatch.app.ui;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.MainActivity;
import com.dywatch.app.R;
import com.dywatch.app.chat.ConvListActivity;
import com.dywatch.app.feed.FeedActivity;

/**
 * 手表全视口沉浸式快捷导航抽屉（2 列 × 3 行大图标磁贴）。
 *
 * 平时完全隐藏（0 高度占用）；点击任意页头标题即可平滑展开覆盖全表盘的半透明暗化抽屉，
 * 提供大触控图标卡片直达六大入口；列表向下滚动过时额外在底部浮现「↑ 回到顶部」胶囊。
 */
final class QuickNavOverlay {

    interface ScrollStateProvider {
        boolean isScrolledDown();
    }

    private static final class Entry {
        final String label;
        final int iconRes;
        final Class<?> target;
        final boolean isHome;

        Entry(String label, int iconRes, Class<?> target, boolean isHome) {
            this.label = label;
            this.iconRes = iconRes;
            this.target = target;
            this.isHome = isHome;
        }
    }

    private static final Entry[] ENTRIES = {
            new Entry("主屏", R.drawable.ic_home, MainActivity.class, true),
            new Entry("刷视频", R.drawable.ic_play, BrowseActivity.class, false),
            new Entry("聊天", R.drawable.ic_chat, ConvListActivity.class, false),
            new Entry("我的", R.drawable.ic_heart, MineActivity.class, false),
            new Entry("通知", R.drawable.ic_notice, NoticeActivity.class, false),
            new Entry("设置", R.drawable.ic_gear, SettingsActivity.class, false),
    };

    private final UiActivity mAct;
    private final FrameLayout mScrim;
    private final LinearLayout mContainer;
    private final View mChevron;
    private final Runnable mScrollToTop;
    private final ScrollStateProvider mScrollState;
    private final TextView mBtnTop;
    private boolean mShowing;

    QuickNavOverlay(UiActivity act, View chevron, Runnable scrollToTop,
                    ScrollStateProvider scrollState) {
        mAct = act;
        mChevron = chevron;
        mScrollToTop = scrollToTop;
        mScrollState = scrollState;

        mScrim = new FrameLayout(act);
        mScrim.setBackgroundColor(0xEB08080B);
        mScrim.setClickable(true);
        mScrim.setFocusable(true);
        mScrim.setVisibility(View.GONE);
        mScrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        mContainer = new LinearLayout(act);
        mContainer.setOrientation(LinearLayout.VERTICAL);
        mContainer.setGravity(Gravity.CENTER_VERTICAL);
        boolean round = Settings.isRound(act) || act.isWatchPreviewRound();
        int side = Rows.dp(act, round ? 20 : 12);
        int vert = Rows.dp(act, round ? 14 : 10);
        mContainer.setPadding(side, vert, side, vert);
        mContainer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });

        // 顶部极简标题行 + 右侧关闭小圆键
        LinearLayout topBar = new LinearLayout(act);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = Rows.dp(act, 8);
        topBar.setLayoutParams(topLp);

        TextView navTitle = new TextView(act);
        navTitle.setText("快捷切换");
        navTitle.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        navTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        navTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(navTitle, titleLp);

        ImageView btnClose = new ImageView(act);
        int closeSize = Rows.dp(act, 28);
        int closePad = Rows.dp(act, 7);
        btnClose.setPadding(closePad, closePad, closePad, closePad);
        btnClose.setImageResource(R.drawable.ic_close);
        btnClose.setColorFilter(ContextCompat.getColor(act, R.color.text_muted));
        btnClose.setBackgroundResource(R.drawable.bg_player_glass_circle);
        btnClose.setContentDescription("关闭导航");
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        topBar.addView(btnClose, new LinearLayout.LayoutParams(closeSize, closeSize));
        mContainer.addView(topBar);

        // 2 列 × 3 行大图标磁贴
        int gap = Rows.dp(act, 7);
        for (int rowIdx = 0; rowIdx < 3; rowIdx++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowIdx > 0) rlp.topMargin = gap;
            row.setLayoutParams(rlp);

            for (int col = 0; col < 2; col++) {
                final Entry entry = ENTRIES[rowIdx * 2 + col];
                boolean current = entry.target.isInstance(act);
                LinearLayout tile = makeTile(entry, current);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        0, Rows.dp(act, 54), 1f);
                if (col > 0) tlp.setMarginStart(gap);
                tile.setLayoutParams(tlp);
                PressScale.attach(tile);
                tile.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onPick(entry); }
                });
                row.addView(tile);
            }
            mContainer.addView(row);
        }

        // 条件显示的「↑ 回到顶部」胶囊：仅列表已向下滚过时出现
        mBtnTop = new TextView(act);
        mBtnTop.setText("↑ 回到顶部");
        mBtnTop.setGravity(Gravity.CENTER);
        mBtnTop.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                act.getResources().getDimension(R.dimen.t_caption));
        mBtnTop.setTypeface(null, Typeface.BOLD);
        mBtnTop.setTextColor(ContextCompat.getColor(act, R.color.accent));
        mBtnTop.setBackgroundResource(R.drawable.bg_player_accent_pill);
        LinearLayout.LayoutParams topBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Rows.dp(act, 36));
        topBtnLp.topMargin = Rows.dp(act, 8);
        mBtnTop.setLayoutParams(topBtnLp);
        mBtnTop.setVisibility(View.GONE);
        PressScale.attach(mBtnTop);
        mBtnTop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hide();
                if (mScrollToTop != null) mScrollToTop.run();
            }
        });
        mContainer.addView(mBtnTop);

        scroll.addView(mContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mScrim.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    View getView() {
        return mScrim;
    }

    boolean isShowing() {
        return mShowing;
    }

    void toggle() {
        if (mShowing) hide();
        else show();
    }

    void show() {
        mShowing = true;
        boolean showTop = mScrollToTop != null && mScrollState != null && mScrollState.isScrolledDown();
        mBtnTop.setVisibility(showTop ? View.VISIBLE : View.GONE);

        mScrim.bringToFront();
        mScrim.animate().cancel();
        mContainer.animate().cancel();
        boolean anim = Settings.animationsEnabled(mAct);
        mScrim.setVisibility(View.VISIBLE);
        if (anim) {
            mScrim.setAlpha(0f);
            mContainer.setScaleX(0.95f);
            mContainer.setScaleY(0.95f);
            mScrim.animate().alpha(1f).setDuration(150).start();
            mContainer.animate().scaleX(1f).scaleY(1f).setDuration(170).start();
            if (mChevron != null) mChevron.animate().rotation(180f).setDuration(150).start();
        } else {
            mScrim.setAlpha(1f);
            mContainer.setScaleX(1f);
            mContainer.setScaleY(1f);
            if (mChevron != null) mChevron.setRotation(180f);
        }
    }

    void hide() {
        if (!mShowing) return;
        mShowing = false;
        mScrim.animate().cancel();
        mContainer.animate().cancel();
        boolean anim = Settings.animationsEnabled(mAct);
        if (anim) {
            if (mChevron != null) mChevron.animate().rotation(0f).setDuration(130).start();
            mContainer.animate().scaleX(0.96f).scaleY(0.96f).setDuration(120).start();
            mScrim.animate().alpha(0f).setDuration(130).withEndAction(new Runnable() {
                @Override public void run() {
                    if (!mShowing) mScrim.setVisibility(View.GONE);
                }
            }).start();
        } else {
            if (mChevron != null) mChevron.setRotation(0f);
            mScrim.setVisibility(View.GONE);
        }
    }

    private void onPick(Entry entry) {
        hide();
        if (entry.target.isInstance(mAct)) {
            if (mScrollToTop != null) mScrollToTop.run();
            return;
        }
        Class<?> dest = entry.target;
        if (dest == BrowseActivity.class && Settings.directFeedMode(mAct)) {
            dest = FeedActivity.class;
        }
        Intent it = new Intent(mAct, dest);
        it.putExtra(UiActivity.EXTRA_TRANSITION, UiActivity.TRANSITION_FADE);
        if (entry.isHome) {
            it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        } else {
            it.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        mAct.startActivity(it);
    }

    private LinearLayout makeTile(Entry entry, boolean active) {
        LinearLayout box = new LinearLayout(mAct);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        int padH = Rows.dp(mAct, 8);
        box.setPadding(padH, 0, padH, 0);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(mAct, active ? R.color.tab_active_bg : R.color.bg_card));
        bg.setCornerRadius(Rows.dp(mAct, 13));
        bg.setStroke(Math.max(1, Rows.dp(mAct, 1)),
                active ? ContextCompat.getColor(mAct, R.color.accent_dim) : 0x24EBE0E2);
        box.setBackground(bg);

        ImageView icon = new ImageView(mAct);
        int iconSize = Rows.dp(mAct, 18);
        icon.setImageResource(entry.iconRes);
        icon.setColorFilter(ContextCompat.getColor(mAct,
                active ? R.color.accent : R.color.icon_on_surface));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(iconSize, iconSize);
        ilp.setMarginEnd(Rows.dp(mAct, 6));
        box.addView(icon, ilp);

        TextView tv = new TextView(mAct);
        tv.setText(entry.label);
        tv.setSingleLine(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                mAct.getResources().getDimension(R.dimen.t_body));
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(ContextCompat.getColor(mAct,
                active ? R.color.accent : R.color.text_primary));
        box.addView(tv);
        return box;
    }
}
