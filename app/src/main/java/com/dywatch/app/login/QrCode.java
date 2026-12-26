package com.dywatch.app.login;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

/**
 * 纯 Java 二维码编码工具。
 *
 * {@link #encode(String, int)} 可在 JVM 单元测试中直接运行；
 * {@link #toBitmap(String, int)} 输出高对比度黑白位图供手表屏幕展示。
 */
public final class QrCode {

    private QrCode() {}

    /** 将文本编码为 QR 矩阵（M 级纠错、UTF-8、2 模块白边以利小屏识别） */
    public static BitMatrix encode(String content, int size) throws WriterException {
        if (content == null || content.isEmpty()) {
            throw new IllegalArgumentException("二维码内容为空");
        }
        int targetSize = Math.max(1, size);
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 2);
        return new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, targetSize, targetSize, hints);
    }

    /** 渲染为黑白 {@link Bitmap} */
    public static Bitmap toBitmap(String content, int sizePx) throws WriterException {
        BitMatrix matrix = encode(content, sizePx);
        int w = matrix.getWidth();
        int h = matrix.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) {
            int offset = y * w;
            for (int x = 0; x < w; x++) {
                pixels[offset + x] = matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
    }
}
