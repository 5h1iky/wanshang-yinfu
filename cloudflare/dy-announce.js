/**
 * 腕上音符 · 公告与版本镜像 Cloudflare Worker
 *
 * 接口：
 *   GET /announce  读取 KV (key="current") 返回当前有效公告（200 JSON），无公告或过期返回 204
 *   GET /version   GitHub Releases 最新版本镜像（支持 ?flavor=webview|kernel）
 *   GET /          服务状态说明页
 *
 * 公告 JSON 字段：
 *   id / level (info|warn|danger) / title / text / link / showUntil (毫秒时间戳，0 表示永不过期)
 */

const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET,HEAD,OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Cache-Control': 'no-store',
};

const REPO = '5h1iky/wanshang-yinfu';

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, 'Content-Type': 'application/json; charset=utf-8' },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';

    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return json({ error: 'method not allowed' }, 405);
    }

    // ---- 公告 ----
    if (path === '/announce') {
      let raw = null;
      try {
        raw = await env.ANNOUNCE.get('current');
      } catch (e) {
        return json({ error: 'kv unavailable' }, 503);
      }
      if (!raw) return new Response(null, { status: 204, headers: CORS });

      let obj;
      try {
        obj = JSON.parse(raw);
      } catch (e) {
        return json({ error: 'announce payload is not valid json' }, 500);
      }
      // 过期公告自动静默（App 侧不用管时间）
      if (obj && obj.showUntil && Date.now() > Number(obj.showUntil)) {
        return new Response(null, { status: 204, headers: CORS });
      }
      return json(obj);
    }

    // ---- 版本镜像（GitHub Releases 兜底，支持 ?flavor=webview|kernel）----
    if (path === '/version') {
      const wantFlavor = (url.searchParams.get('flavor') || 'webview').toLowerCase();
      const gh = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, {
        headers: { 'User-Agent': 'wanshang-yinfu-worker', Accept: 'application/vnd.github+json' },
        cf: { cacheTtl: 600, cacheEverything: true },   // 10 分钟边缘缓存，省 GitHub 限流
      });
      if (!gh.ok) return json({ error: 'upstream ' + gh.status }, 502);
      const rel = await gh.json();
      const apks = (rel.assets || []).filter(a => /\.apk$/i.test(a.name));
      const pickByFlavor = f => apks.find(a => a.name.toLowerCase().includes(`-${f}-`) && /release/i.test(a.name))
        || apks.find(a => a.name.toLowerCase().includes(`-${f}-`));
      const webviewApk = pickByFlavor('webview');
      const kernelApk = pickByFlavor('kernel');
      const apk = pickByFlavor(wantFlavor)
        || webviewApk
        || apks.find(a => /release/i.test(a.name))
        || apks[0];
      const assets = {};
      if (webviewApk) assets.webview = { name: webviewApk.name, url: webviewApk.browser_download_url };
      if (kernelApk) assets.kernel = { name: kernelApk.name, url: kernelApk.browser_download_url };
      return json({
        tag: rel.tag_name,
        name: rel.name,
        body: rel.body ? String(rel.body).slice(0, 4000) : '',
        publishedAt: rel.published_at,
        htmlUrl: rel.html_url,
        flavor: wantFlavor,
        apkName: apk ? apk.name : null,
        apkUrl: apk ? apk.browser_download_url : null,
        assets,
      });
    }

    // ---- 自述 ----
    if (path === '/') {
      return new Response(
        'wanshang-yinfu announce worker\n\n' +
        'GET /announce  公告（204 = 无公告）\n' +
        'GET /version   GitHub Releases 镜像兜底\n',
        { status: 200, headers: { ...CORS, 'Content-Type': 'text/plain; charset=utf-8' } }
      );
    }

    return json({ error: 'not found' }, 404);
  },
};
