package com.endmce.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Patterns
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * endmce 内置高性能浏览器内核（WebView / Chromium）：
 *  - 每个标签独立 WebView，上限 [MAX_TABS] 个；主页标签不创建 WebView（按需创建，切走暂停 +
 *    降低渲染进程优先级，后台标签不加载，冷启动只恢复 URL/标题，选中时才懒加载）；
 *  - Chromium 高性能配置：硬件加速（应用已开启）、LOAD_DEFAULT 缓存、DOM storage、
 *    offscreenPreRaster、内置缩放、安全浏览、算法暗色、干净 Chrome UA；
 *  - 原生主页（[isHome]）/ 错误页由 Compose UI 绘制，WebView 仅承载真实网页；
 *  - 支持后退/前进/刷新/停止/主页、智能地址/搜索（Bing/Google/DuckDuckGo）、电脑版 UA+视口、
 *    下载（DownloadManager）、`<input type=file>` 文件选择回调、SSL/离线错误处理、渲染进程崩溃自愈、
 *    标签与搜索引擎持久化。
 */
object BrowserHub {
    const val MAX_TABS = 5
    const val FILE_CHOOSER_REQUEST_CODE = 0x4243
    private const val PREF_NAME = "endmce_prefs"
    private const val KEY_TABS = "browserTabs"
    private const val KEY_ACTIVE = "browserTabsActive"
    private const val KEY_ENGINE = "browserEngine"

    val searchEngines: List<String> = listOf("Bing", "Google", "DuckDuckGo")

    class BrowserTab internal constructor(val id: Int) {
        internal var wv: WebView? = null
        var title by mutableStateOf("新标签")
            internal set
        var url by mutableStateOf("")
            internal set
        var isHome by mutableStateOf(true)
            internal set
        var desktop by mutableStateOf(false)
            internal set
        internal var loadStarted = false
        internal var pendingLoad: String? = null
    }

    /** Live Compose state for the active tab. */
    val tabs = mutableStateListOf<BrowserTab>()
    var activeId by mutableIntStateOf(0)
        private set
    val activeIndex: Int get() = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
    val activeTab: BrowserTab? get() = tabs.firstOrNull { it.id == activeId } ?: tabs.firstOrNull()

    var url by mutableStateOf("")
        private set
    var title by mutableStateOf("新标签")
        private set
    var canBack by mutableStateOf(false)
        private set
    var canForward by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(0)
        private set
    var error by mutableStateOf("")
        private set
    var failedUrl by mutableStateOf("")
        private set
    var isHome by mutableStateOf(true)
        private set
    var secure by mutableStateOf(false)
        private set
    var desktopMode by mutableStateOf(false)
        private set
    var engine by mutableIntStateOf(0)
        private set
    var visible by mutableStateOf(false)
        private set

    /** 当前网页中正在播放的可捕获音频（仅 aigei.com 页面，由注入的媒体钩子上报）。 */
    var playingAudio by mutableStateOf<BrowserAudioPlay?>(null)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingJsFetch = ConcurrentHashMap<String, JsFetchCollector>()

    private class JsFetchCollector {
        val out = ByteArrayOutputStream()
        val deferred = CompletableDeferred<ByteArray?>()
    }

    /** 供 [BrowserAudioCapture] 下载音源时读取当前 UA。 */
    fun currentUserAgent(): String = if (activeTab?.desktop == true) DESKTOP_UA else MOBILE_UA

    internal fun isAigeiUrl(u: String?): Boolean {
        if (u.isNullOrBlank()) return false
        val host = try {
            Uri.parse(u).host?.lowercase(Locale.ROOT)
        } catch (_: Throwable) {
            null
        } ?: return false
        return host == "aigei.com" || host.endsWith(".aigei.com")
    }

    private fun onAudioBridgeState(tabId: Int, json: String?) {
        if (json.isNullOrBlank()) return
        val obj = try {
            JSONObject(json)
        } catch (_: Throwable) {
            return
        }
        val playing = obj.optBoolean("playing", false)
        val audioUrl = obj.optString("url", "")
        val audioTitle = obj.optString("title", "")
        val durationMs = obj.optLong("durationMs", 0L)
        mainHandler.post {
            if (tabId != activeId || !visible) return@post
            val t = activeTab ?: return@post
            if (t.isHome || !isAigeiUrl(t.url)) {
                playingAudio = null
                return@post
            }
            if (playing && audioUrl.isNotBlank()) {
                val next = BrowserAudioPlay(audioUrl, audioTitle.ifBlank { "网页音效" }, durationMs)
                if (playingAudio != next) playingAudio = next
            } else if (!playing) {
                val cur = playingAudio
                if (cur != null && (audioUrl.isBlank() || cur.url == audioUrl)) playingAudio = null
            }
        }
    }

    private fun onJsFetchChunk(id: String?, b64: String?, last: Boolean) {
        if (id.isNullOrBlank()) return
        val col = pendingJsFetch[id] ?: return
        try {
            if (!b64.isNullOrEmpty()) {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                synchronized(col.out) { col.out.write(bytes) }
            }
            if (last) {
                val data = synchronized(col.out) { col.out.toByteArray() }
                pendingJsFetch.remove(id)
                col.deferred.complete(data.takeIf { it.isNotEmpty() })
            }
        } catch (_: Throwable) {
            onJsFetchError(id, "decode failed")
        }
    }

    private fun onJsFetchError(id: String?, msg: String?) {
        if (id.isNullOrBlank()) return
        val col = pendingJsFetch.remove(id) ?: return
        col.deferred.complete(null)
    }

