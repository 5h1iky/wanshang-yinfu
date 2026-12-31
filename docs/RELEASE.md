# 腕上音符（dywatch）标准发版流程

本文档为腕上音符的正式发布 SOP，覆盖**发版前红线、本地测试包与强制人工真机验收、版本号与文档同步、软件内公告与 Release 文案格式规范、全量自动化门禁、签名校验、Git/Worktree 同步、GitHub Release 发布与 CDN 刷新、以及线上回滚预案**。

---

## 0. 发版前红线与准入条件

1. **强制「先测试、后发版」双阶段红线（不可跳过）**：
   - **阶段 A（仅本地测试交付）**：任何功能或修复完成后，先通过本地自动化门禁并打出**签名 Release APK**，交给维护者在真机上完成端到端实测。**此阶段严禁修改线上 `announce.json`、`version.json`，严禁打 Git 标签，严禁推送发版提交，严禁创建 GitHub Release。**
   - **阶段 B（仅维护者明确授权后执行）**：只有在维护者明确回复允许发版（如「测试通过，可以发版」或直接明确下达发版指令）后，才允许执行版本递增、同步清单与文档、提交打标推送、创建 Release 与刷新缓存。
   - 普通指令（「修复某某问题」「提交到仓库」「更新文档」）**不等同于授权发版**。
2. **版本号与递增规则**：
   - `versionCode` 严格单调递增（每次发版 `+1`）。
   - `versionName` 采用 `X.Y.Z`（常规版本）或 `X.Y.ZfixN`（热修版本），`UpdateChecker.isNewer()` 按 `[major, minor, patch, fix]` 四元组比较，保证 `0.9.6 < 0.9.6fix1 < 0.9.6fix2 < 0.9.7`。
3. **架构、安全与签名底线**：
   - `webview` 正式包必须保持**纯 Java 零 `.so`**（兼容 Android 5.0+，32/64 位通吃）。
   - `kernel` 实验版（内置 GeckoView 100 `armeabi-v7a`）合并清单**不得包含** `KernelTestReceiver` 或 `com.dywatch.app.permission.KERNEL_TEST`，对外发布须明确标注「实验性」。
   - 严禁提交 `keystore.properties`、`keystore/`、`.cf-token.txt`、`cf-cred.json` 或任何真实 Cookie / 账号数据。
   - 所有对外 APK 必须使用固定官方证书签名，证书 SHA-256 指纹：
     ```text
     A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
     ```

---

## 1. 环境与工具链核对

- **构建工具链**：JDK 21（配置在用户级 `%GRADLE_USER_HOME%\gradle.properties` 的 `org.gradle.java.home`，不写入仓库根目录）、Android SDK 36、Build Tools 36.0.0。
- **签名配置**：主仓库根目录 `D:\dev\dywatch\keystore.properties` 与 `keystore/` 就位（已被 `.gitignore` 忽略）。
- **真机 `adb` 路径**：若系统全局 `PATH` 未配置 `adb`，从仓库 `local.properties` 的 `sdk.dir` 读取并拼接 `platform-tools\adb.exe`（如 `E:\sdk\platform-tools\adb.exe`），不要误判为无连接设备。
- **发布工具**：`gh` CLI 已登录 `5h1iky`（具备 `repo` 权限）。

---

## 2. 阶段 A：本地测试包构建与强制真机验收

1. **运行本地自动化门禁并打出签名测试包**：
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
   > 真机测试必须使用**签名 Release APK**（严禁用 Debug 包代替），确保与线上版本同包名同签名、可直接覆盖保留登录态。
2. **真机冒烟与核心路径验收**（优先覆盖低版本机如 `NX541J` Android 5.1 及目标手表）：
   - `adb install -r <webview-release.apk>` 覆盖安装，核对主页版本号与登录态保留；
   - 核对首启免责声明 / 公告弹窗、检查更新与下载链路、刷视频选片与全屏播放（含本地代理）、登录方式浮窗与手机同步扫码、私信与评论、设置页与关于页；
   - 检查 `adb logcat -d -s AndroidRuntime:E VideoCache:E dkplayer:E`，确认 `com.dywatch.app` 0 崩溃、0 代理异常；
   - 若同步发布 `kernel` 版，执行 `webview -> kernel -> webview` 同签名覆盖互通验证；
   - 涉及登录或内核/IM 改动时，按 `docs/login-regression.md` / `docs/kernel-regression.md` 逐项复核。
3. **获得维护者明确放行后**，进入第 3 节正式发版。

---

## 3. 阶段 B：版本升级与全量文档清单同步

每次正式发版必须逐项核对并同步以下文件（切勿漏改）：

