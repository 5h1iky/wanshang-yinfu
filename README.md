<div align="center">

# 腕上音符

**专为安卓手表打造的轻量抖音客户端** —— 刷视频、看直播、回私信，抬腕即达。

[![Release](https://img.shields.io/github/v/release/5h1iky/wanshang-yinfu?label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC)](https://github.com/5h1iky/wanshang-yinfu/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/5h1iky/wanshang-yinfu/build.yml?branch=main&label=CI)](https://github.com/5h1iky/wanshang-yinfu/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/%E5%8D%8F%E8%AE%AE-GPL--3.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/%E5%B9%B3%E5%8F%B0-Android%205.0%2B-green.svg)](#安装与校验)
[![Stars](https://img.shields.io/github/stars/5h1iky/wanshang-yinfu?style=social)](https://github.com/5h1iky/wanshang-yinfu/stargazers)

*纯手动交互 · 免费无广告 · 纯 Java 零 `.so`（32/64 位通吃） · 登录态仅存本机*

</div>

---

## 界面预览

> 手表界面截图（372×430 视图；会话昵称已脱敏）。

| 主屏 | 刷视频 | 全屏播放 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/01-main.png" width="200" alt="主屏"> | <img src="docs/screenshots/02-feed.png" width="200" alt="刷视频"> | <img src="docs/screenshots/03-fullscreen.png" width="200" alt="全屏播放"> |

| 私信会话 | 聊天与快捷回复 | 设置与显示微调 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/04-chat-list.png" width="200" alt="会话列表"> | <img src="docs/screenshots/05-chat.png" width="200" alt="聊天页与快捷回复"> | <img src="docs/screenshots/06-margin-panel.png" width="200" alt="设置与显示调节面板"> |

---

## 核心特性

- **多种登录方式（含手机一键同步手表）**：
  - **手机同步登录手表**：在手机和手表均安装「腕上音符」，手机端大屏直接网页登录抖音（支持验证码/密码/扫码，无强制放大遮罩），再通过同一 Wi-Fi/热点下的**扫码一键同步**（纯 Java 零 `.so` 相机扫码）或**自动发现 + 6 位配对码**直传会话与聊天凭证至手表；
  - **手表直接登录**：支持网页扫码登录（预热遮罩防误触 + 自动全屏放大二维码 + 自由拖动缩放验证页）与本机粘贴 Cookie 登录；服务端明确返回会话失效时自动将主页切换为「需重登」。
- **视频、图文与推荐流**：封面＋标题＋时长角标选片浏览，顶栏支持下拉切换「推荐 / 关注动态 / 8 大垂类频道」；原生支持**图文作品**（左右横滑/轻点翻图、自动临时停用全局右滑返回、原图保存）；全屏上下滑续拉、本地代理预加载与断流直连降级、多档画质偏好（540p / 720p / 1080p）。
- **播放、合集与互动体验**：全套自绘深色毛玻璃播放控件、右侧收纳式「…」2×3 更多面板（点赞/收藏/保存视频到相册/查看合集/复制链接/作者主页）、**视频合集选集续播**、底部极细播放进度条、双击左右半屏 ±10s、全屏横竖屏旋转、双指缩放（1x–5x）与单指拖动画面、一键/双击复位。
- **应用内下载与安装更新**：内置更新页支持多源自动兜底检查更新（兼容国内直连网络），自动按当前变体（`webview` / `kernel`）匹配官方 Release 安装包，下载期间防熄屏并支持 HTTP Range 断点续传，静默校验 SHA-256 完整性后直接拉起安装（兼容 Android 5.0–16）。
- **评论与回复体验**：纯原生 HTTP 加载评论与二级回复分页（不依赖低版本 WebView），支持用户头像、评论图片/表情贴纸圆角卡片、多图横滑大图预览、一键保存原图到相册（`Pictures/DyWatch`，兼容 Android 5.0–16）、长按复制（含按范围选字）与可滚动顶部原评论。
- **原生私信通道**：支持原生直连拉取会话与收发文本消息（两阶段极速提取发送凭证，更快更省内存）；支持展示直链图片、大表情/贴纸与分享视频卡片（点开直跳播放，加密图片提供明确占位提示）；保留网页备用通道一键切换，内置 4 槽位可自定义快捷回复。
- **搜索、直播与社区**：视频 / 用户 / 直播三栏搜索、抖音热搜榜（视频搜索专属）与本地历史；HLS/FLV 直播播放（毛玻璃控制层与清晰度切换）；关注列表、收藏夹目录与全部收藏、作者主页合集入口、互动通知、复制链接分享。
- **深度手表适配**：全站深色自绘界面（兼容 Android 5.0+ 与 32 位低内存手表）、精简顶栏与随滚动自动收起二级栏、全屏 2×3 快捷切换网格面板、页面转场与按压微交互动画（支持设置中一键关闭）、二级页右滑返回、界面缩放/字号/圆屏边距步进微调（长按主屏标题 2.5 秒可一键复位）、表冠滚动、手机端多尺寸手表预览框（320×380 / 372×430 / 410×502 / 圆 466）。

---

## 安装与校验

1. 前往 [**GitHub Releases**](https://github.com/5h1iky/wanshang-yinfu/releases) 按设备选择下载：
   - **`wanshang-yinfu-vX.Y.Z-webview-release.apk`（正式推荐）**：约 7 MB，纯 Java 零 `.so`，使用系统 WebView，兼容 Android 5.0+ 全架构（32/64 位通吃）。
   - **`wanshang-yinfu-vX.Y.Z-kernel-release.apk`（内核版 · 实验性）**：约 59 MB，内置 GeckoView 100（`armeabi-v7a`），登录页与网页通道均接入内置内核，仅面向系统 WebView 过旧导致无法登录或网页通道异常的设备尝鲜；自 `v0.9.5fix1` 起对外同步提供实验性发布包。
2. 将 APK 传输至手表或手机侧载安装；两个变体同包名、同签名，可直接互相覆盖升级并自动保留登录态。
3. 首次启动阅读免责声明并选择登录方式（网页扫码 / 手机同步登录 / 粘贴 Cookie）即可使用。

> **APK 完整性与签名校验**：官方发布包（含正式 `webview` 版与实验性 `kernel` 版）均使用固定证书签名（可直接用 `apksigner` 核验下方 SHA-256 指纹）；Release 同步附带 `SHA256SUMS.txt`（校验命令详见 [SECURITY.md](SECURITY.md)）：
>
> ```text
> A0:8F:4E:77:D4:39:57:0B:67:13:E4:94:37:11:33:9F:CE:83:05:D4:55:41:C0:D1:F1:8C:0C:2D:62:C9:68:7F
> ```

---

## 从源码构建

**环境要求**：JDK 17+（推荐 JDK 21）与 Android SDK 36。

```bash
git clone https://github.com/5h1iky/wanshang-yinfu.git
cd wanshang-yinfu

./gradlew :app:assembleWebviewRelease          # 构建正式发布变体（无 keystore.properties 时生成未签名包）
./gradlew :app:assembleKernelRelease           # 构建内置 GeckoView 内核版（实验性，armeabi-v7a）
./gradlew :app:assembleWebviewDevdiag          # 构建本地真机诊断变体（禁止对外发布）
./gradlew :app:testWebviewDebugUnitTest :app:testKernelDebugUnitTest  # 双变体单元测试
./gradlew :app:lintWebviewDebug :app:lintKernelDebug                  # 双变体 Android Lint 检查
./gradlew :app:verifyCommentHygiene            # 源码注释规范检查
```

如需本地签名发布包，在仓库根目录创建 `keystore.properties`（已被 `.gitignore` 排除，切勿提交）并可配合 `scripts/release-verify.ps1` 生成校验清单：

```properties
storeFile=keystore/release.jks
storePassword=***
keyAlias=***
keyPassword=***
```

---

## 隐私与声明

- **本地优先、零数据收集**：扫码会话与本地偏好仅存于当前设备（已禁用云备份与换机直传）；无广告、无统计打点、无崩溃上报。应用仅直连抖音域以及公开的 GitHub/公告只读接口，出站请求经 `CookieHostGuard` 与 `WebOriginPolicy` 严格限制域名。
- **第三方开源声明**：本项目为个人开源兴趣项目，与抖音及字节跳动无任何官方关联，部分功能依赖网页端接口行为，如遇上游改版可能导致阶段性异常；请自行评估账号使用风险，详见应用内免责声明。

---

## 文档导航

- 架构设计：[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- 发版流程：[docs/RELEASE.md](docs/RELEASE.md)
- 更新日志：[CHANGELOG.md](CHANGELOG.md)
- 安全与校验：[SECURITY.md](SECURITY.md)
- 参与贡献：[CONTRIBUTING.md](CONTRIBUTING.md)
- 第三方许可：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

---

## 致谢与协议

本项目在手表交互、视频播放与协议适配上受益于 [BiliClient](https://github.com/huanli233/BiliClient)、[DKVideoPlayer](https://github.com/Doikki/DKVideoPlayer)、[VerticalViewPager](https://github.com/castorflex/VerticalViewPager)、[douyin_sign](https://github.com/ylcangel/douyin_sign) 以及 Rhino / OkHttp / Gson / Glide / ZXing / AndroidX 等开源项目，完整组件清单与许可信息见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

本项目遵循 [**GNU General Public License v3.0**](LICENSE) 开源。联系作者：GitHub [@5h1iky](https://github.com/5h1iky) · [个人主页](https://5h1iky.github.io/portfolio/)。