    /** 对 blob: / data: 音源用网页上下文 fetch 取字节（阻塞调用，需在 IO 线程）。 */
    fun fetchAudioViaJs(url: String): ByteArray? {
        val wv = activeTab?.wv ?: return null
        val id = "f" + System.nanoTime()
        val col = JsFetchCollector()
        pendingJsFetch[id] = col
        val js = JS_FETCH_AUDIO.replace("__ID__", JSONObject.quote(id)).replace("__URL__", JSONObject.quote(url))
        mainHandler.post {
            try {
                wv.evaluateJavascript(js, null)
            } catch (_: Throwable) {
                onJsFetchError(id, "eval failed")
            }
        }
        return try {
            runBlocking { withTimeoutOrNull(20_000L) { col.deferred.await() } }
        } finally {
            pendingJsFetch.remove(id)
        }
    }

    private class AudioBridge(private val tabId: Int) {
        @JavascriptInterface
        fun onAudioState(json: String?) {
            BrowserHub.onAudioBridgeState(tabId, json)
        }

        @JavascriptInterface
        fun onFetchChunk(id: String?, b64: String?, last: Boolean) {
            BrowserHub.onJsFetchChunk(id, b64, last)
        }

        @JavascriptInterface
        fun onFetchError(id: String?, msg: String?) {
            BrowserHub.onJsFetchError(id, msg)
        }
    }

    /** Flat toast callback installed by [AppState.openBrowser]. */
    var onToast: ((String) -> Unit)? = null

    private var appCtx: Context? = null
    private var prefs: SharedPreferences? = null
    private var hostView: FrameLayout? = null
    private var attachedTabId = 0
    private var nextTabId = 1
    private var lastDesktopViewportTab = -1

    // HTML file chooser bridge: UI registers a launcher, activity recreation keeps the callback here.
    private var pendingFileChooser: ValueCallback<Array<Uri>>? = null
    private var pendingFileChooserMulti = false
    var fileChooserLauncher: ((accept: List<String>, multiple: Boolean) -> Unit)? = null

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"

    private const val DESKTOP_VIEWPORT_JS =
        "(function(){try{var m=document.querySelector('meta[name=\"viewport\"]');" +
            "if(m)m.setAttribute('content','width=980');}catch(e){}})();"

    private const val TARGET_BLANK_JS =
        "(function(){try{var a=document.querySelectorAll('a[target=_blank]');" +
            "for(var i=0;i<a.length;i++)a[i].target='_self';}catch(e){}})();"

    private const val JS_FETCH_AUDIO = """
(function(){
  var id = __ID__;
  var url = __URL__;
  function err(m){ try { __mceAudioBridge.onFetchError(id, String(m)); } catch (e) {} }
  try {
    fetch(url).then(function(r){
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.arrayBuffer();
    }).then(function(buf){
      var u8 = new Uint8Array(buf);
      if (u8.length === 0) { try { __mceAudioBridge.onFetchChunk(id, '', true); } catch (e) {} return; }
      var chunk = 16384;
      for (var i = 0; i < u8.length; i += chunk) {
        var end = Math.min(i + chunk, u8.length);
        var s = '';
        for (var j = i; j < end; j++) s += String.fromCharCode(u8[j]);
        __mceAudioBridge.onFetchChunk(id, btoa(s), end >= u8.length);
      }
    }).catch(function(e){ err(e && e.message ? e.message : e); });
  } catch (e) { err(e); }
})();
"""

