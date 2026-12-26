package com.dywatch.app.chat;

// 进程内聊天静态缓存清理入口，供退出登录流程跨包调用，避免账号切换后展示旧会话缓存。

public final class ChatCache {

    private ChatCache() {}

    /** 清空所有进程内聊天缓存（退出登录时调） */
    public static void clearAll() {
        FallbackChatPort.clearCaches();
        com.dywatch.app.util.AppLog.i("chat", "已清除进程内聊天缓存");
    }
}
