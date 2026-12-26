# 更新日志（Changelog）

本文件按 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 约定记录腕上音符（dywatch）的主要变更。

## [Unreleased]

### Security
- 新增 `com.dywatch.app.web` 统一安全基线（`WebOriginPolicy`、`WebViewBaseline`、`SecureWebViewClient`、`BridgeToken`、`TouchShield`），覆盖全部 WebView（`ChatEngine`、`LoginActivity`、`CredExtractor`）、OkHttp（`CookieHostGuard`）及 `GeckoKernel`。
- 全部 JS 桥接口升级为 `SecureRandom` 128-bit 随机令牌 + 常量时间比对；主框架导航统一限制为受信任 HTTPS 第一方域名（同时覆盖 API 21-23 与 API 24+）。
- 将 `kernel` 变体调试接收器 `KernelTestReceiver` 移入 `kernelDebug` / `kernelDevdiag`，彻底从 `kernelRelease` 清单中移除。

### Changed
- 拆分 `DouyinApi`（`DouyinTransport` / `DouyinJson` / `DouyinFeedParser` / `DouyinDomainParser`）、`FeedActivity`（`FeedLoader` / `FeedPlayerHost` / `FeedInteractionController`）与 `ChatEngine`（`JsPatchInterceptor` / `BridgeEventDispatcher`），提升模块内聚度与可测性。
- 全仓库清理历史开发过程性注释并新增 `:app:verifyCommentHygiene` 静态守卫。
- 升级 GitHub Actions CI 流水线：增加双变体 Android Lint、Release 构建、零 `.so` 校验，并补充 `.github/workflows/release.yml` 与本地 `scripts/release-verify.ps1` 校验脚本。
- 补齐开源项目标准文档（`CHANGELOG.md`、`SECURITY.md`、`CONTRIBUTING.md`、`THIRD_PARTY_NOTICES.md`、`docs/ARCHITECTURE.md`、Issue/PR 模板、`.editorconfig`）并更新 `README.md`。

---

## [0.9.4] - 2026-12-18

### Added
- 全局二级页右滑跟手返回（`SwipeBackLayout`）与可收起顶栏快捷导航条（`QuickNavOverlay`）。
- 手机端多尺寸手表预览框（320×380 / 372×430 / 410×502 / 圆 466），便于大屏设备调试与预览表盘布局。
- 播放控制条时间预览、双击 ±10s 屏幕提示、横屏全屏暂停键、推荐页一键刷新、列表失败重试与长按主屏标题 2.5 秒防锁死复位。
- 应用内单实例轻提示胶囊（`UiToast`）与 2.5dp 自动淡隐极细滚动条（`SlimScrollbarPainter`）。

### Changed
- 「我的」页双排入口收拢为单排 4 格胶囊；界面缩放与字号切换升级为步进调节面板（`DyAdjustDialog`）。
- 全站 Tab 统一胶囊风格，危险设置项补充二次确认弹窗。

### Fixed
- 修复 Android 5.0/5.1 因 `colorPrimary` 非不透明色值导致的冷启动崩溃。
- 开启 `coreLibraryDesugaring`，修复 Android 5.x/6.x 运行 Rhino 1.7.15 签名时的 `NoClassDefFoundError`。
- 修复界面缩放密度方向反转问题。

---

## [0.9.3] - 2026-12-12

### Added
- 启用全新渐变音符图标及自适应图标资源。

### Fixed
- 修复 `LoginActivity` 切后台后晚到校验回调重新排队轮询的问题，区分网络异常与待确认提示。
- `kernel` 变体对齐私信发送确定性回调（`KernelSendTracker`）、日志脱敏与双变体 Lint 零错误基线。

---

## [0.9.2] - 2026-11-07

### Fixed
- 播放生命周期引入 `PlaybackLifecycle` 代次防退出复活出声，长视频本地缓存代理增加 HTTP 206 `Content-Range` 校验与失败保留进度直连降级。
- 统一分页接口返回不可变 `PageResult`，修复搜索与喜欢列表并发游标竞态及重复翻页问题。
- 完善退出登录全链路清理（WebView/WebStorage、IM 凭证、聊天静态缓存及内核数据目录）。

---

## [0.9.1] - 2026-11-01

### Added
- 私信通道默认升级为原生直连实现（`ApiChatPort` / `ImApi` / `ImSend`），支持在设置中切回网页备用通道。
- 收藏夹与作者主页作品接口支持本地 `webSign` 重试。

---

## [0.9.0] - 2026-10-25

### Added
- 工程引入 `flavorDimensions 'engine'`，同包名同签名维护 `webview`（正式发布）与 `kernel`（内置 GeckoView 100 本地调试）双变体。
- 支持视频 / 用户 / 直播三栏搜索、关注列表、收藏夹、互动通知、评论独立回复页与直播间 HLS/FLV 播放。