    private const val AIGEI_AUDIO_HOOK_JS = """
(function(){
  try {
    if (window.__mceAudioHooked) { if (window.__mceAudioTick) window.__mceAudioTick(); return; }
    window.__mceAudioHooked = true;
    var bridge = window.__mceAudioBridge;
    if (!bridge) return;
    var tracked = [];
    var lastKey = '';
    var lastClickTitle = '';
    var lastClickAt = 0;
    function isPlaying(el) {
      try { return !!(el && !el.paused && !el.ended && (el.currentSrc || el.src)); } catch (e) { return false; }
    }
    function audioName(el) {
      try {
        var u = (el && (el.currentSrc || el.src)) || '';
        if (u.indexOf('blob:') === 0 || u.indexOf('data:') === 0) return '';
        var p = u.split('?')[0].split('#')[0];
        var base = p.substring(p.lastIndexOf('/') + 1);
        try { base = decodeURIComponent(base); } catch (e) {}
        base = base.replace(/\.[a-zA-Z0-9]+$/, '');
        if (base && !/^[0-9a-fA-F]{16,}$/.test(base)) return base;
      } catch (e) {}
      return '';
    }
    function pageName() {
      try {
        var boxes = document.querySelectorAll('.audio-item-box');
        for (var i = 0; i < boxes.length; i++) {
          var cls = String(boxes[i].className || '');
          if (/(^|[-_ ])(playing|is-playing|current|active)([-_ ]|$)/i.test(cls)) {
            var unit = boxes[i].closest ? boxes[i].closest('.js-unit-container') : null;
            if (!unit) unit = boxes[i].parentElement;
            if (unit) {
              var tt = unit.querySelector('.title-name');
              if (tt && tt.textContent && tt.textContent.trim()) return tt.textContent.trim();
            }
          }
        }
      } catch (e) {}
      try {
        var t = String(document.title || '').split(/[_|]/)[0].trim();
        if (t) return t;
      } catch (e) {}
      return '网页音效';
    }
    function report(el) {
      try {
        if (!isPlaying(el)) return;
        var u = el.currentSrc || el.src || '';
        if (!u) return;
        var d = 0;
        try { if (isFinite(el.duration) && el.duration > 0) d = Math.round(el.duration * 1000); } catch (e) {}
        var title = audioName(el);
        if (!title) {
          if (lastClickTitle && (Date.now() - lastClickAt) < 60000) title = lastClickTitle;
          else title = pageName();
        }
        var key = u + '|' + title + '|' + d;
        if (key === lastKey) return;
        lastKey = key;
        bridge.onAudioState(JSON.stringify({ playing: true, url: u, title: title, durationMs: d }));
      } catch (e) {}
    }
    function stopped(el) {
      try {
        var u = (el && (el.currentSrc || el.src)) || '';
        if (isPlaying(el)) return;
        var any = false;
        var all = document.querySelectorAll('audio,video');
        for (var i = 0; i < all.length; i++) if (isPlaying(all[i])) any = true;
        for (var i = 0; i < tracked.length; i++) if (isPlaying(tracked[i])) any = true;
        if (!any) {
          lastKey = '';
          bridge.onAudioState(JSON.stringify({ playing: false, url: u, title: '', durationMs: 0 }));
        }
      } catch (e) {}
    }
    function attach(el) {
      try {
        if (!el || el.__mceAudioAttached) return;
        el.__mceAudioAttached = true;
        tracked.push(el);
        el.addEventListener('playing', function(){ report(el); });
        el.addEventListener('play', function(){ setTimeout(function(){ report(el); }, 80); });
        el.addEventListener('pause', function(){ stopped(el); });
        el.addEventListener('ended', function(){ stopped(el); });
        el.addEventListener('emptied', function(){ stopped(el); });
      } catch (e) {}
    }
    try {
      var nativePlay = HTMLMediaElement.prototype.play;
      HTMLMediaElement.prototype.play = function() {
        var self = this;
        attach(self);
        var r = nativePlay.apply(self, arguments);
        setTimeout(function(){ report(self); }, 100);
        setTimeout(function(){ report(self); }, 450);
        return r;
      };
    } catch (e) {}
    try {
      if (window.Audio) {
        var NativeAudio = window.Audio;
        var WrappedAudio = function(src) {
          var el = (src === undefined || src === null) ? new NativeAudio() : new NativeAudio(src);
          attach(el);
          return el;
        };
        WrappedAudio.prototype = NativeAudio.prototype;
        window.Audio = WrappedAudio;
      }
    } catch (e) {}
    try {
      document.addEventListener('play', function(ev) {
        var el = ev.target;
        if (el && el.tagName && (el.tagName === 'AUDIO' || el.tagName === 'VIDEO')) {
          attach(el);
          setTimeout(function(){ report(el); }, 60);
        }
      }, true);
    } catch (e) {}
    try {
      document.addEventListener('click', function(ev) {
        try {
          var t = ev.target;
          var box = t && t.closest ? t.closest('.unit-container') : null;
          if (box) {
            var tt = box.querySelector('.title-name');
            if (tt && tt.textContent) {
              var s = String(tt.textContent).split(/[;；]/)[0].trim();
              if (s) { lastClickTitle = s.slice(0, 40); lastClickAt = Date.now(); }
            }
          }
        } catch (e2) {}
      }, true);
    } catch (e) {}
    window.__mceAudioTick = function() {
      try {
        var all = document.querySelectorAll('audio,video');
        var found = null;
        for (var i = 0; i < all.length; i++) {
          attach(all[i]);
          if (isPlaying(all[i])) found = all[i];
        }
        if (!found) for (var i = 0; i < tracked.length; i++) if (isPlaying(tracked[i])) { found = tracked[i]; break; }
        if (found) {
          report(found);
        } else if (lastKey !== '') {
          lastKey = '';
          bridge.onAudioState(JSON.stringify({ playing: false, url: '', title: '', durationMs: 0 }));
        }
      } catch (e) {}
    };
    setInterval(window.__mceAudioTick, 800);
    window.__mceAudioTick();
  } catch (e) {}
})();
"""

    private fun toast(msg: String) {
        try {
            onToast?.invoke(msg)
        } catch (_: Throwable) {
        }
    }

    private fun init(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        if (appCtx == null) {
            appCtx = app
            prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            WebView.setWebContentsDebuggingEnabled(false)
            engine = (prefs?.getInt(KEY_ENGINE, 0) ?: 0).coerceIn(0, searchEngines.size - 1)
        }
    }

    /** Called by AppState when navigating to the built-in browser screen. */
    fun open(ctx: Context, initialUrl: String? = null) {
        init(ctx)
        visible = true
        ensureTabs()
        val target = initialUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { toUrl(it) }
        if (target != null) {
            val t = activeTab
            if (t != null) {
                t.isHome = false
                t.url = target
                t.title = hostOf(target) ?: "新标签"
                t.pendingLoad = target
                t.loadStarted = false
            }
        }
        syncActiveState()
        resumeTimers()
        hostView?.let { f ->
            f.context?.let { attachHost(f, it) }
        }
    }

    /** Called when leaving the browser screen (keeps tabs for re-open, pauses rendering/timers). */
    fun close() {
        visible = false
        playingAudio = null
        if (hasPendingFileChooser()) cancelFileChooser()
        saveTabs(true)
        try {
            activeTab?.wv?.onPause()
        } catch (_: Throwable) {
        }
        pauseTimers()
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
    }

    private fun pauseTimers() {
        tabs.forEach { t ->
            try {
                t.wv?.pauseTimers()
            } catch (_: Throwable) {
            }
        }
    }

