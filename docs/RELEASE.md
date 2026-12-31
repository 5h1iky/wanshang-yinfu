# 腕上音符（dywatch）标准发版流程

本文档沉淀腕上音符的完整发布 SOP，覆盖**前置准入、本地测试包与强制人工真机验收闸门、版本升级、自动化门禁、签名与完整性校验、Git/Worktree 同步、GitHub Release 发布与回滚预案**，确保每个正式版本都经过维护者本人实机通过、可追溯、可复验、零调试残留。

---

## 0. 发版前红线与准入条件

1. **强制「先测试、后发版」双阶段红线（不可跳过）**：
   - **测试交付阶段（仅本地）**：任何代码修复或新功能完成后，必须先在本地通过自动化门禁并打出**本地签名测试 APK**，交付维护者本人在真实设备上完成端到端实测（登录/二维码全屏/核心改动路径）。**此阶段严禁修改线上 `announce.json`、严禁打 Git 标签、严禁推送发版提交、严禁创建 GitHub Release！**
   - **正式发布阶段（仅授权后）**：只有在维护者完成实机测试并**明确、单独回复确认可以发版**（例如「测试通过，可以发版」）之后，才能执行版本递增、同步公告、提交打标推送、创建 GitHub Release 与刷新缓存。
   - 维护者下达「修复某某问题」「适当放宽规则」「提交某个文档」等指令，**绝不等同于授权发版**；AI 助手或脚本严禁擅自跳步发版。
2. **版本号与递增规则**：
   - `versionCode` 严格单调递增（每次发版 `+1`）。
   - `versionName` 采用 `X.Y.Z` 或热修 `X.Y.ZfixN`（自 `v0.9.5fix1` 起 `UpdateChecker.isNewer()` 按 `[major, minor, patch, fix]` 四元组比较，确保 `0.9.5 < 0.9.5fix1 < 0.9.5fix2 < 0.9.6`）。
3. **架构与安全底线**：
   - `webview` 正式发布包必须保持**纯 Java 零 `.so`**（32/64 位通吃，兼容 Android 5.0+）。
   - `kernel` 内核发布包（内置 GeckoView 100 `armeabi-v7a`）合并清单**不得包含** `KernelTestReceiver` 或 `com.dywatch.app.permission.KERNEL_TEST`，且对外发布时须明确标注「实验性」。
   - 严禁提交 `keystore.properties`、`keystore/`、`.cf-token.txt`、`cf-cred.json` 或任何真实 Cookie / 账号数据。
   - 所有对外 APK 必须使用固定官方证书签名，证书 SHA-256 指纹：
     ```text
     A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
     ```

---

## 1. 环境准备核对

- **构建工具链**：JDK 21（配置于用户级 `%GRADLE_USER_HOME%\gradle.properties` 的 `org.gradle.java.home`，不写入仓库根目录）、Android SDK 36、Build Tools 36.0.0。
- **签名配置**：主工程根目录 `D:\dev\dywatch\keystore.properties` 与 `keystore/` 已就位（已被 `.gitignore` 忽略）。
- **发布工具**：`gh` CLI 已登录 `5h1iky`（具备 `repo` 权限）；如需真机冒烟，确认 `adb devices` 已在线。

---

## 2. 阶段 A：本地测试包构建与强制人工真机验收闸门（发版前必经）

> **硬性阻断闸门**：未完成本节并获得维护者明确放行前，**禁止进入第 3 节及之后任何发版步骤**。

1. **运行本地自动化检查并打出签名测试包**：
   ```powershell
   .\gradlew.bat `
     :app:verifyCommentHygiene `
     :app:testWebviewDebugUnitTest `
     :app:testKernelDebugUnitTest `
     :app:lintWebviewDebug `
     :app:lintKernelDebug `
     :app:assembleWebviewRelease `
     :app:assembleKernelRelease `
     --console=plain
   ```
   > 必须给维护者提供**签名 Release APK**（而非 Debug 包），确保与线上版本同包名同签名、可直接覆盖安装实测。
2. **交付本地测试包路径并暂停等待**：
   - 将本地产物路径（`app\build\outputs\apk\webview\release\...` 与按需提供的 `kernel` 包）及本次改动清单交付给维护者；
   - **此时严禁推送版本标签、严禁创建 GitHub Release、严禁修改线上 `announce.json`**。
3. **维护者真机核心验收清单**：
   - 覆盖安装后主页版本号、启动、免责声明/公告与播放流畅无闪退；
   - 若涉及登录链路：实测打开扫码页 **二维码自动全屏放大**、扫码确认后 **自动验证并跳入主界面**、杀进程重开仍保持登录态；
   - 核验本次所有目标修复点或新功能均符合预期。
