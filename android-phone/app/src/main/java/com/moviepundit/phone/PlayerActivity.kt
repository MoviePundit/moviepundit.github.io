package com.moviepundit.phone

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fullscreen landscape touch-friendly player for Android Phone
 * with built-in 3-layer AdBlocker, third-party cookies, live mirror failover, and collapsible server bar.
 */
class PlayerActivity : AppCompatActivity() {

    private companion object {
        const val STREAM_WATCHDOG_MS = 12_000L

        val JS_STREAM_HEALTH: String = """
            (function(){
              if (window.__mpHealthTimer) return;
              var deadPhrases = [
                'media not found', 'movie not found', 'show not found', 'episode not found',
                'video not found', 'file not found', 'source not found', 'no sources found',
                'no stream', 'no streams', 'video unavailable', 'stream unavailable',
                'content unavailable', 'has been removed', 'unable to find', 'could not find',
                'error loading video', 'failed to load video', '404 not found',
                'this video cannot be played', 'try another server', 'not available in your'
              ];
              var checks = 0;
              function probe() {
                checks++;
                try {
                  var v = document.querySelector('video');
                  if (v && (v.readyState >= 2 || v.currentTime > 0 || (!v.paused && (v.currentSrc || v.src)))) {
                    if (window.MPStreamHealth) window.MPStreamHealth.onAlive();
                    clearInterval(window.__mpHealthTimer);
                    window.__mpHealthTimer = null;
                    return;
                  }
                  var raw = (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
                  if (raw.length > 0 && raw.length < 1500) {
                    var lower = raw.toLowerCase();
                    for (var i = 0; i < deadPhrases.length; i++) {
                      if (lower.indexOf(deadPhrases[i]) !== -1) {
                        if (window.MPStreamHealth) window.MPStreamHealth.onDead(deadPhrases[i]);
                        clearInterval(window.__mpHealthTimer);
                        window.__mpHealthTimer = null;
                        return;
                      }
                    }
                  }
                } catch (_) {}
                if (checks >= 6) {
                  clearInterval(window.__mpHealthTimer);
                  window.__mpHealthTimer = null;
                }
              }
              window.__mpHealthTimer = setInterval(probe, 2000);
              setTimeout(probe, 900);
            })();
        """.trimIndent()
    }

    private lateinit var webView: WebView
    private lateinit var loadingView: View
    private lateinit var loadingText: TextView
    private lateinit var hud: View
    private lateinit var btnToggleHud: Button
    private lateinit var hudTitle: TextView
    private lateinit var hudSubtitle: TextView
    private lateinit var hudAdBlock: Button
    private lateinit var hudPrevEp: Button
    private lateinit var hudNextEp: Button
    private lateinit var hudServerRow: LinearLayout

