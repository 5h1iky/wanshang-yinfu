package com.dywatch.app.chat;

import com.dywatch.app.chat.model.ChatMessage;
import com.dywatch.app.chat.model.Comment;
import com.dywatch.app.chat.model.Conversation;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * JS 桥事件纯 Java 解析与分发器。
 *
 * 将桥回传的 JSON 事件解析为强类型模型并路由到 {@link Sink}，
 * 避免解析逻辑耦合在 WebView 单例中，便于 JVM 单元测试覆盖。
 */
final class BridgeEventDispatcher {

    interface Sink {
        void onMessages(List<ChatMessage> list);
        void onConversations(List<Conversation> list);
        void onComments(List<Comment> list);
        void onCommentsMore(List<Comment> list, boolean atEnd);
        void onAuth(boolean ok, String message);
        default void onAuthPending(String message) {}
        void onSent(String reqId, boolean ok, String note);
        void onActionFinal(String reqId, String action, boolean ok, String before, String after, String detail);
        void onNavigation(String type);
        void onHome(boolean ok);
        void onError(String reqId, String message);
        void onParseError(String error);
    }

    private BridgeEventDispatcher() {}

    static void dispatch(String json, Sink sink) {
        if (sink == null) return;
        try {
            JsonElement root = JsonParser.parseString(json == null ? "" : json);
            if (!root.isJsonObject()) {
                sink.onParseError("桥事件非 JSON 对象");
                return;
            }
            JsonObject o = root.getAsJsonObject();
            String type = optString(o, "type");
            if ("messages".equals(type)) {
                sink.onMessages(parseMessages(optArray(o, "items")));
            } else if ("conversations".equals(type)) {
                sink.onConversations(parseConversations(optArray(o, "items")));
            } else if ("comments".equals(type)) {
                sink.onComments(parseComments(optArray(o, "items")));
            } else if ("commentsMore".equals(type)) {
                sink.onCommentsMore(parseComments(optArray(o, "items")), optBool(o, "atEnd", false));
            } else if ("auth".equals(type)) {
                JsonElement okEl = o.get("ok");
                if (okEl == null || okEl.isJsonNull()) {
                    sink.onAuthPending(optString(o, "message"));
                } else {
                    boolean ok = optBool(o, "ok", false);
                    String msg = ok ? ("已登录 " + optString(o, "user")) : optString(o, "message");
                    sink.onAuth(ok, msg);
                }
            } else if ("sent".equals(type)) {
                sink.onSent(optString(o, "reqId"), optBool(o, "ok", false), optString(o, "note"));
            } else if ("action".equals(type)) {
                // 过程事件（navigating/submitting）不作为终态上报，防止误触发乐观更新回滚
                if (optString(o, "phase").isEmpty()) {
                    String after = optString(o, "after");
                    String detail = optString(o, "detail");
                    sink.onActionFinal(
                            optString(o, "reqId"),
                            optString(o, "action"),
                            optBool(o, "ok", false),
                            optString(o, "before"),
                            after,
                            detail.isEmpty() ? after : detail);
                }
            } else if ("opened".equals(type) || "back".equals(type)) {
                sink.onNavigation(type);
            } else if ("home".equals(type)) {
                sink.onHome(optBool(o, "ok", false));
            } else if ("error".equals(type)) {
                sink.onError(optString(o, "reqId"), optString(o, "message"));
            }
        } catch (Throwable t) {
            sink.onParseError("桥事件解析失败: " + t.getClass().getSimpleName());
        }
    }

    private static List<ChatMessage> parseMessages(JsonArray arr) {
        List<ChatMessage> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            if (!el.isJsonObject()) continue;
            JsonObject it = el.getAsJsonObject();
            ChatMessage cm = new ChatMessage(
                    "out".equals(optString(it, "dir")) ? ChatMessage.OUT : ChatMessage.IN,
                    optString(it, "text"),
                    optLong(it, "time"));
            cm.timeText = optString(it, "time");
            list.add(cm);
        }
        return list;
    }

    private static List<Conversation> parseConversations(JsonArray arr) {
        List<Conversation> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            if (!el.isJsonObject()) continue;
            JsonObject it = el.getAsJsonObject();
            list.add(new Conversation(
                    optString(it, "key"),
                    optString(it, "name"),
                    optString(it, "lastMsg"),
                    optString(it, "time")));
        }
        return list;
    }

    private static List<Comment> parseComments(JsonArray arr) {
        List<Comment> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.size(); i++) {
            JsonElement el = arr.get(i);
            if (!el.isJsonObject()) continue;
            JsonObject it = el.getAsJsonObject();
            list.add(new Comment(
                    optString(it, "name"),
                    optString(it, "text"),
                    optString(it, "time"),
                    optString(it, "likes")));
        }
        return list;
    }

    private static JsonArray optArray(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return (e != null && e.isJsonArray()) ? e.getAsJsonArray() : null;
    }

    private static String optString(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return "";
        try {
            return e.getAsString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean optBool(JsonObject o, String key, boolean fallback) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return fallback;
        try {
            return e.getAsBoolean();
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static long optLong(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return 0L;
        try {
            return e.getAsLong();
        } catch (Throwable t) {
            try {
                return Long.parseLong(e.getAsString());
            } catch (Throwable ignored) {
                return 0L;
            }
        }
    }
}
