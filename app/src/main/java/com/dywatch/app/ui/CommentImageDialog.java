package com.dywatch.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.dywatch.app.R;
import com.dywatch.app.feed.FullscreenGestureHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 评论图片/表情贴纸全屏查看弹窗（参考哔哩终端 {@code ImageViewerActivity}）。
 *
 * 支持多图左右翻页与「第 i/N 张」页码指示，单页内复用 {@link FullscreenGestureHelper}
 * 提供双指缩放（1x–5x）、缩放后平移（自动屏蔽翻页冲突）、双击缩放/复位与单击关闭。
 */
public final class CommentImageDialog {

    private CommentImageDialog() {}

    public static void show(Context ctx, String originUrl, String thumbUrl, boolean isSticker) {
        List<String> origins = TextUtils.isEmpty(originUrl)
                ? Collections.<String>emptyList()
                : Collections.singletonList(originUrl);
        List<String> thumbs = TextUtils.isEmpty(thumbUrl)
                ? Collections.<String>emptyList()
                : Collections.singletonList(thumbUrl);
        show(ctx, origins, thumbs, 0, isSticker);
    }

    public static void show(Context ctx, @Nullable List<String> originUrls,
                            @Nullable List<String> thumbUrls, int startIndex,
                            final boolean isSticker) {
        final Activity act = unwrapActivity(ctx);
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final List<String> thumbs = thumbUrls == null ? Collections.<String>emptyList() : thumbUrls;
        final List<String> origins = originUrls == null ? Collections.<String>emptyList() : originUrls;
        final int count = Math.max(thumbs.size(), origins.size());
        if (count == 0) return;

        final List<String> safeThumbs = new ArrayList<>(count);
        final List<String> safeOrigins = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String t = i < thumbs.size() && thumbs.get(i) != null ? thumbs.get(i) : "";
            String o = i < origins.size() && origins.get(i) != null ? origins.get(i) : "";
            if (o.isEmpty()) o = t;
            if (t.isEmpty()) t = o;
            safeThumbs.add(t);
            safeOrigins.add(o);
        }
        final int initialPos = Math.max(0, Math.min(startIndex, count - 1));

        final View content = act.getLayoutInflater().inflate(R.layout.dialog_comment_image, null);
        final ViewPager vp = content.findViewById(R.id.vp_comment_preview);
        final TextView tvPage = content.findViewById(R.id.tv_preview_page);
        final TextView btnSave = content.findViewById(R.id.btn_save_preview);
        final TextView btnClose = content.findViewById(R.id.btn_close_preview);
        final TextView tvHint = content.findViewById(R.id.tv_preview_hint);

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        dlg.setCancelable(true);
        dlg.setCanceledOnTouchOutside(true);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        final FullscreenGestureHelper[] helpers = new FullscreenGestureHelper[count];
        final String defaultHint = isSticker
                ? "单击关闭"
                : (count > 1 ? "左右切图 · 双指缩放 · 单击关闭" : "双指缩放 · 单击关闭");
        tvHint.setText(defaultHint);

        if (count > 1) {
            tvPage.setVisibility(View.VISIBLE);
            tvPage.setText("第 " + (initialPos + 1) + "/" + count + " 张");
        } else {
            tvPage.setVisibility(View.GONE);
        }

