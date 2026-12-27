package com.dywatch.app.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Map;

/**
 * 抖音 JSON 响应通用安全读取与辅助解析工具。
 */
final class DouyinJson {

    private DouyinJson() {}

    static JsonObject objOf(JsonObject o, String key) {
        if (o == null) return null;
        JsonElement e = o.get(key);
        return (e != null && e.isJsonObject()) ? e.getAsJsonObject() : null;
    }

    static JsonArray arrOf(JsonObject o, String key) {
        if (o == null) return null;
        JsonElement e = o.get(key);
        return (e != null && e.isJsonArray()) ? e.getAsJsonArray() : null;
    }

    static String optString(JsonObject o, String key) {
        if (o == null) return "";
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return "";
        try {
            return e.getAsString();
        } catch (Exception ignored) {
            return "";
        }
    }

    static long optLong(JsonObject o, String key) {
        if (o == null) return 0;
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return 0;
        try {
            if (e.getAsJsonPrimitive().isString()) {
                String value = e.getAsString().trim();
                if (value.isEmpty()) return 0;
                return (long) Double.parseDouble(value);
            }
            return e.getAsLong();
        } catch (Exception ignored) {
            return 0;
        }
    }

    static int optInt(JsonObject o, String key) {
        long value = optLong(o, key);
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE
                : value < Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) value;
    }

    static String firstString(JsonObject o, String... keys) {
        if (o == null) return "";
        for (String key : keys) {
            String value = optString(o, key);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    static long firstLong(JsonObject o, String... keys) {
        if (o == null) return 0;
        for (String key : keys) {
            JsonElement e = o.get(key);
            if (e != null && !e.isJsonNull()) {
                try {
                    return e.getAsLong();
                } catch (Exception ignored) {}
            }
        }
        return 0;
    }

    /** 提取图片类字段（cover / origin_cover / avatar_thumb）的直链地址 */
    static String imageUrl(JsonObject holder, String key) {
        if (holder == null) return "";
        JsonObject addr = objOf(holder, key);
        if (addr == null) return "";
        JsonArray list = arrOf(addr, "url_list");
        if (list == null || list.size() == 0) return "";
        for (int i = 0; i < list.size(); i++) {
            JsonElement e = list.get(i);
            if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) continue;
            String u = e.getAsString();
            if (u == null) continue;
            String trimmed = u.trim();
            if (trimmed.startsWith("https://")) return trimmed;
            if (trimmed.startsWith("http://")) return "https://" + trimmed.substring(7);
        }
        return "";
    }

    static JsonElement rawOrJson(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            return value;
        }
        String s = value.getAsString();
        if (!(s.startsWith("{") || s.startsWith("["))) return null;
        try {
            return JsonParser.parseString(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String findStringRecursive(JsonElement element, String key, int depth) {
        if (element == null || depth > 6) return "";
        JsonElement parsed = rawOrJson(element);
        if (parsed != null && parsed != element) element = parsed;
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            JsonElement direct = object.get(key);
            if (direct != null && direct.isJsonPrimitive()) return direct.getAsString();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                String found = findStringRecursive(entry.getValue(), key, depth + 1);
                if (!found.isEmpty()) return found;
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                String found = findStringRecursive(child, key, depth + 1);
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    static JsonObject findObjectRecursive(JsonElement element, String key, int depth) {
        if (element == null || depth > 6) return null;
        JsonElement parsed = rawOrJson(element);
        if (parsed != null && parsed != element) element = parsed;
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.has(key)) return object;
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                JsonObject found = findObjectRecursive(entry.getValue(), key, depth + 1);
                if (found != null) return found;
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                JsonObject found = findObjectRecursive(child, key, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** 将秒级时间戳格式化为适合手表小屏展示的相对时间 */
    static String formatCommentTime(long epochSec) {
        if (epochSec <= 0) return "";
        long diff = System.currentTimeMillis() / 1000 - epochSec;
        if (diff < 60) return "刚刚";
        if (diff < 3600) return (diff / 60) + "分钟前";
        if (diff < 86400) return (diff / 3600) + "小时前";
        if (diff < 86400 * 30) return (diff / 86400) + "天前";
        if (diff < 86400 * 365) return (diff / 86400 / 30) + "个月前";
        return (diff / 86400 / 365) + "年前";
    }
}
