package com.dywatch.app.feed;

// Based on DKVideoPlayer Tiktok2Adapter (Apache-2.0, Copyright Doikki; see lib/LICENSE-DKVideoPlayer.txt).

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.viewpager.widget.PagerAdapter;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.dywatch.app.R;
import com.dywatch.app.cache.PreloadManager;

import java.util.ArrayList;
import java.util.List;

/** 视频与图文统一全屏适配器：右侧操作栏精简为头像 / 评论 / ⋯。 */
public class FeedAdapter extends PagerAdapter {

    public interface ActionListener {
        void onLike(FeedVideo video, ViewHolder holder);
        void onDoubleTapLike(FeedVideo video, ViewHolder holder);
        void onComment(FeedVideo video);
        void onCollect(FeedVideo video, ViewHolder holder);
        void onShare(FeedVideo video);
        void onMore(FeedVideo video, ViewHolder holder);
        void onAvatar(FeedVideo video);
        void onBack();
    }

    private final List<View> mViewPool = new ArrayList<>();
    private final List<FeedVideo> mVideos;
    private final ActionListener mActionListener;
    private final int mPreloadOwnerId;

    public FeedAdapter(List<FeedVideo> videos, ActionListener listener) {
        this(videos, listener, 0);
    }

    public FeedAdapter(List<FeedVideo> videos, ActionListener listener, int preloadOwnerId) {
        this.mVideos = videos;
        this.mActionListener = listener;
        this.mPreloadOwnerId = preloadOwnerId;
    }

    @Override
    public int getCount() {
        return mVideos == null ? 0 : mVideos.size();
    }

    @Override
    public int getItemPosition(@NonNull Object object) {
        View view = (View) object;
        Object tag = view.getTag();
        if (!(tag instanceof ViewHolder)) return POSITION_NONE;
        FeedVideo item = ((ViewHolder) tag).mItem;
        int idx = mVideos == null ? -1 : mVideos.indexOf(item);
        return idx >= 0 ? idx : POSITION_NONE;
    }

    @Override
    public boolean isViewFromObject(@NonNull View view, @NonNull Object o) {
        return view == o;
    }

    @NonNull
    @Override
    public Object instantiateItem(@NonNull ViewGroup container, int position) {
        Context context = container.getContext();
        final int pos = Math.min(position, Math.max(0, mVideos.size() - 1));
        View view = null;
        if (!mViewPool.isEmpty()) {
            view = mViewPool.remove(0);
        }

        final ViewHolder viewHolder;
        if (view == null) {
            view = LayoutInflater.from(context).inflate(R.layout.item_feed, container, false);
            viewHolder = new ViewHolder(view);
        } else {
            viewHolder = (ViewHolder) view.getTag();
        }

        final FeedVideo item = mVideos.get(pos);
        viewHolder.mPlayerContainer.removeAllViews();
        viewHolder.mPosition = pos;
        viewHolder.mItem = item;

        if (item.isPhotoPost) {
            viewHolder.mTikTokView.setVisibility(View.GONE);
            viewHolder.mPhotoPostView.setVisibility(View.VISIBLE);
            viewHolder.mPhotoPostView.bind(item, new PhotoPostView.Callbacks() {
                @Override public void onBack() {
                    if (mActionListener != null) mActionListener.onBack();
                }
                @Override public void onAvatar() {
                    if (mActionListener != null) mActionListener.onAvatar(item);
                }
                @Override public void onComment() {
                    if (mActionListener != null) mActionListener.onComment(item);
                }
                @Override public void onMore() {
                    if (mActionListener != null) mActionListener.onMore(item, viewHolder);
                }
                @Override public void onDoubleTapLike() {
                    if (mActionListener != null) mActionListener.onDoubleTapLike(item, viewHolder);
                }
            });
            container.addView(view);
            return view;
        }

        viewHolder.mPhotoPostView.unbind();
        viewHolder.mPhotoPostView.setVisibility(View.GONE);
        viewHolder.mTikTokView.setVisibility(View.VISIBLE);
        if (item.playUrl != null && !item.playUrl.isEmpty()) {
            PreloadManager.getInstance(context).addPreloadTask(
                    item.playUrl, position, mPreloadOwnerId);
        }
        Glide.with(context)
                .load(item.coverUrl)
                .format(DecodeFormat.PREFER_RGB_565)
                .placeholder(android.R.color.black)
                .listener(imageLog("封面", item.awemeId))
                .into(viewHolder.mThumb);

        if (viewHolder.mIvAvatar != null) {
            if (item.authorAvatar == null || item.authorAvatar.isEmpty()) {
                Glide.with(context).clear(viewHolder.mIvAvatar);
                viewHolder.mIvAvatar.setImageResource(R.drawable.ic_avatar);
            } else {
                Glide.with(context)
                        .load(item.authorAvatar)
                        .circleCrop()
                        .placeholder(R.drawable.ic_avatar)
                        .error(R.drawable.ic_avatar)
                        .listener(imageLog("头像", item.awemeId))
                        .into(viewHolder.mIvAvatar);
            }
        }
        viewHolder.mTitle.setText(item.authorName == null || item.authorName.isEmpty()
                ? item.title : "@" + item.authorName + "  " + item.title);
        com.dywatch.app.ui.Fonts.scale(viewHolder.mTitle, R.dimen.t_lede);

        viewHolder.mTikTokView.setOnBackClickListener(() -> {
            if (mActionListener != null) mActionListener.onBack();
        });
        viewHolder.mTikTokView.setOnDoubleTapLikeListener(() -> {
            if (mActionListener != null) mActionListener.onDoubleTapLike(item, viewHolder);
        });
        bindActions(viewHolder, item);

        viewHolder.mBtnComment.setOnClickListener(v -> {
            if (mActionListener != null) mActionListener.onComment(item);
        });
        if (viewHolder.mBtnMore != null) {
            viewHolder.mBtnMore.setOnClickListener(v -> {
                if (mActionListener != null) mActionListener.onMore(item, viewHolder);
            });
        }
        if (viewHolder.mIvAvatar != null) {
            viewHolder.mIvAvatar.setOnClickListener(v -> {
                if (mActionListener != null) mActionListener.onAvatar(item);
            });
        }
        container.addView(view);
        return view;
    }