    private fun resumeTimers() {
        tabs.forEach { t ->
            try {
                t.wv?.resumeTimers()
            } catch (_: Throwable) {
            }
        }
    }

    fun onAppBackground() {
        if (tabs.isEmpty()) return
        saveTabs(true)
        tabs.forEach { t ->
            try {
                t.wv?.onPause()
            } catch (_: Throwable) {
            }
        }
        pauseTimers()
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
    }

    fun onAppResume() {
        if (tabs.isEmpty()) return
        resumeTimers()
        if (visible) {
            try {
                activeTab?.wv?.onResume()
            } catch (_: Throwable) {
            }
        } else {
            try {
                activeTab?.wv?.onPause()
            } catch (_: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------------ tabs

    private fun freshHomeTab(): BrowserTab = BrowserTab(nextTabId++).apply {
        title = "新标签"
        isHome = true
        url = ""
    }

    private fun ensureTabs() {
        if (tabs.isNotEmpty()) {
            if (activeTab == null) activeId = tabs[0].id
            return
        }
        val p = prefs
        val raw = p?.getString(KEY_TABS, null)
        if (!raw.isNullOrBlank() && tabs.isEmpty()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until minOf(arr.length(), MAX_TABS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val t = BrowserTab(nextTabId++)
                    val u = o.optString("url", "")
                    t.url = u
                    t.title = o.optString("title", "").ifBlank { if (u.isBlank()) "新标签" else (hostOf(u) ?: "新标签") }
                    t.desktop = o.optBoolean("desktop", false)
                    t.isHome = u.isBlank()
                    tabs.add(t)
                }
            } catch (_: Throwable) {
                tabs.clear()
            }
        }
        if (tabs.isEmpty()) {
            val t = freshHomeTab()
            tabs.add(t)
            activeId = t.id
        } else {
            val ai = (p?.getInt(KEY_ACTIVE, 0) ?: 0).coerceIn(0, tabs.size - 1)
            activeId = tabs[ai].id
        }
    }

    private fun saveTabs(commit: Boolean = false) {
        val p = prefs ?: return
        try {
            val arr = JSONArray()
            tabs.forEach { t ->
                arr.put(
                    JSONObject().apply {
                        put("url", if (t.isHome) "" else t.url)
                        put("title", t.title)
                        put("desktop", t.desktop)
                    },
                )
            }
            val ai = tabs.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            val e = p.edit()
                .putString(KEY_TABS, arr.toString())
                .putInt(KEY_ACTIVE, ai)
            if (commit) e.commit() else e.apply()
        } catch (_: Throwable) {
        }
    }

    private fun syncActiveState() {
        playingAudio = null
        val t = activeTab
        if (t == null) {
            url = ""
            title = "新标签"
            canBack = false
            canForward = false
            loading = false
            progress = 0
            error = ""
            failedUrl = ""
            isHome = true
            secure = false
            desktopMode = false
            return
        }
        url = if (t.isHome) "" else t.url
        title = t.title
        isHome = t.isHome
        desktopMode = t.desktop
        secure = !t.isHome && t.url.startsWith("https://", true)
        loading = false
        progress = 0
        error = ""
        failedUrl = ""
        val wv = t.wv
        canBack = wv?.canGoBack() == true
        canForward = wv?.canGoForward() == true
    }

    fun selectTab(index: Int) {
        val t = tabs.getOrNull(index) ?: return
        if (t.id != activeId) {
            activeTab?.wv?.let { w ->
                try {
                    w.onPause()
                    w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false)
                } catch (_: Throwable) {
                }
            }
            activeId = t.id
        }
        syncActiveState()
        hostView?.let { attachHost(it, it.context) }
        saveTabs()
    }

    fun newTab(url: String? = null): Boolean {
        if (tabs.size >= MAX_TABS) {
            toast("最多 $MAX_TABS 个浏览器标签")
            return false
        }
        val t = BrowserTab(nextTabId++)
        val target = url?.trim()?.takeIf { it.isNotEmpty() }?.let { toUrl(it) }
        if (target != null) {
            t.isHome = false
            t.url = target
            t.title = hostOf(target) ?: "新标签"
            t.pendingLoad = target
        } else {
            t.isHome = true
            t.url = ""
            t.title = "新标签"
        }
        try {
            activeTab?.wv?.let { w ->
                w.onPause()
                w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false)
            }
        } catch (_: Throwable) {
        }
        tabs.add(t)
        activeId = t.id
        syncActiveState()
        hostView?.let { attachHost(it, it.context) }
        saveTabs()
        return true
    }

    fun closeTab(index: Int) {
        val t = tabs.getOrNull(index) ?: return
        val wasActive = t.id == activeId
        tabs.removeAt(index)
        destroyTabWebView(t)
        if (tabs.isEmpty()) {
            val nt = freshHomeTab()
            tabs.add(nt)
            activeId = nt.id
            hostView?.let { attachHost(it, it.context) }
            syncActiveState()
            saveTabs()
            return
        }
        if (wasActive) {
            val ni = index.coerceIn(0, tabs.size - 1)
            activeId = tabs[ni].id
            syncActiveState()
            hostView?.let { attachHost(it, it.context) }
        } else {
            // active tab unchanged; ensure host still shows it
            hostView?.let { attachHost(it, it.context) }
        }
        saveTabs()
    }

