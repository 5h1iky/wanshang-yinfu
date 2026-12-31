package com.dywatch.app.feed;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.dywatch.app.R;
import com.dywatch.app.ui.CommentImageDialog;
import com.dywatch.app.ui.CommentImages;
import com.dywatch.app.ui.Fonts;
import com.dywatch.app.ui.PressScale;
import com.dywatch.app.ui.Rows;
import com.dywatch.app.ui.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * 图文作品（aweme_type=68）手表浏览视图。
 *
 * 同时支持两种翻图方式：
 * 1. 左右横滑翻图（ViewPager，进入图文态时由宿主暂禁全局右滑返回）；
 * 2. 画面左/右 1/3 轻点翻图 + 底部显式「‹ 上张 | 放大/存图 | 下张 ›」胶囊；
 * 中间 1/3 单击显隐底部控制，双击快捷点赞；右侧保持 3 项极简栏（头像 / 评论 / ⋯）。
 */
public class PhotoPostView extends FrameLayout {

    public interface Callbacks {
        void onBack();
        void onAvatar();
        void onComment();
        void onMore();
        void onDoubleTapLike();
    }

    private final ViewPager mPager;
    private final TextView mPageBadge;
    private final TextView mTitleView;
    private final LinearLayout mBottomBar;
    private final ImageView mAvatar;
    private final TextView mCommentCount;
    private final View mBackBtn;
    private final View mCommentBtn;
    private final View mMoreBtn;
    private final TextView mPrevBtn;
    private final TextView mZoomBtn;
    private final TextView mNextBtn;

    private final List<String> mUrls = new ArrayList<>();
    private Callbacks mCallbacks;
    private boolean mControlsVisible = true;

    public PhotoPostView(@NonNull Context context) {
        this(context, null);
    }

    public PhotoPostView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setBackgroundColor(0xFF000000);

