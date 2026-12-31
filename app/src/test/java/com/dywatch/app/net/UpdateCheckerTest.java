package com.dywatch.app.net;

// UpdateChecker 纯逻辑单测（离线）

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UpdateCheckerTest {

    private static final String SAMPLE =
            "{\"tag_name\":\"v0.2.0\",\"body\":\"修复若干问题\\n新增聊天\","
                    + "\"html_url\":\"https://example.com/r\","
                    + "\"assets\":[{\"name\":\"wanshang-yinfu-0.2.0.apk\","
                    + "\"browser_download_url\":\"https://example.com/a.apk\"}]}";

    @Test
    public void parseRelease_ok() {
        UpdateChecker.UpdateInfo info = UpdateChecker.parseRelease(SAMPLE);
        assertNotNull(info);
        assertEquals("0.2.0", info.version);
        assertTrue(info.notes.startsWith("修复"));
        assertEquals("https://example.com/a.apk", info.apkUrl);
        assertEquals("https://example.com/r", info.htmlUrl);
    }

    @Test
    public void parseRelease_双APK按flavor选() {
        String json = "{\"tag_name\":\"v0.9.0\",\"assets\":["
                + "{\"name\":\"wanshang-yinfu-v0.9.0-webview-release.apk\","
                + "\"browser_download_url\":\"https://example.com/webview.apk\"},"
                + "{\"name\":\"wanshang-yinfu-v0.9.0-kernel-release.apk\","
                + "\"browser_download_url\":\"https://example.com/kernel.apk\"}]}";
        assertEquals("https://example.com/kernel.apk",
                UpdateChecker.parseRelease(json, "kernel").apkUrl);
        assertEquals("https://example.com/webview.apk",
                UpdateChecker.parseRelease(json, "webview").apkUrl);
    }

    @Test
    public void parseRelease_没有对应变体时退回第一个APK() {
        String json = "{\"tag_name\":\"v0.9.0\",\"assets\":["
                + "{\"name\":\"wanshang-yinfu-v0.9.0-webview-release.apk\","
                + "\"browser_download_url\":\"https://example.com/webview.apk\"}]}";
        assertEquals("https://example.com/webview.apk",
                UpdateChecker.parseRelease(json, "kernel").apkUrl);
    }

    @Test
    public void parseRelease_bad() {
        assertNull(UpdateChecker.parseRelease("{}"));
        assertNull(UpdateChecker.parseRelease("not json"));
    }

    // ---- 异常 JSON 形状防御测试 ----
    @Test
    public void parseRelease_assets形状异常不炸() {
        // assets 为对象而非数组时应安全降级返回空下载链接而非抛异常
        UpdateChecker.UpdateInfo a = UpdateChecker.parseRelease(
                "{\"tag_name\":\"v0.3.0\",\"assets\":{\"oops\":1}}");
        assertNotNull("应该保住版本号，只是没有下载地址", a);
        assertEquals("0.3.0", a.version);
        assertEquals("", a.apkUrl);
    }

    @Test
    public void parseRelease_assets元素不是对象不炸() {
        UpdateChecker.UpdateInfo a = UpdateChecker.parseRelease(
                "{\"tag_name\":\"v0.3.1\",\"assets\":[\"字符串\",null,42]}");
        assertNotNull(a);
        assertEquals("", a.apkUrl);
    }

    @Test
    public void parseRelease_文本字段是对象不炸() {
        // body/tag_name 被换成对象时，getAsString 会抛
        UpdateChecker.UpdateInfo a = UpdateChecker.parseRelease(
                "{\"tag_name\":\"v0.4.0\",\"body\":{\"x\":1},\"html_url\":[1,2]}");
        assertNotNull(a);
        assertEquals("0.4.0", a.version);
        assertEquals("", a.notes);
        assertEquals("", a.htmlUrl);
    }

    @Test
    public void parseRelease_顶层不是对象返回null() {
        assertNull(UpdateChecker.parseRelease("[1,2,3]"));
        assertNull(UpdateChecker.parseRelease("null"));
        assertNull(UpdateChecker.parseRelease(""));
    }

    @Test
    public void isNewer_compares() {
        assertTrue(UpdateChecker.isNewer("0.2.0", "0.1.0"));
        assertTrue(UpdateChecker.isNewer("1.0.0", "0.9.9"));
        assertTrue(UpdateChecker.isNewer("0.1.1", "0.1.0"));
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.0"));
        assertFalse(UpdateChecker.isNewer("0.0.9", "0.1.0"));
        assertTrue(UpdateChecker.isNewer("0.10.0", "0.9.0")); // 数值比较不是字符串比较
    }

    @Test
    public void isNewer_supportsFixSuffixOrdering() {
        assertTrue(UpdateChecker.isNewer("0.9.5fix1", "0.9.5"));
        assertTrue(UpdateChecker.isNewer("0.9.5fix2", "0.9.5fix1"));
        assertTrue(UpdateChecker.isNewer("0.9.6", "0.9.5fix1"));
        assertTrue(UpdateChecker.isNewer("0.9.5-fix1", "0.9.5"));
        assertFalse(UpdateChecker.isNewer("0.9.5fix1", "0.9.5fix1"));
        assertFalse(UpdateChecker.isNewer("0.9.5", "0.9.5fix1"));
        assertFalse(UpdateChecker.isNewer("0.9.5fix1", "0.9.6"));
    }

    @Test
    public void parseRelease_rejectsUnsafeUrlsAndOfficialHostCheck() {
        String json = "{\"tag_name\":\"v0.9.5fix1\","
                + "\"html_url\":\"http://github.com/5h1iky/wanshang-yinfu\","
                + "\"assets\":[{\"name\":\"a.apk\",\"browser_download_url\":\"https://user@github.com/a.apk\"}]}";
        UpdateChecker.UpdateInfo info = UpdateChecker.parseRelease(json);
        assertNotNull(info);
        assertEquals("", info.htmlUrl);
        assertEquals("", info.apkUrl);

        assertTrue(UpdateChecker.isSafeOfficialUpdateUrl(
                "https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.5fix1/app.apk"));
        assertTrue(UpdateChecker.isSafeOfficialUpdateUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/123"));
        assertFalse(UpdateChecker.isSafeOfficialUpdateUrl("https://evil.com/app.apk"));
        assertFalse(UpdateChecker.isSafeOfficialUpdateUrl("http://github.com/a.apk"));
        assertFalse(UpdateChecker.isSafeOfficialUpdateUrl("https://user@github.com/a.apk"));
    }

    @Test
    public void parseMirrorVersion_selectsFlavorAndVerifiesOfficialHosts() {
        String versionJson = "{"
                + "\"version\":\"0.9.6fix1\","
                + "\"tag\":\"v0.9.6fix1\","
                + "\"htmlUrl\":\"https://github.com/5h1iky/wanshang-yinfu/releases/tag/v0.9.6fix1\","
                + "\"sumsUrl\":\"https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6fix1/SHA256SUMS.txt\","
                + "\"notes\":\"修复若干问题\","
                + "\"assets\":{"
                + "  \"webview\":{\"name\":\"wanshang-yinfu-v0.9.6fix1-webview-release.apk\","
                + "    \"url\":\"https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6fix1/wanshang-yinfu-v0.9.6fix1-webview-release.apk\","
                + "    \"size\":7447703,"
                + "    \"sha256\":\"4b5eeef6d86c17f75e1a3213bee916b4815044d66e60fdb505deb2bf9efbe85a\"},"
                + "  \"kernel\":{\"name\":\"wanshang-yinfu-v0.9.6fix1-kernel-release.apk\","
                + "    \"url\":\"https://github.com/5h1iky/wanshang-yinfu/releases/download/v0.9.6fix1/wanshang-yinfu-v0.9.6fix1-kernel-release.apk\","
                + "    \"size\":62083201,"
                + "    \"sha256\":\"e351b2357c2ccb524ddc19efe3c807f0071675d3beb6b81353d8d254d0b58fae\"}"
                + "}}";
        UpdateChecker.UpdateInfo wv = UpdateChecker.parseMirrorVersion(versionJson, "webview");
        assertNotNull(wv);
        assertEquals("0.9.6fix1", wv.version);
        assertEquals(7447703L, wv.apkSize);
        assertEquals("4b5eeef6d86c17f75e1a3213bee916b4815044d66e60fdb505deb2bf9efbe85a", wv.apkSha256);
        assertTrue(wv.apkUrl.endsWith("-webview-release.apk"));
        assertTrue(wv.sumsUrl.endsWith("SHA256SUMS.txt"));

        UpdateChecker.UpdateInfo kn = UpdateChecker.parseMirrorVersion(versionJson, "kernel");
        assertNotNull(kn);
        assertEquals(62083201L, kn.apkSize);
        assertTrue(kn.apkUrl.endsWith("-kernel-release.apk"));

        // 兼容 Worker /version 返回格式并拒绝非官方域名劫持
        String workerJson = "{"
                + "\"tag\":\"v0.9.6fix1\","
                + "\"body\":\"更新说明\","
                + "\"htmlUrl\":\"https://evil.example/release\","
                + "\"apkName\":\"app.apk\","
                + "\"apkUrl\":\"https://evil.example/app.apk\""
                + "}";
        UpdateChecker.UpdateInfo bad = UpdateChecker.parseMirrorVersion(workerJson, "webview");
        assertNotNull(bad);
        assertEquals("0.9.6fix1", bad.version);
        assertEquals("", bad.apkUrl);
        assertEquals("", bad.htmlUrl);
    }
}
