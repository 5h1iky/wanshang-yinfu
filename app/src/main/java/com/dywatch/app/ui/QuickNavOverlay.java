package com.dywatch.app.ui;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dywatch.app.MainActivity;
import com.dywatch.app.R;
import com.dywatch.app.chat.ConvListActivity;

/**
 * 哔哩终端风格「可收起 / 点开」顶栏快捷切换浮层。
 *
 * 平时完全隐藏（0 高度占用）；点击任意页面页头标题即可在页头下方展开半透明导航面板，
 * 直接在 主屏 / 刷视频 / 聊天 / 我的 / 通知 / 设置 间切换，或一键回顶。
 * 再次点击页头、点击遮罩空白处或按返回键立刻收起。
 */
final class QuickNavOverlay {

    private static final class Entry {
        final String label;
        final Class<?> target;
        final boolean isHome;

        Entry(String label, Class<?> target, boolean isHome) {
            this.label = label;
            this.target = target;
            this.isHome = isHome;
        }
    }

    private static final Entry[] ENTRIES = {
            new Entry("主屏", MainActivity.class, true),
            new Entry("刷视频", BrowseActivity.class, false),
            new Entry("聊天", ConvListActivity.class, false),
            new Entry("我的", MineActivity.class, false),
            new Entry("通知", NoticeActivity.class, false),
            new Entry("设置", SettingsActivity.class, false),
    };

    private final UiActivity mAct;
    private final FrameLayout mScrim;
    private final LinearLayout mCard;
    private final View mChevron;
    private final Runnable mScrollToTop;
    private boolean mShowing;

    QuickNavOverlay(UiActivity act, View chevron, Runnable scrollToTop) {
        mAct = act;
        mChevron = chevron;
        mScrollToTop = scrollToTop;

        mScrim = new FrameLayout(act);
        mScrim.setBackgroundColor(0x99000000);
        mScrim.setClickable(true);
        mScrim.setFocusable(true);
        mScrim.setVisibility(View.GONE);
        mScrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });

        mCard = new LinearLayout(act);
        mCard.setOrientation(LinearLayout.VERTICAL);
        mCard.setClickable(true);
        int pad = Rows.dp(act, 8);
        mCard.setPadding(pad, pad, pad, pad);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xF519191D);
        cardBg.setCornerRadius(Rows.dp(act, 14));
        cardBg.setStroke(Math.max(1, Rows.dp(act, 1)), 0x38EBE0E2);
        mCard.setBackground(cardBg);
        mCard.setElevation(Rows.dp(act, 10));

        // 2 行 × 3 列快捷导航胶囊
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowIdx > 0) rlp.topMargin = Rows.dp(act, 6);
            row.setLayoutParams(rlp);

            for (int col = 0; col < 3; col++) {
                final Entry entry = ENTRIES[rowIdx * 3 + col];
                boolean current = entry.target.isInstance(act);
                TextView btn = makeChip(entry.label, current);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        0, Rows.dp(act, 36), 1f);
                if (col > 0) blp.setMarginStart(Rows.dp(act, 6));
                btn.setLayoutParams(blp);
                btn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        onPick(entry);
                    }
                });
                row.addView(btn);
            }
            mCard.addView(row);
        }

        // 底部辅助行：回顶（如果本页有可滚动列表）+ 收起
        LinearLayout utilRow = new LinearLayout(act);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = Rows.dp(act, 6);
        utilRow.setLayoutParams(ulp);

        if (mScrollToTop != null) {
            TextView btnTop = makeChip("↑ 回到顶部", false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, Rows.dp(act, 32), 1f);
            tlp.setMarginEnd(Rows.dp(act, 6));
            btnTop.setLayoutParams(tlp);
            btnTop.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hide();
                    mScrollToTop.run();
                }
            });
            utilRow.addView(btnTop);
        }

        TextView btnClose = makeChip("收起", false);
        btnClose.setTextColor(ContextCompat.getColor(act, R.color.text_muted));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, Rows.dp(act, 32), 1f);
        btnClose.setLayoutParams(clp);
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        utilRow.addView(btnClose);
        mCard.addView(utilRow);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.TOP;
        int side = Rows.dp(act, 8);
        cardLp.setMargins(side, Rows.dp(act, 44), side, 0);
        mScrim.addView(mCard, cardLp);
    }

    View getView() {
        return mScrim;
    }

    boolean isShowing() {
        return mShowing;
    }

    void toggle(int anchorBottomPx) {
        if (mShowing) {
            hide();
        } else {
            show(anchorBottomPx);
        }
    }

    void show(int anchorBottomPx) {
        mShowing = true;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mCard.getLayoutParams();
        int top = anchorBottomPx > 0 ? anchorBottomPx + Rows.dp(mAct, 4) : Rows.dp(mAct, 44);
        if (lp.topMargin != top) {
            lp.topMargin = top;
            mCard.setLayoutParams(lp);
        }
        mScrim.bringToFront();
        mScrim.setAlpha(0f);
        mScrim.setVisibility(View.VISIBLE);
        mCard.setTranslationY(-Rows.dp(mAct, 12));
        mScrim.animate().alpha(1f).setDuration(140).start();
        mCard.animate().translationY(0f).setDuration(160).start();
        if (mChevron != null) mChevron.animate().rotation(180f).setDuration(150).start();
    }

    void hide() {
        if (!mShowing) return;
        mShowing = false;
        if (mChevron != null) mChevron.animate().rotation(0f).setDuration(130).start();
        mCard.animate().translationY(-Rows.dp(mAct, 10)).setDuration(120).start();
        mScrim.animate().alpha(0f).setDuration(130).withEndAction(new Runnable() {
            @Override public void run() {
                if (!mShowing) mScrim.setVisibility(View.GONE);
            }
        }).start();
    }

    private void onPick(Entry entry) {
        hide();
        if (entry.target.isInstance(mAct)) {
            if (mScrollToTop != null) mScrollToTop.run();
            return;
        }
        Intent it = new Intent(mAct, entry.target);
        if (entry.isHome) {
            it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        } else {
            it.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        mAct.startActivity(it);
    }

    private TextView makeChip(String label, boolean active) {
        TextView tv = new TextView(mAct);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, mAct.getResources().getDimension(R.dimen.t_caption));
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(ContextCompat.getColor(mAct, active ? R.color.accent : R.color.text_primary));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(mAct, active ? R.color.tab_active_bg : R.color.tab_bg));
        bg.setCornerRadius(Rows.dp(mAct, 10));
        if (active) {
            bg.setStroke(Math.max(1, Rows.dp(mAct, 1)),
                    ContextCompat.getColor(mAct, R.color.accent_dim));
        }
        tv.setBackground(bg);
        return tv;
    }
}
