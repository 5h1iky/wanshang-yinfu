/*
 * GeckoView 内置扩展 background 中继脚本。
 *
 * 职责：
 * 1. 维护到宿主原生的 native messaging 端口并缓存断连期间的出站事件；
 * 2. 暂存原生下发的 invoke 指令，供 content script 轮询拉取执行；
 * 3. 通过 browser.cookies API 注入或清理 .douyin.com 域会话 Cookie（含 httpOnly）。
 */
'use strict';

var port = null;
var queue = [];
var outbox = [];
var pendingAction = null;

function toNative(obj) {
  if (port) {
    try {
      port.postMessage(obj);
      return;
    } catch (e) { /* 降级暂存至发件箱 */ }
  }
  outbox.push(obj);
  if (outbox.length > 50) {
    outbox.shift();
  }
}

function flushOutbox() {
  if (!port) {
    return;
  }
  while (outbox.length) {
    var obj = outbox.shift();
    try {
      port.postMessage(obj);
    } catch (e) {
      outbox.unshift(obj);
      return;
    }
  }
}

function connect() {
  try {
    port = browser.runtime.connectNative('browser');
  } catch (e) {
    port = null;
    setTimeout(connect, 600);
    return;
  }
  port.onDisconnect.addListener(function () {
    port = null;
    setTimeout(connect, 800);
  });
  port.onMessage.addListener(function (msg) {
    if (!msg) {
      return;
    }
    if (msg.cmd === 'invoke') {
      queue.push(msg);
      return;
    }
    if (msg.cmd === 'loginCmd') {
      queue.push(msg);
      return;
    }
    if (msg.cmd === 'getCookies') {
      exportCookies(msg.reqId || '');
      return;
    }
    if (msg.cmd === 'chatFetch') {
      chatFetch();
      return;
    }
    if (msg.cmd === 'setCookies') {
      applyCookies(msg.cookies || []);
      return;
    }
    if (msg.cmd === 'clearCookies') {
      clearCookies();
      return;
    }
  });
  try {
    port.postMessage({ type: 'bgReady' });
  } catch (e) { /* ignore */ }
  flushOutbox();
}

function applyCookies(list) {
  // 仅当 Gecko 已有 .douyin.com 域的同值 sessionid 时跳过覆盖，换号或值变更时强制刷新
  var run = function () {
    applyCookiesNow(list);
  };
  var incomingSid = '';
  for (var idx = 0; idx < (list || []).length; idx++) {
    if (list[idx] && list[idx].name === 'sessionid') {
      incomingSid = String(list[idx].value || '');
      break;
    }
  }
  try {
    browser.cookies.get({ url: 'https://www.douyin.com/', name: 'sessionid' })
      .then(function (found) {
        var domainOk = !!(found && found.domain && found.domain.charAt(0) === '.');
        var sameSession = domainOk && (!incomingSid || found.value === incomingSid);
        if (sameSession) {
          toNative({
            type: 'cookiesDone', n: 0, ok: 0, fail: 0, firstErr: '',
            sessionid: true, skipped: true
          });
        } else {
          run();
        }
      }, run);
  } catch (e) {
    run();
  }
}

function applyCookiesNow(list) {
  var i = 0;
  var okCount = 0;
  var failCount = 0;
  var firstErr = '';
  function done() {
    var finish = function (found) {
      toNative({
        type: 'cookiesDone', n: list.length, ok: okCount, fail: failCount,
        firstErr: firstErr, sessionid: !!found
      });
    };
    try {
      browser.cookies.get({ url: 'https://www.douyin.com/', name: 'sessionid' })
        .then(finish, function () { finish(null); });
    } catch (e) {
      finish(null);
    }
  }
  function next() {
    if (i >= list.length) {
      done();
      return;
    }
    var c = list[i++];
    // 写入 .douyin.com 域 Cookie，确保 imapi/www-hj 等子域接口共享登录态
    var base = {
      url: 'https://www.douyin.com/',
      name: c.name,
      value: c.value,
      path: '/',
      secure: true,
      httpOnly: !!c.httpOnly
    };
    var withDomain = {
      url: base.url, name: base.name, value: base.value, path: base.path,
      secure: base.secure, httpOnly: base.httpOnly, domain: '.douyin.com'
    };
    var ok = function () {
      okCount++;
      next();
    };
    var fail = function (e) {
      try {
        browser.cookies.set(base).then(ok, function (e2) {
          failCount++;
          if (!firstErr) {
            firstErr = String(e2 || e).slice(0, 80);
          }
          next();
        });
      } catch (e2) {
        failCount++;
        if (!firstErr) {
          firstErr = String(e2 || e).slice(0, 80);
        }
        next();
      }
    };
    try {
      // 先移除同名旧 host-only Cookie，避免请求头中出现重复键值
      browser.cookies.remove({ url: base.url, name: c.name }).then(function () {
        try {
          browser.cookies.set(withDomain).then(ok, fail);
        } catch (e) {
          fail(e);
        }
      }, function () {
        try {
          browser.cookies.set(withDomain).then(ok, fail);
        } catch (e) {
          fail(e);
        }
      });
    } catch (e) {
      fail(e);
    }
  }
  next();
}

