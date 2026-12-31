# 安全策略与校验指南（Security Policy）

## 1. 官方发布包校验

腕上音符（`com.dywatch.app`）的所有官方 Release APK（含历史及当前版本）均使用同一把发布证书签名，可直接通过 `apksigner` 核验证书指纹；自 v0.9.5 起，每次 Release 同步附带 `SHA256SUMS.txt` 以供文件哈希与证书双重校验。

### 官方签名证书指纹

- **Certificate DN**: `CN=dywatch, OU=dev, O=dywatch, L=unknown, ST=unknown, C=CN`
- **SHA-256**:
  ```text
  A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
  ```

### 验证命令

```bash
# 1. 核验 APK 文件 SHA-256（对照 Release 中的 SHA256SUMS.txt）
sha256sum -c SHA256SUMS.txt

# 2. 核验 APK 签名证书 SHA-256 指纹（webview 正式版与 kernel 实验版同证书）
apksigner verify --print-certs wanshang-yinfu-vX.Y.Z-webview-release.apk
apksigner verify --print-certs wanshang-yinfu-vX.Y.Z-kernel-release.apk
```

---

## 2. 安全与隐私基线

- **会话仅存本机**：登录会话（Cookie / IM 发送凭证）只保存在本机应用私有目录；清单强制 `android:allowBackup="false"` 与 `android:fullBackupContent="false"`，并通过 `res/xml/data_extraction_rules.xml` 全量排除云备份与换机直传。
- **最小暴露面**：全应用仅 `MainActivity` 为 `exported="true"`；所有 Release 构建由 Gradle 发布闸门校验合并清单不包含 `android:debuggable="true"`，且 `kernelRelease` 不包含 `KernelTestReceiver` 调试组件。
- **出站域名与 HTTPS 守卫**：全站 OkHttp 网络层经 `NetClients` 统一挂载 `CookieHostGuard`，生产模式强制 HTTPS 且逐跳校验重定向主机，覆盖只读接口与全部原生 IM 接口（`ImApi` / `ImSend` / `ImUserInfo`），非受信任第一方域名或明文降级自动剥离 `Cookie` 头。
- **分级域名与 WebView 安全基线（`com.dywatch.app.web`）**：
  - 全站 WebView 统一关闭 `allowFileAccess`、`allowContentAccess`、跨源文件访问、地理定位与混合内容（`MIXED_CONTENT_NEVER_ALLOW`）。
  - 五层域名边界显式分层，不混用同一宽松白名单：
    - **出站 Cookie 守卫（`CookieHostGuard`）**：仅放行 5 个 HTTPS 第一方域名（`douyin.com`、`snssdk.com`、`bytedance.com`、`amemv.com`、`ixigua.com`）。
    - **主框架导航白名单（WebView API 21+/24+ 与 GeckoView `NavigationDelegate`）**：仅放行 4 个 HTTPS 导航/验证域名（`douyin.com`、`snssdk.com`、`bytedance.com`、`amemv.com`，拒绝 `ixigua.com`、非 HTTPS 协议及 userinfo 伪装）。
    - **JS 桥注入白名单**：`ChatEngine` 与 `LoginActivity` 允许 `*.douyin.com`，`CredExtractor` 收窄至 `www.douyin.com`（不向第三方或风控验证域注入桥脚本）。
    - **旧内核 JS 语法补丁与图床兼容策略**：`JsPatchInterceptor`、`ImMediaParser` 与 `CommentImageSaver` 放行任意合法 HTTPS CDN 地址以兼容抖音动态 CDN 切换（保留 10 MB / 20 MB 大小上限、流式落盘、魔数校验与私网地址拦截）。
  - **JS 桥防伪与已知边界**：
    - `webview` 变体的三处 `@JavascriptInterface`（`ChatEngine`、`LoginActivity.FitBridge`、`CredExtractor.DyCred`）均要求携带 128-bit `SecureRandom` 令牌并以常量时间比对（`ChatEngine` 改为 IIFE 闭包参数注入，登录校验使用独立一次性令牌并配超时复位），用于防止跨域 iframe 或未受信任页面伪造桥回调。因 Android WebView 主文档共享同一 JS 全局上下文，该机制**不能**防御主文档本身发生 XSS 或同源第三方脚本伪造回调。
    - `kernel`（GeckoView · 实验性）变体的登录与通道隔离共同依赖内置 WebExtension 隔离世界（`matches: https://*.douyin.com/*`、`all_frames: false`）、`background.js` 顶层来源校验（`frameId === 0` + `https://*.douyin.com`）、敏感会话 Cookie 强制 `httpOnly=true` 与 `GeckoSession.NavigationDelegate` 导航白名单。
