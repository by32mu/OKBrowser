package com.bigfre.manager.browser;

/** 注入页面用的脚本常量：视频探测、广告元素点选标记。 */
public final class WebJs {

    public static final String HOME_URL = "file:///android_asset/lb_home.html";

    private WebJs() {
    }

    public static final String MARK_ON = "window.__lbMarkMode=true;";
    public static final String MARK_OFF = "window.__lbMarkMode=false;"
            + "(function(){var e=document.querySelector('.__lbHl');"
            + "if(e&&e.classList){e.classList.remove('__lbHl');}})();";

    /**
     * 取页面上面积最大的可播放 video 的原始分辨率，返回 "宽x高"。
     * 画中画按视频真实比例设置窗口，竖屏视频才不会变形。
     */
    public static final String VIDEO_RATIO = """
            (function(){
              try{
                var vs = document.querySelectorAll('video');
                var best = null, bestArea = 0;
                for (var i = 0; i < vs.length; i++) {
                  var v = vs[i];
                  if (!(v.videoWidth > 0 && v.videoHeight > 0)) { continue; }
                  var r = v.getBoundingClientRect();
                  var area = r.width * r.height;
                  if (area > bestArea) { bestArea = area; best = v; }
                }
                if (!best) { return ''; }
                return best.videoWidth + 'x' + best.videoHeight;
              }catch(e){ return ''; }
            })();
            """;

    /**
     * dvh 兼容垫片：部分 H5 用 --app-h: 100dvh 撑满屏高，WebView 96 不认识 dvh，
     * 变量失效后滚动容器高度为 auto，页面就滑不动。不支持的浏览器改成像素高度。
     */
    public static final String FIX_VIEWPORT = """
            (function(){
              try{
                if (window.__lbVpFix) { return; }
                var d = document.documentElement;
                if (!d) { return; }
                window.__lbVpFix = true;
                if (window.CSS && CSS.supports && CSS.supports('height', '1dvh')) { return; }
                var set = function(){
                  try { d.style.setProperty('--app-h', window.innerHeight + 'px'); } catch (e) {}
                };
                set();
                window.addEventListener('resize', set);
                window.addEventListener('orientationchange', function(){ setTimeout(set, 120); });
                if (window.visualViewport) {
                  window.visualViewport.addEventListener('resize', set);
                }
              }catch(e){}
            })();
            """;

