package com.dywatch.app.chat.api;

import java.util.List;

/**
 * 会话精确解析器（纯 Java，支持 JVM 单元测试）。
 *
 * 规则：优先按 conversation_id 精确匹配；其次仅在名称唯一精确命中时兜底；
 * 同名存在多条时返回 null，绝不做前缀模糊猜测。
 */
public final class ConvResolver {

    private ConvResolver() {}

    public static ImModels.Conv resolve(List<ImModels.Conv> convs, String key, String name) {
        if (convs == null || convs.isEmpty()) return null;

        String k = key == null ? "" : key.trim();
        if (!k.isEmpty()) {
            for (ImModels.Conv c : convs) {
                if (c != null && k.equals(c.id)) return c;
            }
            // 调用方已提供权威 conversation_id（形如 0:1:a:b）但未命中时，不得回退按昵称猜人
            if (k.indexOf(':') >= 0) return null;
        }

        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return null;

        ImModels.Conv only = null;
        for (ImModels.Conv c : convs) {
            if (c == null) continue;
            if (n.equals(c.displayName())) {
                if (only != null) return null;   // 同名会话：不能猜
                only = c;
            }
        }
        return only;
    }
}
