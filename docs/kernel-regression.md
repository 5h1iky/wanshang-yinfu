# 内核变体（kernel）维护与真机回归清单（2026-12-12）

> 适用基线：`0.9.3`（`versionCode 17`），构建变体 `kernel`（内置 GeckoView 100 `armeabi-v7a`）。
> 发布边界：`kernel` 变体当前仅作本地调试构建，不对外发布 GitHub Release / 不推公告；包名与签名同 `webview` 变体，可相互覆盖安装并保留登录态。

## 本轮对齐 0.9.3 变更摘要

- **私信发送回调对齐 0.9.2**：`KernelChatPort.sendText` 透传 `SendCallback`，由 `GeckoKernel` + `KernelSendTracker` 生成唯一 `reqId` 并在收到 `sent`/`error` 或 20s 超时时切主线程回调，修复切至内置内核通道发消息后一直卡在「发送中…」直至超时误回滚的问题。
- **隐私脱敏（审计 H3）与低功耗精简**：`shim.js` 移除常驻全页 XHR/fetch/WS 劫持与 5s 轮询上报、移除自动拉取 `profile/self` 原文与抓取页面首屏文字；`GeckoKernel` 日志不再落盘任何页面正文片段或 URL query。
- **发布卫生与生命周期修复**：视频播放页右上角「内核」悬浮调试按钮仅在 `debuggable` 构建（`kernelDebug` / `kernelDevdiag`）挂载，`kernelRelease` 不显示；修复 `teardown()` 后 5s 心跳定时器持续泄漏、`mDebugVisible` 状态未同步、`result()` 跨线程回调 UI 等缺陷。
- **实验互动显式开关**：新增「设置 → 内核互动（实验）」（默认关闭，走系统 WebView），防止默认开启原生私信时仅因点一次赞就额外拉起 GeckoView 进程占用手表内存。

## 真机验收项（待连手机与 32 位手表实测）

- [ ] **发布包卫生**：安装 `wanshang-yinfu-v0.9.3-kernel-release.apk`，进入视频播放页确认右上角**无**「内核」悬浮按钮；`adb shell am broadcast -a com.dywatch.app.KERNEL_TEST` 被拒绝忽略。
- [ ] **通道切换与私信收发**：设置 → 聊天通道切至「内置内核（兼容）」，重进私信列表加载会话 → 打开指定联系人 → 发送文本与快捷回复：确认发送成功后输入框清空、按钮即时解锁、气泡保留（不再等超时后被撤回）；断网发送时超时/报错能正确撤回乐观气泡并回填草稿。
- [ ] **二次进入与驻留**：从聊天页退回主屏再重新进入会话列表，确认命中缓存秒显且后台刷新正常。
- [ ] **退出登录与换号隔离**：退出登录后检查 `files/mozilla` 数据目录与进程内聊天缓存已清空，重新登录另一账号不会闪现上一账号会话。
- [ ] **日志隐私抽检**：操作私信与个人页后查看「设置 → 诊断日志」或 `adb logcat -s dywatch`，确认无联系人昵称、消息正文、`profile/self` 原文或完整带参 URL。
- [ ] **实验互动开关**：默认关闭「内核互动（实验）」时点赞/收藏不拉起 Gecko（无 `[kernel] 心跳` 日志）；手动开启后点赞/收藏优先走内核，未就绪时平滑回落 WebView。