        mPager = new ViewPager(context);
        mPager.setOffscreenPageLimit(1);
        mPager.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(mPager, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 顶部浮层：返回键 + 居中「图文 1 / N」页码胶囊
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Rows.dp(context, 8);
        topBar.setPadding(pad, pad, pad, pad);

        ImageView backIv = new ImageView(context);
        int backSz = Rows.dp(context, 34);
        backIv.setPadding(Rows.dp(context, 9), Rows.dp(context, 9),
                Rows.dp(context, 9), Rows.dp(context, 9));
        backIv.setImageResource(R.drawable.arrow_back);
        backIv.setBackgroundResource(R.drawable.bg_player_glass_circle);
        backIv.setContentDescription("返回");
        mBackBtn = backIv;
        topBar.addView(backIv, new LinearLayout.LayoutParams(backSz, backSz));

        View leftSp = new View(context);
        topBar.addView(leftSp, new LinearLayout.LayoutParams(0, 1, 1f));

        mPageBadge = new TextView(context);
        mPageBadge.setBackgroundResource(R.drawable.bg_player_glass_pill);
        mPageBadge.setTextColor(ContextCompat.getColor(context, R.color.on_video_text));
        mPageBadge.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_caption));
        mPageBadge.setTypeface(null, Typeface.BOLD);
        mPageBadge.setPadding(Rows.dp(context, 10), Rows.dp(context, 4),
                Rows.dp(context, 10), Rows.dp(context, 4));
        topBar.addView(mPageBadge);

        View rightSp = new View(context);
        topBar.addView(rightSp, new LinearLayout.LayoutParams(0, 1, 1f));

        View spacer = new View(context);
        topBar.addView(spacer, new LinearLayout.LayoutParams(backSz, 1));

        LayoutParams topLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        addView(topBar, topLp);

        // 右侧极简 3 项操作栏（头像 / 评论 / ⋯）
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER_HORIZONTAL);
        int avatarSz = getResources().getDimensionPixelSize(R.dimen.feed_avatar);
        int iconSz = getResources().getDimensionPixelSize(R.dimen.feed_action_icon);
        int gap = getResources().getDimensionPixelSize(R.dimen.feed_action_gap);

        mAvatar = new ImageView(context);
        mAvatar.setImageResource(R.drawable.ic_avatar);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avatarSz, avatarSz);
        avLp.bottomMargin = gap;
        actions.addView(mAvatar, avLp);

        LinearLayout commentBox = new LinearLayout(context);
        commentBox.setOrientation(LinearLayout.VERTICAL);
        commentBox.setGravity(Gravity.CENTER_HORIZONTAL);
        commentBox.setPadding(Rows.dp(context, 4), Rows.dp(context, 4),
                Rows.dp(context, 4), Rows.dp(context, 4));
        ImageView commentIv = new ImageView(context);
        commentIv.setImageResource(R.drawable.ic_comment);
        commentBox.addView(commentIv, new LinearLayout.LayoutParams(iconSz, iconSz));
        mCommentCount = new TextView(context);
        mCommentCount.setTextColor(ContextCompat.getColor(context, R.color.on_video_text));
        mCommentCount.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.feed_count_text));
        commentBox.addView(mCommentCount);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = gap;
        mCommentBtn = commentBox;
        actions.addView(commentBox, cLp);

        ImageView moreIv = new ImageView(context);
        int moreSz = Rows.dp(context, 34);
        moreIv.setImageResource(R.drawable.ic_more_dots);
        moreIv.setBackgroundResource(R.drawable.bg_player_glass_circle);
        moreIv.setPadding(Rows.dp(context, 6), Rows.dp(context, 6),
                Rows.dp(context, 6), Rows.dp(context, 6));
        moreIv.setContentDescription("更多操作");
        mMoreBtn = moreIv;
        actions.addView(moreIv, new LinearLayout.LayoutParams(moreSz, moreSz));

        LayoutParams actLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        actLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        actLp.rightMargin = getResources().getDimensionPixelSize(R.dimen.feed_bar_margin);
        addView(actions, actLp);

        // 底部区域：标题 + 显式翻页与放大存图胶囊
        LinearLayout bottomWrap = new LinearLayout(context);
        bottomWrap.setOrientation(LinearLayout.VERTICAL);
        bottomWrap.setBackgroundResource(R.drawable.bg_player_bottom_scrim);
        bottomWrap.setPadding(Rows.dp(context, 10), Rows.dp(context, 12),
                Rows.dp(context, 10), Rows.dp(context, 10));

        mTitleView = new TextView(context);
        mTitleView.setTextColor(ContextCompat.getColor(context, R.color.on_video_text));
        mTitleView.setMaxLines(2);
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_body));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        titleLp.rightMargin = Rows.dp(context, 48);
        titleLp.bottomMargin = Rows.dp(context, 8);
        bottomWrap.addView(mTitleView, titleLp);

        mBottomBar = new LinearLayout(context);
        mBottomBar.setOrientation(LinearLayout.HORIZONTAL);
        mBottomBar.setGravity(Gravity.CENTER_VERTICAL);
        int btnH = Rows.dp(context, 34);
        int btnGap = Rows.dp(context, 6);

        mPrevBtn = makePill(context, "‹ 上张", false);
        mZoomBtn = makePill(context, "放大 / 存图", true);
        mNextBtn = makePill(context, "下张 ›", false);

        LinearLayout.LayoutParams lpPrev = new LinearLayout.LayoutParams(0, btnH, 1f);
        LinearLayout.LayoutParams lpZoom = new LinearLayout.LayoutParams(0, btnH, 1.3f);
        lpZoom.setMarginStart(btnGap);
        LinearLayout.LayoutParams lpNext = new LinearLayout.LayoutParams(0, btnH, 1f);
        lpNext.setMarginStart(btnGap);
        mBottomBar.addView(mPrevBtn, lpPrev);
        mBottomBar.addView(mZoomBtn, lpZoom);
        mBottomBar.addView(mNextBtn, lpNext);
        bottomWrap.addView(mBottomBar, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LayoutParams botLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        addView(bottomWrap, botLp);

        mBackBtn.setOnClickListener(v -> { if (mCallbacks != null) mCallbacks.onBack(); });
        mAvatar.setOnClickListener(v -> { if (mCallbacks != null) mCallbacks.onAvatar(); });
        mCommentBtn.setOnClickListener(v -> { if (mCallbacks != null) mCallbacks.onComment(); });
        mMoreBtn.setOnClickListener(v -> { if (mCallbacks != null) mCallbacks.onMore(); });
        mPrevBtn.setOnClickListener(v -> stepSlide(-1));
        mNextBtn.setOnClickListener(v -> stepSlide(1));
        mZoomBtn.setOnClickListener(v -> openZoomViewer());

        mPager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                updatePageBadge(position);
            }
        });
    }

    private TextView makePill(Context ctx, String text, boolean accent) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setBackgroundResource(accent
                ? R.drawable.bg_player_accent_pill : R.drawable.bg_player_glass_pill);
        tv.setTextColor(ContextCompat.getColor(ctx,
                accent ? R.color.accent : R.color.on_video_text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.t_caption));
        tv.setTypeface(null, Typeface.BOLD);
        PressScale.attach(tv);
        return tv;
    }

    public void bind(FeedVideo video, Callbacks callbacks) {
        mCallbacks = callbacks;
        mUrls.clear();
        if (video != null && video.imageUrls != null) {
            mUrls.addAll(video.imageUrls);
        }
        mControlsVisible = true;
        mBottomBar.setVisibility(VISIBLE);

        String title = video == null ? "" : (video.authorName == null || video.authorName.isEmpty()
                ? video.title : "@" + video.authorName + "  " + video.title);
        mTitleView.setText(title);
        Fonts.scale(mTitleView, R.dimen.t_body);
        mCommentCount.setText(video == null ? "0" : FeedVideo.formatCount(video.commentCount));

        if (video == null || video.authorAvatar == null || video.authorAvatar.isEmpty()) {
            try { Glide.with(getContext()).clear(mAvatar); } catch (Throwable ignored) {}
            mAvatar.setImageResource(R.drawable.ic_avatar);
        } else {
            Glide.with(getContext())
                    .load(CommentImages.glideUrl(video.authorAvatar))
                    .circleCrop()
                    .placeholder(R.drawable.ic_avatar)
                    .error(R.drawable.ic_avatar)
                    .into(mAvatar);
        }

        mPager.setAdapter(new SlideAdapter());
        mPager.setCurrentItem(0, false);
        updatePageBadge(0);
    }

    /** 回收/切回普通视频时释放图文大图适配器与头像请求，避免低内存手表常驻大图 */
    public void unbind() {
        mCallbacks = null;
        mUrls.clear();
        mPager.setAdapter(null);
        try { Glide.with(getContext()).clear(mAvatar); } catch (Throwable ignored) {}
    }

    public String currentImageUrl() {
        if (mUrls.isEmpty()) return "";
        int idx = Math.max(0, Math.min(mPager.getCurrentItem(), mUrls.size() - 1));
        return mUrls.get(idx);
    }

    private void stepSlide(int delta) {
        if (mUrls.size() <= 1) return;
        int cur = mPager.getCurrentItem();
        int next = cur + delta;
        if (next < 0) next = 0;
        if (next >= mUrls.size()) next = mUrls.size() - 1;
        if (next != cur) {
            mPager.setCurrentItem(next, Settings.animationsEnabled(getContext()));
        }
    }

    private void openZoomViewer() {
        if (mUrls.isEmpty()) return;
        int cur = Math.max(0, Math.min(mPager.getCurrentItem(), mUrls.size() - 1));
        CommentImageDialog.show(getContext(), mUrls, mUrls, cur, false);
    }

    private void updatePageBadge(int position) {
        int total = Math.max(1, mUrls.size());
        int shown = Math.min(position + 1, total);
        mPageBadge.setText("图文 " + shown + " / " + total);
        boolean multi = total > 1;
        mPrevBtn.setVisibility(multi ? VISIBLE : GONE);
        mNextBtn.setVisibility(multi ? VISIBLE : GONE);
        mPrevBtn.setAlpha(position > 0 ? 1f : 0.4f);
        mNextBtn.setAlpha(position < total - 1 ? 1f : 0.4f);
    }

    private final class SlideAdapter extends PagerAdapter {

        @Override
        public int getCount() {
            return mUrls.size();
        }

        @Override
        public boolean isViewFromObject(@NonNull View view, @NonNull Object object) {
            return view == object;
        }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            final ImageView iv = new ImageView(container.getContext());
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(0xFF000000);
            iv.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            final GestureDetector gd = new GestureDetector(container.getContext(),
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                            int w = iv.getWidth();
                            if (w > 0 && mUrls.size() > 1) {
                                float x = e.getX();
                                if (x < w * 0.30f) {
                                    stepSlide(-1);
                                    return true;
                                }
                                if (x > w * 0.70f) {
                                    stepSlide(1);
                                    return true;
                                }
                            }
                            mControlsVisible = !mControlsVisible;
                            mBottomBar.setVisibility(mControlsVisible ? VISIBLE : GONE);
                            return true;
                        }

                        @Override
                        public boolean onDoubleTap(@NonNull MotionEvent e) {
                            if (mCallbacks != null) mCallbacks.onDoubleTapLike();
                            return true;
                        }
                    });
            iv.setOnTouchListener((v, event) -> {
                gd.onTouchEvent(event);
                return true;
            });

            Glide.with(container.getContext())
                    .load(CommentImages.glideUrl(mUrls.get(position)))
                    .format(DecodeFormat.PREFER_RGB_565)
                    .override(1080, 1080)
                    .fitCenter()
                    .into(iv);

            container.addView(iv);
            return iv;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            if (object instanceof View) {
                Glide.with(container.getContext()).clear((View) object);
                container.removeView((View) object);
            }
        }
    }
}
