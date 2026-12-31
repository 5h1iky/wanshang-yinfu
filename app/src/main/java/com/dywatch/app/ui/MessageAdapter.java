package com.dywatch.app.ui;

// 聊天消息适配器：气泡按方向左右分栏（我靠右 / 对方靠左）。
// 复用 item_message.xml，方向靠 LayoutParams 的 gravity 与 margin 切换，
// 避免再维护一份镜像布局。

import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.feed.FeedActivity;
import com.dywatch.app.feed.FeedVideo;

import java.util.ArrayList;
import java.util.List;

public class MessageAdapter extends RecyclerView.Adapter<MessageAdapter.Holder> {

    private final List<ChatMessage> mItems = new ArrayList<>();

    /** 整批替换（桥每 5s 回全量；条数有限，重建开销可接受） */
    public void submitList(List<ChatMessage> list) {
        mItems.clear();
        if (list != null) mItems.addAll(list);
        notifyDataSetChanged();
    }

    /**
     * 本地回声：刚发出的消息先显示出来（等桥轮询回来才有真数据，那之前不能空白）。
     * 只追加不落 mAll——下次 submitList 会用服务端数据整批替换，不会重复。
     */
    public void appendLocal(List<ChatMessage> list) {
        if (list == null || list.isEmpty()) return;
        int from = mItems.size();
        mItems.addAll(list);
        notifyItemRangeInserted(from, list.size());
    }

    /** 按对象身份撤回发送失败的本地乐观回声气泡 */
    public boolean remove(ChatMessage msg) {
        if (msg == null) return false;
        int i = mItems.indexOf(msg);
        if (i < 0) return false;
        mItems.remove(i);
        notifyItemRemoved(i);
        return true;
    }

    public int size() {
        return mItems.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_message, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        final ChatMessage m = mItems.get(position);
        boolean out = m.direction == ChatMessage.OUT;
        Context ctx = h.col.getContext();

        // 通过根 LinearLayout gravity 区分左右对齐，避免强转 RecyclerView.LayoutParams
        h.col.setGravity(out ? Gravity.END : Gravity.START);
        int side = Rows.dp(ctx, 80);
        int edge = Rows.dp(ctx, 8);
        h.col.setPadding(out ? side : edge, edge, out ? edge : side, edge);

        boolean hasImages = m.hasImages();
        boolean shareCard = m.isShareCard();
        boolean pureMedia = hasImages && !shareCard && isPlaceholderText(m.text);

        if (h.bubble != null) {
            h.bubble.setBackgroundResource(pureMedia ? 0
                    : (out ? R.drawable.bg_bubble_out : R.drawable.bg_bubble_in));
            h.bubble.setGravity(out ? Gravity.END : Gravity.START);
            if (shareCard) {
                h.bubble.setClickable(true);
                h.bubble.setFocusable(true);
                h.bubble.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openSharedVideo(v.getContext(), m);
                    }
                });
            } else {
                h.bubble.setOnClickListener(null);
                h.bubble.setClickable(false);
                h.bubble.setFocusable(false);
            }
        }

        if (h.media != null) {
            CommentImages.bindStrip(h.media, m.imageUrls, m.originImageUrls, m.isSticker);
            if (shareCard && h.media.getChildCount() > 0) {
                // 分享视频卡片点击统一跳播放页，而非仅放大封面
                h.media.getChildAt(0).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openSharedVideo(v.getContext(), m);
                    }
                });
            }
        }

        if (pureMedia) {
            h.text.setVisibility(View.GONE);
            h.text.setText("");
        } else {
            h.text.setVisibility(View.VISIBLE);
            String label = m.text;
            if (shareCard) {
                String prefix = m.shareAuthor == null || m.shareAuthor.isEmpty()
                        ? "" : ("@" + m.shareAuthor + " · ");
                label = prefix + (label == null || label.isEmpty() ? "分享作品" : label) + "\n点此观看 ›";
            }
            h.text.setText(label);
            h.text.setGravity(out && !shareCard ? Gravity.END : Gravity.START);
            h.text.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary));
            h.text.setBackgroundResource(0);
            Fonts.scale(h.text, R.dimen.t_body);
            if (shareCard) {
                h.text.setOnLongClickListener(null);
                h.text.setLongClickable(false);
                h.text.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openSharedVideo(v.getContext(), m);
                    }
                });
            } else {
                h.text.setOnClickListener(null);
                h.text.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        if (m.text == null || m.text.isEmpty()) return false;
                        CopyTextDialog.show(v.getContext(), m.text);
                        return true;
                    }
                });
            }
        }

        h.meta.setText((out ? "我" : "对方")
                + (m.timeText == null || m.timeText.isEmpty() ? "" : (" · " + m.timeText)));
        h.meta.setGravity(out ? Gravity.END : Gravity.START);
    }

    private static boolean isPlaceholderText(String text) {
        if (text == null) return true;
        String t = text.trim();
        return t.isEmpty() || "[图片]".equals(t) || "[表情]".equals(t);
    }

    private static void openSharedVideo(Context ctx, ChatMessage m) {
        if (ctx == null || m == null || m.shareAwemeId == null || m.shareAwemeId.isEmpty()) return;
        ArrayList<FeedVideo> one = new ArrayList<>(1);
        String cover = m.hasImages() ? m.imageUrls.get(0) : "";
        one.add(new FeedVideo(m.text, "", cover, m.shareAwemeId,
                m.shareAuthor == null ? "" : m.shareAuthor, 0, 0, 0));
        Intent it = new Intent(ctx, FeedActivity.class);
        it.putExtra(FeedActivity.EXTRA_VIDEO_LIST, one);
        it.putExtra(FeedActivity.EXTRA_START_INDEX, 0);
        ctx.startActivity(it);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    public static class Holder extends RecyclerView.ViewHolder {
        public final LinearLayout col, bubble, media;
        public final TextView meta, text;

        Holder(View v) {
            super(v);
            col = v.findViewById(R.id.msg_col);
            bubble = v.findViewById(R.id.msg_bubble);
            media = v.findViewById(R.id.msg_media);
            meta = v.findViewById(R.id.msg_meta);
            text = v.findViewById(R.id.msg_text);
        }
    }
}
