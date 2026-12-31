# R8 / ProGuard 规则
#
# 当前 release 构建保持 minifyEnabled = false；以下 keep 规则已按真实反射与桥接边界预置，
# 以便后续完成全链路真机回归后直接启用压缩与混淆。

# Rhino JS 签名引擎依赖反射调用宿主对象与解释器
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**

# WebView JS 桥接口（防改名导致桥回调静默失效）
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.dywatch.app.chat.ChatEngine {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.dywatch.app.login.LoginActivity$FitBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.dywatch.app.chat.api.CredExtractor$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# 保留核心协议与签名包类名，便于排查异常堆栈
-keepnames class com.dywatch.app.chat.** { *; }
-keepnames class com.dywatch.app.login.** { *; }
-keepnames class com.dywatch.app.sign.** { *; }
-keepnames class com.dywatch.app.web.** { *; }

# kernel 变体反射接入点（KernelSeam / ChatPorts / LoginManager 按类与方法名反射调用）
-keep class com.dywatch.app.kernel.KernelSeam$Callback { *; }
-keep class com.dywatch.app.kernel.KernelSeam$LoginCallback { *; }
-keep class com.dywatch.app.kernel.KernelSeam$LoginController { *; }
-keep class com.dywatch.app.kernel.GeckoKernel {
    public static java.lang.String action(android.content.Context, java.lang.String, java.lang.String, boolean, com.dywatch.app.kernel.KernelSeam$Callback);
    public static void setDebugVisible(android.content.Context, boolean);
    public static void clearSession(android.content.Context);
    public static void resetChatOnly(android.content.Context);
}
-keep class com.dywatch.app.kernel.KernelChatPort {
    public <init>(android.app.Activity, com.dywatch.app.chat.ChatEngine$Listener);
}
-keep class com.dywatch.app.kernel.KernelLoginHost {
    public <init>(android.app.Activity, android.view.ViewGroup, com.dywatch.app.kernel.KernelSeam$LoginCallback);
}