    /**
     * 页面基础脚本：拦截网络请求与 video 元素，上报媒体地址；
     * 同时挂好点选标记的监听（是否生效由 __lbMarkMode 控制，只注入一次）。
     */
    public static final String BASE = """
            (function(){
              if (window.__lbReady) { return; }
              window.__lbReady = true;
              window.__lbMarkMode = false;
              var lbSeen = {};

              // 视频播放时请求全屏，让 WebView 回调 onShowCustomView，
              // 从而接管为我们的播放器（工具条 / 手势亮度音量 / 小窗 / 下载）。
              // 但只接管"用户主动触发"的播放：用 navigator.userActivation.isActive
              // 判断（点过屏幕后约 5 秒内为 true，页面自动播放不会设置它），
              // 避免广告、预览小视频等自动播放被劫持成横屏全屏。
              (function(){
                function lbIsFullscreen(){
                  try {
                    return !!(document.fullscreenElement || document.webkitFullscreenElement
                              || document.mozFullScreenElement);
                  } catch (e) { return false; }
                }
                // 过滤广告/预览小视频：宽或高不足 160px 的不接管
                function lbIsMainVideo(v){
                  try {
                    var w = Math.max(v.videoWidth || 0, v.clientWidth || 0);
                    var h = Math.max(v.videoHeight || 0, v.clientHeight || 0);
                    return w >= 160 && h >= 90;
                  } catch (e) { return false; }
                }
                function lbEnterFullscreen(v){
                  if (!v || lbIsFullscreen()) { return; }
                  try {
                    if (v.webkitRequestFullscreen) { v.webkitRequestFullscreen(); return; }
                  } catch (e) {}
                  try {
                    if (v.requestFullscreen) { var p = v.requestFullscreen(); if (p && p.catch) p.catch(function(){}); return; }
                  } catch (e) {}
                }
                function lbOnPlay(e){
                  try {
                    var v = e.target;
                    if (!v || v.tagName !== 'VIDEO') { return; }
                    var ua = null;
                    try { ua = navigator.userActivation; } catch (e0) {}
                    // 自动播放（无用户激活）不接管
                    if (!(ua && ua.isActive)) { return; }
                    if (!lbIsMainVideo(v)) { return; }
                    lbEnterFullscreen(v);
                  } catch (err) {}
                }
                function lbBindVideo(v){
                  if (!v || v.__lbVideoBound || v.__lbNoAutoFullscreen) { return; }
                  v.__lbVideoBound = true;
                  // 在 play/playing 回调里同步请求全屏，保住用户手势上下文
                  try { v.addEventListener('play', lbOnPlay, true); } catch (e) {}
                  try { v.addEventListener('playing', lbOnPlay, true); } catch (e) {}
                }
                function lbScanVideo(){
                  try {
                    var vs = document.querySelectorAll('video');
                    for (var i = 0; i < vs.length; i++) { lbBindVideo(vs[i]); }
                  } catch (e) {}
                }
                // 捕获阶段监听，页面 stopPropagation 也拦不住；动态插入的 video 交给轮询补绑
                try { document.addEventListener('play', lbOnPlay, true); } catch (e) {}
                try { document.addEventListener('playing', lbOnPlay, true); } catch (e) {}
                setInterval(lbScanVideo, 700);
                lbScanVideo();
              })();

              function lbKindOf(u){
                var lower = u.toLowerCase();
                if (lower.indexOf('blob:') === 0) { return 'blob'; }
                var s = lower.split('#')[0];
                var q = s.indexOf('?');
                if (q > 0) { s = s.substring(0, q); }
                var exts = ['.m3u8','.mp4','.webm','.flv','.m4v','.mov','.mkv','.mpd','.m4s','.mp3','.aac'];
                for (var i = 0; i < exts.length; i++) {
                  var e = exts[i];
                  if (s.length > e.length && s.substring(s.length - e.length) === e) {
                    var k = e.substring(1);
                    if (k === 'm3u8') { return 'hls'; }
                    if (k === 'mpd') { return 'dash'; }
                    if (k === 'm4s') { return 'segment'; }
                    if (k === 'm4v' || k === 'mov') { return 'mp4'; }
                    if (k === 'mp3' || k === 'aac') { return 'audio'; }
                    return k;
                  }
                }
                return 'media';
              }

              function lbReport(u, k){
                if (!u) { return; }
                if (u.indexOf('data:') === 0) { return; }
                if (lbSeen[u]) { return; }
                lbSeen[u] = 1;
                try { LB.media(u, k || ''); } catch (e) {}
              }

              function lbCheck(u){
                if (!u) { return; }
                var k = lbKindOf(u);
                if (k === 'media') { return; }
                lbReport(u, k);
              }

              function lbScan(){
                try {
                  var vs = document.querySelectorAll('video,audio');
                  for (var i = 0; i < vs.length; i++) {
                    var v = vs[i];
                    if (v.currentSrc) { lbCheck(v.currentSrc); }
                    else if (v.src) { lbCheck(v.src); }
                    var ss = v.querySelectorAll('source');
                    for (var j = 0; j < ss.length; j++) {
                      if (ss[j].src) { lbCheck(ss[j].src); }
                    }
                  }
                } catch (e) {}
                try {
                  var es = performance.getEntriesByType('resource');
                  for (var n = 0; n < es.length; n++) { lbCheck(es[n].name); }
                } catch (e) {}
              }

              try {
                if (window.fetch) {
                  var of = window.fetch;
                  window.fetch = function(){
                    try {
                      var a = arguments[0];
                      if (typeof a === 'string') { lbCheck(a); }
                      else if (a && a.url) { lbCheck(a.url); }
                    } catch (e) {}
                    return of.apply(this, arguments);
                  };
                }
              } catch (e) {}
              try {
                var ox = XMLHttpRequest.prototype.open;
                XMLHttpRequest.prototype.open = function(m, u){
                  try { lbCheck(u); } catch (e) {}
                  return ox.apply(this, arguments);
                };
              } catch (e) {}

              try {
                if (window.URL && URL.createObjectURL) {
                  var lbCreate = URL.createObjectURL;
                  URL.createObjectURL = function(blob){
                    var out = lbCreate.call(URL, blob);
                    try {
                      var type = blob && blob.type ? blob.type.toLowerCase() : '';
                      if (type.indexOf('mpegurl') >= 0) {
                        var fr = new FileReader();
                        fr.onload = function(){
                          try { LB.playlist(out, String(fr.result)); } catch (e) {}
                        };
                        fr.readAsText(blob);
                      }
                    } catch (e) {}
                    return out;
                  };
                }
              } catch (e) {}

              try {
                var st = document.createElement('style');
                st.textContent = '.__lbHl{outline:2px solid #F25B5B !important;outline-offset:-2px !important;background:rgba(242,91,91,.12) !important;}';
                (document.head || document.documentElement).appendChild(st);
              } catch (e) {}

              var lbHl = null;
              var lbLastMark = 0;
              var lbTouchX = 0;
              var lbTouchY = 0;
              var lbMoved = false;
              function lbMarkAt(t){
                if (!t) { return; }
                var sel = lbSelector(t);
                if (!sel) { return; }
                var txt = '';
                try { txt = (t.textContent || '').substring(0, 40); } catch (err) {}
                var bl = 0, bt = 0, bw = 0, bh = 0;
                try {
                  var r = t.getBoundingClientRect();
                  bl = r.left; bt = r.top; bw = r.width; bh = r.height;
                } catch (err) {}
                try {
                  LB.markBox(sel, (t.tagName || '').toLowerCase(), txt, bl, bt, bw, bh);
                } catch (err) {
                  try { LB.mark(sel, (t.tagName || '').toLowerCase(), txt); } catch (e) {}
                }
              }
              document.addEventListener('touchstart', function(e){
                if (!window.__lbMarkMode) { return; }
                var t = e.target;
                lbMoved = false;
                try {
                  lbTouchX = e.touches[0].clientX;
                  lbTouchY = e.touches[0].clientY;
                } catch (err) {}
                if (lbHl && lbHl !== t && lbHl.classList) { lbHl.classList.remove('__lbHl'); }
                if (t && t.classList) { lbHl = t; t.classList.add('__lbHl'); }
              }, true);
              document.addEventListener('touchmove', function(e){
                if (!window.__lbMarkMode) { return; }
                try {
                  var dx = e.touches[0].clientX - lbTouchX;
                  var dy = e.touches[0].clientY - lbTouchY;
                  if (dx * dx + dy * dy > 144) { lbMoved = true; }
                } catch (err) {}
              }, true);
              document.addEventListener('touchend', function(e){
                if (!window.__lbMarkMode) { return; }
                if (lbMoved) { return; }
                e.preventDefault();
                e.stopPropagation();
                lbLastMark = Date.now();
                lbMarkAt(e.target);
              }, true);
              document.addEventListener('contextmenu', function(e){
                if (window.__lbMarkMode) { e.preventDefault(); }
              }, true);
              document.addEventListener('click', function(e){
                if (!window.__lbMarkMode) { return; }
                e.preventDefault();
                e.stopPropagation();
                if (Date.now() - lbLastMark < 700) { return; }
                lbMarkAt(e.target);
              }, true);

              function lbSafe(s){
                if (!s) { return false; }
                for (var i = 0; i < s.length; i++) {
                  var c = s.charAt(i);
                  var ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c === '_' || c === '-';
                  if (!ok) { return false; }
                }
                return true;
              }

              function lbSelector(el){
                if (!el || el.nodeType !== 1) { return ''; }
                try {
                  if (el.id && window.CSS && CSS.escape) {
                    var idSel = '#' + CSS.escape(el.id);
                    if (document.querySelectorAll(idSel).length === 1) { return idSel; }
                  }
                } catch (e) {}
                var parts = [];
                var cur = el;
                var guard = 0;
                while (cur && cur.nodeType === 1 && cur !== document.documentElement && guard < 6) {
                  guard++;
                  var p = cur.tagName.toLowerCase();
                  if (typeof cur.className === 'string' && cur.className) {
                    var cs = cur.className.split(' ');
                    var picked = [];
                    for (var i = 0; i < cs.length && picked.length < 2; i++) {
                      var c = cs[i];
                      if (c && c.indexOf('__lb') !== 0 && c.length < 32 && lbSafe(c)) {
                        picked.push(c);
                      }
                    }
                    if (picked.length) { p += '.' + picked.join('.'); }
                  }
                  var parent = cur.parentElement;
                  if (parent) {
                    var idx = 1;
                    var sib = cur;
                    while ((sib = sib.previousElementSibling)) {
                      if (sib.tagName === cur.tagName) { idx++; }
                    }
                    p += ':nth-of-type(' + idx + ')';
                  }
                  parts.unshift(p);
                  var sel = parts.join(' > ');
                  try {
                    if (document.querySelectorAll(sel).length === 1) { return sel; }
                  } catch (e) {}
                  cur = parent;
                }
                return parts.join(' > ');
              }

              function lbWinY(){
                return window.pageYOffset || document.documentElement.scrollTop
                        || document.body.scrollTop || 0;
              }
              // 滚动上报按帧合并：每个 scroll 事件都跨一次 JS 桥会让长页面明显发涩
              var lbScrollY = -1;
              var lbScrollDelta = 0;
              var lbScrollPending = false;
              function lbFlushScroll(){
                lbScrollPending = false;
                var y = lbScrollY < 0 ? lbWinY() : lbScrollY;
                var d = lbScrollDelta;
                lbScrollDelta = 0;
                lbScrollY = -1;
                try { LB.scroll(y, d); } catch (e) {}
              }
              function lbReportScroll(y, d){
                if (typeof y === 'number' && y >= 0) { lbScrollY = y; }
                if (d) { lbScrollDelta += d; }
                if (lbScrollPending) { return; }
                lbScrollPending = true;
                try {
                  requestAnimationFrame(lbFlushScroll);
                } catch (e) {
                  lbFlushScroll();
                }
              }
              try {
                window.addEventListener('scroll', function(){
                  lbReportScroll(lbWinY(), 0);
                }, { passive: true });
              } catch (e) {}
              // 很多 H5 的正文在内部容器里滚，scroll 事件不冒泡但会被捕获阶段收到。
              // 容器只累计增量，窗口位置仍由上面的 window 滚动上报。
              try {
                document.addEventListener('scroll', function(e){
                  try {
                    var t = e.target;
                    if (!t || t.nodeType !== 1 || t === document.body
                            || t === document.documentElement) { return; }
                    var cur = t.scrollTop || 0;
                    var prev = t.__lbLastScrollTop;
                    if (typeof prev !== 'number') {
                      t.__lbLastScrollTop = cur;
                      return;
                    }
                    var delta = cur - prev;
                    t.__lbLastScrollTop = cur;
                    if (Math.abs(delta) < 1) { return; }
                    lbReportScroll(-1, delta);
                  } catch (e) {}
                }, true);
              } catch (e) {}

              setInterval(lbScan, 1500);
              lbScan();
            })();
            """;

    /** 把用户标记的规则注入成样式表（css 由 Java 侧拼好并 JSON 转义）。 */
    public static String applyCss(String quotedCss) {
        return "(function(){var s=document.getElementById('lb-ad-style');"
                + "if(!s){s=document.createElement('style');s.id='lb-ad-style';"
                + "(document.head||document.documentElement).appendChild(s);}"
                + "s.textContent=" + quotedCss + ";})();";
    }
}
