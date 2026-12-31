# 登录流程回归验证清单

应用主线通过 `LoginMethodDialog` 提供三种登录入口（网页扫码登录、粘贴 Cookie 登录与局域网扫码配对登录）；其中网页扫码经 `LoginActivity` 内 `profile/self` + `LoginVerifyGate` 校验，粘贴 Cookie 与局域网配对共用 `CookieLoginDialog.verifyCookieOnline` 完成在线 `profile/self` 校验：

## 回归检查项

1. **登录方式选择浮窗**：
   - 点击主屏「登录」弹出方式选择浮窗，三种入口均正常展示、可取消且深色样式一致。
2. **冷启动网页扫码登录（`LoginActivity`）**：
   - 打开登录页完成主站预热并展示居中放大的二维码，扫码确认后通过 `profile/self` 校验拿到有效 `uid` 才落盘登录态并进入推荐流。
3. **导航白名单与桥令牌**：
   - `LoginActivity` 主框架导航受 `WebOriginPolicy` 保护（覆盖 API 21-23 与 API 24+ 双重载），`FitBridge` 回调均校验随机令牌。
4. **粘贴 Cookie 登录（`CookieLoginDialog`）**：
   - 粘贴无效/过期 Cookie 提示错误且不覆盖原会话；粘贴有效 Cookie 校验通过后落盘并更新登录态。
5. **局域网扫码配对登录（`LanCookieLoginDialog` / `LanCookieServer`）**：
   - 配对页二维码正常渲染并保持常亮与 180 秒倒计时；无令牌请求以及 `POST /submit` 仅带 query 参数未带 `X-Pair-Token` 请求头均返回 `403`；提交成功后服务自动关闭；提前关闭弹窗立即停服断链，日志不泄露配对 URL 与 Cookie。
6. **前后台切换与轮询控制**：
   - 登录页切后台（`onPause`）后停止 Cookie 轮询，晚到校验回调不会重新排队轮询；回前台（`onResume`）后恢复检测。
7. **断网与恢复提示**：
   - 校验阶段断网显示明确网络提示并自动重试，不与账号未确认状态混淆。
8. **覆盖安装与退出登录**：
   - 同签名覆盖安装保留登录态；退出登录后彻底清除会话与 IM 凭证，重进私信页不再保留旧账号信息。
9. **会话失效回写主页状态**：
   - 会话过期后在「我的」、原生私信或 WebView 鉴权收到明确失效响应时，返回主屏状态栏自动切换为「会话待验证 · 点此重新扫码」且按钮右侧显示「需重登」；普通网络超时不误判为掉登。
10. **内核版（`kernel`）内置 GeckoView 网页登录**：
   - `kernel` 变体进入 `LoginActivity` 后优先挂载 `KernelLoginHost`（GeckoView），手表端自动放大居中二维码、手机大屏模式支持直接输入登录，提取含 `httpOnly` 的完整 Cookie 并通过 `profile/self` 校验后自动复用到私信会话；进程异常时自动回落系统 WebView。
