# 更新日志（Changelog）

本文件按 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 约定记录腕上音符（dywatch）的主要变更。

## [0.9.6fix2] - 2027-01-01

### Added
- **应用内更新防熄屏与断点续传**：下载更新期间自动保持屏幕常亮并持有有时限的后台唤醒锁，支持 HTTP Range 断点续传与最多 3 次自动退避重试；中断后保留当前版本 `.part` 临时包并在按钮上显示已下载进度，续传完成后校验 ZIP 头与全量 SHA-256。
- **内核版（`kernel`）登录页接入内置 GeckoView**：新增 `KernelLoginHost` 与共享 Gecko 运行时桥接，内核版网页登录优先在内置 GeckoView 中完成（支持手表二维码自动放大、手机大屏登录与 `httpOnly` 完整 Cookie 提取，并直接复用到私信会话），异常时自动回落系统 WebView；`webview` 轻量版继续保持纯 Java 零 `.so`。

### Fixed
- **国内直连检查更新失败**：新增 `version.json` 版本清单，`UpdateChecker` 升级为 `cdn.jsdelivr.net` -> `fastly.jsdelivr.net` -> `api.github.com` -> 备用 Worker 四源自动兜底并严格校验官方域名，解决国内无代理环境下频繁提示「暂时无法检查更新」的问题。

### Changed
- 完善发版流程文档 [docs/RELEASE.md](docs/RELEASE.md)，补全双阶段真机验收门禁、同步文件清单与零 Emoji 公告/Release 文案规范。

## [0.9.6fix1] - 2026-12-31

### Fixed
- **扫码同步与局域网配对**：修复手机扫码页中央取景框被不透明背景完全遮挡的问题（改用透明底描边取景框）；修复轻点对焦锁死连续自动对焦、摄像头异常泄漏、前置/倒置旋转及补光灯切后台文案残留问题；修复输错配对码时因服务端提前断连触发 TCP RST 导致手机误报「连不上手表」的问题；修复配对弹窗关闭/锁定竞态导致的 UDP 发现广播与端口泄漏；修复 4 个弹窗误传 `Window.FEATURE_NO_TITLE` 标志与同步页切换账号未取消旧 `CredExtractor`、HTTP/2 多行 `cookie:` 粘贴遗漏问题。
- **应用内更新与公告**：修复 Android 5.0–6.0（API 21–23）更新包存放在私有缓存目录导致系统安装器报错「解析软件包时出现问题」；修复首包不足 4 字节误判格式无效、拉取校验文件期间无法立即取消下载及异常残留 `.part` 文件问题；修复公告离线拉取失败误清本地有效缓存及单节点返回非 JSON 时中断备用节点降级的问题。
- **刷视频播放、手势与本地缓存**：修复后台预翻页完成时无条件打断并从 `00:00` 重播当前视频的问题；修复每次起播无条件调用 `setSpeed(1.0f)` 导致部分 Android 6+ 设备报错及倍速泄漏到图文 BGM 的问题；修复本地代理并发竞态、未知长度 Range 偏移错乱、预加载 `file://` 强转误拉黑与滑动取消后不恢复的问题；修复切条后控制栏卡死、全屏缩放慢速拖动失效/单指抬起瞬移/缩小不夹取边界、全屏切后台恢复边距、全屏转表冠切图文黑屏遮盖及反向横屏旋转问题；修复 `FeedMoreDialog` 异步失败不回滚与收藏计数不更新、嵌套播放页互清预加载、重建丢失预设列表、图文 ViewHolder 留存大图、来源流错误横幅不清除及单条预设流无法翻页问题。
- **Android 6–9 媒体保存与 Android 15–16 适配**：修复 `CommentImageSaver` 与 `VideoSaver` 在 Android 6–9 权限弹窗期间因 `WeakReference` 被 GC 导致首次保存静默失效的问题；接入 `WindowInsets` 适配 Android 15–16（`targetSdk 36`）强制 Edge-to-Edge，防止顶栏、底栏与预览外壳被系统状态栏/导航栏遮挡。
- **私信、评论与双内核通道**：修复 Chromium < 92 语法补丁 `JsSyntaxPatch` 改写 `??=` 破坏前缀及误伤 `.class`/`return;` 的问题；修复 `ApiChatPort` 打开会话首轮失败后永久转圈、`ImSend` 内层非零状态误判发送成功、`ChatEngine` 渲染进程崩溃后挂起在途回调、0 评论视频反复闪烁重拉 4 次、`ConvListActivity` 后台心跳误刷前台会话与原生通道重试耗尽后误报登录过期、`MessageAdapter` 复用残留长按监听、`FallbackChatPort` 轮询重放旧缓存、`chat_bridge.js` 漏处理 `commentsMore` 与回复目标不等待渲染、`ReplyActivity` 重复尾页死循环及失败无重试入口；修复 `kernel` 变体点赞后无法回私信、扩展桥丢事件及退出/切号后同进程无法重启内核的问题。
- **网络接口与业务页面**：修复点击已失效视频通知直接 NPE 闪退的问题；修复冷启动后「视频画质」设置退回 540p、多页面缓存 `DouyinApi` 换号不刷新 Cookie 且「我的」页反洗刚登录账号、`DouyinTransport` 并发 `ConcurrentModificationException`、`DouyinJson.firstLong()` 遇 0 提前返回导致分页截断、`DouyinFeedParser.urlFromAddr()` 遇 `JsonNull` 崩溃整页解析；修复搜索联想态续拉旧词结果与热搜失败提示残留、作者主页「作品 / 合集」栏滑动后被永久裁切、开关表冠滚动/灵敏度不即时生效、「关于」页缺少返回栏、圆屏「恢复默认」写死 `0%` 边距、直播 `FULL_HD1` 误排为 720p、手机预览横屏直播裁切、`MarqueeTextView` 短变长不滚动及缓存清理统计虚高等问题。