    private lateinit var providers: List<StreamProvider>
    private var activeProviderIndex = 0
    private var mediaItem: MediaItem = MediaItem(0, "movie", "Untitled")
    private var season = 1
    private var episode = 1
    private var activeHost = ""
    private var adBlockMode = AdBlockMode.STRICT
    private val blockedCount = AtomicInteger(0)
    private val triedProviders = mutableSetOf<Int>()
    private var autoAdvanceScheduled = false
    @Volatile private var streamHealthy = false

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideLoaderRunnable = Runnable {
        if (!isFinishing) loadingView.visibility = View.GONE
    }
    private val autoNextServerRunnable = Runnable {
        autoAdvanceScheduled = false
        if (isFinishing || providers.isEmpty()) return@Runnable
        val nextIdx = (1..providers.size)
            .map { (activeProviderIndex + it) % providers.size }
            .firstOrNull { !triedProviders.contains(it) }
        if (nextIdx != null) {
            activeProviderIndex = nextIdx
            renderServerChips()
            loadActiveStream(resetAttempts = false)
        }
    }
    private val streamWatchdogRunnable = Runnable {
        if (!isFinishing && !streamHealthy) {
            autoNextServer("no stream")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        hideSystemUi()

        webView = findViewById(R.id.playerWebView)
        loadingView = findViewById(R.id.playerLoading)
        loadingText = findViewById(R.id.playerLoadingText)
        hud = findViewById(R.id.playerHud)
        btnToggleHud = findViewById(R.id.btnToggleHud)
        hudTitle = findViewById(R.id.hudTitle)
        hudSubtitle = findViewById(R.id.hudSubtitle)
        hudAdBlock = findViewById(R.id.hudAdBlock)
        hudPrevEp = findViewById(R.id.hudPrevEp)
        hudNextEp = findViewById(R.id.hudNextEp)
        hudServerRow = findViewById(R.id.hudServerRow)

        mediaItem = MediaItem(
            id = intent.getIntExtra("id", 0),
            mediaType = intent.getStringExtra("mediaType") ?: "movie",
            title = intent.getStringExtra("title") ?: "Untitled",
            posterPath = intent.getStringExtra("posterPath") ?: "",
            backdropPath = intent.getStringExtra("backdropPath") ?: "",
            releaseDate = intent.getStringExtra("releaseDate") ?: "",
            voteAverage = intent.getDoubleExtra("voteAverage", 0.0)
        )
        season = intent.getIntExtra("season", 1)
        episode = intent.getIntExtra("episode", 1)
        adBlockMode = Store.getAdBlockMode(this)
        providers = Store.getEnabledProviders(this)
        val requestedIdx = intent.getIntExtra("providerIndex", -1)
        val defaultId = Store.getDefaultProviderId(this)
        activeProviderIndex = if (requestedIdx in providers.indices) {
            requestedIdx
        } else {
            providers.indexOfFirst { it.id == defaultId }.coerceAtLeast(0)
        }

        setupWebView()
        setupHudButtons()
        renderServerChips()
        updateHeaderText()
        updateAdShieldLabel()
        loadActiveStream()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cm.setAcceptThirdPartyCookies(webView, true)
        }

        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(true)
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.userAgentString =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        webView.addJavascriptInterface(AdShieldBridge(), "MPShield")
        webView.addJavascriptInterface(VidLinkBridge(), "MPProgress")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                incrementBlocked()
                return false
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                (window.decorView as ViewGroup).addView(
                    view,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
                hideSystemUi()
            }

            override fun onHideCustomView() {
                customView?.let { (window.decorView as ViewGroup).removeView(it) }
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                hideSystemUi()
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (AdBlocker.isBlockedRequest(url, adBlockMode)) {
                    incrementBlocked()
                    return AdBlocker.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
                if (url != null && AdBlocker.isBlockedRequest(url, adBlockMode)) {
                    incrementBlocked()
                    return AdBlocker.emptyResponse()
                }
                return super.shouldInterceptRequest(view, url)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return true
                if (request.isForMainFrame) {
                    if (AdBlocker.isBlockedTopNavigation(url, activeHost, adBlockMode)) {
                        incrementBlocked()
                        return true
                    }
                    try {
                        val h = Uri.parse(url).host
                        if (!h.isNullOrBlank()) activeHost = h
                    } catch (_: Exception) {
                    }
                } else if (AdBlocker.isBlockedRequest(url, adBlockMode)) {
                    incrementBlocked()
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    loadingView.visibility = View.GONE
                    autoNextServer("failed to load")
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                    loadingView.visibility = View.GONE
                    autoNextServer("HTTP ${errorResponse?.statusCode ?: 0}")
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                try {
                    val h = Uri.parse(url ?: "").host
                    if (!h.isNullOrBlank()) activeHost = h
                } catch (_: Exception) {
                }
                if (adBlockMode != AdBlockMode.OFF) {
                    view?.evaluateJavascript(AdBlocker.JS_SHIELD, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                handler.removeCallbacks(hideLoaderRunnable)
                loadingView.visibility = View.GONE
                if (adBlockMode != AdBlockMode.OFF) {
                    view?.evaluateJavascript(AdBlocker.JS_SHIELD, null)
                }
                view?.evaluateJavascript(JS_STREAM_HEALTH, null)
                view?.evaluateJavascript(
                    """
                    (function(){
                      if (window.__mpProgressBound) return;
                      window.__mpProgressBound = true;
                      window.addEventListener('message', function(e){
                        try {
                          if (!e.data) return;
                          if (e.data.type === 'MEDIA_DATA' || e.data.type === 'PLAYER_EVENT') {
                            window.MPProgress.onEvent(JSON.stringify(e.data));
                          }
                        } catch(_) {}
                      });
                    })();
                    """.trimIndent(),
                    null
                )
            }
        }
    }

    private fun setupHudButtons() {
        findViewById<Button>(R.id.hudBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.hudReload).setOnClickListener {
            setHudVisible(false)
            loadActiveStream()
        }
        findViewById<Button>(R.id.hudHide).setOnClickListener { setHudVisible(false) }
        hud.setOnClickListener { setHudVisible(false) }
        btnToggleHud.setOnClickListener { setHudVisible(true) }

        findViewById<Button>(R.id.hudNextServer).setOnClickListener {
            activeProviderIndex = (activeProviderIndex + 1) % providers.size
            renderServerChips()
            setHudVisible(false)
            loadActiveStream()
            Toast.makeText(this, "Server: ${providers[activeProviderIndex].name}", Toast.LENGTH_SHORT).show()
        }

        hudAdBlock.setOnClickListener {
            adBlockMode = adBlockMode.next()
            Store.setAdBlockMode(this, adBlockMode)
            updateAdShieldLabel()
            Toast.makeText(this, "Ad-Blocker: ${adBlockMode.label}", Toast.LENGTH_SHORT).show()
            setHudVisible(false)
            loadActiveStream()
        }

        if (mediaItem.mediaType == "tv") {
            hudPrevEp.visibility = View.VISIBLE
            hudNextEp.visibility = View.VISIBLE
            hudPrevEp.setOnClickListener {
                if (episode > 1) {
                    episode -= 1
                    updateHeaderText()
                    setHudVisible(false)
                    loadActiveStream()
                }
            }
            hudNextEp.setOnClickListener {
                episode += 1
                updateHeaderText()
                setHudVisible(false)
                loadActiveStream()
            }
        }
        setHudVisible(false)
    }

    private fun setHudVisible(visible: Boolean) {
        hud.visibility = if (visible) View.VISIBLE else View.GONE
        btnToggleHud.visibility = if (visible) View.GONE else View.VISIBLE
    }

    private fun renderServerChips() {
        val activeProvider = providers[activeProviderIndex]
        btnToggleHud.text = "${activeProvider.name} ▾"
        hudServerRow.removeAllViews()
        val h = (32 * resources.displayMetrics.density).toInt()
        providers.forEachIndexed { idx, p ->
            val btn = Button(this).apply {
                text = p.name
                isAllCaps = false
                textSize = 11f
                minWidth = 0
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.mp_ink))
                setBackgroundResource(R.drawable.btn_selector)
                setPadding(20, 0, 20, 0)
                isSelected = idx == activeProviderIndex
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply {
                    marginEnd = 6
                }
                setOnClickListener {
                    activeProviderIndex = idx
                    renderServerChips()
                    setHudVisible(false)
                    loadActiveStream()
                }
            }
            hudServerRow.addView(btn)
        }
    }

    private fun loadActiveStream(resetAttempts: Boolean = true) {
        if (resetAttempts) {
            triedProviders.clear()
        }
        triedProviders.add(activeProviderIndex)
        autoAdvanceScheduled = false
        handler.removeCallbacks(autoNextServerRunnable)

        val provider = providers[activeProviderIndex]
        val startAt = Store.getSavedStartSeconds(this, mediaItem.id, mediaItem.mediaType, season, episode)
        val url = provider.buildUrl(mediaItem.mediaType, mediaItem.id, season, episode, startAt)
        activeHost = try {
            Uri.parse(url).host.orEmpty()
        } catch (_: Exception) {
            ""
        }
        blockedCount.set(0)
        updateAdShieldLabel()
        loadingText.text = "Connecting to ${provider.name}…"
        loadingView.visibility = View.VISIBLE
        handler.removeCallbacks(hideLoaderRunnable)
        handler.postDelayed(hideLoaderRunnable, 6000)
        Store.upsertHistory(this, mediaItem.copy(season = season, episode = episode))
        updateHeaderText()
        webView.loadUrl(url, mapOf("Referer" to "https://moviepundit.github.io/"))
    }

    private fun autoNextServer(reason: String) {
        if (isFinishing || autoAdvanceScheduled || providers.isEmpty()) return
        triedProviders.add(activeProviderIndex)
        val currentName = providers[activeProviderIndex].name
        val nextIdx = (1..providers.size)
            .map { (activeProviderIndex + it) % providers.size }
            .firstOrNull { !triedProviders.contains(it) }
        if (nextIdx != null) {
            autoAdvanceScheduled = true
            val nextName = providers[nextIdx].name
            val attempt = triedProviders.size + 1
            Toast.makeText(
                this,
                "$currentName ($reason) — trying $nextName ($attempt/${providers.size})…",
                Toast.LENGTH_SHORT
            ).show()
            handler.removeCallbacks(autoNextServerRunnable)
            handler.postDelayed(autoNextServerRunnable, 600L)
        } else {
            Toast.makeText(
                this,
                "All ${providers.size} servers failed — try Reload or another title",
                Toast.LENGTH_LONG
            ).show()
            setHudVisible(true)
        }
    }

    private fun updateHeaderText() {
        val provider = providers[activeProviderIndex]
        hudTitle.text = mediaItem.title
        hudSubtitle.text = if (mediaItem.mediaType == "tv") {
            "S$season · E$episode  ·  ${provider.name}"
        } else {
            "Movie  ·  ${provider.name}"
        }
    }

    private fun incrementBlocked() {
        val total = blockedCount.incrementAndGet()
        runOnUiThread {
            if (!isFinishing) updateAdShieldLabel(total)
        }
    }

    private fun updateAdShieldLabel(count: Int = blockedCount.get()) {
        hudAdBlock.text = "Shield: ${adBlockMode.label} · $count"
        val color = when (adBlockMode) {
            AdBlockMode.STRICT -> R.color.mp_green
            AdBlockMode.STANDARD -> R.color.mp_amber
            AdBlockMode.OFF -> R.color.mp_ink_muted
        }
        hudAdBlock.setTextColor(ContextCompat.getColor(this, color))
    }

    private fun hideSystemUi() {
        val decor = window?.peekDecorView() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                val controller = window.insetsController
                controller?.hide(
                    android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars()
                )
            } else {
                @Suppress("DEPRECATION")
                decor.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
        } catch (_: Exception) {
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(streamWatchdogRunnable)
        handler.removeCallbacks(autoNextServerRunnable)
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        webView.onResume()
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideLoaderRunnable)
        handler.removeCallbacks(streamWatchdogRunnable)
        handler.removeCallbacks(autoNextServerRunnable)
        webView.loadUrl("about:blank")
        webView.destroy()
        super.onDestroy()
    }

