/* 内核版 content 侧 shim（2026-12-12，v3：精简隐私合规版）
 *
 * ⚠️ 为什么不用 `browser.runtime.connectNative`：gv100 里 content script 直接连 native 端口
 *    消息到不了原生侧（探针工程 2026-10-24 实测）。采用：
 *      content --runtime.sendMessage--> background --connectNative--> 原生
 *    并由 content 每 250ms 发一次 poll 从 background 取指令（GeckoView 里 tabs.query 查不到活动标签）。
 *
 * 2026-12-12 清理（对齐 0.9.3 隐私与低功耗基线）：
 *   - 移除常驻页面 XHR/fetch/WS hook 与每 5 秒轮询上报（省手表 CPU/内存，防止响应内容外泄）；
 *   - 移除自动拉取 profile/self 原文与抓取首屏 innerText（审计 H3：绝不采集正文与账号资料）；
 *   - 仅保留一次性的无敏结构统计（节点数/状态位/cookie 计数）。
 */
(function () {
  'use strict';
  if (window.__dyShim) {
    return;
  }
  window.__dyShim = true;
  // 桥脚本用它做"文档密钥"校验（WebView 线上由原生注入）；内核线固定一个常量
  window.__dywatch_key = 'kernel';

  function send(msg) {
    try {
      return browser.runtime.sendMessage(msg);
    } catch (e) {
      return null;
    }
  }

  function runCommand(cmd) {
    try {
      var br = window.ChatBridge;
      var fn = br && br[cmd.fn];
      if (typeof fn !== 'function') {
        send({
          type: 'dyEvent', payload: {
            type: 'action', action: cmd.fn, ok: false,
            detail: '桥里没有 ' + cmd.fn, reqId: cmd.reqId
          }
        });
        return;
      }
      // 原生用字符串传参（argv 形式）：Android 的 org.json 直接 put 数组会抛异常
      var args = [];
      if (cmd.argsJson) {
        try {
          args = JSON.parse(cmd.argsJson) || [];
        } catch (e) {
          args = [];
        }
      } else if (cmd.args) {
        args = cmd.args;
      }
      fn.apply(br, args);
    } catch (e) {
      send({
        type: 'dyEvent', payload: {
          type: 'action', action: cmd.fn, ok: false,
          detail: String(e), reqId: cmd.reqId
        }
      });
    }
  }

  window.AndroidBridge = {
    onBridgeEvent: function (json) {
      try {
        send({ type: 'dyEvent', payload: JSON.parse(json) });
      } catch (e) { /* ignore */ }
    }
  };

  // 告诉原生"这一页的桥已就位"（每页导航后会重跑一次；URL 去 query）
  send({ type: 'dyReady', url: String(location.origin + location.pathname) });

  // 一次性页面结构自检（3 秒后上报，不含正文与 cookie 值，仅用于判断登录墙/渲染状态）
  setTimeout(function () {
    try {
      var bodyText = (document.body && document.body.innerText) || '';
      var jar = String(document.cookie || '');
      var names = [];
      var sidLen = -1;
      jar.split(';').forEach(function (kv) {
        var i = kv.indexOf('=');
        if (i > 0) {
          var k = kv.slice(0, i).trim();
          names.push(k);
          if (k === 'sessionid') {
            sidLen = kv.length - i - 1;
          }
        }
      });
      send({
        type: 'dyInfo',
        url: String(location.origin + location.pathname),
        nodes: document.getElementsByTagName('*').length,
        textLen: bodyText.length,
        loginWall: /扫码登录|登录后查看|立即登录/.test(bodyText),
        digg: !!document.querySelector('[data-e2e="video-player-digg"]'),
        cookieCount: names.length,
        hasSid: names.indexOf('sessionid') >= 0,
        sidLen: sidLen,
        loginBtn: !!document.querySelector('[data-e2e="login-button"], [data-e2e="login"]'),
        avatar: !!document.querySelector('[data-e2e="user-avatar"], [data-e2e="live-avatar"]')
      });
    } catch (e) { /* ignore */ }
  }, 3000);

  // 拉取指令（唯一可行的下行通道：background 不能主动 push 到 content）
  setInterval(function () {
    var p = send({ type: 'poll' });
    if (!p || typeof p.then !== 'function') {
      return;
    }
    p.then(function (cmd) {
      if (cmd && cmd.cmd === 'invoke') {
        runCommand(cmd);
      }
    }, function () { /* ignore */ });
  }, 250);
})();