## [0.9.6] - 2026-12-31

### Added
- **手机端先登录 → 一键同步到手表**：
  - 手机全屏主界面与登录浮窗新增「同步登录到手表」两步引导（`SyncToWatchActivity`）：手机大屏直接完成抖音网页登录（不再强制套用手表白底二维码放大遮罩，支持验证码 / 密码 / 扫码），登录成功后自动返回并后台静默预提取聊天发送凭证（`ImCreds`）；
  - 第 2 步支持三种纯 Java 零 `.so` 局域网直传方式：使用内置系统相机 + `zxing:core` 扫码一键同步（`QrScanActivity`）、UDP 局域网自动发现附近手表 + 输入 6 位配对码（`LanPairDiscovery` + `LanSyncClient`），或手动输入 `IP:端口` 兜底；
  - 手表端「登录 → 手机同步登录」（`LanCookieLoginDialog` + `LanCookieServer`）同时展示同步二维码与 6 位配对码（5 次输错自动锁定），同步 Cookie 时一并写入聊天发送凭证。
- **应用内下载与安装更新（`ApkUpdater` + `UpdateActivity`）**：检测到新版本后自动按当前变体（`webview` / `kernel`）匹配对应 APK，支持应用内断点流式下载、实时进度条、静默对比 Release `SHA256SUMS.txt` 完整性并经 `FileProvider` 直接拉起系统安装（兼容 Android 5.0–16 及 `REQUEST_INSTALL_PACKAGES` 权限引导）。
- **图文作品完整浏览（`PhotoPostView`）**：刷视频页原生识别并渲染图文作品，支持左右横滑与左右轻点翻图、页码角标显示、浏览图文时自动临时停用全局右滑返回（切回普通视频立即恢复），以及长按 / 菜单保存当前图片到相册。
- **刷视频交互与频道全面升级**：
  - 右侧点赞、收藏、分享等高频操作收纳至简洁「…」更多面板（`FeedMoreDialog`），支持 2×3 网格快捷点赞、收藏、保存视频到本地相册（`VideoSaver`）、查看合集、复制链接与跳转作者主页；
  - 选片页顶栏支持下拉切换「推荐 / 关注动态 / 8 大垂类频道」（`FeedSourceDialog`）；
  - 视频合集支持一键打开剧集列表自由选集续播（`MixEpisodesActivity`），作者主页新增合集入口；
  - 搜索页新增「抖音热搜榜」空态推荐（仅在视频搜索标签下展示并填充，避免切到用户/直播搜索时误触发）。
