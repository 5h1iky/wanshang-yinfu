/*
 * GeckoView 内置扩展 content 侧桥接垫片。
 *
 * 通过 runtime.sendMessage 经 background 中继与原生通信，并每 250ms 轮询拉取待执行指令；
 * 仅上报脱敏后的页面结构状态（不含正文、昵称或 Cookie 值）。
 */
(function () {
  'use strict';
  if (window.__dyShim) {
    return;
  }
  window.__dyShim = true;
  window.__dywatch_key = 'kernel';

  window.__dyPendingStore = {
    save: function (action) {
      send({ type: 'savePendingAction', action: action });
    },
    take: function (cb) {
      var p = send({ type: 'takePendingAction' });
      if (p && typeof p.then === 'function') {
        p.then(function (act) {
          if (act && typeof cb === 'function') cb(act);
        }, function () { /* ignore */ });
      }
    }
  };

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

  send({ type: 'dyReady', url: String(location.origin + location.pathname) });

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