4. **明确放行指令**：
   - 若测试发现问题：回到开发修复并重新交付本地测试包，继续停留在阶段 A；
   - 若维护者明确回复「测试通过，可以发版」：进入第 3 节（阶段 B：正式发版）。

---

## 3. 阶段 B：递增版本与同步文档 / 公告（仅人工验收通过后执行）

1. **升级版本号**：编辑 `app/build.gradle`，递增 `versionCode` 并更新 `versionName`。
2. **更新变更日志**：在 `CHANGELOG.md` 顶部新增 `## [X.Y.Z] - YYYY-MM-DD` 章节（按 `Added` / `Security` / `Fixed` / `Changed` 分类）。
3. **同步技术文档**（按本次改动范围更新）：
   - `README.md`（功能特性、安装说明与变体说明）
   - `SECURITY.md`（安全基线与校验说明）
   - `docs/ARCHITECTURE.md`（架构分层与模块职责）
   - `docs/login-regression.md` / `docs/kernel-regression.md`（回归检查项）
   - `scripts/release-verify.ps1`（头部示例版本号）
4. **更新线上公告**：编辑 `announce.json`：
   - 更换唯一 `id`（推荐 `YYYY-MM-DD-NN` 格式，决定客户端未读弹窗判定）；
   - 控制 `text` 在 **300 字以内**（客户端超长自动截断）；
   - 将 `link` 指向新标签 `https://github.com/5h1iky/wanshang-yinfu/releases/tag/vX.Y.Z`。

---

## 4. 正式发版前复跑全量自动化门禁

在主仓库根目录 `D:\dev\dywatch` 执行一次性全量构建与检查：

```powershell
.\gradlew.bat `
  :app:verifyCommentHygiene `
  :app:testWebviewDebugUnitTest `
  :app:testKernelDebugUnitTest `
  :app:lintWebviewDebug `
  :app:lintKernelDebug `
  :app:assembleWebviewRelease `
  :app:assembleKernelRelease `
  --console=plain
```

**放行标准（全部必须为绿，缺一不可）**：
- `:app:verifyCommentHygiene`：**0 命中**（覆盖 `app/`、`lib/`、Gradle 与 CI 配置）。
- `:app:testWebviewDebugUnitTest` 与 `:app:testKernelDebugUnitTest`：**0 失败**（仅 2 个默认关闭的 `-Dnetwork.test=true` 联网用例可跳过）。
- `:app:lintWebviewDebug` 与 `:app:lintKernelDebug`：**0 errors**。
- `assembleWebviewRelease` / `assembleKernelRelease` 触发的 Gradle Fail-Closed 发布闸门确认合并清单与二进制 APK 均满足 **`debuggable=false`**。

---

## 5. 校验签名包完整性与清单卫生

### 5.1 校验 APK 零 `.so`、SHA-256 与签名证书指纹

```powershell
$ver = 'X.Y.Z'
$wvApk = "app\build\outputs\apk\webview\release\wanshang-yinfu-v$ver-webview-release.apk"
$knApk = "app\build\outputs\apk\kernel\release\wanshang-yinfu-v$ver-kernel-release.apk"

powershell -ExecutionPolicy Bypass -File scripts\release-verify.ps1 -ApkPath $wvApk
powershell -ExecutionPolicy Bypass -File scripts\release-verify.ps1 -ApkPath $knApk `
  -OutFile "app\build\outputs\apk\kernel\release\SHA256SUMS.txt"
```

### 5.2 核验 `kernel` 正式包清单零调试组件

```powershell
aapt2 dump xmltree $knApk --file AndroidManifest.xml | Select-String 'KernelTestReceiver|KERNEL_TEST'
# 必须无任何输出（命中数 = 0）
```

### 5.3 生成合并 `SHA256SUMS.txt`

当同时发布 `webview` 与 `kernel` 双变体时，将两者哈希合并到同一份标准 GNU `sha256sum` 格式文件（每行 `<小写SHA256>  <文件名>`，末尾附官方证书指纹注释），确保用户可直接执行 `sha256sum -c SHA256SUMS.txt` 验证：

```text
<webview_sha256>  wanshang-yinfu-vX.Y.Z-webview-release.apk
<kernel_sha256>  wanshang-yinfu-vX.Y.Z-kernel-release.apk

