package com.dywatch.app.login;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.dywatch.app.R;
import com.dywatch.app.ui.UiActivity;
import com.dywatch.app.ui.UiToast;
import com.dywatch.app.util.AppLog;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 纯 Java 零原生库二维码扫描页（系统 Camera + ZXing Core）。
 *
 * 专用于手机端扫描手表「手机同步登录」局域网配对二维码：
 * 保持 webview 正式版零 .so 与 7 MB 轻量体积，扫码命中合法局域网配对链接后立即回传并退出。
 */
@SuppressWarnings("deprecation")
public class QrScanActivity extends UiActivity implements SurfaceHolder.Callback {

    public static final String EXTRA_QR_TEXT = "qr_text";
    private static final String TAG = "qrscan";
    private static final int REQ_CAMERA = 3102;

    private SurfaceView mSurface;
    private TextView mHint;
    private TextView mTorchBtn;
    private Camera mCamera;
    private boolean mSurfaceReady;
    private boolean mTorchOn;
    private final AtomicBoolean mDecoding = new AtomicBoolean(false);
    private final AtomicBoolean mFound = new AtomicBoolean(false);
    private long mLastDecodeAt;
    private ExecutorService mDecodeExec;
    private QRCodeReader mReader;
    private Map<DecodeHintType, Object> mHints;