        vp.setAdapter(new PagerAdapter() {
            @Override
            public int getCount() {
                return count;
            }

            @Override
            public boolean isViewFromObject(@NonNull View view, @NonNull Object object) {
                return view == object;
            }

            @NonNull
            @Override
            public Object instantiateItem(@NonNull ViewGroup container, final int position) {
                FrameLayout page = new FrameLayout(act);
                page.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

                final ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setContentDescription("评论大图预览");
                page.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));

                final ProgressBar pb = new ProgressBar(act);
                pb.setIndeterminate(true);
                int pbSize = Rows.dp(act, 28);
                FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(pbSize, pbSize);
                pbLp.gravity = Gravity.CENTER;
                page.addView(pb, pbLp);

                final TextView tvErr = new TextView(act);
                tvErr.setText("图片加载失败，单击关闭");
                tvErr.setTextColor(ContextCompat.getColor(act, R.color.text_primary));
                tvErr.setBackgroundResource(R.drawable.bg_player_glass_pill);
                tvErr.setPadding(Rows.dp(act, 12), Rows.dp(act, 6), Rows.dp(act, 12), Rows.dp(act, 6));
                tvErr.setVisibility(View.GONE);
                FrameLayout.LayoutParams errLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                errLp.gravity = Gravity.CENTER;
                page.addView(tvErr, errLp);

                final FullscreenGestureHelper helper = new FullscreenGestureHelper(
                        act,
                        new FullscreenGestureHelper.TargetProvider() {
                            @Nullable
                            @Override
                            public View get() {
                                return iv;
                            }
                        },
                        new FullscreenGestureHelper.Callback() {
                            @Override
                            public void onSingleTap() {
                                dlg.dismiss();
                            }

                            @Override
                            public void onDoubleTap(MotionEvent e, boolean zoomed) {
                                if (helpers[position] != null) {
                                    helpers[position].setScale(2.5f);
                                }
                            }
                        });
                helper.setScaleListener(new FullscreenGestureHelper.ScaleListener() {
                    @Override
                    public void onScaleChanged(float scale) {
                        if (vp.getCurrentItem() != position) return;
                        if (scale > 1.02f) {
                            tvHint.setText(String.format(Locale.US, "%.1fx · 点此复位", scale));
                        } else {
                            tvHint.setText(defaultHint);
                        }
                    }
                });
                helpers[position] = helper;

                page.setOnTouchListener(new View.OnTouchListener() {
                    @Override
                    public boolean onTouch(View v, MotionEvent event) {
                        boolean consumed = helper.onTouchEvent(event);
                        // 缩放态或双指手势禁止 ViewPager 抢占水平滑动，确保平移顺畅
                        boolean lockPager = helper.isZoomed() || event.getPointerCount() > 1;
                        if (v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(lockPager);
                        }
                        return consumed || true;
                    }
                });

                loadPageImage(act, iv, pb, tvErr, safeOrigins.get(position),
                        safeThumbs.get(position), isSticker);
                container.addView(page);
                return page;
            }

