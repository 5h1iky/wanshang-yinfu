package com.dywatch.app.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.dywatch.app.BuildConfig;
import com.dywatch.app.R;
import com.dywatch.app.net.AnnounceApi;
import com.dywatch.app.net.AnnounceStore;
import com.dywatch.app.net.ApkUpdater;
import com.dywatch.app.net.UpdateChecker;
import com.dywatch.app.util.AppLog;

import java.io.File;

/** 设置 → 检查更新：公告、应用内流式下载安装包与一键拉起系统安装。 */
public class UpdateActivity extends UiActivity {

    private static final String RELEASES_PAGE =
            "https://github.com/5h1iky/wanshang-yinfu/releases/latest";

    private TextView mCurrent, mStatus, mNotes, mAnnounceTitle, mAnnounceText;
    private TextView mProgressText, mBytesText, mRouteBtn, mBrowserBtn, mErrorText;
    private Button mPrimaryBtn;
    private View mProgressBox, mRouteRow;
    private ProgressBar mProgressBar;

    private UpdateChecker.UpdateInfo mLatestInfo;
    private boolean mHasNewer;
    private int mRouteIndex = ApkUpdater.ROUTE_DIRECT;
    private File mReadyApk;
    private ApkUpdater.DownloadHandle mDownloadHandle;
    private boolean mPendingInstallAfterPerm;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);
        setPageTitle("检查更新");

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        mCurrent = findViewById(R.id.tv_update_current);
        mStatus = findViewById(R.id.tv_update_status);
        mNotes = findViewById(R.id.tv_update_notes);
        mAnnounceTitle = findViewById(R.id.tv_announce_title);
        mAnnounceText = findViewById(R.id.tv_announce_text);
        mPrimaryBtn = findViewById(R.id.btn_update_download);
        mProgressBox = findViewById(R.id.update_progress_box);
        mProgressText = findViewById(R.id.tv_update_progress);
        mBytesText = findViewById(R.id.tv_update_bytes);
        mProgressBar = findViewById(R.id.pb_update_download);
        mRouteRow = findViewById(R.id.update_route_row);
        mRouteBtn = findViewById(R.id.btn_update_route);
        mBrowserBtn = findViewById(R.id.btn_update_browser);
        mErrorText = findViewById(R.id.tv_update_error);

        String flavorLabel = "kernel".equals(BuildConfig.FLAVOR)
                ? "内核版（实验性）" : "正式版";
        mCurrent.setText("当前 v" + versionName() + " · " + flavorLabel);

        PressScale.attach(mPrimaryBtn);
        mPrimaryBtn.setEnabled(true);
        mPrimaryBtn.setText("打开 Releases 页面");
        mPrimaryBtn.setOnClickListener(v -> onPrimaryClick());

        View cancelBtn = findViewById(R.id.btn_update_cancel);
        if (cancelBtn != null) {
            PressScale.attach(cancelBtn);
            cancelBtn.setOnClickListener(v -> cancelDownload());
        }
        PressScale.attach(mRouteBtn);
        mRouteBtn.setOnClickListener(v -> cycleRoute());
        PressScale.attach(mBrowserBtn);
        mBrowserBtn.setOnClickListener(v -> openInBrowser(releaseFallbackUrl()));

        renderAnnouncement();
        AnnounceStore.refreshInBackground(this, true, () -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) renderAnnouncement();
        }));
        checkLatest();
    }

    @Override
    protected boolean keepScreenOnWhileVisible() {
        return mDownloadHandle != null;
    }

    private void updateKeepScreenOn(boolean downloading) {
        if (downloading) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mDownloadHandle != null) {
            updateKeepScreenOn(true);
        }
        if (mPendingInstallAfterPerm && mReadyApk != null && mReadyApk.isFile()) {
            mPendingInstallAfterPerm = false;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || getPackageManager().canRequestPackageInstalls()) {
                launchInstaller(mReadyApk);
            }
        }
    }

    @Override
    protected void onDestroy() {
        updateKeepScreenOn(false);
        if (mDownloadHandle != null) {
            mDownloadHandle.cancel();
            mDownloadHandle = null;
        }
        super.onDestroy();
    }

    private void renderAnnouncement() {
        AnnounceApi.Announcement a = AnnounceStore.current(this);
        if (a == null) {
            mAnnounceTitle.setText("暂无公告");
            mAnnounceText.setText("当前没有新的公告。");
            return;
        }
        mAnnounceTitle.setText(a.title == null || a.title.isEmpty() ? "公告" : a.title);
        mAnnounceText.setText(a.text == null || a.text.isEmpty() ? "（无正文）" : a.text);
    }

    private void checkLatest() {
        mStatus.setText("正在检查更新…");
        new Thread(() -> {
            UpdateChecker.UpdateInfo info = new UpdateChecker().fetchLatest();
            File cached = null;
            if (info != null) {
                cached = ApkUpdater.findValidCachedApk(
                        UpdateActivity.this, info, BuildConfig.FLAVOR);
                if (cached == null) {
                    ApkUpdater.cleanupOldApks(UpdateActivity.this,
                            ApkUpdater.safeApkFileName(info.version, BuildConfig.FLAVOR));
                }
            }
            final File finalCached = cached;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mLatestInfo = info;
                if (info == null) {
                    mHasNewer = false;
                    mStatus.setText("暂时无法检查更新");
                    mNotes.setText("可以直接打开 Releases 页面查看最新版本。");
                    mNotes.setVisibility(View.VISIBLE);
                    mRouteRow.setVisibility(View.GONE);
                    mPrimaryBtn.setText("打开 Releases 页面");
                    mPrimaryBtn.setEnabled(true);
                    return;
                }
                String current = versionName();
                mHasNewer = UpdateChecker.isNewer(info.version, current);
                if (mHasNewer) {
                    mStatus.setText("发现新版本 v" + info.version);
                } else if (info.version.equals(current)) {
                    mStatus.setText("当前已是最新版本 v" + info.version);
                } else {
                    mStatus.setText("当前版本 v" + current + " 高于线上最新 v" + info.version);
                }
                if (mHasNewer && info.notes != null && !info.notes.isEmpty()) {
                    mNotes.setText(info.notes);
                    mNotes.setVisibility(View.VISIBLE);
                } else {
                    mNotes.setVisibility(View.GONE);
                }
                mReadyApk = (mHasNewer && finalCached != null) ? finalCached : null;
                refreshActionUi();
                AppLog.i("update", "检查完成 latest=" + info.version
                        + " newer=" + mHasNewer + " cached=" + (mReadyApk != null));
            });
        }, "update-page-check").start();
    }

    private void refreshActionUi() {
        mProgressBox.setVisibility(View.GONE);
        mPrimaryBtn.setVisibility(View.VISIBLE);
        mPrimaryBtn.setEnabled(true);
        mRouteBtn.setText("线路：" + ApkUpdater.routeLabel(mRouteIndex) + " ⇄");

        boolean canInAppDownload = mHasNewer && mLatestInfo != null
                && mLatestInfo.apkUrl != null && !mLatestInfo.apkUrl.isEmpty();
        if (!canInAppDownload) {
            mRouteRow.setVisibility(View.GONE);
            mPrimaryBtn.setText("打开 Releases 页面");
            return;
        }
        mRouteRow.setVisibility(View.VISIBLE);
        if (mReadyApk != null && mReadyApk.isFile()) {
            mPrimaryBtn.setText("立即安装 v" + mLatestInfo.version);
        } else {
            long partial = ApkUpdater.partialDownloadedBytes(this, mLatestInfo, BuildConfig.FLAVOR);
            String sizeText = ApkUpdater.formatSize(mLatestInfo.apkSize);
            if (partial > 0L) {
                mPrimaryBtn.setText(sizeText.isEmpty()
                        ? "继续下载（已下 " + ApkUpdater.formatSize(partial) + "）"
                        : "继续下载（" + ApkUpdater.formatSize(partial) + " / " + sizeText + "）");
            } else {
                mPrimaryBtn.setText(sizeText.isEmpty()
                        ? "下载更新 v" + mLatestInfo.version
                        : "下载更新（" + sizeText + "）");
            }
        }
    }

    private void onPrimaryClick() {
        if (!mHasNewer || mLatestInfo == null
                || mLatestInfo.apkUrl == null || mLatestInfo.apkUrl.isEmpty()) {
            openInBrowser(releaseFallbackUrl());
            return;
        }
        if (mReadyApk != null && mReadyApk.isFile()) {
            requestInstall(mReadyApk);
            return;
        }
        startInAppDownload();
    }

    private void startInAppDownload() {
        if (mLatestInfo == null || mDownloadHandle != null) return;
        mErrorText.setVisibility(View.GONE);
        mPrimaryBtn.setVisibility(View.GONE);
        mProgressBox.setVisibility(View.VISIBLE);
        mProgressBar.setIndeterminate(true);
        mProgressBar.setProgress(0);
        mProgressText.setText("正在连接…");
        mBytesText.setText(ApkUpdater.formatSize(mLatestInfo.apkSize));
        mRouteBtn.setEnabled(false);
        updateKeepScreenOn(true);

        mDownloadHandle = ApkUpdater.download(this, mLatestInfo, BuildConfig.FLAVOR, mRouteIndex,
                new ApkUpdater.Callback() {
                    @Override
                    public void onProgress(final long downloaded, final long total) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (total > 0) {
                                int pct = (int) Math.min(100L, downloaded * 100L / total);
                                mProgressBar.setIndeterminate(false);
                                mProgressBar.setProgress(pct);
                                mProgressText.setText("下载中 " + pct + "%");
                                mBytesText.setText(ApkUpdater.formatSize(downloaded)
                                        + " / " + ApkUpdater.formatSize(total));
                            } else {
                                mProgressBar.setIndeterminate(true);
                                mProgressText.setText("下载中…");
                                mBytesText.setText(ApkUpdater.formatSize(downloaded));
                            }
                        });
                    }

                    @Override
                    public void onCompleted(final File apkFile) {
                        runOnUiThread(() -> {
                            mDownloadHandle = null;
                            updateKeepScreenOn(false);
                            mRouteBtn.setEnabled(true);
                            if (isFinishing() || isDestroyed()) return;
                            mReadyApk = apkFile;
                            mErrorText.setVisibility(View.GONE);
                            refreshActionUi();
                            UiToast.show(UpdateActivity.this, "下载完成，准备安装");
                            requestInstall(apkFile);
                        });
                    }

                    @Override
                    public void onCancelled() {
                        runOnUiThread(() -> {
                            mDownloadHandle = null;
                            updateKeepScreenOn(false);
                            mRouteBtn.setEnabled(true);
                            if (isFinishing() || isDestroyed()) return;
                            refreshActionUi();
                            UiToast.show(UpdateActivity.this, "已取消下载");
                        });
                    }

                    @Override
                    public void onError(final String message) {
                        runOnUiThread(() -> {
                            mDownloadHandle = null;
                            updateKeepScreenOn(false);
                            mRouteBtn.setEnabled(true);
                            if (isFinishing() || isDestroyed()) return;
                            refreshActionUi();
                            mErrorText.setText(message);
                            mErrorText.setVisibility(View.VISIBLE);
                        });
                    }
                });
    }

    private void cancelDownload() {
        if (mDownloadHandle != null) {
            mDownloadHandle.cancel();
        }
    }

    private void cycleRoute() {
        if (mDownloadHandle != null) return;
        mRouteIndex = ApkUpdater.nextRoute(mRouteIndex);
        mRouteBtn.setText("线路：" + ApkUpdater.routeLabel(mRouteIndex) + " ⇄");
        mErrorText.setVisibility(View.GONE);
        UiToast.show(this, "已切换为：" + ApkUpdater.routeLabel(mRouteIndex));
    }

    private void requestInstall(final File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            DyDialog.show(this, new DyDialog.Opt()
                    .title("需要安装权限")
                    .body("首次应用内更新需开启「允许安装未知应用」，开启后返回即可继续安装。")
                    .positive("去开启", () -> {
                        mPendingInstallAfterPerm = true;
                        try {
                            Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(it);
                        } catch (Exception e) {
                            mPendingInstallAfterPerm = false;
                            UiToast.show(UpdateActivity.this, "无法打开权限设置，请手动开启");
                        }
                    })
                    .negative("稍后", null));
            return;
        }
        launchInstaller(apkFile);
    }

    private void launchInstaller(File apkFile) {
        try {
            startActivity(ApkUpdater.buildInstallIntent(this, apkFile));
        } catch (Exception e) {
            AppLog.i("update", "拉起安装器失败: " + e.getClass().getSimpleName());
            UiToast.show(this, "无法拉起系统安装器，请改用浏览器下载");
        }
    }

    private String releaseFallbackUrl() {
        if (mLatestInfo != null && mLatestInfo.htmlUrl != null && !mLatestInfo.htmlUrl.isEmpty()) {
            return mLatestInfo.htmlUrl;
        }
        return RELEASES_PAGE;
    }

    private void openInBrowser(String url) {
        String target = (url != null && url.trim().startsWith("https://"))
                ? url.trim() : RELEASES_PAGE;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
        } catch (Exception e) {
            UiToast.show(this, "本机没有可打开链接的应用");
            AppLog.i("update", "打开下载链接失败: " + e.getClass().getSimpleName());
        }
    }

    private String versionName() {
        try {
            return String.valueOf(getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception e) {
            return "0.0.0";
        }
    }
}
