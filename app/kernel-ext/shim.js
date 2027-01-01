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

  function enablePhoneFitPan() {
    try {
      function fitPhone() {
        var vp = document.querySelector('meta[name="viewport"]');
        if (!vp) {
          vp = document.createElement('meta');
          vp.name = 'viewport';
          (document.head || document.documentElement).appendChild(vp);
        }
        vp.setAttribute('content',
          'width=device-width,initial-scale=1,minimum-scale=0.5,maximum-scale=3,user-scalable=yes');
        var vw = window.innerWidth || document.documentElement.clientWidth || 360;
        var vh = window.innerHeight || document.documentElement.clientHeight || 640;
        var needW = 860;
        var s = Math.min(1, Math.max(0.3, vw / needW));
        var needH = Math.max(680, Math.ceil(vh / s));
        var st = document.getElementById('dywatch-pan-fix');
        if (!st) {
          st = document.createElement('style');
          st.id = 'dywatch-pan-fix';
          (document.head || document.documentElement).appendChild(st);
        }
        if (s < 0.98) {
          st.textContent = 'html{width:100%!important;height:100%!important;'
            + 'overflow:auto!important;touch-action:pan-x pan-y pinch-zoom!important;}'
            + 'body{width:' + needW + 'px!important;min-width:' + needW + 'px!important;'
            + 'height:' + needH + 'px!important;min-height:' + needH + 'px!important;'
            + 'margin:0!important;padding:0!important;position:relative!important;'
            + 'transform-origin:0 0!important;transform:scale(' + s.toFixed(4) + ')!important;'
            + 'overflow:visible!important;}';
        } else {
          st.textContent = 'html,body{overflow:auto!important;height:auto!important;'
            + 'min-height:100%!important;touch-action:pan-x pan-y pinch-zoom!important;}';
        }
        window.scrollTo(0, 0);
      }
      fitPhone();
      setTimeout(fitPhone, 500);
      setTimeout(fitPhone, 1400);
    } catch (x) { /* ignore */ }
  }

  function enableFreePan() {
    try {
      var vp = document.querySelector('meta[name="viewport"]');
      if (vp) {
        vp.setAttribute('content',
          'width=device-width,initial-scale=1,minimum-scale=0.5,maximum-scale=3,user-scalable=yes');
      }
      if (!document.getElementById('dywatch-pan-fix')) {
        var st = document.createElement('style');
        st.id = 'dywatch-pan-fix';
        st.textContent = 'html,body{overflow:auto!important;height:auto!important;'
          + 'min-height:100%!important;touch-action:pan-x pan-y pinch-zoom!important;}';
        (document.head || document.documentElement).appendChild(st);
      }
    } catch (x) { /* ignore */ }
  }

  function removeQrOverlay() {
    var w = document.getElementById('dywatch-qr-wrap');
    if (w && w.parentNode) {
      w.parentNode.removeChild(w);
    }
  }

  function runLoginFitQr() {
    try {
      if (window.__dyQrTimer) {
        clearInterval(window.__dyQrTimer);
        window.__dyQrTimer = 0;
      }
      window.__dyQrManualOff = false;
      var vw = document.documentElement.clientWidth;
      var sw = document.documentElement.scrollWidth;
      var bw = document.body ? document.body.scrollWidth : 0;
      var wide = Math.max(sw, bw, vw);
      var scale = Math.min(1, vw / Math.max(1, wide));

      function isQrBox(r) {
        return r && r.width >= 50 && r.height >= 50
          && Math.abs(r.width - r.height) / Math.max(r.width, 1) < 0.4;
      }
      function isVisibleBox(e, minSz) {
        if (!e) return false;
        var cs = getComputedStyle(e);
        if (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) === 0) return false;
        var r = e.getBoundingClientRect();
        return r && r.width >= minSz && r.height >= minSz;
      }
      function hasVerifyUi() {
        var v = document.getElementById('uc-second-verify');
        if (isVisibleBox(v, 40)) return true;
        var list = document.querySelectorAll(
          '[id*="second-verify"],[id*="second_verify"],[id*="captcha"],'
          + '[class*="captcha"],iframe[src*="verify"],iframe[src*="captcha"]');
        for (var i = 0; i < list.length; i++) {
          if (isVisibleBox(list[i], 60)) return true;
        }
        return false;
      }
      function hasScanConfirmUi() {
        var d = document.getElementById('douyin_login_comp_scan_code_avatar_desc_id');
        return isVisibleBox(d, 10);
      }
      function srcOf(e) {
        if (!e) return '';
        if (e.tagName === 'CANVAS' && e.toDataURL) {
          try { return e.toDataURL(); } catch (x) { return ''; }
        }
        if (e.tagName === 'IMG') return e.src || '';
        var bg = getComputedStyle(e).backgroundImage || '';
        var m = bg.match(/url\("?'?([^"')]+)/);
        return m ? m[1] : '';
      }
      function pickLargest(list, needBg) {
        var best = null;
        var ba = 0;
        for (var i = 0; i < list.length; i++) {
          var e = list[i];
          if (e.id === 'dywatch-qr-img' || e.id === 'dywatch-qr-wrap') continue;
          var r = e.getBoundingClientRect();
          if (!isQrBox(r)) continue;
          var a = r.width * r.height;
          if (a <= ba) continue;
          if (needBg) {
            var bg = getComputedStyle(e).backgroundImage || '';
            if (!bg || bg.indexOf('url(') !== 0) continue;
          }
          if (!srcOf(e)) continue;
          best = e;
          ba = a;
        }
        return best;
      }
      function findQr() {
        var direct = document.querySelectorAll(
          'img[aria-label*="二维码"],img[alt*="二维码"],'
          + '#animate_qrcode_container img,#douyin_login_comp_scan_code img,img[src^="data:image/"]');
        var e = pickLargest(direct, false);
        if (e) return e;
        e = pickLargest(document.querySelectorAll('img,canvas'), false);
        if (e) return e;
        return pickLargest(document.querySelectorAll('div,span'), true);
      }
      function showWrap(src) {
        var wrap = document.getElementById('dywatch-qr-wrap');
        if (!wrap) {
          wrap = document.createElement('div');
          wrap.id = 'dywatch-qr-wrap';
          wrap.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;background:#fff;'
            + 'z-index:2147483647;display:flex;flex-direction:column;align-items:center;'
            + 'justify-content:center;';
          var im = new Image();
          im.id = 'dywatch-qr-img';
          im.style.cssText = 'width:82vw;height:82vw;max-width:74vh;max-height:74vh;';
          im.onclick = function (ev) {
            if (ev && ev.stopPropagation) ev.stopPropagation();
            location.reload();
          };
          var raw = document.createElement('div');
          raw.textContent = '查看原页面 / 验证界面';
          raw.style.cssText = 'margin-top:12px;padding:6px 14px;border-radius:16px;background:#f0f0f0;'
            + 'color:#555;font-size:13px;';
          raw.onclick = function (ev) {
            if (ev && ev.stopPropagation) ev.stopPropagation();
            window.__dyQrManualOff = true;
            removeQrOverlay();
            enableFreePan();
            send({ type: 'loginFit', info: 'state=manual_raw' });
          };
          wrap.appendChild(im);
          wrap.appendChild(raw);
          document.body.appendChild(wrap);
        }
        var imgEl = document.getElementById('dywatch-qr-img');
        if (imgEl && imgEl.src !== src) imgEl.src = src;
      }

      var tries = 0;
      var miss = 0;
      var phase = 'init';
      var curSrc = '';
      var timer = setInterval(function () {
        if (window.__dyQrManualOff) return;
        if (hasVerifyUi()) {
          removeQrOverlay();
          enableFreePan();
          miss = 0;
          if (phase !== 'verify') {
            phase = 'verify';
            send({ type: 'loginFit', info: 'state=verify' });
          }
          return;
        }
        if (hasScanConfirmUi()) {
          removeQrOverlay();
          enableFreePan();
          miss = 0;
          if (phase !== 'scanned') {
            phase = 'scanned';
            send({ type: 'loginFit', info: 'state=scanned' });
          }
          return;
        }
        var best = findQr();
        var src = srcOf(best);
        if (src) {
          miss = 0;
          showWrap(src);
          if (phase !== 'overlay' || src !== curSrc) {
            curSrc = src;
            phase = 'overlay';
            send({ type: 'loginFit', info: 'vw=' + vw + ' s=' + scale.toFixed(2)
              + ' qr=Y overlay=Y tries=' + (tries + 1) });
          }
          return;
        }
        if (phase === 'overlay') {
          miss++;
          if (miss >= 2) {
            removeQrOverlay();
            enableFreePan();
            phase = 'hidden';
            send({ type: 'loginFit', info: 'state=qr_gone' });
          }
          return;
        }
        if (phase === 'init') {
          tries++;
          if (tries >= 50) {
            clearInterval(timer);
            window.__dyQrTimer = 0;
            enableFreePan();
            send({ type: 'loginFit', info: 'vw=' + vw + ' s=' + scale.toFixed(2)
              + ' qr=N overlay=N tries=' + tries });
          }
        }
      }, 350);
      window.__dyQrTimer = timer;
    } catch (e) {
      send({ type: 'loginFit', info: 'ERR ' + e });
    }
  }

  function runLoginCmd(cmd) {
    if (!cmd || !cmd.op) return;
    if (cmd.op === 'fitQr') {
      runLoginFitQr();
    } else if (cmd.op === 'phonePan') {
      enablePhoneFitPan();
    } else if (cmd.op === 'removeOverlay') {
      window.__dyQrManualOff = true;
      removeQrOverlay();
      enableFreePan();
    }
  }

  setInterval(function () {
    var p = send({ type: 'poll' });
    if (!p || typeof p.then !== 'function') {
      return;
    }
    p.then(function (cmd) {
      if (!cmd) return;
      if (cmd.cmd === 'invoke') {
        runCommand(cmd);
      } else if (cmd.cmd === 'loginCmd') {
        runLoginCmd(cmd);
      }
    }, function () { /* ignore */ });
  }, 250);
})();
