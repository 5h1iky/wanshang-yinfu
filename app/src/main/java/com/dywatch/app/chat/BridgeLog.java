package com.dywatch.app.chat;

import com.dywatch.app.web.BridgeToken;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.regex.Pattern;

/**
 * JS 桥事件日志脱敏与文档令牌校验。
 *
 * 日志采用白名单口径：仅记录事件类型、计数、布尔值与脱敏后的状态判词，
 * 严禁输出私信正文、评论正文、联系人昵称或账号 uid。
 */
public final class BridgeLog {

    private static final Pattern QUOTED = Pattern.compile("「[^」]*」");
    private static final Pattern STATE = Pattern.compile("state=[^）)]*");
    private static final Pattern INJECTED = Pattern.compile("injected=[^,}\\s]*");
    private static final Pattern COUNT_OK = Pattern.compile("[0-9.\\s+\\-→万千百]*");

    private static final int DETAIL_MAX = 80;

    private BridgeLog() {}

    /** 校验事件中的 doc 令牌是否与当前文档密钥匹配（常量时间比对） */
    static boolean hasValidKey(String json, String key) {
        if (key == null || key.isEmpty() || json == null) return false;
        try {
            JsonElement el = JsonParser.parseString(json);
            if (!el.isJsonObject()) return false;
            JsonElement d = el.getAsJsonObject().get("doc");
            if (d == null || !d.isJsonPrimitive() || !d.getAsJsonPrimitive().isString()) {
                return false;
            }
            return BridgeToken.matches(key, d.getAsString());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 将桥事件 JSON 压缩为可安全写入日志的脱敏摘要 */
    static String summarize(String json) {
        if (json == null) return "(null)";
        JsonObject o;
        try {
            JsonElement el = JsonParser.parseString(json);
            if (!el.isJsonObject()) return "(非对象 " + json.length() + " 字节)";
            o = el.getAsJsonObject();
        } catch (Throwable t) {
            return "(非 JSON " + json.length() + " 字节)";
        }
        String type = str(o, "type");
        StringBuilder sb = new StringBuilder("type=").append(type);
        if ("messages".equals(type)) {
            sb.append(" 条数=").append(count(o, "items"));
        } else if ("conversations".equals(type)) {
            sb.append(" 条数=").append(count(o, "items"))
                    .append(" rows=").append(num(o, "rows"))
                    .append(" tries=").append(num(o, "tries"));
        } else if ("comments".equals(type) || "commentsMore".equals(type)) {
            sb.append(" 新增=").append(count(o, "items"))
                    .append(" 累计=").append(num(o, "total"))
                    .append(" atEnd=").append(bool(o, "atEnd"))
                    .append(" end=").append(bool(o, "end"));
        } else if ("auth".equals(type)) {
            sb.append(" ok=").append(bool(o, "ok"))
                    .append(" 提示长度=").append(str(o, "message").length())
                    .append(" 有昵称=").append(!str(o, "user").isEmpty());
        } else if ("sent".equals(type)) {
            sb.append(" ok=").append(bool(o, "ok"))
                    .append(" note=").append(safeText(str(o, "note")));
        } else if ("action".equals(type)) {
            sb.append(" action=").append(str(o, "action"))
                    .append(" ok=").append(bool(o, "ok"))
                    .append(" phase=").append(str(o, "phase"))
                    .append(" changed=").append(bool(o, "changed"))
                    .append(" skipped=").append(bool(o, "skipped"))
                    .append(" attempts=").append(num(o, "attempts"))
                    .append(" count=").append(safeCount(str(o, "count")))
                    .append(" detail=").append(safeText(str(o, "detail")));
        } else if ("opened".equals(type) || "back".equals(type)) {
            sb.append(" ok=").append(bool(o, "ok"))
                    .append(" 名字长度=").append(str(o, "name").length());
        } else if ("home".equals(type)) {
            sb.append(" ok=").append(bool(o, "ok"));
        } else if ("error".equals(type) || "ready".equals(type)) {
            sb.append(" msg=").append(safeText(str(o, "message")));
        }
        return sb.toString();
    }

    /** 脱敏状态判词中可能混入的用户输入片段 */
    public static String safeText(String s) {
        if (s == null) return "";
        String out = QUOTED.matcher(s).replaceAll("「…」");
        out = STATE.matcher(out).replaceAll("state=…");
        out = INJECTED.matcher(out).replaceAll("injected=…");
        return out.length() > DETAIL_MAX ? out.substring(0, DETAIL_MAX) + "…" : out;
    }

    /** 校验计数格式（如 4.0万→4.1万），出现非计数字符则抹除 */
    static String safeCount(String s) {
        if (s == null || s.isEmpty()) return "";
        return COUNT_OK.matcher(s).matches() ? s : "…";
    }

    private static String str(JsonObject o, String key) {
        try {
            JsonElement e = o.get(key);
            return (e == null || e.isJsonNull() || !e.isJsonPrimitive()) ? "" : e.getAsString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static int count(JsonObject o, String key) {
        try {
            JsonElement e = o.get(key);
            return (e == null || !e.isJsonArray()) ? 0 : e.getAsJsonArray().size();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String num(JsonObject o, String key) {
        String s = str(o, key);
        return COUNT_OK.matcher(s).matches() ? s : "";
    }

    private static String bool(JsonObject o, String key) {
        try {
            JsonElement e = o.get(key);
            return (e == null || e.isJsonNull()) ? "?" : String.valueOf(e.getAsBoolean());
        } catch (Throwable t) {
            return "?";
        }
    }
}
