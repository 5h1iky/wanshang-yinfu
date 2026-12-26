# 安全策略与校验指南（Security Policy）

## 1. 官方发布包校验

腕上音符（`com.dywatch.app`）的所有官方 Release APK 均使用同一把发布证书签名，并建议结合每次 Release 附带的 `SHA256SUMS.txt` 进行完整性与签名双重核验。

### 官方签名证书指纹

- **Certificate DN**: `CN=dywatch, OU=dev, O=dywatch, L=unknown, ST=unknown, C=CN`
- **SHA-256**:
  ```text
  A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
  ```

### 验证命令

```bash
# 1. 核验 APK 文件 SHA-256（对照 Release 中的 SHA256SUMS.txt）
sha256sum -c SHA256SUMS.txt

# 2. 核验 APK 签名证书 SHA-256 指纹
apksigner verify --print-certs wanshang-yinfu-vX.Y.Z-webview-release.apk
```

---

## 2. 安全与隐私基线

- **会话仅存本机**：登录会话（Cookie / IM 发送凭证）只保存在本机应用私有目录；清单强制 `android:allowBackup="false"`，并通过 `res/xml/data_extraction_rules.xml` 全量排除云备份与换机直传。
- **最小暴露面**：全应用仅 `MainActivity` 为 `exported="true"`；所有 Release 构建由 Gradle 发布闸门校验合并清单不包含 `android:debuggable="true"`。
- **出站域名守卫**：OkHttp 网络层通过 `CookieHostGuard` 逐跳校验重定向主机，非受信任第一方域名自动剥离 `Cookie` 头。
- **WebView 统一安全基线（`com.dywatch.app.web`）**：
  - 全站 WebView 统一关闭 `allowFileAccess`、`allowContentAccess`、跨源文件访问、地理定位与混合内容（`MIXED_CONTENT_NEVER_ALLOW`）。
  - 主框架导航在 API 21+ 与 API 24+ 双重载下均受 `WebOriginPolicy` 白名单约束，仅放行受信任 HTTPS 第一方域名。
  - 所有 `@JavascriptInterface` 桥回调均要求携带每次注入生成的 128-bit `SecureRandom` 令牌并以常量时间比对，防止第三方 iframe 伪造回调。
- **日志脱敏**：应用日志与 `logcat` 采用白名单摘要机制，严禁写入 Cookie 值、账号昵称/uid、私信正文、评论正文或敏感查询参数。
- **明文传输限制**：`res/xml/network_security_config.xml` 仅对本地回环地址（`127.0.0.1` / `localhost`）放行明文 HTTP 以供视频缓存代理使用，外部请求一律强制 HTTPS。
- **退出登录彻底清理**：退出登录时同步清除 `SharedPreferences`、WebView Cookie / WebStorage、IM 签名凭证、进程内聊天静态缓存、单例 WebView 及 `kernel` 变体会话数据目录。

---

## 3. 报告安全问题

如发现安全漏洞、凭据泄露或权限边界问题，请**不要**在公开 Issue 中直接贴出可利用细节或个人会话数据，可通过以下方式私下联系维护者：

- GitHub Security Advisory（仓库 `Security → Advisories → Report a vulnerability`）
- 或联系作者 GitHub [@5h1iky](https://github.com/5h1iky)

核实后将优先修复并在发布说明中致谢。
