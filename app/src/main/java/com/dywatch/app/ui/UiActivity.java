package com.dywatch.app.ui;

// 全站 Activity 基类：统一掌管手表底座能力——
// ① 按用户设置与手表预览框应用全局逻辑密度（UiScale）；
// ② 手机端可选手表预览框（WatchPreviewHelper，真手表永不触发）；
// ③ 二级页任意位置右滑返回（SwipeBackLayout，按设置可关）；
// ④ 哔哩终端同款可收起/点开顶栏快捷导航（QuickNavOverlay）；
// ⑤ 圆屏/异形屏边距内缩（applyPageInsets）、屏幕常亮与单实例轻提示宿主。

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.dywatch.app.R;
import com.dywatch.app.feed.FeedActivity;

public class UiActivity extends AppCompatActivity {

    public static final String EXTRA_TRANSITION = "_dy_trans";
    public static final int TRANSITION_PUSH = 0;
    public static final int TRANSITION_MEDIA = 1;
    public static final int TRANSITION_FADE = 2;

    private WatchPreviewSpec.Metrics mPreviewMetrics;
    private WatchPreviewHelper.WrapResult mPreviewWrap;
    private FrameLayout mViewportContainer;
    private SwipeBackLayout mSwipeBack;
    private QuickNavOverlay mQuickNav;
    private int mSysInsetL, mSysInsetT, mSysInsetR, mSysInsetB;
    private float mCreatedScale;
    private int mCreatedPreviewPreset;
    private float mCreatedFontScale;
    private boolean mFinishedBySwipe;
    private final java.util.List<java.lang.ref.WeakReference<android.app.Dialog>> mTrackedDialogs =
            new java.util.ArrayList<>();

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(UiScale.wrap(this, newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        mPreviewMetrics = UiScale.computeMetrics(this);
        mCreatedScale = Settings.scale(this);
        mCreatedPreviewPreset = Settings.watchPreviewPreset(this);
        mCreatedFontScale = Settings.fontScale(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    public void setContentView(int layoutResID) {
        View page = LayoutInflater.from(this).inflate(layoutResID, null, false);
        setContentView(page);
    }

    @Override
    public void setContentView(View view) {
        wrapAndSetContentView(view);
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        wrapAndSetContentView(view);
    }

    private void wrapAndSetContentView(View pageView) {
        View content = pageView;
        if (enableSwipeBack()) {
            mSwipeBack = new SwipeBackLayout(this);
            mSwipeBack.setSwipeEnabled(Settings.swipeBackEnabled(this));
            mSwipeBack.setOnSwipeBackListener(new SwipeBackLayout.OnSwipeBackListener() {
                @Override public void onSwipeBack() {
                    mFinishedBySwipe = true;
                    finish();
                }
            });
            mSwipeBack.addView(pageView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            content = mSwipeBack;
        } else {
            mSwipeBack = null;
        }

        if (isWatchPreviewActive()) {
            WatchPreviewHelper.WrapResult wrapped = WatchPreviewHelper.wrap(this, content, mPreviewMetrics);
            mPreviewWrap = wrapped;
            mViewportContainer = wrapped.viewport;
            super.setContentView(wrapped.rootView);
            attachSystemInsets(wrapped.rootView);
        } else {
            mPreviewWrap = null;
            FrameLayout root = new FrameLayout(this);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            mViewportContainer = root;
            super.setContentView(root);
            attachSystemInsets(root);
        }

        applyPageInsets();
        wireHeaderQuickNav();
    }

    /** 适配 Android 15–16（targetSdk 36）强制 Edge-to-Edge，防止状态栏/挖孔/导航条遮挡页头与底栏 */
    private void attachSystemInsets(View host) {
        if (host == null) return;
        ViewCompat.setOnApplyWindowInsetsListener(host, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            mSysInsetL = bars.left;
            mSysInsetT = bars.top;
            mSysInsetR = bars.right;
            mSysInsetB = bars.bottom;
            applyPageInsets();
            return insets;
        });
        ViewCompat.requestApplyInsets(host);
    }

    @Override
    public void onConfigurationChanged(@androidx.annotation.NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mPreviewWrap != null) {
            boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
            mPreviewWrap.setLandscapeFullscreen(landscape);
            applyPageInsets();
        }
    }

    /** 子类覆写：当前页的转场风格（默认标准推入；视频/直播页返回 TRANSITION_MEDIA）。 */
    protected int pageTransitionStyle() {
        return TRANSITION_PUSH;
    }

    @Override
    public void startActivity(Intent intent, Bundle options) {
        super.startActivity(intent, options);
        applyEnterTransition(intent);
    }

    @Override
    public void finish() {
        super.finish();
        if (mFinishedBySwipe) {
            overridePendingTransition(0, 0);
            return;
        }
        if (!Settings.animationsEnabled(this)) {
            overridePendingTransition(0, 0);
            return;
        }
        int style = pageTransitionStyle();
        if (style == TRANSITION_MEDIA) {
            overridePendingTransition(R.anim.anim_page_pop_enter, R.anim.anim_media_exit);
        } else if (style == TRANSITION_FADE) {
            overridePendingTransition(R.anim.anim_fade_enter, R.anim.anim_fade_exit);
        } else {
            overridePendingTransition(R.anim.anim_page_pop_enter, R.anim.anim_page_pop_exit);
        }
    }

    private void applyEnterTransition(Intent intent) {
        if (intent == null) return;
        if (!Settings.animationsEnabled(this)) {
            overridePendingTransition(0, 0);
            return;
        }
        int explicit = intent.getIntExtra(EXTRA_TRANSITION, -1);
        if (explicit == TRANSITION_FADE) {
            overridePendingTransition(R.anim.anim_fade_enter, R.anim.anim_fade_exit);
            return;
        }
        if (explicit == TRANSITION_MEDIA || isMediaIntent(intent)) {
            overridePendingTransition(R.anim.anim_media_enter, R.anim.anim_page_exit_behind);
            return;
        }
        if (intent.getComponent() != null
                && getPackageName().equals(intent.getComponent().getPackageName())) {
            overridePendingTransition(R.anim.anim_page_enter, R.anim.anim_page_exit_behind);
        }
    }

    private static boolean isMediaIntent(Intent intent) {
        if (intent.getComponent() == null) return false;
        String cls = intent.getComponent().getClassName();
        return FeedActivity.class.getName().equals(cls)
                || LiveActivity.class.getName().equals(cls);
    }

    /** 子类覆写：是否允许在当前页启用右滑返回（主屏、全屏播放页关闭）。 */
    protected boolean enableSwipeBack() {
        return true;
    }

    /** 运行期动态开关全局右滑返回（例如图文横滑翻图期临时停用，回到普通视频后恢复）。 */
    public final void setRuntimeSwipeBackEnabled(boolean enabled) {
        if (mSwipeBack != null) {
            mSwipeBack.setSwipeEnabled(enabled && enableSwipeBack() && Settings.swipeBackEnabled(this));
        }
    }

    /** 子类覆写：是否允许套用手机端手表预览框。 */
    protected boolean allowWatchPreview() {
        return true;
    }

    /** 子类覆写：是否允许在页头点击标题呼出快捷切换条。 */
    protected boolean enableQuickNav() {
        return true;
    }

    /** 子类覆写：本页是否需要常亮。 */
    protected boolean keepScreenOnWhileVisible() {
        return false;
    }

    /** 子类覆写：点击快捷切换条「回到顶部」或重复点击当前页时如何回顶。 */
    protected View findScrollTopTarget() {
        return findFirstScrollable(mViewportContainer);
    }

    public final boolean isWatchPreviewActive() {
        return allowWatchPreview() && mPreviewMetrics != null && mPreviewMetrics.active;
    }

    public final boolean isWatchPreviewRound() {
        return isWatchPreviewActive() && mPreviewMetrics.preset.round;
    }

    /** 当前有效视口宽度（开启手表预览时为表盘框像素宽，否则为屏幕宽），供自绘弹窗对齐。 */
    public final int getViewportWidthPx() {
        if (isWatchPreviewActive()) return mPreviewMetrics.boxWidthPx;
        return getResources().getDisplayMetrics().widthPixels;
    }

    /** 当前有效视口高度（开启手表预览时为表盘框像素高，否则为屏幕高），供自绘弹窗限高。 */
    public final int getViewportHeightPx() {
        if (isWatchPreviewActive()) return mPreviewMetrics.boxHeightPx;
        return getResources().getDisplayMetrics().heightPixels;
    }

    /** 记录归属当前页面的弹窗，页面销毁前统一安全关闭，避免 WindowLeaked。 */
    public final void trackDialog(android.app.Dialog dlg) {
        if (dlg == null) return;
        for (int i = mTrackedDialogs.size() - 1; i >= 0; i--) {
            android.app.Dialog existing = mTrackedDialogs.get(i).get();
            if (existing == null || !existing.isShowing()) {
                mTrackedDialogs.remove(i);
            }
        }
        mTrackedDialogs.add(new java.lang.ref.WeakReference<>(dlg));
    }

    public static void trackDialogIfSupported(android.app.Activity act, android.app.Dialog dlg) {
        if (act instanceof UiActivity && dlg != null) {
            ((UiActivity) act).trackDialog(dlg);
        }
    }

    /** 返回应用内浮层（轻提示 / 快捷导航条）的挂载容器。 */
    public final ViewGroup getOverlayHost() {
        return mViewportContainer;
    }

    /**
     * 应用圆屏/异形屏边距内缩：
     * 常规模式作用于 DecorView 根节点，手表预览模式作用于表盘视口容器内部。
     */
    public final void applyPageInsets() {
        int ph = Settings.paddingHPercent(this);
        int pv = Settings.paddingVPercent(this);
        boolean round = Settings.isRound(this) || isWatchPreviewRound();

        if (isWatchPreviewActive() && mViewportContainer != null) {
            getWindow().getDecorView().getRootView().setPadding(0, 0, 0, 0);
            if (mPreviewWrap != null) {
                mPreviewWrap.applySystemInsets(mSysInsetL, mSysInsetT, mSysInsetR, mSysInsetB);
                if (mPreviewWrap.isLandscapeFullscreen()) {
                    mViewportContainer.setPadding(0, 0, 0, 0);
                    return;
                }
            }
            int w = mPreviewMetrics.boxWidthPx;
            int h = mPreviewMetrics.boxHeightPx;
            int effH = ph == 0 && isWatchPreviewRound() ? 7 : ph;
            int effV = pv == 0 && isWatchPreviewRound() ? 10 : pv;
            int side = w * effH / 100;
            int vert = h * effV / 100;
            int bottom = round ? vert + h * 3 / 100 : vert;
            mViewportContainer.setPadding(side, vert, side, bottom);
            applyRoundHeaderInset(round, w);
            return;
        }

        View decorRoot = getWindow().getDecorView().getRootView();
        decorRoot.setPadding(0, 0, 0, 0);
        int side = 0;
        int vert = 0;
        int bottom = 0;
        int viewportW = getResources().getDisplayMetrics().widthPixels;
        if (ph != 0 || pv != 0) {
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(m);
            viewportW = m.widthPixels;
            side = m.widthPixels * ph / 100;
            vert = m.heightPixels * pv / 100;
            bottom = round ? vert + m.heightPixels * 3 / 100 : vert;
        }
        if (mViewportContainer != null) {
            mViewportContainer.setPadding(
                    mSysInsetL + side,
                    mSysInsetT + vert,
                    mSysInsetR + side,
                    mSysInsetB + bottom);
        }
        applyRoundHeaderInset(round, viewportW);
    }

    /** 圆表顶部弦宽较窄：额外给单行页头两侧留出安全内缩，确保返回箭头与时钟完整落在圆内。 */
    private void applyRoundHeaderInset(boolean round, int viewportW) {
        View header = findViewById(R.id.header_root);
        if (header == null) return;
        int extraH = round ? Math.round(viewportW * 0.08f) : 0;
        header.setPadding(extraH, header.getPaddingTop(), extraH, header.getPaddingBottom());
    }

    /** 设置单行页头的标题；页面无 include_header 时静默跳过。 */
    protected void setPageTitle(String title) {
        TextView tv = findViewById(R.id.tv_page_name);
        if (tv != null) tv.setText(title);
    }

    /** 接入全视口快捷导航抽屉：点击页头标题或下拉箭即可展开/收起。 */
    private void wireHeaderQuickNav() {
        if (!enableQuickNav() || mViewportContainer == null) return;
        final View headerRoot = findViewById(R.id.header_root);
        final View pageName = findViewById(R.id.tv_page_name);
        final View titleGroup = findViewById(R.id.header_title_group);
        final View navTrigger = findViewById(R.id.btn_header_nav);
        if (headerRoot == null || pageName == null) return;

        mQuickNav = new QuickNavOverlay(this, navTrigger, new Runnable() {
            @Override public void run() {
                scrollCurrentPageToTop();
            }
        }, new QuickNavOverlay.ScrollStateProvider() {
            @Override public boolean isScrolledDown() {
                View target = findScrollTopTarget();
                return target != null && target.canScrollVertically(-1);
            }
        });
        mViewportContainer.addView(mQuickNav.getView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        View.OnClickListener toggleListener = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (mQuickNav == null) return;
                mQuickNav.toggle();
            }
        };
        if (titleGroup != null) {
            titleGroup.setClickable(true);
            titleGroup.setOnClickListener(toggleListener);
        } else {
            pageName.setClickable(true);
            pageName.setOnClickListener(toggleListener);
        }
        if (navTrigger != null) {
            navTrigger.setVisibility(View.VISIBLE);
        }
    }

    /** 平滑回到当前页顶部（供快捷导航条与列表页复用）。 */
    protected void scrollCurrentPageToTop() {
        View target = findScrollTopTarget();
        if (target instanceof RecyclerView) {
            ((RecyclerView) target).smoothScrollToPosition(0);
        } else if (target instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) target).smoothScrollTo(0, 0);
        }
    }

    private static View findFirstScrollable(View root) {
        if (root == null) return null;
        if (root instanceof RecyclerView || root instanceof android.widget.ScrollView) return root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findFirstScrollable(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @androidx.annotation.NonNull String[] permissions,
                                           @androidx.annotation.NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        CommentImageSaver.onRequestPermissionsResult(requestCode, grantResults);
        VideoSaver.onRequestPermissionsResult(requestCode, grantResults);
    }

    @Override
    public void onBackPressed() {
        if (mQuickNav != null && mQuickNav.isShowing()) {
            mQuickNav.hide();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Math.abs(Settings.scale(this) - mCreatedScale) >= 0.005f
                || Settings.watchPreviewPreset(this) != mCreatedPreviewPreset
                || Math.abs(Settings.fontScale(this) - mCreatedFontScale) >= 0.005f) {
            recreate();
            return;
        }
        if (mSwipeBack != null) {
            mSwipeBack.setSwipeEnabled(Settings.swipeBackEnabled(this));
        }
        applyPageInsets();
        if (keepScreenOnWhileVisible() && Settings.keepScreenOn(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    protected void onDestroy() {
        for (java.lang.ref.WeakReference<android.app.Dialog> ref : mTrackedDialogs) {
            android.app.Dialog dlg = ref.get();
            if (dlg != null && dlg.isShowing()) {
                try {
                    dlg.dismiss();
                } catch (Throwable ignored) {
                }
            }
        }
        mTrackedDialogs.clear();
        super.onDestroy();
    }
}
