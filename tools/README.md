# tools/ — 维护与设备验收辅助脚本

本目录仅保留可复用的手表验收、公告运维与发布辅助脚本，不参与 APK 编译与 CI 流水线。

## 环境依赖

- **Node.js ≥ 18**：仅使用内置模块，无需安装额外依赖。
- **Windows PowerShell**：用于 ADB UI 树检查与计时验收脚本。
- **环境变量**（均支持默认回退）：
  - `ADB`：`adb` 可执行文件路径
  - `WATCH_SERIAL`：目标测试设备序列号（默认自动选择第一台在线设备）
  - `CF_TOKEN_FILE` / `CF_CRED_FILE`：Cloudflare 凭据路径（须保存在仓库外，切勿入库）

## 脚本清单

| 脚本 | 用途 |
|---|---|
| `adb-retry.js` | 带自动重连重试的 ADB 封装 |
| `watch-ui.ps1` | 统计应用可见窗口数量、输出 UI 节点文本与坐标，支持点击后采集 |
| `watch-chat-timing.ps1` | 测量聊天链路各阶段加载耗时 |
| `pinch.sh` | 设备端双指手势测试脚本 |
| `announce-eps-test.js` | 检查全部公告候选端点的连通性与响应状态 |
| `cf-cred.js` / `cf-api.js` / `cf-kv.js` / `cf-deploy-worker.js` | Cloudflare Worker 与公告 KV 运维工具 |
| `ci-watch.js` | 轮询 GitHub Actions 工作流执行状态 |
| `git-api-push.js` / `git-api-syncback.js` | 基于 GitHub Git Data API 的备用同步工具 |

> **安全边界**：本目录严禁提交任何凭据、会话 Cookie、抓包文件或第三方源码镜像；本地临时排查脚本已被 `.gitignore` 自动忽略。
