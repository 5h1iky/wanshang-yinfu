# 架构概览（Architecture）

腕上音符是一款面向安卓手表（Android 5.0+ / 低内存 32 位与 64 位设备）的轻量第三方抖音客户端，采用**纯 Java + AndroidX View 体系**与**双构建变体**设计。

## 1. 总体分层

```mermaid
flowchart TD
    UI["手表 UI 层 (ui/ · feed/ · chat/ · login/)"]
    API["只读直连层 (net/DouyinApi + sign/Signer)"]
    IM["原生 IM 协议层 (chat/api/ImApi · ImSend · Pb · Ec)"]
    WEB["统一 WebView 安全基线 (web/WebOriginPolicy · SecureWebViewClient · BridgeToken)"]
    ENGINE["网页协议引擎 (chat/ChatEngine · kernel/GeckoKernel)"]
    PLAYER["播放与本地缓存代理 (lib/dkplayer-* · cache/)"]

    UI --> API
    UI --> IM
    UI --> ENGINE
    UI --> PLAYER
    API -->|"OkHttp + CookieHostGuard"| DY["抖音 Web 接口"]
    IM -->|"Protobuf + ticket-guard"| DY
    IM -.->|"按需提取短期凭证"| WEB
    ENGINE --> WEB
    WEB --> DY
    PLAYER -->|"127.0.0.1 缓存代理"| DY
```

## 2. 核心设计要点

### 2.1 双引擎构建变体（`flavorDimensions 'engine'`）
- **`webview`（正式主发布线，纯 Java 零 `.so`）**：使用系统 WebView，全 ABI 兼容；检测到 Chromium < 92 时由 `JsPatchInterceptor`（含 API 21–25 默认 UA 回退探测与静态 CDN 白名单）+ `JsSyntaxPatch` 对私信脚本做词法级语法兼容，并经完整 URL SHA-256 键原子落盘缓存。
- **`kernel`（内核版 · 实验性）**：内置 GeckoView 100（`armeabi-v7a`）与免签内置扩展（`app/kernel-ext/`），在构建期复用主工程同一份 `assets/chat_bridge.js`，网页登录（`KernelLoginHost`）与网页通道（`GeckoKernel`）共用同一 Gecko 运行时，自 `v0.9.5fix1` 起对外同步提供实验性发布包供老旧系统 WebView 兼容尝鲜。两变体同包名同签名，可互相覆盖升级并保留登录态。

### 2.2 读/写、登录与私信通道拆分
- **共享底座与只读直连（`net/NetClients`、`net/DouyinApi`、`sign/Signer`）**：全站只读与 IM 网络层通过 `NetClients` 统一复用带 `CookieHostGuard`（强制 HTTPS）的共享 `OkHttpClient` 连接池与进程唯一 Rhino `Signer`，减少低内存手表线程池与 JS 引擎重复创建。推荐流、搜索、关注、收藏、通知、评论列表、**二级评论回复**（`Signer.makeABogusForReply`，纯 HTTP 零 WebView）、作者主页与直播流均由 `DouyinApi` 直连；分页返回不可变 `PageResult` / `ReplyPage`。
- **互动写操作（`feed/FeedInteractionController`、`chat/ChatEngine`）**：点赞、收藏、发评论与发回复复用受安全基线保护的 WebView / `KernelSeam` 页面上下文执行；`DouyinApi.diggVideo` 已预留但因尚缺 `x-tt-session-dtrait` 风控头链与完整 `sec-ch-ua*`/`sec-fetch-*` 对齐，当前通过 `ENABLE_NATIVE_DIGG=false` 保持默认关闭。
- **私信通道（`chat/`、`chat/api/`）**：默认走 `ApiChatPort`（原生 Protobuf 协议收发，`Pb`/`Ec` 含长度溢出与 P-256 曲线点边界校验，`ImModels` 自动过滤 `50001` 已读回执），由 `ImMediaParser` 解析大表情/贴纸（`type=5`）、合法 HTTPS 图床直链/加密图片（`type=27`）与分享视频/图文卡片（`type=8`/`77`），`MessageAdapter` 复用 `CommentImages` / `CommentImageDialog` 呈现；凭证过期时由两阶段 `CredExtractor`（阶段 1 访问超轻 `robots.txt` 读取已有 `secure-store`，阶段 2 回落带 `TouchShield` 的 `/chat` 提前轮询）快速提取并立即销毁，打开会话时同步静默预热。用户可在设置中切换回网页通道（`WebViewChatPort` / `FallbackChatPort`）。
- **多方式登录与手机一键同步（`login/`）**：`LoginMethodDialog` 区分手机全屏与手表端菜单，路由网页登录（`LoginActivity`，`kernel` 变体优先经 `KernelSeam.attachLoginView` 挂载内置 GeckoView 登录并在异常时回落系统 WebView；手表端启用预热遮罩 + 二维码自动全屏放大 + 自由缩放验证页，手机全屏模式直接展示大屏完整网页登录，检测到 `sessionid` 即走原生 OkHttp `profile/self` 验真并保留页内兜底）、粘贴 Cookie 登录（`CookieLoginDialog`）以及手机↔手表局域网同步（手机端 `SyncToWatchActivity` 两步引导 + 纯 Java 零 `.so` `QrScanActivity` 扫码 + `LanPairDiscovery` UDP 发现 + `LanSyncClient` 私网直传；手表端 `LanCookieLoginDialog` + `LanCookieServer` 同时展示二维码与 6 位配对码并一并同步 `ImCreds`）；三者统一确认有效 `uid` 后原子落盘并清理旧号缓存，会话失效时由 `LoginManager.markSessionExpired` 同步回写主页「需重登」。

