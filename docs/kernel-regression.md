# 内核变体（kernel · 实验性）回归验证清单

> 适用变体：`kernel`（内置 GeckoView 100 `armeabi-v7a`，实验性）。日常对外推荐以 `webview` 变体为准，`kernel` 变体自 `v0.9.5fix1` 起作为实验性发布包同步对外提供，用于老旧系统 WebView 兼容与本地调试。

## 回归检查项

1. **私信发送确定性回调**：
   - 关闭设置中的「原生私信通道」使通道走内置内核。
   - 正常发消息：气泡发送成功后落稳，日志记录匹配 `reqId` 的成功终态。
   - 断网发消息：在超时或失败后自动撤回本地乐观气泡并回填草稿，无假发送残留。
2. **导航白名单、扩展隔离与 Cookie 安全**：
   - 验证 `GeckoKernel` 通过 `WebOriginPolicy` 拦截非受信任域名导航与非法弹窗；内置扩展仅匹配 `https://*.douyin.com/*`，敏感会话 Cookie 标记 `httpOnly=true`。
   - 抽检 `app.log` / `logcat`，确认无页面正文、URL 查询参数、昵称或 Cookie 值落盘。
3. **退出登录与换号彻底清理**：
   - 退出登录或更换账号后验证 `SharedPreferences`、WebView Cookie / `WebStorage`、进程内聊天缓存、Gecko 扩展 Cookie 仓（`sessionid` 值变更时重新写入）与 `files/mozilla` 目录均被清理或同步，重进聊天不再展示旧账号数据。
4. **发布卫生检查**：
   - `kernelRelease` 合并清单不包含 `KernelTestReceiver` 或 `com.dywatch.app.permission.KERNEL_TEST`，播放页不显示「内核」调试按钮。
5. **实验互动开关与评论回复**：
   - 「设置 → 内核互动（实验）」默认关闭；开启后点赞/收藏路由至内核通道，未就绪时自动回落 WebView（原生 `diggVideo` 当前默认关闭）。
   - 评论二级回复在双变体下均为纯原生 HTTP 分页，不经 WebView 或 Gecko 内核。
6. **内置 GeckoView 登录页闭环**：
   - 打开网页登录（`LoginActivity`）优先通过 `KernelLoginHost` 在 GeckoView 中加载抖音登录页，手表端自动放大居中二维码，手机大屏支持密码/验证码/扫码；登录成功后通过扩展导出完整 Cookie（含 `httpOnly` 的 `sessionid`）且保留 Gecko 会话供私信复用；遇到内容进程崩溃或启动异常时平稳回落系统 WebView。