| 序号 | 文件 | 必改内容 |
| :---: | :--- | :--- |
| 1 | `app/build.gradle` | 递增 `versionCode`（+1）并更新 `versionName` 为 `X.Y.Z` 或 `X.Y.ZfixN`。 |
| 2 | `CHANGELOG.md` | 顶部新增 `## [X.Y.Z] - YYYY-MM-DD` 章节，按 `Added` / `Fixed` / `Changed` / `Security` 分类记录（不含 Emoji）。 |
| 3 | `announce.json` | 更换唯一 `id`（格式 `YYYY-MM-DD-NN`）、按第 4.2 节规范编写 `title` / `text`、`link` 指向新标签 `https://github.com/5h1iky/wanshang-yinfu/releases/tag/vX.Y.Z`、`level` 按需选 `info` / `warn` / `danger`。 |
| 4 | `version.json` | 打包并校验完成后同步写入新版本的 `version`、`tag`、`htmlUrl`、`sumsUrl`、简明 `notes`，以及 `webview` / `kernel` 两个变体真实的 `name`、`url`、`size`（精确字节数）与小写 64 位 `sha256`（供国内 jsDelivr 检查更新直读）。 |
| 5 | `scripts/release-verify.ps1` | 更新头部 Usage 示例中的版本号。 |
| 6 | `README.md` | 若有新增核心特性、交互变化、安装包体积显著变化或支持范围变更，同步更新功能特性与安装说明章节。 |
| 7 | `docs/ARCHITECTURE.md` | 若有新增模块、通道变化、缓存/更新/同步架构改动，同步更新对应分层说明。 |
| 8 | `SECURITY.md` | 若有白名单、校验策略或隐私边界变化，同步更新。 |
| 9 | `docs/login-regression.md` / `docs/kernel-regression.md` | 若涉及登录、局域网同步、私信或内核改动，同步补充回归检查项。 |

---

## 4. 公告与 Release 文案规范（强制执行）

### 4.1 全局红线（软件内公告 + GitHub Release + 更新日志通用）

- **严禁使用任何 Emoji**：标题、小节标题、条目符号、正文与结尾一律禁止出现任何 Emoji 图标（仅使用纯中文、数字、标准标点与常规 Markdown 语法）。
- **面向用户表达**：禁止在公告与 Release 正文中堆砌内部类名、方法名、代码行号或冗长实现细节。

### 4.2 软件内公告（`announce.json`）写作规范

软件内公告弹窗空间有限（手表小屏展示且客户端超过 **300 字** 会自动截断），必须严格遵守以下口径：

1. **只写用户感知明显的新功能与核心修复**，尽量精简，正文总长度务必控制在 **260 字以内**（硬上限 300 字）。
2. **固定概括话术**：
   - 各类崩溃 / 空指针 / 闪退修复：统一写为 **「修复某些场景偶发闪退情况」**（不展开具体触发细节）；
   - 性能调优、内存/泄漏优化或安全加固：统一写为 **「优化了软件性能与安全」**（或「优化了软件性能安全」）；
   - 文案调整、小按钮/小布局微调、边缘细节打磨：统一写为 **「优化了使用体验」**。
3. **标准 JSON 模板**：
   ```json
   {
     "enabled": true,
     "id": "YYYY-MM-DD-01",
     "level": "info",
     "title": "X.Y.Z 已发布",
     "text": "- 新增/修复：<用户感知明显的 1-3 项核心变化>\n- 修复某些场景偶发闪退情况\n- 优化了软件性能与安全，优化了使用体验",
     "link": "https://github.com/5h1iky/wanshang-yinfu/releases/tag/vX.Y.Z",
     "showUntil": 0
   }
   ```
   > 若需要额外提醒（如防下载站、重要停服或兼容提示），可将 `level` 设为 `"warn"` 并将提醒放在条目最前面。

### 4.3 GitHub Release 说明写作规范

1. **内容范围**：可以把本次版本的全部用户可见更改都写上，按模块简明分组即可，**不用写得过于冗长详细，简略清晰即可**。
2. **严禁使用 Emoji**：分组标题、表格、提示块均不带任何 Emoji。
3. **必备结尾结构**（每次发版统一沿用）：
   - 安装包选择表（`webview` 正式推荐版、`kernel` 内置内核实验版、`SHA256SUMS.txt`，标注实际包体大小）；
   - 同签名覆盖安装保留登录态提示；
   - 官方签名证书 SHA-256 指纹代码块；
   - 末尾版本标识行：`版本：X.Y.Z（versionCode N）`。