### 2.3 分级安全与隐私边界（`web/`、`net/`、`login/`、`ui/`、`lib/dkplayer-videocache/`）
- `WebOriginPolicy` 显式拆分三层核心域名口径：出站 Cookie 守卫（5 域 HTTPS）、主框架导航白名单（4 域 HTTPS，拒绝 `ixigua.com` 与 userinfo 伪装）与 JS 桥注入白名单（`*.douyin.com`，`CredExtractor` 收窄至 `www.douyin.com`）；静态脚本补丁与图床保存放行任意合法 HTTPS CDN 以避免域名轮换误伤。
- `WebViewBaseline` 统一关闭文件/内容访问与混合内容，`BridgeToken` 为 WebView `@JavascriptInterface` 提供 128-bit 随机令牌（`ChatEngine` 采用 IIFE 闭包参数注入）；`kernel` 变体依靠 WebExtension 隔离世界（`https://*.douyin.com/*`）、`background.js` 顶层来源校验与敏感会话 Cookie `httpOnly=true`。
- `LanCookieServer` 仅临时绑定局域网地址，强制 128-bit 常量时间令牌校验（`POST /submit` 仅限 `X-Pair-Token` 请求头防跨站）、64 KB 请求体上限、有界线程池、单请求超时、响应安全头（`no-store` / `nosniff` / CSP）与停服主动断链。
- 本地视频代理（`HttpProxyCacheServer` / `HttpUrlSource`）启用每次启动随机 128-bit 访问令牌、16 KB/64 行请求头上限、上游外部 HTTP/HTTPS 校验 + 私网/回环 IP 防 SSRF，并将缓存目录隔离于应用私有内部存储（`getCacheDir()/video-cache`）。
- `CommentImageSaver` 采用 8 KB 流式临时文件落盘、HTTPS + 防私网 IP 重定向校验及魔数 + `Content-Type` 双重校验（20 MB 上限），API 29+ 走 `MediaStore` 免权限、API 23–28 按需申请 `WRITE_EXTERNAL_STORAGE`（`maxSdkVersion="28"`）。
- `AppLog` 加文件锁并仅在 debuggable 构建镜像 `logcat`；全站日志严禁记录 Cookie、昵称、uid、配对 URL、签名图床 URL、私信/评论正文及快捷回复正文。

### 2.4 播放与手表适配（`feed/`、`cache/`、`ui/`）
- `FeedActivity` 拆分为 `FeedLoader`（分页、30 条/30 分钟热缓存上限与按需详情换址）、`FeedPlayerHost`（单播放器复用、缓存代理校验与保留进度直连降级、全屏/旋转）与 `FeedInteractionController`（网页互动通道为主、预留原生点赞开关、乐观更新、在途防重与回调注销），内置 `PhotoPostView` 原生图文浏览（横滑/轻点翻图、自动切换全局右滑返回、原图保存）、`FeedMoreDialog`（收纳式 2×3 互动/保存/合集面板）、`VideoSaver`（视频流式保存到相册）与 `MixEpisodesActivity`（合集选集续播）；选片页通过 `FeedSourceDialog` 切换推荐/关注动态/8 大垂类频道，更新页经 `UpdateChecker`（`version.json` / GitHub API / Worker 多源兜底）与 `ApkUpdater`（防熄屏常亮、限时 `PARTIAL_WAKE_LOCK`、HTTP Range 断点续传、SHA-256 校验与 `FileProvider` 安装）完成应用内更新。各列表页通过 `FeedListTransfer` 进程内传递视频列表避免 Binder 超限；播放器与直播间统一采用自绘毛玻璃控件（`TikTokView`、`FullscreenControlView`、`LiveActivity`）。
- `UiActivity` 统一承载圆屏/方屏边距、界面缩放（`UiScale`）、正文字号（`Fonts`）、页面转场动画（`res/anim` + 设置开关）、右滑返回（`SwipeBackLayout`）、2×3 全屏毛玻璃快捷导航面板（`QuickNavOverlay`）、可折叠二级栏（`CollapsibleSubHeader`）、手机端手表预览框（`WatchPreviewHelper`）、弹窗防泄漏追踪（`trackDialog`）及图片保存权限结果转发（`CommentImageSaver`）。
- 评论与回复区复用 `CommentImages`（头像 + 圆角缩略图卡片 + 贴纸透明底）、`CommentImageDialog`（有界解码 + `RGB_565`、`ViewPager` 横滑、缩放锁定防冲突、保存原图与弹窗内状态提示）及 `CopyTextDialog`（一键全复制 + 范围选字）。
