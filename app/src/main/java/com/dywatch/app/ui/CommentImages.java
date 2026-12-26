package com.dywatch.app.ui;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.dywatch.app.R;
import com.dywatch.app.net.DouyinApi;

import java.util.List;

/**
 * 评论区与回复区头像及图片/表情贴纸卡片渲染器（参考哔哩终端 {@code ReplyAdapter}）。
 *
 * - 统一携带抖音图床防盗链请求头（Referer/UA）；
 * - 普通图片采用圆角自适应卡片并使用 RGB_565 降内存，多图时展示「共N张」角标并支持翻页查看；
 * - 表情贴纸保留透明通道并按原比例居中展示。
 */
public final class CommentImages {

    private CommentImages() {}

    /** 构造携带抖音图床防盗链请求头的 GlideUrl */
    public static GlideUrl glideUrl(String url) {
        return new GlideUrl(url, new LazyHeaders.Builder()
                .addHeader("Referer", "https://www.douyin.com/")
                .addHeader("User-Agent", DouyinApi.UA)
                .build());
    }

    /** 绑定圆形头像；showPlaceholder 为 false 且无地址时隐藏控件，避免影响会话列表等复用行 */
    public static void bindAvatar(@Nullable ImageView iv, @Nullable String avatarUrl,
                                  boolean showPlaceholder) {
        if (iv == null) return;
        if (TextUtils.isEmpty(avatarUrl)) {
            Glide.with(iv).clear(iv);
            if (showPlaceholder) {
                iv.setVisibility(View.VISIBLE);
                iv.setImageResource(R.drawable.ic_avatar);
            } else {
                iv.setVisibility(View.GONE);
            }
            return;
        }
        iv.setVisibility(View.VISIBLE);
        Glide.with(iv)
                .load(glideUrl(avatarUrl))
                .circleCrop()
                .placeholder(R.drawable.ic_avatar)
                .error(R.drawable.ic_avatar)
                .into(iv);
    }

    /** 将图片或贴纸卡片绑定到容器；无图时隐藏容器并清理旧请求，防止复用串图 */
    public static void bindStrip(@Nullable LinearLayout container,
                                 @Nullable final List<String> thumbs,
                                 @Nullable final List<String> origins,
                                 final boolean isSticker) {
        if (container == null) return;
        if (thumbs == null || thumbs.isEmpty()) {
            clearChildren(container);
            container.setVisibility(View.GONE);
            return;
        }

        container.setVisibility(View.VISIBLE);
        Context ctx = container.getContext();
        final int total = thumbs.size();
        boolean singleSticker = isSticker && total == 1;

        FrameLayout card;
        ImageView iv;
        TextView badge;
        if (container.getChildCount() > 0 && container.getChildAt(0) instanceof FrameLayout) {
            card = (FrameLayout) container.getChildAt(0);
            iv = (ImageView) card.getChildAt(0);
            badge = (TextView) card.getChildAt(1);
        } else {
            container.removeAllViews();
            card = new FrameLayout(ctx);
            card.setClickable(true);
            card.setFocusable(true);
            iv = new ImageView(ctx);
            iv.setContentDescription("评论图片");
            card.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            badge = new TextView(ctx);
            badge.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary));
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            badge.setBackgroundColor(0x9918181F);
            badge.setPadding(Rows.dp(ctx, 6), Rows.dp(ctx, 2), Rows.dp(ctx, 6), Rows.dp(ctx, 2));
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.gravity = Gravity.BOTTOM | Gravity.END;
            card.addView(badge, bLp);
            container.addView(card);
        }

        final int radiusPx = Rows.dp(ctx, singleSticker ? 10 : 9);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        card.setClipToOutline(true);
        card.setBackgroundResource(R.drawable.bg_settings_row);

        FrameLayout.LayoutParams ivLp = (FrameLayout.LayoutParams) iv.getLayoutParams();
        if (singleSticker) {
            int s = Rows.dp(ctx, 76);
            ivLp.width = s;
            ivLp.height = s;
            int pad = Rows.dp(ctx, 4);
            iv.setPadding(pad, pad, pad, pad);
            iv.setAdjustViewBounds(false);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        } else {
            ivLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            ivLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            iv.setPadding(0, 0, 0, 0);
            iv.setAdjustViewBounds(true);
            iv.setMaxWidth(Rows.dp(ctx, 180));
            iv.setMaxHeight(Rows.dp(ctx, 132));
            iv.setMinimumWidth(Rows.dp(ctx, 72));
            iv.setMinimumHeight(Rows.dp(ctx, 56));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
        iv.setLayoutParams(ivLp);

        if (total > 1) {
            badge.setText("共" + total + "张");
            badge.setVisibility(View.VISIBLE);
        } else {
            badge.setVisibility(View.GONE);
        }

        final String thumbUrl = thumbs.get(0);
        final String originUrl = (origins != null && !origins.isEmpty()
                && !TextUtils.isEmpty(origins.get(0))) ? origins.get(0) : thumbUrl;
        loadThumb(iv, thumbUrl, originUrl, singleSticker,
                Rows.dp(ctx, 180), Rows.dp(ctx, 132));

        PressScale.attach(card);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CommentImageDialog.show(v.getContext(), origins, thumbs, 0, isSticker);
            }
        });
    }

    private static void loadThumb(@NonNull ImageView iv, String thumbUrl,
                                  String originUrl, boolean isSticker,
                                  int maxW, int maxH) {
        if (TextUtils.isEmpty(thumbUrl)) {
            Glide.with(iv).clear(iv);
            iv.setImageResource(R.drawable.ic_notice);
            return;
        }
        RequestBuilder<Drawable> req = Glide.with(iv)
                .load(glideUrl(thumbUrl))
                .placeholder(R.drawable.bg_settings_row);
        if (!isSticker) {
            req = req.format(DecodeFormat.PREFER_RGB_565).override(maxW, maxH);
        }
        if (!TextUtils.isEmpty(originUrl) && !originUrl.equals(thumbUrl)) {
            RequestBuilder<Drawable> fallback = Glide.with(iv)
                    .load(glideUrl(originUrl))
                    .error(R.drawable.ic_notice);
            if (!isSticker) {
                fallback = fallback.format(DecodeFormat.PREFER_RGB_565).override(maxW, maxH);
            }
            req = req.error(fallback);
        } else {
            req = req.error(R.drawable.ic_notice);
        }
        req.fitCenter().into(iv);
    }

    private static void clearChildren(@NonNull LinearLayout container) {
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child instanceof FrameLayout && ((FrameLayout) child).getChildCount() > 0) {
                View first = ((FrameLayout) child).getChildAt(0);
                if (first instanceof ImageView) Glide.with(first).clear(first);
                child.setOnClickListener(null);
            } else if (child instanceof ImageView) {
                Glide.with(child).clear(child);
                child.setOnClickListener(null);
            }
        }
    }
}
