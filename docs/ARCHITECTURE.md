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
- **`webview`（正式发布线，纯 Java 零 `.so`）**：使用系统 WebView，全 ABI 兼容；检测到 Chromium < 92 时由 `JsPatchInterceptor` + `JsSyntaxPatch` 对私信脚本做词法级语法兼容并落盘缓存。
- **`kernel`（本地调试与老内核备选）**：内置 GeckoView 100（`armeabi-v7a`）与免签内置扩展（`app/kernel-ext/`），在构建期复用主工程同一份 `assets/chat_bridge.js`。两变体同包名同签名，可互相覆盖升级并保留登录态。

### 2.2 读/写、登录与私信通道拆分
- **只读与评论回复（`net/`、`sign/`）**：推荐流、搜索、关注、收藏、通知、评论列表、**二级评论回复**（`Signer.makeABogusForReply`，纯 HTTP 零 WebView）、作者主页与直播流均由 `DouyinApi`（底层拆分为 `DouyinTransport`、`DouyinJson`、`DouyinFeedParser`、`DouyinDomainParser`）经 OkHttp 直连，并使用应用内 Rhino 引擎执行 `assets/sign/` 生成 `a_bogus`；分页统一返回不可变 `PageResult`。
- **互动写操作（`feed/FeedInteractionController`、`chat/ChatEngine`）**：点赞、收藏、发评论与发回复复用受安全基线保护的 WebView / `KernelSeam` 页面上下文执行；`DouyinApi.diggVideo` 已预留但因尚缺 `x-tt-session-dtrait` 风控头链与完整 `sec-ch-ua*`/`sec-fetch-*` 对齐，当前通过 `ENABLE_NATIVE_DIGG=false` 保持默认关闭。
- **私信通道（`chat/`、`chat/api/`）**：默认走 `ApiChatPort`（原生 Protobuf 协议收发），由 `ImMediaParser` 解析大表情/贴纸（`type=5`）、直链/加密图片（`type=27`）与分享视频/图文卡片（`type=8`/`77`），`MessageAdapter` 复用 `CommentImages` / `CommentImageDialog` 呈现；仅在需要发送且凭证过期时通过临时无头 WebView（`CredExtractor`）提取一次短期签名凭证并立即销毁。用户可在设置中切换回网页通道（`WebViewChatPort` / `FallbackChatPort`）。
- **多方式登录与状态同步（`login/`）**：`LoginMethodDialog` 统一路由网页扫码登录（`LoginActivity`，经 WebView 内 `profile/self` 与 `LoginVerifyGate` 校验）、粘贴 Cookie 登录（`CookieLoginDialog`）与局域网扫码配对登录（`LanCookieLoginDialog` + `LanCookieServer` + `QrCode`），后两者共用 OkHttp 在线校验（`CookieLoginDialog.verifyCookieOnline`）确认有效 `uid` 后落盘；当「我的」、原生 IM、原生点赞或 WebView 明确返回会话失效时，由 `LoginManager.markSessionExpired` 回写本地 `verified=false` 同步主页「需重登」状态。

### 2.3 分级安全与隐私边界（`web/`、`net/CookieHostGuard`、`login/`、`ui/`）
- `WebOriginPolicy` 按最小权限显式拆分三层域名口径：出站 Cookie 守卫（5 域）、主框架导航白名单（4 域，拒绝 `ixigua.com` 与非 HTTPS/userinfo 伪装）及 JS 桥注入白名单（默认仅 `*.douyin.com`，`CredExtractor` 收窄至 `www.douyin.com`）。
- `WebViewBaseline` 统一关闭文件/内容访问与混合内容，`BridgeToken` 为 WebView `@JavascriptInterface` 提供 128-bit 随机令牌（登录校验由 `LoginVerifyGate` 独立管理一次性令牌与超时复位）；`kernel` 变体依靠 WebExtension 隔离世界与 `background.js` 顶层来源校验。
- `LanCookieServer` 仅临时绑定局域网地址，强制 128-bit 常量时间令牌校验、64 KB 请求体上限、响应安全头（`no-store` / `nosniff` / CSP）与单次提交自动停服。
- `CommentImageSaver` 仅允许 HTTPS 图床下载（20 MB 上限、魔数/`Content-Type` 校验），API 29+ 走 `MediaStore` 免权限、API 23–28 按需申请 `WRITE_EXTERNAL_STORAGE`（`maxSdkVersion="28"`）。
- `BridgeLog`、`KernelSendTracker` 与 `ImApi` 非文本消息日志采用白名单摘要落盘，禁止记录 Cookie、昵称、uid、配对 URL、签名图床 URL 及私信/评论正文。

### 2.4 播放与手表适配（`feed/`、`cache/`、`ui/`）
- `FeedActivity` 拆分为 `FeedLoader`（分页与按需详情换址）、`FeedPlayerHost`（单播放器复用、缓存代理校验与保留进度直连降级、全屏/旋转）与 `FeedInteractionController`（网页互动通道为主、预留原生点赞开关、乐观更新、在途防重与回调注销），并通过 `PlaybackLifecycle` 代次防止退出后异步回调复活出声；播放器与直播间统一采用自绘毛玻璃控件（`TikTokView`、`FullscreenControlView`、`LiveActivity`）。
- `UiActivity` 统一承载圆屏/方屏边距、界面缩放（`UiScale`）、正文字号（`Fonts`）、页面转场动画（`res/anim` + 设置开关）、右滑返回（`SwipeBackLayout`）、2×3 全屏毛玻璃快捷导航面板（`QuickNavOverlay`）、可折叠二级栏（`CollapsibleSubHeader`）、手机端手表预览框（`WatchPreviewHelper`）及图片保存权限结果转发（`CommentImageSaver`）。
- 评论与回复区复用 `CommentImages`（头像 + 圆角缩略图卡片 + 贴纸透明底）、`CommentImageDialog`（`ViewPager` 横滑、缩放锁定防冲突、保存原图与弹窗内状态提示）及 `CopyTextDialog`（一键全复制 + 范围选字）。