    private fun destroyTabWebView(t: BrowserTab) {
        val wv = t.wv ?: return
        t.wv = null
        t.loadStarted = false
        t.pendingLoad = null
        try {
            (wv.parent as? ViewGroup)?.removeView(wv)
        } catch (_: Throwable) {
        }
        try {
            wv.stopLoading()
        } catch (_: Throwable) {
        }
        try {
            wv.setWebChromeClient(null)
            wv.setWebViewClient(WebViewClient())
            wv.destroy()
        } catch (_: Throwable) {
        }
        if (attachedTabId == t.id) attachedTabId = 0
    }

    // ------------------------------------------------------------- webviews

    private fun tabOf(view: WebView?): BrowserTab? = if (view == null) null else tabs.firstOrNull { it.wv === view }

    private fun isActive(view: WebView?): Boolean = tabOf(view)?.id == activeId

    private fun applyPageMode(tab: BrowserTab, wv: WebView, desktop: Boolean) {
        try {
            val s = wv.settings
            s.userAgentString = if (desktop) DESKTOP_UA else MOBILE_UA
            s.useWideViewPort = desktop
            s.loadWithOverviewMode = desktop
            s.textZoom = 100
        } catch (_: Throwable) {
        }
    }

    private fun ensureWv(tab: BrowserTab, ctx: Context): WebView? {
        tab.wv?.let { return it }
        return try {
            val wv = createWebView(ctx.applicationContext ?: ctx, tab)
            tab.wv = wv
            wv
        } catch (e: Throwable) {
            error = "浏览器内核不可用：${e.message ?: "WebView 初始化失败"}"
            loading = false
            progress = 0
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context, tab: BrowserTab): WebView {
        val wv = WebView(context)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        wv.setBackgroundColor(0xFF0B0E13.toInt())
        wv.overScrollMode = ViewGroup.OVER_SCROLL_NEVER
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        @Suppress("DEPRECATION")
        s.databaseEnabled = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.loadsImagesAutomatically = true
        s.blockNetworkImage = false
        s.useWideViewPort = false
        s.loadWithOverviewMode = false
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.setSupportZoom(true)
        s.mediaPlaybackRequiresUserGesture = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.setGeolocationEnabled(false)
        if (Build.VERSION.SDK_INT >= 26) s.safeBrowsingEnabled = true
        if (Build.VERSION.SDK_INT >= 33) s.setAlgorithmicDarkeningAllowed(true)
        try {
            s.offscreenPreRaster = true
        } catch (_: Throwable) {
        }
        s.userAgentString = if (tab.desktop) DESKTOP_UA else MOBILE_UA
        s.textZoom = 100
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        } catch (_: Throwable) {
        }
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        try {
            wv.addJavascriptInterface(AudioBridge(tab.id), "__mceAudioBridge")
        } catch (_: Throwable) {
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url ?: return false
                val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return false
                if (scheme == "http" || scheme == "https") return false
                // 外部 scheme（mailto / tel / intent / market 等）交给系统处理
                return try {
                    val intent = if (scheme == "intent") {
                        Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                    } else {
                        Intent(Intent.ACTION_VIEW, u)
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    view.context.startActivity(intent)
                    true
                } catch (_: Throwable) {
                    toast("无法打开该链接")
                    true
                }
            }

            override fun onPageStarted(view: WebView, u: String?, favicon: android.graphics.Bitmap?) {
                val t = tabOf(view) ?: return
                val shown = if (u.isNullOrBlank() || u == "about:blank") "" else u
                if (shown.isNotEmpty()) {
                    t.isHome = false
                    t.url = shown
                    if (!shown.startsWith("data:", true)) t.title = hostOf(shown) ?: "新标签"
                }
                if (isActive(view)) {
                    if (shown.isNotEmpty()) {
                        url = shown
                        secure = shown.startsWith("https://", true)
                        isHome = false
                    }
                    loading = shown.isNotEmpty()
                    progress = 0
                    error = ""
                    failedUrl = ""
                    playingAudio = null
                }
                refreshHistory(view)
            }

            override fun onPageFinished(view: WebView, u: String?) {
                val t = tabOf(view)
                val isHttp = !u.isNullOrBlank() && (u.startsWith("http://", true) || u.startsWith("https://", true))
                if (t != null) {
                    if (isHttp) {
                        t.isHome = false
                        t.url = u
                        t.title = (view.title ?: "").trim().ifBlank { hostOf(u) ?: "新标签" }
                    } else if (u == "about:blank") {
                        t.isHome = true
                        t.url = ""
                        t.title = "新标签"
                    }
                }
                if (isActive(view)) {
                    if (t != null) {
                        title = t.title
                        isHome = t.isHome
                        url = if (t.isHome) "" else t.url
                        secure = !t.isHome && t.url.startsWith("https://", true)
                    }
                    loading = false
                    progress = 100
                }
                refreshHistory(view)
                try {
                    view.evaluateJavascript(TARGET_BLANK_JS, null)
                } catch (_: Throwable) {
                }
                if (isHttp && isAigeiUrl(u)) {
                    try {
                        view.evaluateJavascript(AIGEI_AUDIO_HOOK_JS, null)
                    } catch (_: Throwable) {
                    }
                    view.postDelayed({
                        try {
                            if (t != null && !t.isHome && isAigeiUrl(t.url)) {
                                view.evaluateJavascript(AIGEI_AUDIO_HOOK_JS, null)
                            }
                        } catch (_: Throwable) {
                        }
                    }, 900)
                }
                if (t != null && t.desktop && isHttp) {
                    try {
                        view.evaluateJavascript(DESKTOP_VIEWPORT_JS, null)
                        if (lastDesktopViewportTab != t.id + 100000) {
                            lastDesktopViewportTab = t.id + 100000
                        }
                    } catch (_: Throwable) {
                    }
                    view.postDelayed({
                        try {
                            if (t.desktop && !t.isHome) view.evaluateJavascript(DESKTOP_VIEWPORT_JS, null)
                        } catch (_: Throwable) {
                        }
                    }, 650)
                }
                saveTabs()
            }

            override fun doUpdateVisitedHistory(view: WebView?, u: String?, isReload: Boolean) {
                refreshHistory(view)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceError) {
                if (!request.isForMainFrame) return
                val t = tabOf(view)
                val failed = request.url?.toString().orEmpty()
                if (t != null) {
                    t.pendingLoad = null
                }
                if (isActive(view)) {
                    loading = false
                    progress = 0
                    failedUrl = failed
                    val desc = (err.description ?: "").toString().trim()
                    error = if (desc.isNotEmpty()) "无法打开网页（$desc）" else "无法打开网页（网络错误）"
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, sslError: android.net.http.SslError) {
                handler.cancel()
                if (isActive(view)) {
                    loading = false
                    progress = 0
                    failedUrl = sslError.url.orEmpty()
                    error = "SSL 证书错误，已阻止加载"
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val t = tabOf(view)
                if (t == null) return true
                val wasActive = t.id == activeId
                val pendingUrl = if (t.isHome) null else t.url.takeIf { it.isNotBlank() }
                destroyTabWebView(t)
                if (wasActive) {
                    loading = false
                    progress = 0
                    if (!t.isHome) {
                        failedUrl = t.url
                        error = "页面渲染进程异常，已重置（可点击重试）"
                    }
                }
                // 重建 WebView，留待用户重试或重新加载
                if (!t.isHome && pendingUrl != null) t.pendingLoad = pendingUrl
                if (wasActive) {
                    hostView?.let { f ->
                        f.post {
                            attachHost(f, f.context)
                        }
                    }
                }
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!isActive(view)) return
                val p = newProgress.coerceIn(0, 100)
                if (p == 100 || abs(p - progress) >= 5) {
                    progress = p
                    if (p >= 100) loading = false
                }
            }

            override fun onReceivedTitle(view: WebView, t: String?) {
                val tab = tabOf(view) ?: return
                val u = view.url
                if (u.isNullOrBlank() || (!u.startsWith("http://", true) && !u.startsWith("https://", true))) return
                val shown = (t ?: "").trim().ifBlank { hostOf(u) ?: "新标签" }
                tab.title = shown
                if (isActive(view)) title = shown
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                if (filePathCallback == null) return false
                try {
                    pendingFileChooser?.onReceiveValue(null)
                } catch (_: Throwable) {
                }
                pendingFileChooser = filePathCallback
                pendingFileChooserMulti =
                    fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                val accept = fileChooserParams?.acceptTypes?.toList() ?: emptyList()
                val launch = fileChooserLauncher
                if (launch == null) {
                    pendingFileChooser = null
                    pendingFileChooserMulti = false
                    try {
                        filePathCallback.onReceiveValue(null)
                    } catch (_: Throwable) {
                    }
                    return false
                }
                return try {
                    launch.invoke(accept, pendingFileChooserMulti)
                    true
                } catch (_: Throwable) {
                    pendingFileChooser = null
                    pendingFileChooserMulti = false
                    try {
                        filePathCallback.onReceiveValue(null)
                    } catch (_: Throwable) {
                    }
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                callback?.invoke(origin, false, false)
            }
        }

        wv.setDownloadListener(DownloadListener { u, ua, contentDisposition, mimeType, _ ->
            try {
                if (u.isNullOrBlank() || !(u.startsWith("http://", true) || u.startsWith("https://", true))) {
                    toast("该链接不支持直接下载")
                    return@DownloadListener
                }
                val fn = URLUtil.guessFileName(u, contentDisposition, mimeType)
                val req = android.app.DownloadManager.Request(Uri.parse(u))
                try {
                    CookieManager.getInstance().getCookie(u)?.takeIf { it.isNotBlank() }?.let {
                        req.addRequestHeader("Cookie", it)
                    }
                    if (!ua.isNullOrBlank()) req.addRequestHeader("User-Agent", ua)
                } catch (_: Throwable) {
                }
                if (!mimeType.isNullOrBlank()) req.setMimeType(mimeType)
                req.setTitle(fn)
                req.setDescription("浏览器下载")
                req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? android.app.DownloadManager
                if (dm == null) {
                    toast("下载服务不可用")
                    return@DownloadListener
                }
                try {
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fn)
                    dm.enqueue(req)
                } catch (_: Throwable) {
                    val req2 = android.app.DownloadManager.Request(Uri.parse(u))
                    try {
                        CookieManager.getInstance().getCookie(u)?.takeIf { it.isNotBlank() }?.let {
                            req2.addRequestHeader("Cookie", it)
                        }
                        if (!ua.isNullOrBlank()) req2.addRequestHeader("User-Agent", ua)
                    } catch (_: Throwable) {
                    }
                    req2.setTitle(fn)
                    req2.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    req2.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fn)
                    dm.enqueue(req2)
                }
                toast("开始下载：$fn")
            } catch (e: Throwable) {
                toast("下载失败：${e.message ?: "未知错误"}")
            }
        })
        return wv
    }

