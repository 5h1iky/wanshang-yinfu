package com.dywatch.app.chat.api;

// 批量查询 IM 会话参与者昵称与头像（get_message_by_init 响应仅含 uid/sec_uid）。

import com.dywatch.app.net.NetClients;
import com.dywatch.app.util.AppLog;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class ImUserInfo {

    private static final String TAG = "imuser";
    private static final int MAX_RESP_BYTES = 2 * 1024 * 1024;
    private static final int BATCH_SIZE = 30;
    static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36";
    private static final String URL = "https://www-hj.douyin.com/aweme/v1/web/im/user/info/";

    /** sec_uid → (昵称, 头像) */
    public static final class Profile {
        public String nickname = "";
        public String avatar = "";
    }

    private final OkHttpClient mClient = NetClients.guardedHttp();

    /**
     * 批量查昵称。
     *
     * @param secUids 对方的 sec_uid 列表（不要带自己的）
     * @return sec_uid → Profile；失败返回空 map（不抛，昵称缺失不该阻断列表）
     */
    public Map<String, Profile> fetch(String cookie, String uifid, List<String> secUids) {
        Map<String, Profile> out = new HashMap<>();
        if (secUids == null || secUids.isEmpty()) return out;

        List<String> cleaned = new ArrayList<>();
        for (String s : secUids) {
            if (s != null && !s.isEmpty()) cleaned.add(s);
        }
        String safeUifid = sanitizeHeaderValue(uifid);
        for (int from = 0; from < cleaned.size(); from += BATCH_SIZE) {
            int to = Math.min(cleaned.size(), from + BATCH_SIZE);
            fetchBatch(cookie, safeUifid, cleaned.subList(from, to), out);
        }
        return out;
    }

    private void fetchBatch(String cookie, String safeUifid, List<String> batch,
                            Map<String, Profile> out) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (String s : batch) arr.put(s);

            FormBody body = new FormBody.Builder()
                    .add("sec_user_ids", arr.toString())
                    .build();

            Request req = new Request.Builder()
                    .url(URL + "?" + commonQuery(safeUifid))
                    .header("accept", "application/json")
                    .header("user-agent", UA)
                    .header("referer", "https://www.douyin.com/chat")
                    .header("cookie", cookie == null ? "" : cookie)
                    .header("uifid", safeUifid)
                    .post(body)
                    .build();

            try (Response resp = mClient.newCall(req).execute()) {
                if (resp.body() == null) {
                    AppLog.i(TAG, "昵称查询无响应体");
                    return;
                }
                String text = readLimitedString(resp.body().byteStream(), MAX_RESP_BYTES);
                JSONObject j;
                try {
                    j = new JSONObject(text);
                } catch (org.json.JSONException e) {
                    AppLog.i(TAG, "昵称查询非 JSON http=" + resp.code() + " len=" + text.length());
                    return;
                }
                int code = j.optInt("status_code", -1);
                if (code != 0) {
                    AppLog.i(TAG, "昵称查询 status=" + code);
                    return;
                }
                // 兼容 data 为索引对象（{"0":{...}}）或数组两种返回结构
                JSONObject data = j.optJSONObject("data");
                org.json.JSONArray dataArr = data == null ? j.optJSONArray("data") : null;
                if (data == null && dataArr == null) {
                    AppLog.i(TAG, "昵称查询 data 为空 http=" + resp.code() + " len=" + text.length());
                    return;
                }
                List<JSONObject> users = new ArrayList<>();
                if (data != null) {
                    java.util.Iterator<String> keys = data.keys();
                    while (keys.hasNext()) {
                        JSONObject u = data.optJSONObject(keys.next());
                        if (u != null) users.add(u);
                    }
                } else {
                    for (int i = 0; i < dataArr.length(); i++) {
                        JSONObject u = dataArr.optJSONObject(i);
                        if (u != null) users.add(u);
                    }
                }
                for (JSONObject u : users) {
                    String sec = u.optString("sec_uid", "");
                    if (sec.isEmpty()) continue;
                    Profile p = new Profile();
                    p.nickname = u.optString("nickname", "");
                    JSONObject av = u.optJSONObject("avatar_thumb");
                    if (av != null) {
                        org.json.JSONArray urls = av.optJSONArray("url_list");
                        if (urls != null && urls.length() > 0) p.avatar = urls.optString(0, "");
                    }
                    out.put(sec, p);
                }
                AppLog.i(TAG, "昵称查询 ok n=" + out.size() + " 请求 " + batch.size());
            }
        } catch (Throwable e) {
            AppLog.i(TAG, "昵称查询失败: " + e.getClass().getSimpleName());
        }
    }

    private static String commonQuery(String uifid) {
        String encoded = "";
        if (uifid != null && !uifid.isEmpty()) {
            try {
                encoded = "&uifid=" + URLEncoder.encode(uifid, "UTF-8");
            } catch (Exception ignored) {
                encoded = "";
            }
        }
        return "device_platform=webapp&aid=6383&channel=channel_pc_web"
                + "&pc_client_type=1&version_code=170400&version_name=17.4.0"
                + "&cookie_enabled=true&platform=PC"
                + "&screen_width=393&screen_height=873"
                + "&browser_language=zh-CN&browser_platform=Win32"
                + "&browser_name=Chrome&browser_version=135.0.0.0&browser_online=true"
                + "&engine_name=Blink&engine_version=135.0.0.0"
                + "&os_name=Windows&os_version=10&cpu_core_num=8&device_memory=8"
                + encoded;
    }

    private static String sanitizeHeaderValue(String v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= 0x20 && c <= 0x7E) sb.append(c);
        }
        return sb.toString().trim();
    }

    private static String readLimitedString(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) throw new IOException("响应超限");
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    /** 从整串 cookie 里取 UIFID_TEMP（就是页面用的 uifid） */
    public static String uifidFromCookie(String cookie) {
        if (cookie == null) return "";
        for (String p : cookie.split(";")) {
            String s = p.trim();
            if (s.startsWith("UIFID_TEMP=")) return s.substring("UIFID_TEMP=".length());
        }
        return "";
    }
}
