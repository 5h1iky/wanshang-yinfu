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
- **`webview`（正式发布线，约 6.8 MB）**：使用系统 WebView，纯 Java 零 `.so`，全 ABI 兼容；检测到 Chromium < 92 时由 `JsPatchInterceptor` + `JsSyntaxPatch` 对私信脚本做词法级语法兼容并落盘缓存。
- **`kernel`（本地调试与老内核备选）**：内置 GeckoView 100（`armeabi-v7a`）与免签内置扩展（`app/kernel-ext/`），在构建期复用主工程同一份 `assets/chat_bridge.js`。两变体同包名同签名，可互相覆盖升级并保留登录态。

### 2.2 读/写与私信通道拆分
- **只读数据（`net/`、`sign/`）**：推荐流、搜索、关注、收藏、通知、评论列表、作者主页与直播流均由 `DouyinApi`（底层拆分为 `DouyinTransport`、`DouyinJson`、`DouyinFeedParser`、`DouyinDomainParser`）经 OkHttp 直连，并使用应用内 Rhino 引擎执行 `assets/sign/` 生成 `a_bogus` 签名；分页统一返回不可变 `PageResult`。
- **私信通道（`chat/`、`chat/api/`）**：默认走 `ApiChatPort`（原生 Protobuf 协议收发），仅在需要发送且凭证过期时通过临时无头 WebView（`CredExtractor`）提取一次短期签名凭证并立即销毁；用户可在设置中切换回网页通道（`WebViewChatPort` / `FallbackChatPort`）。
- **登录与互动写操作（`login/`、`chat/ChatEngine`）**：扫码登录（`LoginActivity`）与点赞/收藏/发评论复用受安全基线保护的 WebView 页面上下文，确保风控与签名行为与官方网页一致。

### 2.3 分级安全与隐私边界（`web/`、`net/CookieHostGuard`）
- `WebOriginPolicy` 按最小权限显式拆分三层域名口径：出站 Cookie 守卫（5 域）、主框架导航白名单（4 域，拒绝 `ixigua.com` 与非 HTTPS/userinfo 伪装）及 JS 桥注入白名单（默认仅 `*.douyin.com`，`CredExtractor` 收窄至 `www.douyin.com`）。
- `WebViewBaseline` 统一关闭文件/内容访问与混合内容，`BridgeToken` 为 WebView `@JavascriptInterface` 提供 128-bit 随机令牌（登录校验由 `LoginVerifyGate` 独立管理一次性令牌与超时复位）；`kernel` 变体依靠 WebExtension 隔离世界与 `background.js` 顶层来源校验。
- `BridgeLog` 与 `KernelSendTracker` 采用白名单摘要落盘，禁止记录 Cookie、昵称、uid 及私信/评论正文。

### 2.4 播放与手表适配（`feed/`、`cache/`、`ui/`）
- `FeedActivity` 拆分为 `FeedLoader`（分页与按需详情换址）、`FeedPlayerHost`（单播放器复用、缓存代理校验与保留进度直连降级、全屏/旋转）与 `FeedInteractionController`（乐观更新、在途防重与回调注销），并通过 `PlaybackLifecycle` 代次防止退出后异步回调复活出声。
- `UiActivity` 统一承载圆屏/方屏边距、界面缩放（`UiScale`）、正文字号（`Fonts`）、右滑返回（`SwipeBackLayout`）、顶栏快捷导航条（`QuickNavOverlay`）及手机端手表预览框（`WatchPreviewHelper`）。