            @Override
            public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
                if (position >= 0 && position < helpers.length) {
                    helpers[position] = null;
                }
                if (object instanceof ViewGroup) {
                    ViewGroup vg = (ViewGroup) object;
                    if (vg.getChildCount() > 0 && vg.getChildAt(0) instanceof ImageView) {
                        Glide.with(act).clear(vg.getChildAt(0));
                    }
                }
                container.removeView((View) object);
            }
        });
        final Runnable[] restoreHintTask = new Runnable[1];
        final Runnable[] restoreBtnTask = new Runnable[1];
        final Runnable cancelTimers = new Runnable() {
            @Override
            public void run() {
                if (restoreHintTask[0] != null) tvHint.removeCallbacks(restoreHintTask[0]);
                if (restoreBtnTask[0] != null) btnSave.removeCallbacks(restoreBtnTask[0]);
            }
        };

        vp.setCurrentItem(initialPos, false);
        vp.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                if (count > 1) {
                    tvPage.setText("第 " + (position + 1) + "/" + count + " 张");
                }
                for (int i = 0; i < helpers.length; i++) {
                    if (i != position && helpers[i] != null && helpers[i].isZoomed()) {
                        helpers[i].reset();
                    }
                }
                cancelTimers.run();
                if (btnSave.isEnabled()) {
                    btnSave.setText("保存");
                }
                tvHint.setText(defaultHint);
            }
        });

        tvHint.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int cur = vp.getCurrentItem();
                if (cur >= 0 && cur < helpers.length && helpers[cur] != null && helpers[cur].isZoomed()) {
                    helpers[cur].reset();
                } else {
                    dlg.dismiss();
                }
            }
        });

        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface dialog) {
                cancelTimers.run();
            }
        });

        PressScale.attach(btnSave);
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int idx = Math.max(0, Math.min(vp.getCurrentItem(), count - 1));
                cancelTimers.run();
                btnSave.setEnabled(false);
                btnSave.setAlpha(0.6f);
                btnSave.setText("保存中…");
                CommentImageSaver.save(act, safeOrigins.get(idx), safeThumbs.get(idx),
                        new CommentImageSaver.Callback() {
                            @Override
                            public void onSaved(String hint) {
                                if (!dlg.isShowing()) {
                                    UiToast.show(act, hint);
                                    return;
                                }
                                btnSave.setEnabled(true);
                                btnSave.setAlpha(1f);
                                btnSave.setText("已保存");
                                showTempHint(tvHint, hint, vp, helpers, defaultHint, restoreHintTask);
                                restoreBtnTask[0] = new Runnable() {
                                    @Override
                                    public void run() {
                                        btnSave.setText("保存");
                                    }
                                };
                                btnSave.postDelayed(restoreBtnTask[0], 1800L);
                            }

                            @Override
                            public void onError(String message) {
                                if (!dlg.isShowing()) {
                                    UiToast.show(act, message);
                                    return;
                                }
                                btnSave.setEnabled(true);
                                btnSave.setAlpha(1f);
                                btnSave.setText("保存");
                                showTempHint(tvHint, message, vp, helpers, defaultHint, restoreHintTask);
                            }
                        });
            }
        });

        PressScale.attach(btnClose);
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        dlg.show();
        UiActivity.trackDialogIfSupported(act, dlg);
        if (w != null) {
            int vw = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportWidthPx()
                    : act.getResources().getDisplayMetrics().widthPixels;
            int vh = act instanceof UiActivity
                    ? ((UiActivity) act).getViewportHeightPx()
                    : act.getResources().getDisplayMetrics().heightPixels;
            w.setLayout(vw, vh);
        }
    }

    private static void loadPageImage(Activity act, final ImageView iv,
                                      final ProgressBar pb, final TextView tvErr,
                                      String primary, String thumb, boolean isSticker) {
        final boolean hasFallback = !TextUtils.isEmpty(thumb) && !thumb.equals(primary);
        RequestListener<Drawable> terminalListener = new RequestListener<Drawable>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                        Target<Drawable> target, boolean isFirstResource) {
                pb.setVisibility(View.GONE);
                tvErr.setVisibility(View.VISIBLE);
                return false;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model,
                                           Target<Drawable> target, DataSource dataSource,
                                           boolean isFirstResource) {
                pb.setVisibility(View.GONE);
                tvErr.setVisibility(View.GONE);
                return false;
            }
        };
        RequestListener<Drawable> primaryListener = hasFallback
                ? new RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                                Target<Drawable> target, boolean isFirstResource) {
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(Drawable resource, Object model,
                                                   Target<Drawable> target, DataSource dataSource,
                                                   boolean isFirstResource) {
                        pb.setVisibility(View.GONE);
                        tvErr.setVisibility(View.GONE);
                        return false;
                    }
                }
                : terminalListener;

        int vw = act instanceof UiActivity
                ? ((UiActivity) act).getViewportWidthPx()
                : act.getResources().getDisplayMetrics().widthPixels;
        int vh = act instanceof UiActivity
                ? ((UiActivity) act).getViewportHeightPx()
                : act.getResources().getDisplayMetrics().heightPixels;
        int decodeCap = Math.max(512, Math.min(2048, Math.max(vw, vh) * 3));

        com.bumptech.glide.RequestBuilder<Drawable> req = Glide.with(act)
                .load(CommentImages.glideUrl(primary))
                .fitCenter()
                .override(decodeCap, decodeCap)
                .listener(primaryListener);
        if (!isSticker) {
            req = req.format(DecodeFormat.PREFER_RGB_565);
        }
        if (hasFallback) {
            req = req
                    .thumbnail(Glide.with(act).load(CommentImages.glideUrl(thumb)).fitCenter())
                    .error(Glide.with(act)
                            .load(CommentImages.glideUrl(thumb))
                            .fitCenter()
                            .listener(terminalListener));
        }
        req.into(iv);
    }

    private static void showTempHint(final TextView tvHint, String message,
                                     final ViewPager vp,
                                     final FullscreenGestureHelper[] helpers,
                                     final String defaultHint,
                                     final Runnable[] restoreHintTask) {
        if (restoreHintTask[0] != null) {
            tvHint.removeCallbacks(restoreHintTask[0]);
        }
        tvHint.setText(message);
        restoreHintTask[0] = new Runnable() {
            @Override
            public void run() {
                int cur = vp.getCurrentItem();
                if (cur >= 0 && cur < helpers.length && helpers[cur] != null && helpers[cur].isZoomed()) {
                    tvHint.setText("点此复位");
                } else {
                    tvHint.setText(defaultHint);
                }
            }
        };
        tvHint.postDelayed(restoreHintTask[0], 2200L);
    }

    @Nullable
    private static Activity unwrapActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }
}