- 新增标准发版流程文档 [docs/RELEASE.md](docs/RELEASE.md) 与 0.9.6 规划文档 [docs/v0.9.6-plan.md](docs/v0.9.6-plan.md)。

### Fixed
- **修复网页扫码登录确认后无响应与预热防误触**：移除要求页面跳回 `www.douyin.com` 才校验的过严限制，检测到 `sessionid` 即走原生 OkHttp `profile/self` 验真并保留页内兜底；手表端登录页预热加载期间展示遮罩进度条防止用户误触跳转，验证页面支持自由拖动缩放以防小屏点不到控件。
- **修复原生私信发送卡顿 / 无法发出**：`CredExtractor` 升级为两阶段提取（阶段 1 访问超轻 `robots.txt` 读取已有 `secure-store`，实机耗时由 >14s 缩短至约 0.8s；阶段 2 退回带 `TouchShield` 的轻量 `/chat` 提前轮询），并在打开会话时静默预热；消除后台 `[imapi] 非文本消息` 高频刷屏日志。
- **修复图文解析与封面加载**：修正 `DouyinFeedParser` 将 `download_url_list` 误按对象解析的问题，补齐 `image_list` / `image_post_info` 兜底与 `douyinpic.com` Referer 请求头。
- **修复小屏手表 UI 细节**：修复 `BrowseActivity` 顶栏「推荐 ▾」在 372×430 及 320×380 屏幕下省略为 `...`、按钮底部轻微裁切及双红高亮问题；修复 `FeedMoreDialog` / `FeedSourceDialog` 副标题未居中与底部按钮裁切问题。

### Changed
- 适当放宽容易因抖音动态切换 CDN 导致的过严白名单（保持隐私保护、HTTPS 与防 SSRF 底线不变）：`ChatEngine` 允许全部 `*.douyin.com` 子域桥注入；图片保存、私信图床与脚本补丁放行任意合法 HTTPS CDN；本地视频代理放行外部 HTTP/HTTPS 节点跳转（保留回环/私网阻断与 128-bit 令牌）；`UpdateActivity` 允许合法 HTTPS 链接跳转。
- 设置页「诊断日志」升级为从磁盘读取最近 120 行持久日志并附带当前 IM 凭证就绪状态，便于实机排障。

---

## [0.9.5fix1] - 2026-12-27

### Added
- 对外同步提供 `kernel` 内核变体签名发布包（内置 GeckoView 100 `armeabi-v7a`，明确标注为**实验性**），面向老旧系统 WebView 兼容场景；`webview` 仍为日常推荐的正式主发布包，双变体同包名同签名可互相覆盖升级并保留登录态。
- 新增进程级共享网络与签名底座（`NetClients`）与进程内轻量列表传递器（`FeedListTransfer`），大幅减少 32 位低内存设备线程池与 Rhino 引擎重复创建，避免长列表跨 Binder 触发 `TransactionTooLargeException`。
- 新增 17 组安全、加密、协议解析、代理防 SSRF 与版本比较回归单元测试（双变体单测合计 318 项全绿）。