    /** 局部刷新评论计数（点赞/收藏状态收纳在 ⋯ 抽屉内实时读取 FeedVideo） */
    public static void bindActions(ViewHolder h, FeedVideo v) {
        if (h == null || v == null) return;
        if (h.mTvCommentCount != null) {
            h.mTvCommentCount.setText(FeedVideo.formatCount(v.commentCount));
        }
    }

    private static com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>
    imageLog(final String what, final String awemeId) {
        return new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
            @Override
            public boolean onLoadFailed(@androidx.annotation.Nullable
                                        com.bumptech.glide.load.engine.GlideException e,
                                        Object model,
                                        @NonNull com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                        boolean isFirstResource) {
                com.dywatch.app.util.AppLog.i("feed", what + "加载失败 aweme=" + awemeId
                        + " err=" + (e == null ? "?" : e.getClass().getSimpleName()));
                return false;
            }

            @Override
            public boolean onResourceReady(android.graphics.drawable.Drawable resource,
                                           Object model,
                                           @NonNull com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target,
                                           @NonNull com.bumptech.glide.load.DataSource dataSource,
                                           boolean isFirstResource) {
                com.dywatch.app.util.AppLog.i("feed", what + "加载成功 aweme=" + awemeId
                        + " from=" + dataSource);
                return false;
            }
        };
    }

    @Override
    public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
        View itemView = (View) object;
        container.removeView(itemView);
        Object tag = itemView.getTag();
        if (tag instanceof ViewHolder) {
            ViewHolder vh = (ViewHolder) tag;
            FeedVideo item = vh.mItem;
            if (item != null && !item.isPhotoPost
                    && item.playUrl != null && !item.playUrl.isEmpty()) {
                PreloadManager.getInstance(container.getContext()).removePreloadTask(item.playUrl);
            }
            vh.mPhotoPostView.unbind();
            try {
                Glide.with(container.getContext()).clear(vh.mThumb);
                if (vh.mIvAvatar != null) Glide.with(container.getContext()).clear(vh.mIvAvatar);
            } catch (Throwable ignored) {}
            vh.mItem = null;
        }
        mViewPool.add(itemView);
    }

    public static class ViewHolder {
        public int mPosition;
        public FeedVideo mItem;
        public TextView mTitle;
        public ImageView mThumb;
        public TikTokView mTikTokView;
        public PhotoPostView mPhotoPostView;
        public FrameLayout mPlayerContainer;
        public View mBtnComment, mBtnMore;
        public ImageView mIvAvatar;
        public TextView mTvCommentCount;

        ViewHolder(View itemView) {
            mTikTokView = itemView.findViewById(R.id.tiktok_view);
            mPhotoPostView = itemView.findViewById(R.id.photo_post_view);
            mTitle = mTikTokView.findViewById(R.id.tv_title);
            mThumb = mTikTokView.findViewById(R.id.iv_thumb);
            mPlayerContainer = itemView.findViewById(R.id.container);
            mBtnComment = mTikTokView.findViewById(R.id.btn_comment);
            mBtnMore = mTikTokView.findViewById(R.id.btn_more);
            mIvAvatar = mTikTokView.findViewById(R.id.iv_avatar);
            mTvCommentCount = mTikTokView.findViewById(R.id.tv_comment_count);
            itemView.setTag(this);
        }
    }
}