    private fun refreshHistory(view: WebView?) {
        if (view == null || !isActive(view)) return
        try {
            canBack = view.canGoBack()
            canForward = view.canGoForward()
        } catch (_: Throwable) {
        }
    }

    private fun loadWhenSized(wv: WebView, url: String) {
        var tries = 40
        val run = object : Runnable {
            override fun run() {
                val launch = {
                    try {
                        wv.loadUrl(url)
                    } catch (_: Throwable) {
                    }
                }
                if (wv.width > 0 && wv.height > 0) launch()
                else if (tries-- > 0) wv.postDelayed(this, 50)
                else launch()
            }
        }
        wv.post(run)
    }

    internal fun obtainHost(ctx: Context): FrameLayout {
        init(ctx)
        ensureTabs()
        val f = FrameLayout(ctx)
        f.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        hostView = f
        attachedTabId = 0
        syncActiveState()
        attachHost(f, ctx)
        return f
    }

    internal fun syncHost(f: FrameLayout) {
        hostView = f
        attachHost(f, f.context)
    }

    internal fun releaseHost(f: FrameLayout) {
        // 旧 host 的延迟 dispose（页面退出动画）不能影响已绑定到新 host 的 WebView。
        if (hostView !== f) {
            try {
                f.removeAllViews()
            } catch (_: Throwable) {
            }
            return
        }
        try {
            activeTab?.wv?.onPause()
        } catch (_: Throwable) {
        }
        try {
            f.removeAllViews()
        } catch (_: Throwable) {
        }
        hostView = null
        attachedTabId = 0
    }