### Security
- **本地视频代理加固（`dkplayer-videocache`）**：引入 128-bit 随机路径访问令牌、上游 HTTPS-only 与私网/回环 IP 防 SSRF 校验、逐跳重定向校验、16 KB/64 行请求头上限与 5 秒套接字超时；视频缓存目录迁至应用私有内部存储（`getCacheDir()/video-cache`）。
- **HTTPS 与出站域名收口**：`network_security_config.xml` 显式声明 `<base-config cleartextTrafficPermitted="false" />`；`CookieHostGuard` 生产默认强制 HTTPS 并经 `NetClients` 统一覆盖 IM（`ImApi` / `ImSend` / `ImUserInfo`）与全部只读 API。
- **脚本补丁与图床白名单**：`WebOriginPolicy` 新增受信任静态 JS CDN 与图床 CDN 白名单；`JsPatchInterceptor` 仅拦截受信任 HTTPS 脚本并限制 10 MB 体积与逐跳重定向校验；`JsPatchCache` 升级为完整 URL SHA-256 键（`PATCH_VERSION=4`）加临时文件原子替换；`ImMediaParser` 过滤非受信任域图床链接。
- **图片保存流式安全校验（`CommentImageSaver`）**：重写为 8 KB 流式临时文件下载（<32 KB 内存占用）、图床域 + 私网 IP 重定向拦截与魔数/`Content-Type` 双重严格校验。
- **局域网配对与粘贴登录加固**：`LanCookieServer` 对 `POST /submit` 强制校验 `X-Pair-Token` 请求头（拒绝 query 参数防跨站提交），改为有界线程池、单请求超时与停服主动断链；`LanAddressPicker` 补充排除 `seth`/`wwan`/`clat`/`svnet` 蜂窝网卡；`CookiePasteParser` 限制 64 KB 上限并剔除非 ASCII 字符。
- **桥脚本、扩展与日志防泄露**：`ChatEngine` 桥密钥改为 IIFE 闭包传参且桥域收窄至 `www.douyin.com`；`chat_bridge.js` 移除会话探针原文摘要与评论原文日志并校验 `awemeId`；`kernel` 扩展权限收窄至 `https://*.douyin.com/*`、敏感会话 Cookie 启用 `httpOnly=true` 且换号校验 `sessionid` 值变更；`AppLog` 仅 debuggable 构建镜像 `logcat` 并加文件写入锁；`UpdateChecker` / `AnnounceApi` 拒绝非 HTTPS 与 userinfo 伪装链接，更新下载校验 GitHub 官方域名；`release.yml` 固定核验签名证书 SHA-256 并消除标签 shell 插值风险。

### Fixed
- 修复 `UpdateChecker.isNewer()` 版本比较算法，改为四元组 `[major, minor, patch, fix]` 解析，确保 `0.9.5 < 0.9.5fix1 < 0.9.5fix2 < 0.9.6`。
- 修复 `FallbackChatPort.switchToWebView()` 初始化空指针风险、静态缓存并发安全与分离页复活定时器；修复 `ConvListActivity` 鉴权失败死循环、`ChatActivity` 发送中本地回显被轮询覆盖与 20 条窗口自动滚底失效；修复 `BridgeEventDispatcher` 将 `auth.ok=null` 误判为会话过期。
- 修复 `Pb.slice()` 与 `Ec.Der` 整数长度溢出漏洞，补充 P-256 曲线点与标量范围校验；修复 `ImModels` 将 `type=50001` 已读回执暴露为可见消息；修复 `ImMediaParser` 误吞含 `{` 的普通文本及 `ConvResolver` 权威会话 ID 未命中回落昵称匹配的风险。
- 修复全站 XML 布局/样式中的 `android:backgroundTint="@null"` 与 API 26+ `paddingHorizontal/Vertical` 属性在 Android 5.x–7.x 上失效的问题。
- 修复 `LiveActivity` 封面层遮挡、切后台复活出声与误触右滑；修复 `VerticalViewPager` 越界方向判断、`SwipeBackLayout` 多指瞬移、`BaseVideoController` 传感器泄漏与 `AndroidMediaPlayer.release()` 阻塞主线程；修复 `UserActivity` 翻页去重失效、`ReplyActivity` 底部项重复挂载及全站自绘弹窗潜在 `WindowLeaked`。
- 修复 `LoginManager` 跨账号切换残留 `ttwid` / `WebStorage` 缓存及 `CrashShield` 先刷盘后记崩溃日志顺序倒置的问题。

### Changed
- 低内存手表性能优化：全局复用 `OkHttpClient` 与 Rhino `Signer`、`FeedActivity` 预加载页数设为 1、`FeedLoader` 热缓存限制 30 条且 30 分钟过期、`CommentImageDialog` 与列表封面采用有界解码与 `RGB_565`、`SettingsActivity` 缓存统计/清理/诊断日志全异步化、`MediaRowAdapter` 复用静态圆角轮廓对象。
- `:app:verifyCommentHygiene` 扩展覆盖 `lib/` 模块并清零历史遗留注释；`AndroidManifest.xml` 显式声明 `INTERNET` 权限与 `fullBackupContent="false"`；`proguard-rules.pro` 补齐 `kernel` 反射 keep 规则。

---

## [0.9.5] - 2026-12-27