# Signing Certificate SHA-256
# A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
```

---

## 6. 最终发布包真机冒烟与覆盖升级复核

> 必须安装**最终签名的 Release APK** 实测，严禁用 Debug 包替代发版验收。

1. **基础功能冒烟**（低版本兼容机如 `NX541J` Android 5.1 / 目标手表 `OWW212` Android 11）：
   - `adb install -r <webview-release.apk>` 覆盖安装，核对主页显示新版本号 `vX.Y.Z`。
   - 核对免责声明 / 公告弹窗、推荐流选片加载、`FeedActivity` 视频播放与本地代理、登录方式浮窗、设置页打开及本次新增核心功能。
   - 检查 `adb logcat -d -s AndroidRuntime:E VideoCache:E dkplayer:E`，确认 `com.dywatch.app` **0 崩溃、0 代理异常**。
2. **双变体覆盖互通验证**（同步发布 `kernel` 实验版时必做）：
   - 同签名覆盖安装 `kernel-release.apk`，启动验证主页、登录浮窗、设置页 0 崩溃；
   - 再同签名覆盖装回 `webview-release.apk`，确认降级/切换覆盖流畅且不掉登录态。
3. **专项回归**（涉及对应模块时执行）：
   - 登录链路变更 → 按 `docs/login-regression.md` 逐项复核；
   - 内核/IM 变更 → 按 `docs/kernel-regression.md` 逐项复核。

---

## 7. Git 提交、打标、推送与 Worktree 同步

1. **核查工作区**：运行 `git status --short`，确认无未跟踪的敏感文件、临时日志或构建残留。
2. **提交与打标**：
   ```powershell
   git add -A
   git commit -m "release: vX.Y.Z（版本 N、核心变更与文档公告同步）"
   git tag -a vX.Y.Z -m "腕上音符 vX.Y.Z（versionCode N）"
   ```
   > 若本次包含大量代码改动，建议拆分为「功能/修复提交」与「发版/文档提交」两笔，保持提交历史清晰。
3. **推送远端**：
   ```powershell
   git push origin main vX.Y.Z
   ```
   > 若本地直连 `github.com:443` 受网络波动影响，可使用仓库内置 `node tools/git-api-push.js` 兜底。
4. **同步发布工作树**：
   ```powershell
   git -C D:\dev\dywatch-release checkout --detach vX.Y.Z
   ```

---

## 8. 创建 GitHub Release 与刷新公告缓存

### 方式 A：本地通过 `gh` CLI 直接发布（推荐，附带双变体签名包）

```powershell
gh release create vX.Y.Z `
  $wvApk `
  $knApk `
  SHA256SUMS.txt `
  --repo 5h1iky/wanshang-yinfu `
  --title "腕上音符 X.Y.Z" `
  --notes-file release_notes.md
```

**Release 说明必备要素**：
- 按用户可感知维度分组总结更新要点（无需堆砌内部类名）；
- 明确区分 `webview`（正式推荐，纯 Java 零 `.so`）与 `kernel`（**内置内核版 · 实验性**，`armeabi-v7a`）；
- 附上官方签名证书 SHA-256 指纹及「同签名覆盖安装保留登录」提示；
- 标注 `版本：X.Y.Z（versionCode N）`。

### 方式 B：GitHub Actions 半自动草稿发布（备选）

在 GitHub Actions 手动触发 `.github/workflows/release.yml` 并填写 `tag=vX.Y.Z`：工作流会自动检出对应标签、执行单测/Lint/构建、核验零 `.so` 与固定证书指纹并创建 **Draft Release**，人工复核后点击发布即可。

### 发布后即时复核

```powershell
gh release view vX.Y.Z --repo 5h1iky/wanshang-yinfu --json url,tagName,isDraft,assets
```

核对 GitHub API 返回的各资产 `digest` 与本地 `SHA256SUMS.txt` 完全一致。客户端公告默认优先直连 GitHub Contents API（实时生效）；如需立即刷新 jsDelivr CDN 镜像缓存，可访问：

```text
https://purge.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json
```

---

## 9. 伴随归档与异常回滚预案

1. **同步本地研发文档**：更新伴随工作区 `记忆文档.md`（当前基线表、版本号、最新提交与产物大小）和 `工作日志.md`（改动摘要、验证证据与 Release 地址）。
2. **线上阻塞故障应急**：
   - **切勿直接静默替换旧标签下的 APK**（已装老版本用户无法感知更新且会导致校验哈希漂移）；
   - 第一时间通过 `announce.json` 下发 `level: "warn"` 临时提示，必要时将故障 Release 暂标为 Prerelease；
   - 在 `main` 上修复并递增 `versionCode + 1`，按本 SOP 发布热修版本 `vX.Y.Zfix(N+1)`。
