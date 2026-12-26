package com.dywatch.app.net;

// 联网冒烟测试（默认跳过，需显式传入 -Dnetwork.test=true 执行）：验证签名、拉流与解析链路。

import com.dywatch.app.feed.FeedVideo;
import com.dywatch.app.sign.Signer;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class FeedFetchTest {

    @Test
    public void fetchFeed_realNetwork() throws Exception {
        Assume.assumeTrue("联网测试需 -Dnetwork.test=true", Boolean.getBoolean("network.test"));
        DouyinApi api = new DouyinApi(newSigner());
        List<FeedVideo> list = api.fetchFeed(5);
        assertFalse("feed 为空", list.isEmpty());
        System.out.println("联网冒烟 OK，条数=" + list.size() + "，首条=" + list.get(0).title);
    }

    /** 校验播放地址带 Referer 发起 Range GET 可返回有效响应体。 */
    @Test
    public void fetchFeed_urlsArePlayable() throws Exception {
        Assume.assumeTrue("联网测试需 -Dnetwork.test=true", Boolean.getBoolean("network.test"));
        DouyinApi api = new DouyinApi(newSigner());
        List<FeedVideo> list = api.fetchFeed(5);
        assertFalse("feed 为空", list.isEmpty());

        OkHttpClient probe = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
        int checked = 0;
        for (FeedVideo v : list) {
            Request req = new Request.Builder()
                    .url(v.playUrl)
                    .header("User-Agent", DouyinApi.UA)
                    .header("Referer", "https://www.douyin.com/")
                    .header("Range", "bytes=0-1023")
                    .build();
            try (Response resp = probe.newCall(req).execute()) {
                int code = resp.code();
                assertTrue("播放地址探活失败 HTTP " + code + " url=" + v.playUrl,
                        code >= 200 && code < 400);
                ResponseBody body = resp.body();
                assertNotNull("探活空响应: " + v.playUrl, body);
                if (body.contentLength() == 0) {
                    assertTrue("探活响应体为空（签名无效的典型表现）: " + v.playUrl,
                            body.bytes().length > 0);
                }
                checked++;
                System.out.println("探活 OK HTTP " + code + " "
                        + v.playUrl.substring(0, Math.min(60, v.playUrl.length())));
            }
        }
        assertTrue("一条都没探活", checked > 0);
    }

    private static Signer newSigner() throws Exception {
        File dir = new File("src/main/assets/sign");
        return new Signer(Arrays.asList(
                new String(Files.readAllBytes(new File(dir, "utils.js").toPath()), StandardCharsets.UTF_8),
                new String(Files.readAllBytes(new File(dir, "sm3.js").toPath()), StandardCharsets.UTF_8),
                new String(Files.readAllBytes(new File(dir, "vm_decode.js").toPath()), StandardCharsets.UTF_8)));
    }
}
