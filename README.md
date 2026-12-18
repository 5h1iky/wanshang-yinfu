<div align="center">

# 腕上音符

**安卓手表上的轻量抖音客户端** —— 刷视频、回私信，抬腕即达。

[![Release](https://img.shields.io/github/v/release/5h1iky/wanshang-yinfu?label=%E7%89%88%E6%9C%AC)](https://github.com/5h1iky/wanshang-yinfu/releases)
[![Build](https://github.com/5h1iky/wanshang-yinfu/actions/workflows/build.yml/badge.svg)](https://github.com/5h1iky/wanshang-yinfu/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/%E5%8D%8F%E8%AE%AE-GPL--3.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/%E5%B9%B3%E5%8F%B0-Android%205.0%2B-green.svg)](#安装)
[![Stars](https://img.shields.io/github/stars/5h1iky/wanshang-yinfu?style=social)](https://github.com/5h1iky/wanshang-yinfu/stargazers)

*纯手动操作 · 免费无广告 · 登录态只存本机*

</div>

---

## 界面

> 手表实机截图（OPPO Watch 3，372×430）；会话昵称已打码。

| 主屏 | 刷视频 | 全屏播放 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/01-main.png" width="200" alt="主屏"> | <img src="docs/screenshots/02-feed.png" width="200" alt="刷视频"> | <img src="docs/screenshots/03-fullscreen.png" width="200" alt="全屏播放"> |

| 私信会话 | 聊天与快捷回复 | 设置与边距调节 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/04-chat-list.png" width="200" alt="会话列表"> | <img src="docs/screenshots/05-chat.png" width="200" alt="聊天页与快捷回复"> | <img src="docs/screenshots/06-margin-panel.png" width="200" alt="边距调节面板"> |

---

## 这是什么 / 不是什么

| 是 | 不是 |
|---|---|
| 一个跑在**安卓手表**上的第三方抖音网页版客户端 | 官方应用，或与抖音官方有任何合作 |
| 给**自己和朋友**用的兴趣项目 | 商业产品；无广告、无收费、无统计 SDK |
| 学习目的的开源代码（GPL-3.0） | 破解工具或自动化脚本（无任何自动化骚扰能力） |

**风险自负**：使用本应用产生的一切后果（账号限制等）由使用者自行承担，详见应用内首启的免责声明。

### 已知局限与失效风险（请先读完再决定要不要用）

| 项 | 说明 |
|---|---|
| **开发方式** | 本项目由**非专业开发者借助 AI 辅助**完成。功能可用、持续维护，但**不等于**专业团队的工程保障 |
| **依赖非公开接口** | 应用依赖抖音的网页/接口行为。**抖音一改版，相关功能可能直接失效** |
| **不保证及时修复** | 接口或页面结构变更后，**不承诺**在多久内修好——快的当天，慢的可能要等社区逆向出新方案 |
| **谁会先挂** | ① 私信/评论（依赖网页 DOM 结构，最脆）→ ② 视频流（依赖签名算法 a_bogus，抖音大改时要等新算法）→ ③ 点赞/收藏 |
| **失效时的表现** | 通常是"接口全部报错 / 列表空白"，而不是崩溃。App 内 **设置 → 诊断日志** 能看到线索 |
| **不提供任何承诺** | 无技术支持、无可用性保证，随时可能停止更新 |

> 换句话说：**这是一个"能用就用"的朋友间项目，不是产品。** 介意的请用官方客户端。

## 功能

| 模块 | 说明 |
|---|---|
| 首页推荐 | 先展示封面＋标题选片列表，点具体一条才进全屏；上下滑继续按推荐流续拉 |
| 视频搜索 | 视频 / 用户 / 直播三栏 · 搜索历史（本地）· 结果点具体一条进全屏或直播间 |
| 关注 / 收藏 | 关注列表（作者主页 → 作品封面列表）；收藏夹目录 / 全部收藏 |
| 互动通知 | 全部 / 评论 / 赞 / @我 / 粉丝筛选；作品可定位则进全屏，用户可定位则进主页 |
| 评论 / 回复 | 一级评论、回复数、独立回复页、回复对象切换、发送二次确认 |
| 播放控制 | 单击呼出面板（返回键 + 暂停键 + 时间预览进度条，呼出时自动淡隐标题）· 正常滑动播放时面板隐藏 · 双击左右半屏 ±10s 带屏幕提示 |
| 全屏播放 | 进度条左侧一键全屏（横屏补播放/暂停键与时间预览）· 全屏内双指缩放 1x~5x · 放大后单指拖动画面 · 「复位」键或双击复位 · 手动旋转（横竖屏切换） |
| 直播 | 搜索直播间 · HLS/FLV · 清晰度/线路切换 · 单击显隐控制、全屏/旋转/缩放/复位 · 首版无弹幕 |
| 私信 | 会话列表 → 选人 → 聊天 · 文字收发 · 快捷回复（4 个槽位可自编，聊天与评论共用；留空即隐藏该按钮；默认关闭可在设置里打开） |
| 互动 | 点赞 / 收藏 / 评论（看 + 发）/ 分享=复制作品链接 |
| 我的 | 单排四格入口（喜欢 / 看过 / 收藏 / 关注）· 喜欢历史（服务端拉取）· 看过记录（本地账本）· 作者主页 · 作品/收藏列表 |
| 手表适配 | 二级页任意位置右滑返回 · 可收起/点开顶栏快捷切换条 · 界面缩放/字号/边距步进微调（长按主屏标题 2.5s 防锁死一键复位）· 手机端手表预览框（320×380 / 372×430 / 410×502 / 圆 466）· 表冠滚动（可选开关）· 刷视频常亮开关 |
| 更新 | GitHub Releases 静默检测，不打扰 |

**架构一句话**：读取类请求（视频流 / 评论列表 / 喜欢 / 主页）走**原生 API 直连**（App 内 Rhino 跑 a_bogus 签名，零后端、快首屏、省电）；**聊天（会话列表 / 消息 / 发送）从 0.9.1 起也走原生直连**（票据校验链路完整复刻，见 `app/src/main/java/com/dywatch/app/chat/api/`）；其余写入类操作（点赞 / 评论 / 登录）仍走 **App 内单例 WebView 引擎**（官方页面 SDK 承担签名与风控票据）。设置 → 聊天通道可切回旧的网页抓取通道。

## 安装

0.9.4 当前 Release 只提供 webview 版本：

- `wanshang-yinfu-vX.Y.Z-webview-release.apk`：推荐，约 6.8MB，使用系统 WebView（兼容 Android 5.0+，32/64 位通吃），日常使用选它。
- kernel 版本已暂停对外发布，继续在本地调试；源码和 `kernel` 构建变体保留，待稳定后再提供。

安装步骤：

1. 到 [**Releases**](https://github.com/5h1iky/wanshang-yinfu/releases) 下载 APK
2. 传到手机/手表上，用文件管理器侧载安装（Android 5.0+；MIUI 等系统需允许"安装未知应用"）
3. 首启阅读并同意免责声明 → 登录（扫码）→ 开刷

覆盖安装不需要卸载，登录态会保留。

> 表上没有浏览器？应用内的链接点击在无浏览器设备上会静默提示，不影响其它功能。

## 自己编译

**环境要求**：JDK 17 或更高（本项目用 21）+ Android SDK 36。

```bash
git clone https://github.com/5h1iky/wanshang-yinfu.git
cd wanshang-yinfu
./gradlew :app:assembleWebviewDevdiag    # webview 测试包（DEBUGGABLE，保留登录，勿发布）
./gradlew :app:assembleWebviewRelease    # webview 发布包（需自配 keystore.properties，见下）
./gradlew :app:assembleKernelDebug       # kernel 本地调试包（约 61MB，暂不对外发布）
./gradlew :app:testWebviewDebugUnitTest  # webview 单元测试
./gradlew :app:testKernelDebugUnitTest   # kernel 单元测试
./gradlew :app:lintWebviewDebug :app:lintKernelDebug  # 双变体静态检查
```

> **不需要改任何配置文件就能编译**。如果你的默认 JDK 不是 17+，请在**自己的用户级**配置里
> 指定（不要改仓库里的 `gradle.properties`）：
>
> ```properties
> # Windows: %GRADLE_USER_HOME%\gradle.properties
> # macOS / Linux: ~/.gradle/gradle.properties
> org.gradle.java.home=/path/to/your/jdk-21
> ```

`keystore.properties`（不入库，缺失时 release 自动退化为未签名）：

```properties
storeFile=keystore/你的签名.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## 参考与致谢

本项目站在这些开源项目的肩膀上，按许可要求使用并致谢：

### 整体思路

| 项目 | 用在哪 | 许可 |
|---|---|---|
| [BiliClient 哔哩终端](https://github.com/huanli233/BiliClient) | **手表适配的参照系**：单行页头（返回箭头兼热区）、圆屏边距百分比方案、表冠滚动（RotaryScrollView 移植自它）、配色逻辑（Bili 色板）、以及"读接口直连 + 官方 Web 会话"的可行性先例 | GPL-3.0 |
| [DKVideoPlayer](https://github.com/Doikki/DKVideoPlayer) | **播放内核整库使用**：`dkplayer-java` / `dkplayer-ui` / `dkplayer-videocache` 三模块源码内嵌（`lib/` 目录），其 TikTok2 demo 是刷视频页（上下滑 + 预加载 + 单播放器复用）的原始蓝本 | Apache-2.0 |
| [VerticalViewPager](https://github.com/castorflex/VerticalViewPager) | 纵向翻页容器（`widget/VerticalViewPager.java`，源码内嵌并做过本项目改造）。2026-10-02 补登：此前只在文件头保留了原作者署名，漏在致谢表里 | Apache-2.0 |

### 签名与协议

| 项目 | 用在哪 | 许可 |
|---|---|---|
| [douyin_sign](https://github.com/ylcangel/douyin_sign) | a_bogus 签名的 JS 实现（`assets/sign/` 内嵌），App 内 Rhino 引擎执行，喂给所有原生直连接口 | Apache-2.0 |
| [DouYin_Spider](https://github.com/cv-cat/DouYin_Spider) | **只作知识参考**：扫码登录端点时序、bd-ticket-guard 头族分析、`get_identity_security_token` 的调用时机（其注释里的"secsdk 必需"等描述与 2026 实测不符处，以我们的实测为准） | 无 LICENSE，未复制代码 |
| [douyin-web-api-sdk](https://github.com/Rockedw/douyin-web-api-sdk) | **只作知识参考**：私信 Protobuf 结构的字段编号对照（会话创建 / 发消息信封） | 无 LICENSE，未复制代码 |

### 基础组件

| 组件 | 用途 |
|---|---|
| [Rhino](https://github.com/mozilla/rhino)（MPL 2.0） | App 内 JS 引擎，执行签名脚本 |
| [OkHttp](https://github.com/square/okhttp) / [Gson](https://github.com/google/gson)（Apache-2.0） | 网络与 JSON |
| [Glide](https://github.com/bumptech/glide)（BSD，部分 Apache-2.0） | 封面/头像加载 |
| AndroidX / Material Components（Apache-2.0） | UI 基础 |

> 许可合规：本项目 GPL-3.0，可合法吸收 GPL / Apache-2.0 / MIT 组件；无 LICENSE 项目只参考思路、不复制代码（上表已逐一标注）。若你是上述项目作者且认为引用方式不妥，请提 issue，我会立即处理。

## 隐私承诺

- 扫码登录产生的会话 **只存在设备本机**（SharedPreferences / WebView CookieStore）。
  2026-10-02 起进一步落实：应用已关闭 `allowBackup`，并在 `dataExtractionRules` 里
  排除了全部数据域 —— 云备份与换机直传都**不会**把会话带走（代价：换设备要重新扫码一次；
  同设备覆盖安装不受影响）
- **不收集、不上传、不打点**：无账号信息、无聊天内容、无设备指纹、无崩溃上报
- 网络出口只有两类，**都不携带账号身份**：
  1. **抖音域**（`*.douyin.com` 等）：视频流 / 评论 / 喜欢 / 主页等读取接口，以及承载登录与
     点赞/评论/私信的网页引擎。Cookie 只发给抖音自家域 —— 出站有 `CookieHostGuard`
     拦截器逐跳校验，重定向到站外会把 Cookie 摘掉
  2. **更新与公告**（`api.github.com`、`cdn.jsdelivr.net`、`fastly.jsdelivr.net`、
     `dy-announce.sharkyline.workers.dev`）：只 GET 公开的版本号 / 公告 JSON，
     不带 Cookie、不带任何标识（User-Agent 只有应用名与版本号）
- 想验证？代码全开源：`LoginManager`（会话存取）/ `DouyinApi`（接口直连）/
  `ChatEngine`（网页引擎）/ `UpdateChecker` + `AnnounceApi`（更新与公告）逐行可审

## 协议

[GPL-3.0](LICENSE)。使用到的第三方组件及其协议在源码头部与 `lib/LICENSE-DKVideoPlayer.txt` 中保留署名。

## 联系

GitHub [@5h1iky](https://github.com/5h1iky) · [作者主页](https://5h1iky.github.io/portfolio/)
