package com.dywatch.app.player;

import androidx.annotation.NonNull;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import com.dywatch.app.ui.Settings;
import com.dywatch.app.util.AppLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 手表端硬解/系统软解选择器（纯 Java 零 .so）。
 *
 * 仅对视频轨道按用户设置的解码模式筛选编解码器，音频轨道始终沿用系统默认策略，
 * 避免影响纯音频或视频伴音播放。
 */
@UnstableApi
public final class WatchDecoderSelector implements MediaCodecSelector {

    private static final String TAG = "player";

    private final int mMode;

    private WatchDecoderSelector(int mode) {
        mMode = mode;
    }

    public static MediaCodecSelector forMode(int mode) {
        if (mode == Settings.DECODER_HARDWARE || mode == Settings.DECODER_SOFTWARE) {
            return new WatchDecoderSelector(mode);
        }
        return MediaCodecSelector.DEFAULT;
    }

    @NonNull
    @Override
    public List<MediaCodecInfo> getDecoderInfos(
            @NonNull String mimeType,
            boolean requiresSecureDecoder,
            boolean requiresTunnelingDecoder) throws MediaCodecUtil.DecoderQueryException {
        List<MediaCodecInfo> all = MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
        if (all.isEmpty() || !MimeTypes.isVideo(mimeType)) {
            return all;
        }
        if (mMode == Settings.DECODER_SOFTWARE) {
            return selectSoftware(all, mimeType);
        }
        if (mMode == Settings.DECODER_HARDWARE) {
            return selectHardware(all, mimeType);
        }
        return all;
    }

    private static List<MediaCodecInfo> selectSoftware(List<MediaCodecInfo> all, String mimeType) {
        List<MediaCodecInfo> sw = new ArrayList<>();
        List<MediaCodecInfo> hw = new ArrayList<>();
        for (MediaCodecInfo info : all) {
            if (isSoftwareDecoder(info.name, info.softwareOnly, info.hardwareAccelerated)) {
                sw.add(info);
            } else {
                hw.add(info);
            }
        }
        if (sw.isEmpty()) {
            AppLog.i(TAG, "未找到视频系统软解(" + mimeType + ")，回落系统默认解码列表");
            return all;
        }
        Collections.sort(sw, new Comparator<MediaCodecInfo>() {
            @Override
            public int compare(MediaCodecInfo a, MediaCodecInfo b) {
                return Integer.compare(softwarePriority(a.name), softwarePriority(b.name));
            }
        });
        // 将软解排在最前，同时保留硬解作为尾随兜底：
        // Android 6.0+ 系统软解支持 High Profile 会直接命中首位软解；
        // Android 5.x 系统软解仅支持 Baseline Profile，保留硬解兜底可避免 High Profile 视频直接报错无法播放。
        List<MediaCodecInfo> ordered = new ArrayList<>(sw.size() + hw.size());
        ordered.addAll(sw);
        ordered.addAll(hw);
        return ordered;
    }

    private static List<MediaCodecInfo> selectHardware(List<MediaCodecInfo> all, String mimeType) {
        List<MediaCodecInfo> hw = new ArrayList<>();
        List<MediaCodecInfo> sw = new ArrayList<>();
        for (MediaCodecInfo info : all) {
            if (!isSoftwareDecoder(info.name, info.softwareOnly, info.hardwareAccelerated)) {
                hw.add(info);
            } else {
                sw.add(info);
            }
        }
        if (hw.isEmpty()) {
            AppLog.i(TAG, "未找到视频硬解(" + mimeType + ")，回落系统默认解码列表");
            return all;
        }
        List<MediaCodecInfo> ordered = new ArrayList<>(hw.size() + sw.size());
        ordered.addAll(hw);
        ordered.addAll(sw);
        return ordered;
    }

    /**
     * 判断编解码器是否属于软件解码器（兼容 API 21-28 名称启发式与 API 29+ 系统标记）。
     */
    public static boolean isSoftwareDecoder(String codecName, boolean softwareOnlyFlag,
                                            boolean hardwareAcceleratedFlag) {
        if (softwareOnlyFlag) return true;
        String lower = codecName == null ? "" : codecName.toLowerCase(Locale.US);
        if (isKnownSoftwareName(lower)) return true;
        if (hardwareAcceleratedFlag) return false;
        if (isKnownHardwareName(lower)) return false;
        return false;
    }

