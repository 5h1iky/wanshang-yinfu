# 参与贡献（Contributing）

欢迎提交 Bug 反馈、兼容性测试报告与 Pull Request。在动手修改前，请先阅读以下工程约定。

## 1. 开发环境

- **JDK**：JDK 17 及以上（推荐使用 JDK 21）
- **Android SDK**：Compile SDK 36，Build Tools 36.0.0
- **Gradle**：使用仓库内置 `./gradlew`（Gradle 9.3.1 / AGP 8.7.0）

请勿修改仓库根目录的 `gradle.properties` 写入本机绝对路径；如需指定 JDK 路径，请配置在用户级 `~/.gradle/gradle.properties`（Windows：`%GRADLE_USER_HOME%\gradle.properties`）：

```properties
org.gradle.java.home=/path/to/jdk-21
```

## 2. 工程约束

1. **全架构与低版本兼容**：
   - `webview` 正式发布变体必须保持**纯 Java 零 `.so`**，32 位（`armeabi-v7a`）与 64 位设备通吃，兼容 `minSdk 21`（Android 5.0+）。
   - 严禁引入仅提供 `arm64-v8a` 的原生依赖。
2. **安全与隐私红线**：
   - 所有新增 WebView 必须使用 `WebViewBaseline.hardenSettings()`、`SecureWebViewClient` 与 `BridgeToken`。
   - 评论二级回复必须保持纯原生 HTTP 接口，禁止引入 WebView 兜底。
   - 严禁将 Cookie、令牌、配对 URL、带签名图床 URL、联系人昵称、私信/评论正文或完整个人资料写入日志。
   - 新增存储/图片保存功能须兼顾 Android 10+ `MediaStore` 分区存储与 Android 5–9 兼容，`WRITE_EXTERNAL_STORAGE` 须保留 `maxSdkVersion="28"`。
   - 不得擅自放宽 `allowBackup="false"` 或非回环明文 HTTP 限制。
3. **手表 UI 一致性**：
   - 遵循深色手表自绘风格（纯黑 AMOLED 底 + 色板资源），弹窗统一复用 `ui/DyDialog` 族，避免引入系统亮色默认弹窗。
4. **注释与文档规范**：
   - 注释只描述当前模块职责、协议约束与技术不变量；禁止写入个人开发日记、日期流水、临时审计编号或本机路径。
   - 提交前运行 `./gradlew :app:verifyCommentHygiene` 确保零违规。
5. **版本与发布**：
   - 普通 PR 请勿修改 `versionCode`、`versionName` 或 `announce.json`。

## 3. 提交前自检

```bash
./gradlew :app:verifyCommentHygiene --no-daemon
./gradlew :app:testWebviewDebugUnitTest :app:testKernelDebugUnitTest --no-daemon
./gradlew :app:lintWebviewDebug :app:lintKernelDebug --no-daemon
./gradlew :app:assembleWebviewRelease --no-daemon
```

## 4. 提交信息风格

推荐使用 Conventional Commits 格式：

- `feat(feed): ...`
- `fix(login): ...`
- `refactor(net): ...`
- `security(web): ...`
- `docs: ...`
- `chore(ci): ...`
