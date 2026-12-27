package com.dywatch.app.kernel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 把 `LoginManager` 存的 cookie 头（`k=v; k2=v2`）拆成内核扩展能吃的结构。
 *
 * 纯 Java（不依赖 GeckoView），所以放在 main 源集，两个变体都能编、也便于单测。
 * 对核心会话认证键默认恢复 {@code httpOnly=true}，降低内核页面侧脚本读取敏感凭据的风险。
 */
public final class CookieJar {

    private static final Set<String> HTTP_ONLY_KEYS = new HashSet<>(Arrays.asList(
            "sessionid",
            "sessionid_ss",
            "sid_tt",
            "sid_guard",
            "sid_ucp_v1",
            "ssid_ucp_v1",
            "uid_tt",
            "uid_tt_ss",
            "odin_tt"
    ));

    private CookieJar() {}

    public static List<Map<String, Object>> fromHeader(String header) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (header == null) return out;
        for (String part : header.split(";")) {
            String seg = part.trim();
            if (seg.isEmpty()) continue;
            int eq = seg.indexOf('=');
            if (eq <= 0) continue;
            String name = seg.substring(0, eq).trim();
            String value = seg.substring(eq + 1).trim();
            if (name.isEmpty()) continue;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", name);
            c.put("value", value);
            c.put("httpOnly", HTTP_ONLY_KEYS.contains(name.toLowerCase(Locale.US)));
            out.add(c);
        }
        return out;
    }
}
