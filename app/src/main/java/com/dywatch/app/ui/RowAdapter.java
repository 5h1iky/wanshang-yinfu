package com.dywatch.app.ui;

// 通用列表适配器：评论行与会话行形状相同（昵称 / 元信息 / 摘要），共用一份。
//
// 关于稳定 id：桥那边给不出可信的唯一 id —— 评论只有"昵称+正文+时间"，
// 会话的 key 是 DOM 下标（chat_bridge.js 里 String(i)），列表重排后全变。
// 所以这里不做 DiffUtil（没有稳定 id 它检测不了 move，只会退化成全量 remove+insert），
// 而是让调用方按语义选择通知方式：
//   追加用 notifyItemRangeInserted（评论分页就是纯追加，位置天然不丢）
//   整批替换用 submitList 全量通知（会话/聊天）

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;

import java.util.ArrayList;
import java.util.List;

public class RowAdapter extends RecyclerView.Adapter<RowAdapter.Holder> {

    /** 一行的数据：标题 / 右侧元信息 / 下方摘要 / 可选图片缩略图条 / 可选圆形头像 */
    public static class Item {
        public final String title, meta, summary;
        /** 点击回调携带的载荷（会话对象 / 评论对象） */
        public final Object payload;
        /** 可选缩略图直链列表（评论带图或表情贴纸时非空） */
        public final List<String> imageUrls;
        /** 可选原图直链列表（与 imageUrls 一一对应） */
        public final List<String> originImageUrls;
        public final boolean isSticker;
        /** 可选用户头像直链；showAvatar 为 true 时无地址也展示默认头像占位 */
        public final String avatarUrl;
        public final boolean showAvatar;

        public Item(String title, String meta, String summary, Object payload) {
            this(title, meta, summary, payload, null, null, false, "", false);
        }

        public Item(String title, String meta, String summary, Object payload,
                    List<String> imageUrls, List<String> originImageUrls, boolean isSticker) {
            this(title, meta, summary, payload, imageUrls, originImageUrls, isSticker, "", false);
        }

        public Item(String title, String meta, String summary, Object payload,
                    List<String> imageUrls, List<String> originImageUrls, boolean isSticker,
                    String avatarUrl, boolean showAvatar) {
            this.title = title;
            this.meta = meta;
            this.summary = summary;
            this.payload = payload;
            this.imageUrls = imageUrls;
            this.originImageUrls = originImageUrls;
            this.isSticker = isSticker;
            this.avatarUrl = avatarUrl == null ? "" : avatarUrl;
            this.showAvatar = showAvatar;
        }
    }

    public interface OnRowClick {
        void onClick(Object payload);
    }

    public interface OnRowLongClick {
        boolean onLongClick(Object payload);
    }

    private final List<Item> mItems = new ArrayList<>();
    private final OnRowClick mClick;
    private OnRowLongClick mLongClick;

    public RowAdapter(OnRowClick click) {
        mClick = click;
    }

    public void setOnRowLongClick(OnRowLongClick longClick) {
        mLongClick = longClick;
    }

    /** 整批替换（会话列表：每次回来重拉，条数不大） */
    public void submitList(List<Item> list) {
        mItems.clear();
        if (list != null) mItems.addAll(list);
        notifyDataSetChanged();
    }

    /** 追加一批（评论分页：增量抓取，靠它天然保住滚动位置） */
    public void append(List<Item> list) {
        if (list == null || list.isEmpty()) return;
        int from = mItems.size();
        mItems.addAll(list);
        notifyItemRangeInserted(from, list.size());
    }

    public void clear() {
        int n = mItems.size();
        mItems.clear();
        if (n > 0) notifyItemRangeRemoved(0, n);
    }

    public int size() {
        return mItems.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_row, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        final Item it = mItems.get(position);
        h.title.setText(it.title);
        h.meta.setText(it.meta == null ? "" : it.meta);
        if (it.summary == null || it.summary.isEmpty()) {
            h.summary.setVisibility(View.GONE);
        } else {
            h.summary.setVisibility(View.VISIBLE);
            h.summary.setText(it.summary);
        }
        CommentImages.bindAvatar(h.avatar, it.avatarUrl, it.showAvatar);
        CommentImages.bindStrip(h.images, it.imageUrls, it.originImageUrls, it.isSticker);
        // 行正文跟随字号缩放，右侧时间戳元信息保持固定尺寸
        Fonts.scale(h.title, R.dimen.t_body);
        Fonts.scale(h.summary, R.dimen.t_body);
        View.OnClickListener click = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mClick != null) mClick.onClick(it.payload);
            }
        };
        h.itemView.setOnClickListener(click);
        // 有些机型会把触摸目标落在文本子控件上；把点击同时挂到阅读面，保证整行可点。
        h.title.setOnClickListener(click);
        h.summary.setOnClickListener(click);
        if (h.avatar != null) h.avatar.setOnClickListener(click);
        if (mLongClick != null) {
            View.OnLongClickListener longClick = new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    return mLongClick.onLongClick(it.payload);
                }
            };
            h.itemView.setOnLongClickListener(longClick);
            h.title.setOnLongClickListener(longClick);
            h.summary.setOnLongClickListener(longClick);
            if (h.avatar != null) h.avatar.setOnLongClickListener(longClick);
        } else {
            h.itemView.setOnLongClickListener(null);
            h.title.setOnLongClickListener(null);
            h.summary.setOnLongClickListener(null);
            if (h.avatar != null) h.avatar.setOnLongClickListener(null);
        }
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    public static class Holder extends RecyclerView.ViewHolder {
        public final TextView title, meta, summary;
        public final ImageView avatar;
        public final LinearLayout images;

        Holder(View v) {
            super(v);
            title = v.findViewById(R.id.row_title);
            meta = v.findViewById(R.id.row_meta);
            summary = v.findViewById(R.id.row_summary);
            avatar = v.findViewById(R.id.row_avatar);
            images = v.findViewById(R.id.row_images);
        }
    }
}