    @Override
    protected boolean enableQuickNav() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qr_scan);

        mSurface = findViewById(R.id.qr_preview_surface);
        mHint = findViewById(R.id.tv_qr_scan_hint);
        mTorchBtn = findViewById(R.id.btn_qr_torch);

        mReader = new QRCodeReader();
        mHints = new EnumMap<>(DecodeHintType.class);
        mHints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        mHints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        mHints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        mDecodeExec = Executors.newSingleThreadExecutor();

        findViewById(R.id.btn_qr_back).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        mTorchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleTorch(); }
        });
        mSurface.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { triggerAutoFocus(); }
        });
        mSurface.getHolder().addCallback(this);

        ensureCameraPermission();
    }

    private void ensureCameraPermission() {
        if (Build.VERSION.SDK_INT < 23
                || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            if (mSurfaceReady) openCamera();
            return;
        }
        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (mSurfaceReady) openCamera();
        } else {
            UiToast.show(this, "未授予相机权限，可使用自动发现与 6 位配对码同步");
            finish();
        }
    }

    @Override
    public void surfaceCreated(@NonNull SurfaceHolder holder) {
        mSurfaceReady = true;
        if (Build.VERSION.SDK_INT < 23
                || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
        // 相机打开后即持续预览，无需重复重配
    }

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        mSurfaceReady = false;
        closeCamera();
    }

    private void openCamera() {
        if (mCamera != null || !mSurfaceReady || isFinishing() || isDestroyed()) return;
        Camera cam = null;
        try {
            int cameraId = findBackCameraId();
            cam = cameraId >= 0 ? Camera.open(cameraId) : Camera.open();
            if (cam == null) {
                UiToast.show(this, "未检测到可用后置摄像头");
                finish();
                return;
            }
            Camera.Parameters params = cam.getParameters();
            Camera.Size best = choosePreviewSize(params.getSupportedPreviewSizes());
            if (best != null) {
                params.setPreviewSize(best.width, best.height);
            }
            params.setPreviewFormat(ImageFormat.NV21);
            List<String> focusModes = params.getSupportedFocusModes();
            if (focusModes != null) {
                if (focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                } else if (focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
                }
            }
            try {
                cam.setParameters(params);
            } catch (RuntimeException ignored) {
            }
            cam.setDisplayOrientation(computeDisplayOrientation(cameraId));
            cam.setPreviewDisplay(mSurface.getHolder());
            final Camera.Size activeSize = cam.getParameters().getPreviewSize();
            cam.setPreviewCallback(new Camera.PreviewCallback() {
                @Override
                public void onPreviewFrame(byte[] data, Camera camera) {
                    if (mFound.get() || data == null || activeSize == null) return;
                    long now = System.currentTimeMillis();
                    if (now - mLastDecodeAt < 180L) return;
                    if (!mDecoding.compareAndSet(false, true)) return;
                    mLastDecodeAt = now;
                    final byte[] copy = data.clone();
                    final int w = activeSize.width;
                    final int h = activeSize.height;
                    ExecutorService exec = mDecodeExec;
                    if (exec == null || exec.isShutdown()) {
                        mDecoding.set(false);
                        return;
                    }
                    exec.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                decodeFrame(copy, w, h);
                            } finally {
                                mDecoding.set(false);
                            }
                        }
                    });
                }
            });
            cam.startPreview();
            mCamera = cam;
        } catch (Throwable t) {
            if (cam != null && mCamera == null) {
                try { cam.release(); } catch (Throwable ignored) {}
            }
            AppLog.i(TAG, "打开摄像头失败: " + t.getClass().getSimpleName());
            UiToast.show(this, "无法打开摄像头，请改用 6 位配对码同步");
            finish();
        }
    }

    private int findBackCameraId() {
        int count = Camera.getNumberOfCameras();
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < count; i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) return i;
        }
        return count > 0 ? 0 : -1;
    }

    private int computeDisplayOrientation(int cameraId) {
        if (cameraId < 0) return 90;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, info);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = 0;
            if (rotation == android.view.Surface.ROTATION_90) degrees = 90;
            else if (rotation == android.view.Surface.ROTATION_180) degrees = 180;
            else if (rotation == android.view.Surface.ROTATION_270) degrees = 270;
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
                return (360 - ((info.orientation + degrees) % 360)) % 360;
            }
            return (info.orientation - degrees + 360) % 360;
        } catch (Throwable ignored) {
            return 90;
        }
    }

    private void decodeFrame(byte[] nv21, int w, int h) {
        if (mFound.get() || w <= 0 || h <= 0) return;
        // 先扫中央方框区域，再兜底整帧，兼容竖屏与近距拍摄小表盘二维码
        int crop = Math.min(w, h) * 3 / 4;
        int left = (w - crop) / 2;
        int top = (h - crop) / 2;
        String text = tryDecode(nv21, w, h, left, top, crop, crop);
        if (text == null) {
            text = tryDecode(nv21, w, h, 0, 0, w, h);
        }
        if (text == null || text.isEmpty()) return;

        if (LanSyncClient.parsePairingQr(text) == null) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isDestroyed() && mHint != null) {
                        mHint.setText("这不是手表配对二维码，请扫描手表「手机同步登录」里的二维码");
                    }
                }
            });
            return;
        }

        if (mFound.compareAndSet(false, true)) {
            final String matched = text;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent out = new Intent();
                    out.putExtra(EXTRA_QR_TEXT, matched);
                    setResult(RESULT_OK, out);
                    finish();
                }
            });
        }
    }

    private String tryDecode(byte[] nv21, int dataW, int dataH, int left, int top, int w, int h) {
        try {
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                    nv21, dataW, dataH, left, top, w, h, false);
            BinaryBitmap bmp = new BinaryBitmap(new HybridBinarizer(src));
            Result r = mReader.decode(bmp, mHints);
            return r == null ? null : r.getText();
        } catch (Exception ignored) {
            return null;
        } finally {
            mReader.reset();
        }
    }

    private static Camera.Size choosePreviewSize(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = null;
        int bestDiff = Integer.MAX_VALUE;
        for (Camera.Size s : sizes) {
            if (s.width < 640 || s.height < 480) continue;
            if (s.width > 1920 || s.height > 1080) continue;
            int diff = Math.abs(s.width - 1280) + Math.abs(s.height - 720);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = s;
            }
        }
        return best != null ? best : sizes.get(0);
    }

    private void triggerAutoFocus() {
        final Camera cam = mCamera;
        if (cam == null) return;
        try {
            cam.cancelAutoFocus();
            cam.autoFocus(new Camera.AutoFocusCallback() {
                @Override
                public void onAutoFocus(boolean success, final Camera camera) {
                    if (mSurface != null) {
                        mSurface.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (mCamera == camera) {
                                    try { camera.cancelAutoFocus(); } catch (Throwable ignored) {}
                                }
                            }
                        }, 1200L);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void toggleTorch() {
        Camera cam = mCamera;
        if (cam == null) return;
        try {
            Camera.Parameters p = cam.getParameters();
            List<String> modes = p.getSupportedFlashModes();
            if (modes == null || !modes.contains(Camera.Parameters.FLASH_MODE_TORCH)) {
                UiToast.show(this, "当前设备不支持补光灯");
                return;
            }
            mTorchOn = !mTorchOn;
            p.setFlashMode(mTorchOn
                    ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
            cam.setParameters(p);
            if (mTorchBtn != null) {
                mTorchBtn.setText(mTorchOn ? "关灯" : "补光");
                mTorchBtn.setTextColor(ContextCompat.getColor(this,
                        mTorchOn ? R.color.accent : R.color.text_secondary));
            }
        } catch (Throwable ignored) {
        }
    }

    private void closeCamera() {
        Camera cam = mCamera;
        mCamera = null;
        mTorchOn = false;
        if (mTorchBtn != null) {
            mTorchBtn.setText("补光");
            mTorchBtn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        }
        if (cam != null) {
            try { cam.setPreviewCallback(null); } catch (Throwable ignored) {}
            try { cam.stopPreview(); } catch (Throwable ignored) {}
            try { cam.release(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        closeCamera();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mSurfaceReady && !mFound.get()
                && (Build.VERSION.SDK_INT < 23
                || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED)) {
            openCamera();
        }
    }

    @Override
    protected void onDestroy() {
        closeCamera();
        ExecutorService exec = mDecodeExec;
        mDecodeExec = null;
        if (exec != null) exec.shutdownNow();
        super.onDestroy();
    }
}