/** 导出 .douyin.com 域完整 Cookie 串（含 httpOnly 的 sessionid），供内核登录态验真与持久化 */
function exportCookies(reqId) {
  try {
    browser.cookies.getAll({ domain: 'douyin.com' }).then(function (list) {
      var map = {};
      var arr = list || [];
      for (var i = 0; i < arr.length; i++) {
        var c = arr[i];
        if (!c || !c.name) continue;
        var prev = map[c.name];
        var isWild = !!(c.domain && c.domain.charAt(0) === '.');
        if (!prev || isWild) {
          map[c.name] = { value: String(c.value || ''), wild: isWild };
        }
      }
      var pairs = [];
      var hasSid = false;
      Object.keys(map).forEach(function (k) {
        var v = map[k].value;
        if (k === 'sessionid' && v.length > 0) hasSid = true;
        pairs.push(k + '=' + v);
      });
      toNative({
        type: 'cookiesSnapshot',
        reqId: String(reqId || ''),
        hasSid: hasSid,
        count: pairs.length,
        cookieHeader: pairs.join('; ')
      });
    }, function () {
      toNative({ type: 'cookiesSnapshot', reqId: String(reqId || ''), hasSid: false, count: 0, cookieHeader: '' });
    });
  } catch (e) {
    toNative({ type: 'cookiesSnapshot', reqId: String(reqId || ''), hasSid: false, count: 0, cookieHeader: '' });
  }
}

/** 退出登录时清理 .douyin.com 及相关子域下的全部 Cookie */
function clearCookies() {
  var domains = ['.douyin.com', 'www.douyin.com', 'imapi.douyin.com'];
  var done = 0;
  var removed = 0;
  var next = function () {
    if (++done >= domains.length) {
      toNative({ type: 'cookiesCleared', removed: removed });
    }
  };
  domains.forEach(function (domain) {
    var query = { domain: domain };
    try {
      browser.cookies.getAll(query).then(function (list) {
        var pending = (list || []).length;
        if (!pending) {
          next();
          return;
        }
        list.forEach(function (c) {
          var url = (c.secure ? 'https://' : 'http://')
            + (c.domain || 'www.douyin.com').replace(/^\./, '')
            + (c.path || '/');
          try {
            browser.cookies.remove({ url: url, name: c.name }).then(function () {
              removed++;
              if (--pending === 0) next();
            }, function () {
              if (--pending === 0) next();
            });
          } catch (e) {
            if (--pending === 0) next();
          }
        });
      }, function () {
        next();
      });
    } catch (e) {
      next();
    }
  });
}

function chatFetch() {
  var url = 'https://www.douyin.com/aweme/v1/web/im/resource/list/aggregation/'
    + '?device_platform=webapp&aid=1128&channel=channel_pc_web&app_id=1128'
    + '&scenes=CUSTOM_STICKER_PAGE&custom_cursor=0&custom_limit=50&source=CUSTOM_STICKER_PAGE';
  try {
    fetch(url, { credentials: 'include' }).then(function (r) {
      return r.text().then(function (t) {
        toNative({ type: 'chatFetch', status: r.status, len: t.length });
      });
    }).catch(function () {
      toNative({ type: 'chatFetch', status: -1, len: 0 });
    });
  } catch (e) {
    toNative({ type: 'chatFetch', status: -2, len: 0 });
  }
}

function isTrustedContentSender(sender) {
  if (!sender || sender.frameId !== 0) {
    return false;
  }
  if (typeof sender.url !== 'string'
      || !/^https:\/\/([a-z0-9-]+\.)*douyin\.com(\/|$)/i.test(sender.url)) {
    return false;
  }
  return true;
}

browser.runtime.onMessage.addListener(function (msg, sender) {
  if (!msg || !msg.type || !isTrustedContentSender(sender)) {
    return Promise.resolve(null);
  }
  switch (msg.type) {
    case 'rawSelf':
      try {
        toNative({ type: 'rawSelf', status: msg.status, len: msg.len });
      } catch (e) { /* ignore */ }
      return Promise.resolve({ ok: true });
    case 'dyInfo':
      try {
        toNative({
          type: 'pageInfo', url: msg.url, nodes: msg.nodes, textLen: msg.textLen,
          loginWall: msg.loginWall, digg: msg.digg,
          cookieCount: msg.cookieCount, hasSid: msg.hasSid, sidLen: msg.sidLen,
          loginBtn: msg.loginBtn, avatar: msg.avatar
        });
      } catch (e) { /* ignore */ }
      return Promise.resolve({ ok: true });
    case 'dyHook':
      if (msg.hook) {
        try {
          toNative({ type: 'dyHook', hook: msg.hook });
        } catch (e) { /* ignore */ }
      }
      return Promise.resolve({ ok: true });
    case 'dyReady':
      // 新文档就绪时清空旧页面残留指令，避免跨页误触发
      queue.length = 0;
      try {
        toNative({
          type: 'contentReady', url: msg.url, nodes: msg.nodes,
          textLen: msg.textLen, loginWall: msg.loginWall, digg: msg.digg
        });
      } catch (e) { /* ignore */ }
      return Promise.resolve({ ok: true });
    case 'dyEvent':
      if (msg.payload) {
        try {
          toNative(msg.payload);
        } catch (e) { /* ignore */ }
      }
      return Promise.resolve({ ok: true });
    case 'loginFit':
      try {
        toNative({ type: 'loginFit', info: String(msg.info || '') });
      } catch (e) { /* ignore */ }
      return Promise.resolve({ ok: true });
    case 'savePendingAction':
      pendingAction = msg.action || null;
      return Promise.resolve({ ok: true });
    case 'takePendingAction':
      var act = pendingAction;
      pendingAction = null;
      return Promise.resolve(act);
    case 'poll':
      return Promise.resolve(queue.length ? queue.shift() : null);
    default:
      return Promise.resolve(null);
  }
});

connect();
