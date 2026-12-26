# 第三方开源组件与许可声明（Third-Party Notices）

腕上音符（dywatch）基于 **GNU General Public License v3.0 (GPL-3.0)** 开源，使用或参考了以下开源项目与组件，在此按各自许可协议保留署名并致谢。

## 1. 源码内嵌与衍生借鉴

| 项目 | 用途 | 许可证 | 项目地址 |
|---|---|---|---|
| **BiliClient（哔哩终端）** | 手表端深色视觉体系、圆屏边距方案、表冠滚动（`RotaryScrollView`）、长按范围复制（`CopyTextDialog`）及图片预览交互（`CommentImages` / `CommentImageDialog`）参考 | GPL-3.0 | https://github.com/huanli233/BiliClient |
| **DKVideoPlayer** | 视频播放内核与本地缓存代理（源码内嵌于 `lib/dkplayer-*`，见 `lib/LICENSE-DKVideoPlayer.txt`） | Apache-2.0 | https://github.com/Doikki/DKVideoPlayer |
| **VerticalViewPager** | 纵向视频翻页容器（源码内嵌于 `widget/VerticalViewPager.java` 并适配手表交互） | Apache-2.0 | https://github.com/castorflex/VerticalViewPager |
| **douyin_sign** | 本地 `a_bogus` 签名 JS 实现（内嵌于 `app/src/main/assets/sign/`，由 Rhino 执行） | Apache-2.0 | https://github.com/ylcangel/douyin_sign |

## 2. 二进制依赖组件

| 组件 | 坐标 / 版本 | 用途 | 许可证 |
|---|---|---|---|
| **Mozilla Rhino** | `org.mozilla:rhino:1.7.15` | 应用内纯 Java JS 执行引擎 | MPL-2.0 |
| **OkHttp** | `com.squareup.okhttp3:okhttp:4.12.0` | HTTP 客户端与拦截器 | Apache-2.0 |
| **Gson** | `com.google.code.gson:gson:2.11.0` | JSON 解析 | Apache-2.0 |
| **ZXing Core** | `com.google.zxing:core:3.5.3` | 纯 Java 二维码编码（局域网配对登录） | Apache-2.0 |
| **Glide** | `com.github.bumptech.glide:glide:4.16.0` | 封面与头像异步加载 | BSD / Apache-2.0 |
| **AndroidX & Material** | `appcompat:1.7.1`, `material:1.12.0`, `recyclerview:1.3.2` | 基础 UI 与兼容性组件 | Apache-2.0 |
| **Android Desugar JDK Libs** | `com.android.tools:desugar_jdk_libs:2.1.4` | Java 8+ 标准库核心脱糖（兼容 Android 5.x/6.x） | GPL-2.0 with Classpath Exception |
| **Mozilla GeckoView**（仅 `kernel` 变体） | `org.mozilla.geckoview:geckoview-armeabi-v7a:100.0.20220519220738` | 可选内置浏览器内核 | MPL-2.0 |
| **JUnit 4**（仅测试） | `junit:junit:4.13.2` | JVM 单元测试框架 | EPL-1.0 |

## 3. 协议资料参考（未复制代码）

以下仓库仅在分析网页端公开请求流程与 Protobuf 字段编号时作为思路参考，本项目未复制其源代码：

- `DouYin_Spider`（https://github.com/cv-cat/DouYin_Spider）
- `douyin-web-api-sdk`（https://github.com/Rockedw/douyin-web-api-sdk）

如任何组件作者认为署名或使用方式需要调整，请提交 Issue，我们将第一时间处理。
