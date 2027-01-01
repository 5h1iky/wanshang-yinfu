# R8 / ProGuard 规则
#
# release 构建已启用 minifyEnabled + shrinkResources，以下规则精确覆盖本工程全部反射、
# JS 桥接、序列化传输、Rhino 解释执行以及 kernel 变体反射接入点。

# 保留行号与源文件信息，便于诊断日志排查真实异常堆栈
-keepattributes SourceFile,LineNumberTable

# Rhino JS 签名引擎（保留全部运行期子包含 jdk18.VMBridge_jdk18，仅放行 tools 桌面调试器供裁剪）
-keep class !org.mozilla.javascript.tools.**,org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn java.lang.invoke.**
-dontwarn org.w3c.dom.**

# WebView JS 桥接口（防改名导致桥回调静默失效）
-keepattributes *Annotation*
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

# Intent / Bundle Serializable 模型防序列化字段名或 serialVersionUID 被裁改
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keep class com.dywatch.app.** implements java.io.Serializable { *; }

# 保留核心协议、签名与播放器包类名，便于排查异常堆栈
-keepnames class com.dywatch.app.chat.** { *; }
-keepnames class com.dywatch.app.login.** { *; }
-keepnames class com.dywatch.app.sign.** { *; }
-keepnames class com.dywatch.app.web.** { *; }
-keepnames class com.dywatch.app.player.** { *; }

# DKVideoPlayer 播放器抽象与自定义视图（防止无参/双参构造或回调被误裁）
-keep class xyz.doikki.videoplayer.player.** { *; }
-keep class xyz.doikki.videoplayer.render.** { *; }
-keep class xyz.doikki.videoplayer.controller.** { *; }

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

# 第三方库可选依赖告警抑制（OkHttp Conscrypt/BouncyCastle、GeckoView 可选服务）
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.mozilla.gecko.**
-dontwarn org.mozilla.geckoview.**
-dontwarn com.google.android.gms.**