- **本地视频代理防滥用与防 SSRF（`dkplayer-videocache`）**：
  - 监听于 `127.0.0.1` 的本地视频代理在每次启动时生成 128-bit 随机路径令牌（常量时间比对），未携带合法令牌的同机请求直接拒绝；强制 5 秒客户端套接字超时与 16 KB / 64 行请求头上限。
  - 上游拉流仅允许外部 HTTP/HTTPS 地址（兼容部分运营商视频边缘节点跳转），禁用自动重定向并逐跳校验目标主机及解析 IP（阻断回环、私网、链路本地与多播地址，防止 SSRF）。
  - 视频缓存文件统一存储于应用私有内部目录（`getCacheDir()/video-cache`），不再写入外部共享存储。
- **日志脱敏与防并发损坏**：应用日志（`AppLog`）对文件读写加锁防截断竞态，且仅在 debuggable 构建镜像至 `logcat`；全站日志严禁写入 Cookie 值、账号昵称/uid、配对 URL、带签名图床 URL、私信正文、评论正文或自定义快捷回复正文。
- **局域网同步与配对登录保护（`LanCookieServer` / `LanPairDiscovery` / `LanSyncClient`）**：
  - 手表接收端仅在打开配对弹窗期间临时绑定局域网地址并启用 180 秒倒计时，同时支持 128-bit 常量时间随机令牌（`X-Pair-Token`）与 6 位随机配对码（`X-Pair-Pin`，累计 5 次错误立即自动锁定拒绝）、64 KB 请求体上限、有界线程池与单请求超时、响应安全头（`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`、`Content-Security-Policy`），提交一次或关闭弹窗立即停服断链。
  - UDP 局域网自动发现（`LanPairDiscovery`，端口 `45873`）广播与应答载荷严格仅含 `{app, v, host, port, device}`，绝不广播令牌或配对码；手机发送端（`LanSyncClient`）使用原生套接字仅允许连接校验通过的 RFC1918 私有局域网 IPv4 / 回环地址，外网请求保持全 HTTPS 基线不变。
- **图片/视频保存与应用内更新校验（`CommentImageSaver` / `VideoSaver` / `ApkUpdater`）**：图片下载放行任意合法 HTTPS CDN 地址并限制 20 MB 上限，采用 8 KB 流式临时文件落盘、重定向逐跳防私网 IP 校验及文件魔数 + `Content-Type` 双重严格校验；`WRITE_EXTERNAL_STORAGE` 权限限定 `android:maxSdkVersion="28"`，Android 10+ 使用 `MediaStore` 分区存储免权限写入相册。应用内更新（`UpdateChecker` / `ApkUpdater`）支持多源拉取版本清单但强制校验官方 GitHub Release 下载域，流式下载期间支持限时 `PARTIAL_WAKE_LOCK` 与 HTTP Range 断点续传，完整落盘后核验 ZIP 魔数与 `SHA256SUMS.txt` 全量 SHA-256 匹配方可通过 `FileProvider` 拉起系统安装。
- **更新与公告链接保护**：`UpdateChecker` 与 `AnnounceApi` 拒绝非 HTTPS 及 userinfo 伪装 URL 并限制响应体体积，应用内更新允许合法 HTTPS 跳转且内置下载器校验 GitHub 官方发布源与 SHA-256。
- **原生点赞风控保护（`DouyinApi.diggVideo`，预留接口，当前通过 `ENABLE_NATIVE_DIGG=false` 默认关闭）**：检测到服务端风控响应头（`x-tt-verify-passport-decision`）立即中止并回滚，不做盲目重试；登录失效（`status_code=8/2154`）直接提示重登并由 `LoginManager.markSessionExpired` 同步本地失效标记。
- **明文传输限制**：`res/xml/network_security_config.xml` 为本地回环地址（`127.0.0.1` / `localhost`）放行明文 HTTP 以供视频缓存代理使用；出站携带 Cookie 的请求由 `CookieHostGuard` 强制要求 HTTPS（`LanCookieServer` 仅作为本机局域网临时配对接收端，不对外发起明文请求）。
- **退出登录与换号彻底清理**：退出登录或跨号重新登录时统一清除 `SharedPreferences`、进程内 `ttwid` 缓存、WebView Cookie / `WebStorage`、IM 签名凭证、进程内聊天静态缓存、单例 WebView 及 `kernel` 变体会话数据目录。

---

## 3. 报告安全问题

如发现安全漏洞、凭据泄露或权限边界问题，请**不要**在公开 Issue 中直接贴出可利用细节或个人会话数据，可通过以下方式私下联系维护者：

- GitHub Security Advisory（仓库 `Security → Advisories → Report a vulnerability`）
- 或联系作者 GitHub [@5h1iky](https://github.com/5h1iky)

核实后将优先修复并在发布说明中致谢。