    inner class StreamHealthBridge {
        @JavascriptInterface
        fun onAlive() {
            streamHealthy = true
            runOnUiThread { handler.removeCallbacks(streamWatchdogRunnable) }
        }

        @JavascriptInterface
        fun onDead(reason: String) {
            runOnUiThread {
                if (!streamHealthy) {
                    autoNextServer(reason.ifBlank { "unavailable" })
                }
            }
        }
    }

    inner class AdShieldBridge {
        @JavascriptInterface
        fun onBlocked() {
            incrementBlocked()
        }
    }

    inner class VidLinkBridge {
        @JavascriptInterface
        fun onEvent(jsonStr: String) {
            try {
                val obj = JSONObject(jsonStr)
                when (obj.optString("type")) {
                    "PLAYER_EVENT" -> {
                        val data = obj.optJSONObject("data") ?: return
                        val cur = data.optDouble("currentTime", 0.0)
                        val dur = data.optDouble("duration", 0.0)
                        if (dur > 0) {
                            Store.upsertHistory(
                                this@PlayerActivity,
                                mediaItem.copy(season = season, episode = episode, progressSeconds = cur, durationSeconds = dur)
                            )
                        }
                    }
                    "MEDIA_DATA" -> {
                        val data = obj.optJSONObject("data") ?: return
                        val entry = data.optJSONObject(mediaItem.id.toString()) ?: return
                        val prog = entry.optJSONObject("progress") ?: return
                        val watched = prog.optDouble("watched", 0.0)
                        val dur = prog.optDouble("duration", 0.0)
                        if (dur > 0) {
                            Store.upsertHistory(
                                this@PlayerActivity,
                                mediaItem.copy(season = season, episode = episode, progressSeconds = watched, durationSeconds = dur)
                            )
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
}
