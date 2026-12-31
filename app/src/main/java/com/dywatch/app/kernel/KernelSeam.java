package com.dywatch.app.kernel;

import com.dywatch.app.util.AppLog;

/**
 * 「内核构建」接缝（main 源集，**两个变体都会编进来**）。
 *
 * 为什么用反射：GeckoView 只有 `kernel` flavor 才依赖并打包；`webview` flavor 里那些类根本不存在。
 * 直接引用会让 webview 变体编不过（或运行时 NoClassDefFound）。这里用 {@link #enabled()} 先判构建，
 * 再用反射去调内核实现，webview 变体永远不会加载那个类。
 *
 * 当前内核构建（0.9.3）职责：
 *   - 聊天兼容通道（关闭原生私信时走 {@code KernelChatPort} → GeckoView + WebExtension 桥，失败回落 WebView）；
 *   - 实验性点赞/收藏（默认关闭，可在设置 → 内核互动中手动开启验证）。
 */
public final class KernelSeam {

    /** 内核返回结果用（与 ChatEngine.ActionListener 同语义） */
    public interface Callback {
        void onResult(boolean ok, String detail);
    }

    private KernelSeam() {}

    /** 当前构建是不是「装了内核」的那个 */
    public static boolean enabled() {
        return "kernel".equals(com.dywatch.app.BuildConfig.FLAVOR);
    }

    /**
     * 让内核执行一次互动。
     *
     * @return 请求号（非 null 表示已交给内核）；**null = 内核不可用/未就绪，调用方应回落 WebView 引擎**
     */
    public static String action(android.content.Context ctx, String kind, String awemeId,
                                boolean want, Callback cb) {
        if (!enabled()) return null;
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.GeckoKernel");
            java.lang.reflect.Method m = c.getMethod("action", android.content.Context.class,
                    String.class, String.class, boolean.class, Callback.class);
            Object r = m.invoke(null, ctx, kind, awemeId, want, cb);
            return r instanceof String ? (String) r : null;
        } catch (Throwable t) {
            AppLog.i("kernel", "内核调用失败（将回落 WebView）: " + t.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 调试用：显示/隐藏内核（Gecko）那一层视图，让用户能亲眼看到内核里渲染成什么样。
     * 只有 kernel 构建有这个视图；webview 构建调用无效。
     */
    public static void debugVisible(android.content.Context ctx, boolean visible) {
        if (!enabled()) return;
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.GeckoKernel");
            c.getMethod("setDebugVisible", android.content.Context.class, boolean.class)
                    .invoke(null, ctx, visible);
        } catch (Throwable t) {
            AppLog.i("kernel", "切换内核页面失败: " + t.getClass().getSimpleName());
        }
    }

    /** 内核登录页事件回调（供 LoginActivity 复用统一的验真与遮罩状态机） */
    public interface LoginCallback {
        void onPageFinished(String url, boolean trusted);
        void onFitReport(String info);
        void onCookiesSnapshot(String cookieHeader);
        void onKernelUnavailable(String reason);
    }

    /** 内核登录页控制器（由 src/kernel/KernelLoginHost 实现，webview 变体永不加载） */
    public interface LoginController {
        void start(String warmUrl, boolean watchQrMode);
        void loadUrl(String url);
        void runWatchFitQr();
        void runPhonePan();
        void removeQrOverlay();
        void requestCookiesSnapshot();
        void onResume();
        void onPause();
        void destroy();
    }

    /**
     * kernel 变体登录页接缝：返回 null 表示非内核构建或内核不可用，调用方回落系统 WebView。
     */
    public static LoginController attachLoginView(
            android.app.Activity activity,
            android.view.ViewGroup container,
            LoginCallback callback) {
        if (!enabled()) return null;
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.KernelLoginHost");
            return (LoginController) c
                    .getConstructor(android.app.Activity.class,
                            android.view.ViewGroup.class,
                            LoginCallback.class)
                    .newInstance(activity, container, callback);
        } catch (Throwable t) {
            AppLog.i("kernel", "内核登录通道不可用（回落 WebView）: " + t.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * kernel 变体的聊天通道。返回 null = 当前不是内核构建 / 内核类不存在，调用方回落 WebView。
     *
     * 这里仍然用反射：`KernelChatPort` 只存在于 `src/kernel` 源集，webview 变体不能直接引用。
     */
    public static com.dywatch.app.chat.ChatPort chatPort(
            android.app.Activity activity, com.dywatch.app.chat.ChatEngine.Listener listener) {
        if (!enabled()) return null;
        try {
            Class<?> c = Class.forName("com.dywatch.app.kernel.KernelChatPort");
            return (com.dywatch.app.chat.ChatPort) c
                    .getConstructor(android.app.Activity.class, com.dywatch.app.chat.ChatEngine.Listener.class)
                    .newInstance(activity, listener);
        } catch (Throwable t) {
            AppLog.i("kernel", "内核聊天通道不可用（回落 WebView）: " + t.getClass().getSimpleName());
            return null;
        }
    }
}