4. **标准 Release 说明模板（纯 Markdown，零 Emoji）**：
   ```markdown
   ## 本次更新内容

   ### 模块一（如：登录与同步）
   - 简述改动点 1
   - 简述改动点 2

   ### 模块二（如：播放与交互）
   - 简述改动点 1
   - 修复某些场景偶发闪退情况，优化了软件性能与安全

   ---

   ## 安装包选择

   | 文件 | 说明 | 推荐人群 |
   |---|---|---|
   | `wanshang-yinfu-vX.Y.Z-webview-release.apk` | **正式推荐版**（约 X.X MB），纯 Java 零 `.so`，兼容 Android 5.0+ 全架构（32/64 位通吃） | **绝大多数手表与手机用户首选** |
   | `wanshang-yinfu-vX.Y.Z-kernel-release.apk` | **内置内核版（实验性）**（约 XX.X MB），内置 GeckoView 100（`armeabi-v7a`） | 仅建议系统 WebView 过旧导致网页通道异常的设备尝鲜 |
   | `SHA256SUMS.txt` | 双变体 APK 文件 SHA-256 与官方证书指纹清单 | 用于下载后校验完整性 |

   > 升级提示：所有历史与当前官方版本（含 `webview` 正式版与 `kernel` 实验版）均使用同一包名与同一官方签名证书，直接覆盖安装即可自动保留登录态。

   ### 官方签名证书 SHA-256 指纹

   ```text
   A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
   ```

   版本：`X.Y.Z`（`versionCode N`）
   ```

---

## 5. 全量自动化门禁与签名产物校验

### 5.1 复跑全量门禁与双变体构建

在主仓库根目录 `D:\dev\dywatch` 执行：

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

**放行标准（全部为绿，缺一不可）**：
- `:app:verifyCommentHygiene`：0 命中；
- `:app:testWebviewDebugUnitTest` 与 `:app:testKernelDebugUnitTest`：0 失败；
- `:app:lintWebviewDebug` 与 `:app:lintKernelDebug`：0 errors；
- Gradle Fail-Closed 发布闸门确认合并清单与二进制 APK 均满足 `debuggable=false`。

### 5.2 校验零 `.so`、证书指纹、清单卫生并生成合并 `SHA256SUMS.txt`

```powershell
$ver = 'X.Y.Z'
$wvApk = "app\build\outputs\apk\webview\release\wanshang-yinfu-v$ver-webview-release.apk"
$knApk = "app\build\outputs\apk\kernel\release\wanshang-yinfu-v$ver-kernel-release.apk"

powershell -ExecutionPolicy Bypass -File scripts\release-verify.ps1 -ApkPath $wvApk
powershell -ExecutionPolicy Bypass -File scripts\release-verify.ps1 -ApkPath $knApk `
  -OutFile "app\build\outputs\apk\kernel\release\SHA256SUMS.txt"

# 核验 kernel 正式包清单零调试组件（命中数必须为 0）
aapt2 dump xmltree $knApk --file AndroidManifest.xml | Select-String 'KernelTestReceiver|KERNEL_TEST'
```

合并双变体哈希至标准 GNU `sha256sum` 格式（每行 `<小写SHA256>  <文件名>`，末尾附证书指纹注释），并将精确字节大小与 SHA-256 回填到仓库根目录的 `version.json` 中：

```text
<webview_sha256>  wanshang-yinfu-vX.Y.Z-webview-release.apk
<kernel_sha256>  wanshang-yinfu-vX.Y.Z-kernel-release.apk

# Signing Certificate SHA-256
# A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
```

---

## 6. Git 提交、打标、推送与 Worktree 同步

1. 运行 `git status --short`，确认无未跟踪的敏感文件、临时日志或构建残留。
2. 建议拆分为「代码/修复提交」与「发版/文档/清单提交」两笔提交，再打附注标签并推送：
   ```powershell
   git add -A
   git commit -m "release: vX.Y.Z（版本 N、双变体发布与文档公告清单同步）"
   git tag -a vX.Y.Z -m "腕上音符 vX.Y.Z（versionCode N）"
   git push origin main vX.Y.Z
   ```
3. 同步发布工作树：
   ```powershell
   git -C D:\dev\dywatch-release checkout --detach vX.Y.Z
   ```

---

## 7. 创建 GitHub Release、核验资产与刷新 CDN

### 7.1 创建 Release（`gh` CLI）

```powershell
gh release create vX.Y.Z `
  $wvApk `
  $knApk `
  SHA256SUMS.txt `
  --repo 5h1iky/wanshang-yinfu `
  --title "腕上音符 X.Y.Z" `
  --notes-file release_notes.md
```

### 7.2 发布后即时复核与 CDN 刷新

```powershell
# 核对各资产 digest 与本地 SHA256SUMS.txt 完全一致，且 isDraft=false
gh release view vX.Y.Z --repo 5h1iky/wanshang-yinfu --json url,tagName,isDraft,assets

# 立即刷新 jsDelivr 缓存（公告与版本清单两个文件均需刷新）
Invoke-RestMethod 'https://purge.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json'
Invoke-RestMethod 'https://purge.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/version.json'
```

---

## 8. 线上阻塞故障应急回滚预案

- **切勿直接静默替换旧标签下的 APK**（已装老版本用户无法感知更新且会导致校验哈希漂移）。
- 第一时间通过 `announce.json` 下发 `level: "warn"` 或 `"danger"` 提示并刷新 jsDelivr 缓存，必要时将故障 Release 暂标为 Prerelease。
- 在 `main` 上修复并递增 `versionCode + 1`，按本流程发布热修版本 `vX.Y.Zfix(N+1)`。
