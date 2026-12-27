package com.danikula.videocache;

import android.util.Log;

public final class Logger {

    private static final String TAG = "VideoCache";

    private static boolean IS_DEBUG = false;

    public static void setDebug(boolean isDebug) {
        IS_DEBUG = isDebug;
    }

    public static void debug(String msg) {
        if (IS_DEBUG) {
            Log.d(TAG, msg);
        }
    }

    public static void info(String msg) {
        if (IS_DEBUG) {
            Log.i(TAG, msg);
        }
    }

    // warn/error 恒输出到 logcat（tag=VideoCache），debug/info 按 IS_DEBUG 开关控制
    public static void warn(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    public static void error(String msg) {
        try {
            Log.e(TAG, msg);
        } catch (Throwable ignored) {
        }
    }
}
