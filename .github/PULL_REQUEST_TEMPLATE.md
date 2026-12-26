## 变更说明
- 简述本次 PR 解决的问题或新增的能力。

## 自检清单
- [ ] 已运行 `./gradlew :app:verifyCommentHygiene` 且通过
- [ ] 已运行 `./gradlew :app:testWebviewDebugUnitTest :app:testKernelDebugUnitTest` 且全绿
- [ ] 已运行 `./gradlew :app:lintWebviewDebug :app:lintKernelDebug` 且 0 errors
- [ ] 已验证 `webview` 变体保持纯 Java 零 `.so`，兼容 Android 5.0+（`minSdk 21`）
- [ ] 未泄露 Cookie、令牌、昵称或私信/评论正文到日志
- [ ] 未擅自修改 `versionCode` / `versionName` / `announce.json`

## 验证证据
简述单元测试、Lint 或真机验证结果。