### Added
- 全面升级手表端交互与动效：新增页面切换转场动画（8 套 `res/anim` 过渡）、按钮按压缩放反馈（`PressScale`）、点赞/收藏弹性动画及设置页「过渡与交互动画」开关；列表卡片补齐视频时长角标，支持二级筛选栏随列表上滑自动收起（`CollapsibleSubHeader`）。
- 新增登录方式选择浮窗（`LoginMethodDialog`），支持粘贴 Cookie 登录（`CookieLoginDialog` / `CookiePasteParser`）与局域网扫码配对登录（`LanCookieLoginDialog` / `LanCookieServer` / `LanAddressPicker` / `QrCode`，基于纯 Java `zxing:core`）。
- 评论区与回复页全面增强：显示用户圆形头像、评论图片与表情贴纸圆角卡片（`CommentImages`）、多图横滑与缩放预览弹窗（`CommentImageDialog`）、长按复制弹窗（`CopyTextDialog`，支持一键全复制与按范围选字）及可随列表滚动的原评论头项（`ConcatAdapter` + `item_reply_root.xml`）。
- 图片/贴纸大图预览新增「保存」按钮（`CommentImageSaver`），兼容 Android 5.0–16（API 29+ `MediaStore` 免权限、API 23–28 动态申请、API 21–22 `Pictures/DyWatch` + `MediaScannerConnection`），弹窗内直接显示保存成功状态。
- 评论二级回复改为纯原生 HTTP 分页接口（`Signer.makeABogusForReply` + `DouyinApi.fetchCommentReplies`），彻底脱离 WebView。
- 预留原生点赞接口（`DouyinApi.diggVideo` + `ImSend.buildReadonlyGuardHeaders`），暂默认关闭（`ENABLE_NATIVE_DIGG=false`），待补齐 `x-tt-session-dtrait` 与完整浏览器请求头对齐后再启用；线上点赞继续走网页通道。
- 新增登录态失效回写（`LoginManager.isSessionExpiredMessage` / `markSessionExpired`），当「我的」、原生 IM、点赞或 WebView 明确返回会话失效时将本地 `verified` 置回 `false`，主页同步显示「需重登」。
- 私信页面新增 `ImMediaParser`，支持解析并渲染大表情/贴纸（`type=5`）、直链图片（`type=27`）与分享视频/图文卡片（`type=8`/`77`，点击直跳播放页），加密图片给出明确占位说明；图片与贴纸复用 `CommentImages` / `CommentImageDialog` 支持缩放与保存；文本气泡支持长按复制。

### Fixed
- 修复 `ReplyActivity` 中 `inflate(item_reply_root, mList, false)` 早于 `mList.setLayoutManager(...)` 导致的 `IllegalStateException` 闪退。
- 修复 `CommentImageDialog` 内保存成功提示（`UiToast`）被全屏 `Dialog` 遮挡的问题，改为弹窗内直接更新按钮与底部提示胶囊，关闭弹窗后回退 `UiToast`。
- 修复 `CommentImageSaver.detectFormat` 在 JVM 单元测试环境下调用未打桩 `TextUtils` 报错的问题。

### Security
- 新增 `com.dywatch.app.web` 统一安全基线（`WebOriginPolicy`、`WebViewBaseline`、`SecureWebViewClient`、`BridgeToken`、`TouchShield`），覆盖全部 WebView（`ChatEngine`、`LoginActivity`、`CredExtractor`）、OkHttp（`CookieHostGuard`）及 `GeckoKernel`。
- 全部 JS 桥接口升级为 `SecureRandom` 128-bit 随机令牌 + 常量时间比对；主框架导航统一限制为受信任 HTTPS 第一方域名（同时覆盖 API 21-23 与 API 24+）。
- 将 `kernel` 变体调试接收器 `KernelTestReceiver` 移入 `kernelDebug` / `kernelDevdiag`，彻底从 `kernelRelease` 清单中移除。

### Changed
- 重构手表端播放器与顶栏视觉：精简全局页头（`include_header.xml`），将下拉快捷导航重做为适配小屏的 2×3 半透明毛玻璃网格（`QuickNavOverlay`）；全面重绘刷视频播放器、全屏控制栏与直播间控制层（`TikTokView` / `FullscreenControlView` / `LiveActivity`），替换第三方默认图标并新增底部极细进度条与清爽模式。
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