    /**
     * 软件解码器优先级：优先选择兼容性最好的 Android/Google 标准软解，其次 OEM 软解。
     */
    public static int softwarePriority(String codecName) {
        String lower = codecName == null ? "" : codecName.toLowerCase(Locale.US);
        if (lower.startsWith("c2.android.")) return 0;
        if (lower.startsWith("omx.google.")) return 1;
        if (lower.startsWith("omx.ffmpeg.")) return 2;
        return 3;
    }

    /** 根据编解码器名称判断其展示标签（供诊断日志与测试使用）。 */
    public static String describeDecoder(String codecName) {
        if (codecName == null || codecName.trim().isEmpty()) return "未知";
        String lower = codecName.toLowerCase(Locale.US);
        String kind;
        if (isKnownSoftwareName(lower)) {
            kind = "软解";
        } else if (isKnownHardwareName(lower)) {
            kind = "硬解";
        } else {
            kind = "系统";
        }
        return codecName + " (" + kind + ")";
    }

    /** 纯函数排序入口：按解码模式将目标类别排在前面，并保留另一类作为能力不足时的兜底。 */
    public static List<String> filterCodecNames(List<String> names, int mode) {
        if (names == null || names.isEmpty()) return Collections.emptyList();
        if (mode != Settings.DECODER_SOFTWARE && mode != Settings.DECODER_HARDWARE) {
            return new ArrayList<>(names);
        }
        List<String> primary = new ArrayList<>();
        List<String> fallback = new ArrayList<>();
        for (String name : names) {
            boolean sw = isSoftwareDecoder(name, false, false);
            if ((mode == Settings.DECODER_SOFTWARE && sw)
                    || (mode == Settings.DECODER_HARDWARE && !sw)) {
                primary.add(name);
            } else {
                fallback.add(name);
            }
        }
        if (primary.isEmpty()) return new ArrayList<>(names);
        if (mode == Settings.DECODER_SOFTWARE) {
            Collections.sort(primary, new Comparator<String>() {
                @Override
                public int compare(String a, String b) {
                    return Integer.compare(softwarePriority(a), softwarePriority(b));
                }
            });
        }
        List<String> ordered = new ArrayList<>(primary.size() + fallback.size());
        ordered.addAll(primary);
        ordered.addAll(fallback);
        return ordered;
    }

    private static boolean isKnownSoftwareName(String lower) {
        return lower.startsWith("omx.google.")
                || lower.startsWith("c2.android.")
                || lower.startsWith("omx.ffmpeg.")
                || lower.startsWith("omx.sec.avc.sw.")
                || lower.startsWith("omx.sec.hevc.sw.")
                || lower.startsWith("omx.sec.mpeg4.sw.")
                || lower.startsWith("omx.rk.video_decoder.sw")
                || lower.startsWith("av.codec.")
                || lower.contains(".sw.dec")
                || lower.endsWith(".sw");
    }

    private static boolean isKnownHardwareName(String lower) {
        return lower.startsWith("omx.qcom.")
                || lower.startsWith("c2.qti.")
                || lower.startsWith("omx.mtk.")
                || lower.startsWith("c2.mtk.")
                || lower.startsWith("omx.sprd.")
                || lower.startsWith("c2.sprd.")
                || lower.startsWith("omx.exynos.")
                || lower.startsWith("c2.exynos.")
                || lower.startsWith("omx.hisi.")
                || lower.startsWith("c2.hisi.")
                || lower.startsWith("omx.rk.")
                || lower.startsWith("c2.rk.")
                || lower.startsWith("omx.amlogic.")
                || lower.startsWith("omx.allwinner.")
                || lower.startsWith("omx.nvidia.")
                || lower.startsWith("omx.intel.")
                || lower.startsWith("omx.ti.")
                || lower.startsWith("omx.broadcom.");
    }
}
