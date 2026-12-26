# 公告与版本镜像服务（Cloudflare Worker）

本目录包含腕上音符的可选 Cloudflare Worker 源码（[dy-announce.js](dy-announce.js)），用于在客户端检查更新与拉取公告时提供无状态只读接口。

## 接口说明

| 路径 | 方法 | 说明 |
|---|---|---|
| `/announce` | `GET` | 读取 KV（`key = current`）返回当前有效公告 JSON；无公告或已过期返回 `204` |
| `/version` | `GET` | 代理查询 GitHub Releases 最新版本，支持 `?flavor=webview|kernel` 匹配对应 APK 资产 |
| `/` | `GET` | 服务状态自述页 |

## 客户端拉取降级链路

客户端（`AnnounceApi`）按顺序尝试以下公开端点，全部不可达时静默跳过，不阻塞使用：

1. GitHub Contents API：`https://api.github.com/repos/5h1iky/wanshang-yinfu/contents/announce.json`（实时读取仓库文件）
2. jsDelivr CDN：`https://cdn.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json`
3. jsDelivr Fastly：`https://fastly.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json`
4. Cloudflare Worker：`https://dy-announce.sharkyline.workers.dev/announce`

## 公告更新方式

日常只需编辑仓库根目录的 `announce.json` 并推送至 `main` 分支即可生效；如需立刻刷新 jsDelivr 缓存，可触发：

```text
https://purge.jsdelivr.net/gh/5h1iky/wanshang-yinfu@main/announce.json
```

所有端点均为匿名公开 `GET` 请求，不携带 Cookie、账号或设备标识。