    private fun attachHost(f: FrameLayout, ctx: Context?) {
        val t = activeTab ?: return
        val context = ctx ?: f.context ?: appCtx ?: return
        val existing = t.wv
        // 主页标签不创建 WebView（按需创建，主页由 Compose 原生绘制）
        if (existing == null && t.isHome && t.pendingLoad == null) {
            if (f.childCount > 0) f.removeAllViews()
            attachedTabId = t.id
            canBack = false
            canForward = false
            return
        }
        val wv = existing ?: ensureWv(t, context) ?: return
        if (attachedTabId == t.id && f.childCount == 1 && f.getChildAt(0) === wv) {
            try {
                wv.onResume()
                wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            } catch (_: Throwable) {
            }
            refreshHistory(wv)
            startPendingLoad(t, wv)
            return
        }
        try {
            f.removeAllViews()
            (wv.parent as? ViewGroup)?.removeView(wv)
            f.addView(
                wv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        } catch (_: Throwable) {
            return
        }
        attachedTabId = t.id
        tabs.forEach { other ->
            if (other.id != t.id) {
                other.wv?.let { w ->
                    try {
                        w.onPause()
                        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        try {
            wv.onResume()
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        } catch (_: Throwable) {
        }
        refreshHistory(wv)
        startPendingLoad(t, wv)
    }

    private fun startPendingLoad(t: BrowserTab, wv: WebView) {
        if (t.loadStarted) return
        val pending = t.pendingLoad ?: if (!t.isHome && t.url.isNotBlank()) t.url else null
        if (pending == null) return
        t.pendingLoad = null
        t.loadStarted = true
        applyPageMode(t, wv, t.desktop)
        loadWhenSized(wv, pending)
    }

    // ---------------------------------------------------------- navigation

    private fun hostOf(u: String?): String? {
        if (u.isNullOrBlank()) return null
        return try {
            Uri.parse(u).host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    fun currentHost(): String = hostOf(url).orEmpty()

    fun toUrl(inputRaw: String): String? {
        val input = inputRaw.trim()
        if (input.isEmpty()) return null
        val low = input.lowercase(Locale.ROOT)
        if (low.startsWith("https://") || low.startsWith("http://")) return input
        if (low.startsWith("file://") || low.startsWith("javascript:") || low.startsWith("intent:")) return null
        val looksUrl = !input.contains(' ') && (
            Patterns.WEB_URL.matcher(input).matches() ||
                input.startsWith("localhost", true) ||
                Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$").matches(input)
            )
        if (looksUrl) return "https://$input"
        val q = try {
            URLEncoder.encode(input, "UTF-8")
        } catch (_: Throwable) {
            input
        }
        return when (engine) {
            1 -> "https://www.google.com/search?q=$q"
            2 -> "https://duckduckgo.com/?q=$q"
            else -> "https://cn.bing.com/search?q=$q"
        }
    }

    fun navigate(inputRaw: String) {
        val target = toUrl(inputRaw) ?: return
        val t = activeTab ?: return
        val ctx = appCtx ?: return
        error = ""
        failedUrl = ""
        t.isHome = false
        t.url = target
        t.title = hostOf(target) ?: "新标签"
        url = target
        title = t.title
        isHome = false
        secure = target.startsWith("https://", true)
        loading = true
        progress = 0
        val wv = t.wv ?: ensureWv(t, ctx)
        if (wv == null) return
        t.pendingLoad = null
        t.loadStarted = true
        applyPageMode(t, wv, t.desktop)
        hostView?.let { f ->
            attachHost(f, f.context)
        }
        try {
            wv.onResume()
        } catch (_: Throwable) {
        }
        if (wv.width > 0 && wv.height > 0) {
            try {
                wv.loadUrl(target)
            } catch (_: Throwable) {
            }
        } else {
            loadWhenSized(wv, target)
        }
        saveTabs()
    }

    fun goBack() {
        val wv = activeTab?.wv ?: return
        try {
            if (wv.canGoBack()) {
                wv.goBack()
                refreshHistory(wv)
            }
        } catch (_: Throwable) {
        }
    }

    fun goForward() {
        val wv = activeTab?.wv ?: return
        try {
            if (wv.canGoForward()) {
                wv.goForward()
                refreshHistory(wv)
            }
        } catch (_: Throwable) {
        }
    }

    fun reload() {
        val t = activeTab ?: return
        if (t.isHome) return
        error = ""
        failedUrl = ""
        loading = true
        progress = 0
        try {
            t.wv?.reload()
        } catch (_: Throwable) {
        }
    }

    fun retry() {
        val t = activeTab ?: return
        val target = when {
            failedUrl.isNotBlank() -> failedUrl
            !t.isHome && t.url.isNotBlank() -> t.url
            else -> ""
        }
        if (target.isNotBlank()) {
            navigate(target)
        } else {
            reload()
        }
    }

    fun stop() {
        try {
            activeTab?.wv?.stopLoading()
        } catch (_: Throwable) {
        }
        loading = false
    }

    fun goHome() {
        val t = activeTab ?: return
        try {
            t.wv?.stopLoading()
            t.wv?.clearHistory()
            t.wv?.onPause()
        } catch (_: Throwable) {
        }
        t.isHome = true
        t.url = ""
        t.title = "新标签"
        t.loadStarted = false
        t.pendingLoad = null
        url = ""
        title = "新标签"
        isHome = true
        loading = false
        progress = 0
        error = ""
        failedUrl = ""
        canBack = false
        canForward = false
        secure = false
        playingAudio = null
        saveTabs()
        hostView?.let { f ->
            if (f.childCount > 0) f.removeAllViews()
        }
        attachedTabId = 0
    }

    fun toggleDesktop() {
        val t = activeTab ?: return
        t.desktop = !t.desktop
        desktopMode = t.desktop
        val wv = t.wv
        if (wv != null) {
            applyPageMode(t, wv, t.desktop)
            if (!t.isHome) {
                error = ""
                failedUrl = ""
                loading = true
                progress = 0
                try {
                    wv.onResume()
                    wv.reload()
                } catch (_: Throwable) {
                }
            }
        }
        saveTabs()
        toast(if (t.desktop) "已切换为电脑版" else "已切换为手机版")
    }

    fun setSearchEngine(index: Int) {
        engine = index.coerceIn(0, searchEngines.size - 1)
        prefs?.edit()?.putInt(KEY_ENGINE, engine)?.apply()
    }

    fun clearBrowsingData() {
        val ctx = appCtx ?: return
        try {
            WebStorage.getInstance().deleteAllData()
        } catch (_: Throwable) {
        }
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
        try {
            WebViewDatabase.getInstance(ctx).clearFormData()
            WebViewDatabase.getInstance(ctx).clearHttpAuthUsernamePassword()
        } catch (_: Throwable) {
        }
        tabs.forEach { t ->
            try {
                t.wv?.clearCache(true)
                if (t.wv != null && !t.isHome) {
                    t.wv?.clearHistory()
                    t.wv?.reload()
                }
            } catch (_: Throwable) {
            }
        }
        toast("已清除缓存与 Cookie")
    }

    fun openExternal(): Boolean {
        val target = when {
            failedUrl.isNotBlank() -> failedUrl
            !isHome && url.isNotBlank() -> url
            else -> ""
        }
        if (target.isBlank()) return false
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(target))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appCtx?.startActivity(i) ?: return false
            true
        } catch (_: Throwable) {
            toast("没有可用的系统浏览器")
            false
        }
    }

    /** Returns true when handled by going back inside the active WebView. */
    fun handleBack(): Boolean {
        val wv = activeTab?.wv
        if (wv != null && wv.canGoBack()) {
            try {
                wv.goBack()
                refreshHistory(wv)
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }

    // -------------------------------------------------------- file chooser

    private fun chooserMime(accept: List<String>): String {
        val first = accept.firstOrNull { it.contains('/') && !it.contains(',') }?.trim()
        return if (first != null && first != "*/*") first else "*/*"
    }

    /**
     * Launch the system document picker with the Activity's startActivityForResult so the
     * result is delivered to the recreated Activity even if an OEM picker finishes it.
     * Uses ACTION_OPEN_DOCUMENT to avoid photo-picker interception of GET_CONTENT.
     */
    fun launchFileChooser(activity: Activity, accept: List<String>, multiple: Boolean): Boolean {
        if (pendingFileChooser == null) return false
        val mime = chooserMime(accept)
        val docIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        return try {
            activity.startActivityForResult(docIntent, FILE_CHOOSER_REQUEST_CODE)
            true
        } catch (_: Throwable) {
            try {
                val getIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                activity.startActivityForResult(getIntent, FILE_CHOOSER_REQUEST_CODE)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun collectFileChooserUris(data: Intent?): List<Uri>? {
        if (data == null) return null
        val out = ArrayList<Uri>()
        try {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { out.add(it) }
                }
            }
        } catch (_: Throwable) {
        }
        if (out.isEmpty()) {
            try {
                data.data?.let { out.add(it) }
            } catch (_: Throwable) {
            }
        }
        return out.ifEmpty { null }
    }

    fun hasPendingFileChooser(): Boolean = pendingFileChooser != null

    fun onFileChooserResult(uris: List<Uri>?) {
        val cb = pendingFileChooser
        val multi = pendingFileChooserMulti
        pendingFileChooser = null
        pendingFileChooserMulti = false
        if (cb == null) return
        try {
            if (uris.isNullOrEmpty()) cb.onReceiveValue(null)
            else cb.onReceiveValue((if (multi) uris else uris.take(1)).toTypedArray())
        } catch (_: Throwable) {
        }
    }

    fun cancelFileChooser() {
        val cb = pendingFileChooser
        pendingFileChooser = null
        pendingFileChooserMulti = false
        try {
            cb?.onReceiveValue(null)
        } catch (_: Throwable) {
        }
    }
}
