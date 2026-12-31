// 网页协议桥脚本：负责抖音私信页抓取/发送与视频页点赞、收藏、评论交互。
// 所有回传事件均携带原生注入的随机文档密钥（优先闭包局部变量，GeckoView 走隔离世界）。
(function () {
  if (window.ChatBridge && window.ChatBridge.__v5) return;

  var BRIDGE_KEY = (typeof __dywatch_injected_key === 'string' && __dywatch_injected_key)
    ? __dywatch_injected_key
    : (window.__dywatch_key || '');

  function post(obj) {
    try {
      if (window.AndroidBridge && AndroidBridge.onBridgeEvent) {
        obj.doc = BRIDGE_KEY || window.__dywatch_key || '';
        AndroidBridge.onBridgeEvent(JSON.stringify(obj));
      }
    } catch (e) {}
  }

  // 在 GeckoView 隔离世界下经页面上下文派发鼠标三事件，避免 React 忽略跨 Xray 事件；
  // 仅派发 mousedown/mouseup/click，避免叠加 pointer 事件触发双重 toggle。
  function fireClick(el, e2e) {
    var inGecko = false;
    try {
      inGecko = !!el.wrappedJSObject && typeof window.eval === 'function';
    } catch (e) { inGecko = false; }
    if (inGecko && e2e) {
      try {
        var src = "(function(){var el=document.querySelector('[data-e2e=\"" + e2e + "\"]');"
                + "if(!el)return 'nobtn';"
                + "['mousedown','mouseup','click'].forEach(function(t){"
                + "el.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,view:window}));});"
                + "return 'ok';})()";
        var r = window.eval(src);
        if (r === 'ok') return;
      } catch (e) {}
    }
    var target = el;
    try {
      if (el.wrappedJSObject) target = el.wrappedJSObject;
    } catch (e) {}
    ['mousedown', 'mouseup', 'click'].forEach(function (type) {
      target.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, view: window }));
    });
  }

  function isLoginWall() {
    var t = (document.body && document.body.innerText) || '';
    return t.indexOf('扫码登录') >= 0 || t.indexOf('登录后免费畅享') >= 0;
  }

  function wait(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }

  window.ChatBridge = {
    __v5: true,

    // 页面 DOM 结构诊断（仅回报类名、数量与框架元信息，不读取私信正文与 Cookie 值）
    probeChat: function () {
      try {
        var selectors = [
          '[class~="conversationConversationItemwrapper"]',
          '[class*="ConversationItem"]',
          '[class*="conversation"]',
          '[class*="chat"]',
          '[class*="message"]',
          '[class*="Message"]',
          'iframe'
        ];
        var counts = [];
        for (var i = 0; i < selectors.length; i++) {
          counts.push({ q: selectors[i], n: document.querySelectorAll(selectors[i]).length });
        }
        var interesting = [];
        var all = document.querySelectorAll('[class]');
        for (var j = 0; j < all.length && interesting.length < 25; j++) {
          var raw = all[j].className;
          var cls = raw && raw.baseVal !== undefined ? raw.baseVal : String(raw || '');
          if (/conversation|message|chat|websocket|loading|error/i.test(cls)) {
            interesting.push(cls.slice(0, 180));
          }
        }
        var storageKeys = [];
        try {
          for (var k = 0; k < localStorage.length && k < 30; k++) {
            storageKeys.push(localStorage.key(k));
          }
        } catch (e) { storageKeys.push('ERR:' + e); }
        var msgClasses = [];
        var msgNodes = document.querySelectorAll('[class*="Message"], [class*="message"]');
        for (var m = 0; m < msgNodes.length && msgClasses.length < 40; m++) {
          var mr = msgNodes[m].className;
          var mc = mr && mr.baseVal !== undefined ? mr.baseVal : String(mr || '');
          if (msgClasses.indexOf(mc) < 0) msgClasses.push(mc.slice(0, 220));
        }
        var frames = [];
        var ifr = document.querySelectorAll('iframe');
        for (var f = 0; f < ifr.length; f++) {
          frames.push({
            src: String(ifr[f].src || '').slice(0, 300),
            id: String(ifr[f].id || ''),
            cls: String(ifr[f].className || '').slice(0, 160),
            w: ifr[f].clientWidth, h: ifr[f].clientHeight
          });
        }
        var boxDetails = [];
        try {
          var boxes = document.querySelectorAll('[class*="messageMessageBoxmessageBox"]');
          for (var bi = 0; bi < boxes.length && bi < 8; bi++) {
            var bb = boxes[bi];
            var inner = bb.querySelector('[class*="messageMessageBoxcontentBox"]');
            var rr = (inner || bb).getBoundingClientRect();
            boxDetails.push({
              cls: String(bb.className || '').slice(0, 120),
              inner: inner ? String(inner.className || '').slice(0, 160) : '',
              left: Math.round(rr.left), w: Math.round(rr.width),
              textLen: (bb.innerText || '').trim().length
            });
          }
        } catch (e3) { boxDetails.push('ERR:' + e3); }
        post({
          type: 'chatProbe', url: location.href, title: document.title,
          ready: document.readyState, visibility: document.visibilityState,
          counts: counts, classes: interesting, storageKeys: storageKeys, frames: frames,
          msgClasses: msgClasses, boxes: boxDetails
        });
      } catch (e) {
        post({ type: 'error', message: 'probeChat: ' + e });
      }
    },

    // 只读网络资源诊断（自动脱敏签名与令牌类查询参数）
    chatNet: function () {
      try {
        var entries = performance.getEntriesByType('resource');
        var urls = [];
        for (var i = 0; i < entries.length; i++) {
          var u = String(entries[i].name || '');
          if (/im|message|conversation|socket|sdk|init/i.test(u)) {
            urls.push(u.replace(/([?&](?:token|ticket|sign|signature|verifyFp|fp|msToken|X-Bogus|_signature|a_bogus)=)[^&]*/gi, '$1<redacted>').slice(0, 500));
          }
        }
        var scripts = [];
        var ss = document.querySelectorAll('script[src]');
        for (var j = 0; j < ss.length; j++) {
          scripts.push(String(ss[j].src).slice(0, 300));
        }
        post({ type: 'chatNet', resources: urls.slice(-50), scripts: scripts.slice(-25) });
      } catch (e) {
        post({ type: 'error', message: 'chatNet: ' + e });
      }
    },

    // 登录态检查（登录墙文案 + profile/self 双重验证）
    checkAuth: function () {
      try {
        if (isLoginWall()) {
          post({ type: 'auth', ok: false, message: '会话未生效：页面出现登录墙，请重新扫码登录' });
          return;
        }
        fetch('https://www.douyin.com/aweme/v1/web/user/profile/self/?device_platform=webapp&aid=6383&channel=channel_pc_web&version_code=170400&cookie_enabled=true&platform=PC', { credentials: 'include' })
          .then(function (r) { return r.json(); })
          .then(function (j) {
            if (j && j.user && j.user.uid) {
              post({ type: 'auth', ok: true, user: j.user.nickname || '', uid: String(j.user.uid) });
            } else {
              post({ type: 'auth', ok: false, message: '会话无效(status_code=' + (j ? j.status_code : '?') + ')，请重新扫码登录' });
            }
          })
          .catch(function (e) { post({ type: 'auth', ok: null, message: '登录探测失败: ' + e }); });
      } catch (e) {
        post({ type: 'error', message: String(e) });
      }
    },

    // 会话列表抓取（使用整词选择器 [class~=]，并等待纯数字 uid 占位名替换为昵称）
    fetchConversations: function () {
      var collect = function () {
        var items = [], pending = 0;
        var rows = document.querySelectorAll('[class~="conversationConversationItemwrapper"]');
        for (var i = 0; i < rows.length; i++) {
          var r = rows[i];
          var nameEl = r.querySelector('[class~="conversationConversationItemtitle"]');
          var timeEl = r.querySelector('[class~="ConversationItemTagNextToTitletimeStr"]');
          var descEl = r.querySelector('[class*="ConversationItemDescwrapper"]');
          var name = nameEl ? (nameEl.textContent || '') : '';
          var time = timeEl ? (timeEl.textContent || '') : '';
          var desc = descEl ? (descEl.textContent || '') : '';
          name = name.replace(/\s+/g, ' ').trim();
          if (!name) continue;
          if (/^\d{6,}$/.test(name)) pending++;
          desc = desc.replace(/\s+/g, ' ').trim();
          // 过滤在线状态文案，避免覆盖最近消息摘要
          if (/^(刚刚|[\d一二两三四五六七十半]+分钟内在线|[\d]+\s?(小时|天|周)内在线|昨天在线|在线|离线|对方[：:].*)$/.test(desc)) desc = '';
          items.push({ key: String(i), name: name, lastMsg: desc, time: time.trim() });
        }
        return { items: items, pending: pending, rows: rows.length };
      };
      var tries = 0;
      var step = function () {
        tries++;
        try {
          var r = collect();
          if ((r.rows > 0 && r.pending === 0) || tries > 14) {
            post({ type: 'conversations', items: r.items, rows: r.rows, tries: tries });
            return;
          }
        } catch (e) {
          post({ type: 'error', message: String(e) });
          return;
        }
        setTimeout(step, 500);
      };
      step();
    },

    openConversation: function (name) {
      try {
        if (!name) { post({ type: 'opened', ok: true, name: '' }); return; }
        var rows = document.querySelectorAll('[class~="conversationConversationItemwrapper"]');
        var partial = null;
        for (var i = 0; i < rows.length; i++) {
          var t = rows[i].querySelector('[class~="conversationConversationItemtitle"]');
          if (!t) continue;
          var title = t.textContent.replace(/\s+/g, ' ').trim();
          if (title === name) {
            fireClick(t);
            post({ type: 'opened', ok: true, name: name });
            return;
          }
          if (!partial && title.indexOf(name) >= 0) {
            partial = t;
          }
        }
        if (partial) {
          fireClick(partial);
          post({ type: 'opened', ok: true, name: name });
          return;
        }
        post({ type: 'opened', ok: false, name: name });
      } catch (e) {
        post({ type: 'error', message: String(e) });
      }
    },

    backToList: function () {
      var back = document.querySelector('[class*="back" i],[aria-label*="返回"]');
      if (back) { fireClick(back); post({ type: 'back', ok: true }); }
      else { location.reload(); post({ type: 'back', ok: true, reload: true }); }
    },

    // 将全局单例引擎切回 /chat，避免视频页互动后聊天抓取空转
    ensureImHome: function () {
      try {
        if (location.pathname.indexOf('/chat') === 0) return true;
        location.href = 'https://www.douyin.com/chat';
        post({ type: 'home', ok: false, nav: true });
        return false;
      } catch (e) { return false; }
    },

    // 视频互动与评论写操作入口（基于 data-e2e 语义锚点派发事件，不依赖坐标点击）
    likeVideo: function (awemeId, want, reqId) {
      ChatBridge.__doVideoAction('like', awemeId, want, reqId);
    },
    collectVideo: function (awemeId, want, reqId) {
      ChatBridge.__doVideoAction('collect', awemeId, want, reqId);
    },
    fetchComments: function (awemeId) {
      ChatBridge.__doVideoAction('comments', awemeId, true);
    },
    loadMoreComments: function (awemeId) {
      if (location.href.indexOf('/video/' + awemeId) >= 0) return ChatBridge.__loadMoreComments();
      ChatBridge.__doVideoAction('commentsMore', awemeId, true);
    },
    sendComment: function (awemeId, text, reqId) {
      ChatBridge.__doVideoAction('sendComment', awemeId, text, reqId);
    },
    sendCommentReply: function (awemeId, text, commentId, replyToReplyId, targetName, targetTextPrefix, reqId) {
      ChatBridge.__doVideoAction('sendCommentReply', awemeId,
        { text: text, commentId: commentId, replyToReplyId: replyToReplyId,
          name: targetName, textPrefix: targetTextPrefix }, reqId);
    },

    // 优先使用 data-e2e-state 判定点赞/收藏状态，并辅以类名集合与计数文本构成指纹
    __stateOf: function (el) {
      if (!el || typeof el.getAttribute !== 'function') return '';
      return el.getAttribute('data-e2e-state') || '';
    },

    __wantState: function (kind, want) {
      if (kind === 'like') return want ? 'video-player-is-digged' : 'video-player-no-digged';
      if (kind === 'collect') return want ? 'video-player-is-collected' : 'video-player-no-collect';
      return '';
    },

    __trait: function (el) {
      if (!el) return null;
      var raw = el.className && el.className.baseVal !== undefined ? el.className.baseVal : (el.className || '');
      var tokens = String(raw).split(/\s+/).filter(function (s) { return s.length > 0; });
      return {
        state: this.__stateOf(el),
        cls: tokens.sort().join(' '),
        text: (el.textContent || '').replace(/\s+/g, ' ').trim()
      };
    },
    __inFlight: {},

    // 检查 React 事件处理器是否已挂载；GeckoView 隔离世界需经 wrappedJSObject 读取 expando 属性
    __ready: function (el) {
      if (!el) return false;
      var target = el;
      try {
        if (el.wrappedJSObject) target = el.wrappedJSObject;
      } catch (e) {}
      var keys = Object.keys(target);
      for (var i = 0; i < keys.length; i++) {
        if (keys[i].indexOf('__reactProps$') === 0) {
          var pr = target[keys[i]];
          return !!(pr && (pr.onClick || pr.onPointerDown || pr.onMouseDown));
        }
      }
      return false;
    },

    __btn: function (e2e) { return document.querySelector('[data-e2e="' + e2e + '"]'); },

    __diff: function (a, b) {
      if (!a || !b) return false;
      return a.state !== b.state || a.cls !== b.cls || a.text !== b.text;
    },

    // 执行互动点击并等待状态指纹翻转（含幂等短路与重试前复查，防止二次反转）
    __clickAndJudge: function (kind, e2e, want, tries) {
      var self = this;
      var btn = this.__btn(e2e);
      if (!btn) {
        if ((tries || 0) < 20) {
          return wait(400).then(function () { return self.__clickAndJudge(kind, e2e, want, (tries || 0) + 1); });
        }
        return Promise.resolve({ type: 'action', action: kind, ok: false, detail: '未找到按钮 ' + e2e });
      }
      if (!this.__ready(btn)) {
        if ((tries || 0) < 25) {
          return wait(400).then(function () { return self.__clickAndJudge(kind, e2e, want, (tries || 0) + 1); });
        }
        return Promise.resolve({ type: 'action', action: kind, ok: false, detail: '按钮事件始终未绑定（组件未就绪）' });
      }
      var wantState = this.__wantState(kind, want);
      var before = this.__trait(btn);
      var attempt = tries || 0;

      if (wantState && before.state === wantState) {
        return Promise.resolve({
          type: 'action', action: kind, ok: true, want: want, changed: false, already: true,
          attempts: 0, count: before.text, detail: '已是目标状态，跳过点击'
        });
      }

      fireClick(btn, e2e);
      return this.__waitChange(e2e, before, 14).then(function (now) {
        var hit = wantState ? (!!now && now.state === wantState) : self.__diff(before, now);
        if (hit) {
          return {
            type: 'action', action: kind, ok: true, want: want, changed: self.__diff(before, now),
            attempts: attempt + 1,
            count: before.text + '→' + (now ? now.text : '?'),
            detail: '状态已翻转'
          };
        }
        if (attempt < 3) {
          return wait(1200).then(function () {
            var cur = self.__trait(self.__btn(e2e));
            if (wantState && cur && cur.state === wantState) {
              return {
                type: 'action', action: kind, ok: true, want: want, changed: true,
                attempts: attempt + 1, count: before.text + '→' + cur.text,
                detail: '重试前复查已生效（避免二次点击）'
              };
            }
            return self.__clickAndJudge(kind, e2e, want, attempt + 1);
          });
        }
        return self.__waitChange(e2e, before, 20).then(function (late) {
          var lateHit = wantState ? (!!late && late.state === wantState) : self.__diff(before, late);
          return {
            type: 'action', action: kind, ok: lateHit, want: want,
            changed: self.__diff(before, late) || lateHit,
            attempts: attempt + 1,
            count: before.text + '→' + (late ? late.text : '?'),
            detail: lateHit ? '状态已翻转（复查发现）' : '多次点击后状态仍未变'
          };
        });
      });
    },

    __waitChange: function (e2e, before, n) {
      var self = this;
      return new Promise(function (res) {
        var i = 0;
        (function step() {
          var now = self.__trait(self.__btn(e2e));
          if (self.__diff(before, now) || i++ >= n) { res(now); return; }
          setTimeout(step, 400);
        })();
      });
    },

    __doVideoAction: function (kind, awemeId, payload, reqId) {
      var self = this;
      var idStr = String(awemeId || '').trim();
      if (!/^\d+$/.test(idStr)) {
        post({ type: 'action', action: kind, ok: false, reqId: reqId, detail: '作品 ID 非法' });
        return;
      }
      var e2e = kind === 'like' ? 'video-player-digg' : 'video-player-collect';
      if (location.href.indexOf('/video/' + idStr) < 0 && location.href.indexOf('modal_id=' + idStr) < 0) {
        var pendingObj = { kind: kind, awemeId: idStr, payload: payload, reqId: reqId };
        if (window.__dyPendingStore && typeof window.__dyPendingStore.save === 'function') {
          window.__dyPendingStore.save(pendingObj);
        } else if (BRIDGE_KEY && BRIDGE_KEY.length >= 16) {
          try {
            pendingObj.auth = BRIDGE_KEY;
            sessionStorage.setItem('__dywatch_action', JSON.stringify(pendingObj));
          } catch (e) {}
        }
        location.href = 'https://www.douyin.com/video/' + idStr;
        post({ type: 'action', action: kind, phase: 'navigating', reqId: reqId });
        return;
      }
      if (kind === 'comments') return this.__scrapeComments();
      if (kind === 'commentsMore') return this.__loadMoreComments();
      if (kind === 'sendComment') return this.__doSendComment(payload, reqId);
      if (kind === 'sendCommentReply') return this.__doSendComment(payload.text, reqId, payload);
      var key = kind + ':' + idStr;
      // 同动作在途保护带 30s 过期时间，防止页面重载遗留脏锁
      var flight = this.__inFlight[key];
      if (flight) {
        var age = Date.now() - (typeof flight === 'number' ? flight : 0);
        if (age < 30000) {
          post({ type: 'action', action: kind, ok: false, skipped: true, reqId: reqId,
                 detail: '上一次同动作仍在执行中，已忽略' });
          return;
        }
        delete this.__inFlight[key];
      }
      this.__inFlight[key] = Date.now();
      this.__clickAndJudge(kind, e2e, payload, 0).then(function (r) {
        delete self.__inFlight[key];
        r.reqId = reqId;
        post(r);
      });
    },

    // ---- 评论增量抓取 ----
    __commentScroller: function () {
      return document.querySelector('[class*="route-scroll-container"]') || document.scrollingElement;
    },

    __ck: function (it) { return it.name + '|' + it.text.slice(0, 60) + '|' + it.time; },

    __collectComments: function () {
      var items = [];
      var wraps = document.querySelectorAll('[class*="comment-item-info-wrap"]');
      for (var i = 0; i < wraps.length; i++) {
        var wrap = wraps[i];
        var col = wrap.parentElement;
        if (!col) continue;
        var name = (wrap.textContent || '').replace(/\s+/g, ' ').trim().replace(/\.{2,}$/, '');
        var text = '', time = '', likes = '';
        for (var c = 0; c < col.children.length; c++) {
          var el = col.children[c];
          var t = (el.textContent || '').replace(/\s+/g, ' ').trim();
          if (el === wrap || wrap.contains(el) || el.contains(wrap)) continue;
          if (el.querySelector('[class*="comment-item-info-wrap"]')) continue;
          if (el.querySelector('[class*="comment-item-stats-container"]')) {
            var sp = el.querySelector('p span');
            likes = sp ? (sp.textContent || '').trim() : '';
            continue;
          }
          var mt = t.match(/^(刚刚|\d+\s?(秒|分钟|小时|天|周|月|年)前|\d{1,2}-\d{1,2})/);
          if (mt) { time = mt[1]; continue; }
          if (t.length > text.length) text = t;
        }
        if (!text) {
          var deepest = '';
          col.querySelectorAll('div,span,p').forEach(function (e) {
            if (e.children.length) return;
            if (wrap.contains(e) || e.contains(wrap)) return;
            var statsCol = col.querySelector('[class*="comment-item-stats-container"]');
            if (statsCol && statsCol.contains(e)) return;
            var s = (e.textContent || '').replace(/\s+/g, ' ').trim();
            if (!s) return;
            if (/^(刚刚|\d+\s?(秒|分钟|小时|天|周|月|年)前|\d{1,2}-\d{1,2})/.test(s)) return;
            if (/^\d+(\.\d+)?[万千]?$/.test(s)) return;
            if (/(分享|回复)$/.test(s) && s.length < 12) return;
            if (s.length > deepest.length) deepest = s;
          });
          text = deepest;
        }
        if (!text && col.querySelector('img[src*="aweme-image"], img[src*="tos-cn"], img[class*="comment"]')) {
          text = '［图片］';
        }
        if (name || text) items.push({ name: name, text: text, time: time, likes: likes });
      }
      return items;
    },

    __drainComments: function (type) {
      if (!this.__seenCmts) this.__seenCmts = {};
      var all = this.__collectComments(), fresh = [];
      for (var i = 0; i < all.length; i++) {
        var k = this.__ck(all[i]);
        if (this.__seenCmts[k]) continue;
        this.__seenCmts[k] = 1;
        fresh.push(all[i]);
      }
      if (!fresh.length) return 0;
      var sc = this.__commentScroller();
      var atEnd = sc ? (sc.scrollTop + sc.clientHeight >= sc.scrollHeight - 40) : true;
      post({ type: type, items: fresh, total: Object.keys(this.__seenCmts).length, atEnd: !!atEnd });
      return fresh.length;
    },

    __scrapeComments: function () {
      var self = this;
      this.__seenCmts = {};
      var sc = this.__commentScroller();
      if (sc) sc.scrollTop = 0;
      var tries = 0;
      var timer = setInterval(function () {
        tries++;
        if (self.__drainComments('comments') || tries > 30) clearInterval(timer);
      }, 500);
    },

    __loadMoreComments: function () {
      var self = this;
      var sc = this.__commentScroller();
      if (!sc) { post({ type: 'commentsMore', items: [], end: true, atEnd: true }); return; }
      var atBottom = function () { return sc.scrollTop + sc.clientHeight >= sc.scrollHeight - 40; };
      var round = 0;
      var timer = setInterval(function () {
        round++;
        self.__drainComments('commentsMore');
        if (round % 3 === 1) sc.scrollTop = sc.scrollTop + sc.clientHeight * 0.85;
        if (round >= 9 || (atBottom() && round >= 6)) {
          clearInterval(timer);
          self.__drainComments('commentsMore');
          post({ type: 'commentsMore', items: [], end: true, atEnd: atBottom() });
        }
      }, 700);
    },

    // 读取 Draft.js 编辑器当前内容（优先读取 [data-text] 镜像）
    __editorText: function (ed) {
      if (!ed) return '';
      var mirror = ed.querySelector('[data-text="true"]');
      var raw = (mirror && mirror.textContent ? mirror.textContent : ed.textContent) || '';
      return raw.replace(/[\u200b\u200c\u200d\ufeff]/g, '').trim();
    },

    __doSendComment: function (text, reqId, replyTarget) {
      var self = this;
      var boxTries = 0;
      var boxTimer = setInterval(function () {
        boxTries++;
        var b = document.querySelector('[class*="comment-input-inner-container"]');
        if (!b) {
          if (boxTries > 40) {
            clearInterval(boxTimer);
            post({ type: 'action', action: 'sendComment', ok: false, reqId: reqId,
                   detail: '等 20s 仍无评论框（页面未渲染完）' });
          }
          return;
        }
        clearInterval(boxTimer);
        if (replyTarget) {
          var targetTries = 0;
          var tryPick = function () {
            targetTries++;
            var pick = self.__findReplyTarget(replyTarget);
            if (pick.ok) {
              fireClick(pick.btn);
              fireClick(b);
              self.__doSendCommentEdit(text, reqId, replyTarget);
              return;
            }
            if (targetTries < 16) {
              setTimeout(tryPick, 400);
              return;
            }
            post({ type: 'action', action: 'sendCommentReply', ok: false, reqId: reqId,
                   detail: pick.detail });
          };
          tryPick();
          return;
        }
        fireClick(b);
        self.__doSendCommentEdit(text, reqId, replyTarget);
      }, 500);
    },

    // 按昵称与正文前缀唯一匹配目标评论的回复按钮，避免歧义误发
    __findReplyTarget: function (target) {
      var wraps = document.querySelectorAll('[class*="comment-item-info-wrap"]');
      var cands = [];
      for (var i = 0; i < wraps.length; i++) {
        var col = wraps[i].parentElement;
        if (!col) continue;
        var name = (wraps[i].textContent || '').replace(/\s+/g, ' ').trim().replace(/\.{2,}$/, '');
        if (target.name && name !== target.name) continue;
        var text = (col.textContent || '').replace(/\s+/g, ' ');
        if (target.textPrefix && text.indexOf(target.textPrefix) < 0) continue;
        var btn = null;
        var nodes = col.querySelectorAll('span,button');
        for (var n = 0; n < nodes.length; n++) {
          if (nodes[n].children.length === 0 && (nodes[n].textContent || '').trim() === '回复') {
            btn = nodes[n];
            break;
          }
        }
        if (btn) cands.push(btn);
        if (cands.length > 1) break;
      }
      if (cands.length === 1) return { ok: true, btn: cands[0] };
      if (cands.length > 1) {
        return { ok: false, detail: '有 ' + cands.length + ' 条同名同内容的评论，无法确定回复对象，已取消发送' };
      }
      return { ok: false, detail: '未定位到这条评论（可能已被删除或折叠），已取消发送' };
    },

    __doSendCommentEdit: function (text, reqId, replyTarget) {
      var self = this;
      var tries = 0;
      var timer = setInterval(function () {
        tries++;
        var editor = document.querySelector('.public-DraftEditor-content[contenteditable="true"]');
        if (editor || tries > 25) {
          clearInterval(timer);
          if (!editor) {
            post({ type: 'action', action: 'sendComment', ok: false, reqId: reqId, detail: '编辑器未出现' });
            return;
          }
          editor.focus();
          try {
            var dt = new DataTransfer();
            dt.setData('text/plain', text);
            editor.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }));
          } catch (e) {}
          wait(400).then(function () {
            if (self.__editorText(editor).indexOf(text) < 0) {
              try { document.execCommand('insertText', false, text); } catch (e) {}
            }
            return wait(400);
          }).then(function () {
            var injected = self.__editorText(editor);
            if (injected.indexOf(text) < 0) {
              post({ type: 'action', action: 'sendComment', ok: false, reqId: reqId,
                     detail: '文本未进入编辑器（len=' + injected.length + '）' });
              return;
            }
            // 按 DOM 倒序枚举提交候选按钮（发送按钮位于末尾），并在误触插入字符时自动回删
            var nodes = document.querySelectorAll('[class*="commentInput-right-ct"] span, [class*="commentInput-right-ct"] button');
            var cands = [];
            for (var i = nodes.length - 1; i >= 0; i--) {
              var cs = getComputedStyle(nodes[i]);
              var op = parseFloat(cs.opacity || '1');
              if (cs.cursor === 'pointer' || op >= 0.9) cands.push(nodes[i]);
            }
            post({ type: 'action', action: 'sendComment', phase: 'submitting', reqId: reqId,
                   cands: cands.length, injectedLen: injected.length });
            return self.__trySubmit(editor, cands, 0, reqId);
          }).then(function (r) {
            if (r) post(r);
          });
        }
      }, 400);
    },

    __trySubmit: function (editor, cands, idx, reqId) {
      var self = this;
      if (this.__editorText(editor).length === 0) {
        return Promise.resolve({ type: 'action', action: 'sendComment', ok: true, reqId: reqId,
                                 detail: '已发送（编辑器已清空）' });
      }
      if (idx < cands.length) {
        var beforeText = self.__editorText(editor);
        fireClick(cands[idx]);
        return wait(1500).then(function () {
          var nowText = self.__editorText(editor);
          if (nowText.length === 0) {
            return { type: 'action', action: 'sendComment', ok: true, via: 'click#' + idx, reqId: reqId,
                     detail: '已发送（点提交钮第' + (cands.length - idx) + '个）' };
          }
          if (nowText.length > beforeText.length) {
            var extra = nowText.length - beforeText.length;
            editor.focus();
            for (var d = 0; d < extra; d++) {
              try { document.execCommand('delete', false, null); } catch (e) {}
            }
            return wait(400).then(function () {
              return self.__trySubmit(editor, cands, idx + 1, reqId);
            });
          }
          return self.__trySubmit(editor, cands, idx + 1, reqId);
        });
      }
      ['keydown', 'keypress', 'keyup'].forEach(function (type) {
        editor.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
      });
      return wait(1500).then(function () {
        var left = self.__editorText(editor);
        return {
          type: 'action', action: 'sendComment', ok: left.length === 0, reqId: reqId,
          triedClicks: cands.length,
          detail: left.length === 0 ? '已发送（回车）' : ('提交未生效：编辑器仍有内容（len=' + left.length + '），已试 ' + cands.length + ' 个候选钮')
        };
      });
    },

    // 发送文本私信（粘贴注入 + 回车提交，2.5s 同文防抖）
    sendText: function (text, reqId) {
      var rid = reqId || '';
      try {
        var now = Date.now();
        if (window.__ChatBridgeLastSend && window.__ChatBridgeLastSend.text === text
            && now - window.__ChatBridgeLastSend.ts < 2500) {
          post({ type: 'sent', ok: true, note: '防抖跳过（重复触发）', reqId: rid });
          return;
        }
        window.__ChatBridgeLastSend = { text: text, ts: now };
        var editor = document.querySelector('[class~="messageEditorinputArea"][contenteditable="true"]');
        if (!editor) {
          post({ type: 'error', message: '未找到聊天输入框（引擎可能不在私信页，会自动归位重试）', reqId: rid });
          ChatBridge.ensureImHome();
          return;
        }
        editor.focus();
        try {
          var dt = new DataTransfer();
          dt.setData('text/plain', text);
          editor.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }));
        } catch (e) {}
        setTimeout(function () {
          if ((editor.textContent || '').indexOf(text) < 0) {
            try { document.execCommand('insertText', false, text); } catch (e) {}
          }
          setTimeout(function () {
            ['keydown', 'keypress', 'keyup'].forEach(function (type) {
              editor.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true }));
            });
            setTimeout(function () {
              var cleared = (editor.textContent || '').replace(/[\u200b\u200c\u200d\ufeff]/g, '').trim().length === 0;
              post({ type: 'sent', ok: cleared, note: cleared ? '已发送（编辑器已清空）' : '编辑器未清空，可能未发出', reqId: rid });
            }, 600);
          }, 200);
        }, 200);
      } catch (e) {
        post({ type: 'error', message: String(e), reqId: rid });
      }
    },

    // 拉取当前会话消息气泡（优先依据 isFromMe 类名判断收发方向）
    fetchMessages: function () {
      try {
        var items = [];
        var boxes = document.querySelectorAll('[class*="messageMessageBoxmessageBox"]');
        var classSignal = !!document.querySelector(
          '[class*="messageMessageBoxcontentBox"][class*="isFromMe"]');
        for (var i = 0; i < boxes.length; i++) {
          var b = boxes[i];
          var content = b.querySelector('[class*="messageMessageBoxcontentBox"]');
          var mine = !!(content && /isFromMe/i.test(String(content.className || '')));
          if (!classSignal) {
            var bubble = b.querySelector('[class*="MessageItemTextbubbleContent"]')
              || b.querySelector('[class*="MessageItemEmoji"]')
              || b.querySelector('[class*="FilteredFilteredMessage"]')
              || content || b;
            var rr = bubble.getBoundingClientRect();
            if (rr && rr.width > 0) mine = rr.right > (window.innerWidth * 0.7);
          }
          var textEl = b.querySelector('[class*="TextMessageTexttextInnerContent"]')
            || b.querySelector('[class*="MessageItemTextbubbleTextContent"]');
          var text = textEl ? (textEl.textContent || '').replace(/\s+/g, ' ').trim() : '';
          if (!text) {
            var emoji = b.querySelector('[class*="MessageItemEmoji"]');
            var filtered = b.querySelector('[class*="FilteredFilteredMessage"]');
            if (emoji) text = '[表情]';
            else if (filtered) text = '[分享内容]';
            else continue;
          }
          var timeEl = b.querySelector('[class*="MessageBoxTimetimeLayout"]');
          var timeText = timeEl ? (timeEl.textContent || '').trim() : '';
          items.push({ dir: mine ? 'out' : 'in', text: text, time: timeText });
        }
        post({ type: 'messages', items: items });
      } catch (e) {
        post({ type: 'error', message: String(e) });
      }
    }
  };

  // 文档级去重令牌，用于区分同文档 SPA 路由回调与重新加载
  window.__dywatch_doc = String(Date.now()) + '-' + String(Math.random()).slice(2, 9);

  post({ type: 'ready' });

  function resumePendingAction(a) {
    if (!a || !a.kind || !/^\d+$/.test(String(a.awemeId || ''))) return;
    setTimeout(function () {
      if (a.kind === 'like') ChatBridge.likeVideo(a.awemeId, a.payload, a.reqId);
      else if (a.kind === 'collect') ChatBridge.collectVideo(a.awemeId, a.payload, a.reqId);
      else if (a.kind === 'comments') ChatBridge.fetchComments(a.awemeId);
      else if (a.kind === 'commentsMore') ChatBridge.loadMoreComments(a.awemeId);
      else if (a.kind === 'sendComment') ChatBridge.sendComment(a.awemeId, a.payload, a.reqId);
      else if (a.kind === 'sendCommentReply') ChatBridge.sendCommentReply(a.awemeId,
        a.payload.text, a.payload.commentId, a.payload.replyToReplyId,
        a.payload.name, a.payload.textPrefix, a.reqId);
    }, 800);
  }

  // 跨页待办自续机制：GeckoView 走隔离扩展后台内存，WebView 校验 128-bit 闭包令牌
  try {
    if (window.__dyPendingStore && typeof window.__dyPendingStore.take === 'function') {
      window.__dyPendingStore.take(resumePendingAction);
    } else if (BRIDGE_KEY && BRIDGE_KEY.length >= 16) {
      var raw = sessionStorage.getItem('__dywatch_action');
      if (raw) {
        sessionStorage.removeItem('__dywatch_action');
        var a = JSON.parse(raw);
        if (a && a.auth === BRIDGE_KEY) {
          resumePendingAction(a);
        }
      }
    }
  } catch (e) {}
})();
