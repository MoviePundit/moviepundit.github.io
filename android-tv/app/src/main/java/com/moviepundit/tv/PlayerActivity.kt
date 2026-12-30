package com.moviepundit.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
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
 * Fullscreen, remote-friendly, multi-server video player for Android TV
 * with built-in 3-layer ad/popup/redirect blocking, auto-enabled D-pad air-mouse cursor,
 * and automatic HLS/DASH/MP4 stream sniffing for native Media3 / ExoPlayer handoff.
 */
class PlayerActivity : AppCompatActivity() {

    private companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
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

        val JS_STREAM_SNIFFER: String = """
            (function(){
              if (window.__mpStreamSnifferBound) return;
              window.__mpStreamSnifferBound = true;
              function forward(text) {
                try {
                  if (!text || text.length > 262144) return;
                  if (text.indexOf('"qualities"') !== -1 || text.indexOf('"playlist"') !== -1 || text.indexOf('"sources"') !== -1) {
                    if (window.MPStream && window.MPStream.onJson) {
                      window.MPStream.onJson(text);
                    }
                  }
                } catch (_) {}
              }
              if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function() {
                  var p = origFetch.apply(this, arguments);
                  try {
                    p.then(function(res) {
                      try {
                        var ct = (res.headers && res.headers.get && res.headers.get('content-type')) || '';
                        if (ct.indexOf('json') !== -1) {
                          res.clone().text().then(forward).catch(function(){});
                        }
                      } catch (_) {}
                    }).catch(function(){});
                  } catch (_) {}
                  return p;
                };
              }
              if (typeof XMLHttpRequest === 'function') {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                  this.__mpUrl = String(url || '');
                  return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                  this.addEventListener('load', function() {
                    try {
                      var ct = (this.getResponseHeader && this.getResponseHeader('content-type')) || '';
                      if (ct.indexOf('json') !== -1 && typeof this.responseText === 'string') {
                        forward(this.responseText);
                      }
                    } catch (_) {}
                  });
                  return origSend.apply(this, arguments);
                };
              }
            })();
        """.trimIndent()
    }

    private lateinit var webView: WebView
    private lateinit var loadingView: View
    private lateinit var loadingText: TextView
    private lateinit var hud: View
    private lateinit var hudTitle: TextView
    private lateinit var hudSubtitle: TextView
    private lateinit var hudAdBlock: Button
    private lateinit var hudCursor: Button
    private lateinit var hudPrevEp: Button
    private lateinit var hudNextEp: Button
    private lateinit var hudServerRow: LinearLayout
    private lateinit var virtualCursor: View
    private lateinit var btnOpenNativeChip: Button

    private lateinit var providers: List<StreamProvider>
    private var activeProviderIndex = 0
    private var mediaItem: MediaItem = MediaItem(0, "movie", "Untitled")
    private var season = 1
    private var episode = 1
    private var activeHost = ""
    private var currentEmbedUrl = ""
    private var adBlockMode = AdBlockMode.STRICT
    private val blockedCount = AtomicInteger(0)
    private val sniffer = StreamSniffer.Session()
    private val triedProviders = mutableSetOf<Int>()
    private var autoAdvanceScheduled = false
    @Volatile private var streamHealthy = false

    private var cursorMode = false
    private var cursorX = 640f
    private var cursorY = 360f
    private val cursorStep = 34f
    private var backLongPressed = false

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        if (!cursorMode) hud.visibility = View.GONE
    }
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
        if (!isFinishing && !streamHealthy && !sniffer.handedOff) {
            autoNextServer("no stream")
        }
    }
    private val pendingHandoffRunnable = Runnable {
        if (!isFinishing && Store.isAutoNativePlayerEnabled(this) && !sniffer.handedOff) {
            launchNativePlayer()
        }
    }
    private val backLongPressRunnable = Runnable {
        backLongPressed = true
        if (hud.visibility == View.VISIBLE) {
            hud.visibility = View.GONE
            toggleCursorMode(true, silent = true)
        } else {
            toggleCursorMode(false, silent = true)
            showHud()
        }
    }

    private val nativePlayerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val nextIdx = result.data?.getIntExtra(NativePlayerActivity.EXTRA_SWITCH_PROVIDER_INDEX, -1) ?: -1
            if (nextIdx in providers.indices && nextIdx != activeProviderIndex) {
                activeProviderIndex = nextIdx
                renderServerChips()
                Toast.makeText(
                    this,
                    "Switching to ${providers[activeProviderIndex].name}…",
                    Toast.LENGTH_SHORT
                ).show()
                loadActiveStream()
            }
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
        hudTitle = findViewById(R.id.hudTitle)
        hudSubtitle = findViewById(R.id.hudSubtitle)
        hudAdBlock = findViewById(R.id.hudAdBlock)
        hudCursor = findViewById(R.id.hudCursor)
        hudPrevEp = findViewById(R.id.hudPrevEp)
        hudNextEp = findViewById(R.id.hudNextEp)
        hudServerRow = findViewById(R.id.hudServerRow)
        virtualCursor = findViewById(R.id.virtualCursor)
        btnOpenNativeChip = findViewById(R.id.btnOpenNativeChip)
        btnOpenNativeChip.setOnClickListener { launchNativePlayer() }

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
        val defaultId = Store.getDefaultProviderId(this)
        activeProviderIndex = providers.indexOfFirst { it.id == defaultId }.coerceAtLeast(0)

        setupWebView()
        setupHudButtons()
        renderServerChips()
        updateHeaderText()
        updateAdShieldLabel()
        loadActiveStream()
        // Auto-hide server menu and enable cursor mode so Play is one OK click away
        webView.post { toggleCursorMode(true, silent = true) }
        Toast.makeText(this, "Cursor ready · Press MENU or hold BACK for servers", Toast.LENGTH_SHORT).show()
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
        s.setSupportMultipleWindows(true) // Intercept & kill popups in onCreateWindow
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        // Clean desktop-TV Chrome UA so embeds serve crisp 1080p HTML5 players instead of mobile redirect ads
        s.userAgentString =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

        webView.addJavascriptInterface(AdShieldBridge(), "MPShield")
        webView.addJavascriptInterface(VidLinkBridge(), "MPProgress")
        webView.addJavascriptInterface(StreamJsonBridge(), "MPStream")
        webView.addJavascriptInterface(StreamHealthBridge(), "MPStreamHealth")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Strictly block EVERY popup / popunder / ad tab!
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
                val candidate = sniffer.inspect(request, currentEmbedUrl, DESKTOP_UA)
                if (candidate != null) {
                    runOnUiThread { onStreamDetected(candidate) }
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
                // Only apply strict domain-family firewall to top-frame navigations.
                // Sub-frame video hosts (CDN embeds, subtitles, HLS players) are allowed unless on ad blocklist.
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
                    val code = errorResponse?.statusCode ?: 0
                    autoNextServer("HTTP $code")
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
                view?.evaluateJavascript(JS_STREAM_SNIFFER, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                handler.removeCallbacks(hideLoaderRunnable)
                loadingView.visibility = View.GONE
                if (adBlockMode != AdBlockMode.OFF) {
                    view?.evaluateJavascript(AdBlocker.JS_SHIELD, null)
                }
                view?.evaluateJavascript(JS_STREAM_SNIFFER, null)
                view?.evaluateJavascript(JS_STREAM_HEALTH, null)
                // Bridge VidLink postMessage progress updates back into Android SharedPreferences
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
            loadActiveStream()
            scheduleHideHud()
        }
        findViewById<Button>(R.id.hudNextServer).setOnClickListener {
            activeProviderIndex = (activeProviderIndex + 1) % providers.size
            renderServerChips()
            loadActiveStream()
            Toast.makeText(this, "Switched to ${providers[activeProviderIndex].name}", Toast.LENGTH_SHORT).show()
        }

        hudAdBlock.setOnClickListener {
            adBlockMode = adBlockMode.next()
            Store.setAdBlockMode(this, adBlockMode)
            updateAdShieldLabel()
            Toast.makeText(this, "Ad-Blocker: ${adBlockMode.label}", Toast.LENGTH_SHORT).show()
            loadActiveStream()
        }

        hudCursor.setOnClickListener {
            toggleCursorMode(!cursorMode)
        }

        if (mediaItem.mediaType == "tv") {
            hudPrevEp.visibility = View.VISIBLE
            hudNextEp.visibility = View.VISIBLE
            hudPrevEp.setOnClickListener {
                if (episode > 1) {
                    episode -= 1
                    updateHeaderText()
                    loadActiveStream()
                }
            }
            hudNextEp.setOnClickListener {
                episode += 1
                updateHeaderText()
                loadActiveStream()
            }
        }
    }

    private fun renderServerChips() {
        hudServerRow.removeAllViews()
        val h = (38 * resources.displayMetrics.density).toInt()
        providers.forEachIndexed { idx, p ->
            val btn = Button(this).apply {
                text = "${p.name} · ${p.tag}"
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@PlayerActivity, R.color.mp_ink))
                setBackgroundResource(R.drawable.tv_button_selector)
                setPadding(22, 0, 22, 0)
                isSelected = idx == activeProviderIndex
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply {
                    marginEnd = 10
                }
                setOnClickListener {
                    activeProviderIndex = idx
                    renderServerChips()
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
        currentEmbedUrl = url
        sniffer.reset()
        handler.removeCallbacks(pendingHandoffRunnable)
        btnOpenNativeChip.visibility = View.GONE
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
        scheduleHideHud()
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
            showHud()
        }
    }

    private fun onStreamDetected(candidate: StreamSniffer.StreamCandidate) {
        if (isFinishing) return
        btnOpenNativeChip.visibility = View.VISIBLE
        btnOpenNativeChip.text = if (candidate.isMaster) {
            "▶  Native (${candidate.kind.name} HD)"
        } else {
            "▶  Native (${candidate.kind.name})"
        }
        if (Store.isAutoNativePlayerEnabled(this) && !sniffer.handedOff) {
            handler.removeCallbacks(pendingHandoffRunnable)
            // Wait longer on non-master or plain MP4 URLs so a master.m3u8 / 1080p stream arriving shortly after always wins
            val delayMs = when {
                candidate.kind == StreamSniffer.StreamKind.FILE -> 1800L
                candidate.isMaster -> 300L
                else -> 950L
            }
            handler.postDelayed(pendingHandoffRunnable, delayMs)
        }
    }

    private fun launchNativePlayer() {
        val c = sniffer.bestCandidate ?: return
        if (sniffer.handedOff) return
        sniffer.handedOff = true
        handler.removeCallbacks(pendingHandoffRunnable)
        val subUrls = ArrayList<String>()
        val subLabels = ArrayList<String>()
        val subMimes = ArrayList<String>()
        sniffer.subtitles.forEach {
            subUrls.add(it.url)
            subLabels.add(it.label)
            subMimes.add(it.mimeType)
        }
        // Free memory & stop competing WebView video decoding before opening ExoPlayer on low-RAM Google TV
        ImageLoader.clear()
        forwardMediaCommand("v.pause();")
        webView.onPause()
        webView.pauseTimers()

        val sortedQualities = sniffer.qualityOptions.sortedByDescending { it.height }
        val qUrls = ArrayList<String>()
        val qLabels = ArrayList<String>()
        val qHeights = ArrayList<Int>()
        val qMimes = ArrayList<String>()
        val qReferers = ArrayList<String>()
        val qOrigins = ArrayList<String>()
        val qCookies = ArrayList<String>()
        sortedQualities.forEach {
            qUrls.add(it.url)
            qLabels.add(it.label)
            qHeights.add(it.height)
            qMimes.add(it.mimeType)
            qReferers.add(it.referer)
            qOrigins.add(it.origin)
            qCookies.add(it.cookie)
        }
        val initialQualityLabel = sortedQualities.firstOrNull { it.url == c.url }?.label.orEmpty()

        nativePlayerLauncher.launch(Intent(this, NativePlayerActivity::class.java).apply {
            putExtra("streamUrl", c.url)
            putExtra("mimeType", c.kind.mimeType)
            putExtra("referer", c.referer)
            putExtra("origin", c.origin)
            putExtra("userAgent", c.userAgent)
            putExtra("cookie", c.cookie)
            putExtra("providerIndex", activeProviderIndex)
            putExtra("initialQualityLabel", initialQualityLabel)
            putStringArrayListExtra("qualityUrls", qUrls)
            putStringArrayListExtra("qualityLabels", qLabels)
            putIntegerArrayListExtra("qualityHeights", qHeights)
            putStringArrayListExtra("qualityMimes", qMimes)
            putStringArrayListExtra("qualityReferers", qReferers)
            putStringArrayListExtra("qualityOrigins", qOrigins)
            putStringArrayListExtra("qualityCookies", qCookies)
            putStringArrayListExtra("subtitleUrls", subUrls)
            putStringArrayListExtra("subtitleLabels", subLabels)
            putStringArrayListExtra("subtitleMimes", subMimes)
            putExtra("id", mediaItem.id)
            putExtra("mediaType", mediaItem.mediaType)
            putExtra("title", mediaItem.title)
            putExtra("posterPath", mediaItem.posterPath)
            putExtra("backdropPath", mediaItem.backdropPath)
            putExtra("releaseDate", mediaItem.releaseDate)
            putExtra("voteAverage", mediaItem.voteAverage)
            putExtra("season", season)
            putExtra("episode", episode)
        })
    }

    private fun updateHeaderText() {
        val provider = providers[activeProviderIndex]
        hudTitle.text = mediaItem.title
        hudSubtitle.text = if (mediaItem.mediaType == "tv") {
            "Season $season · Episode $episode  ·  ${provider.name}"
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

    private fun toggleCursorMode(enable: Boolean, silent: Boolean = false) {
        cursorMode = enable
        hudCursor.isSelected = enable
        if (enable) {
            hud.visibility = View.GONE
            handler.removeCallbacks(hideHudRunnable)
            cursorX = (webView.width.takeIf { it > 0 } ?: 1280) / 2f
            cursorY = (webView.height.takeIf { it > 0 } ?: 720) / 2f
            updateCursorPosition()
            virtualCursor.visibility = View.VISIBLE
            if (!silent) {
                Toast.makeText(this, "Cursor ON: Arrows move · OK clicks · Hold BACK for servers", Toast.LENGTH_SHORT).show()
            }
        } else {
            virtualCursor.visibility = View.GONE
        }
    }

    private fun updateCursorPosition() {
        val maxX = ((webView.width.takeIf { it > 0 } ?: 1280) - 22).toFloat()
        val maxY = ((webView.height.takeIf { it > 0 } ?: 720) - 22).toFloat()
        cursorX = cursorX.coerceIn(0f, maxX)
        cursorY = cursorY.coerceIn(0f, maxY)
        virtualCursor.x = cursorX
        virtualCursor.y = cursorY
    }

    private fun dispatchTapAtCursor() {
        val downTime = SystemClock.uptimeMillis()
        val cx = cursorX + 11f
        val cy = cursorY + 11f
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx, cy, 0)
        val up = MotionEvent.obtain(downTime, downTime + 45, MotionEvent.ACTION_UP, cx, cy, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun forwardMediaCommand(js: String) {
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return;$js})();",
            null
        )
    }

    private fun showHud() {
        hud.visibility = View.VISIBLE
        if (hudServerRow.childCount > activeProviderIndex) {
            hudServerRow.getChildAt(activeProviderIndex).requestFocus()
        }
        scheduleHideHud()
    }

    private fun scheduleHideHud() {
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 6000)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode

        // Long-press BACK (500ms) toggles server HUD on remotes without a MENU key (Mi Box, Fire TV, Chromecast)
        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                backLongPressed = false
                handler.postDelayed(backLongPressRunnable, 500)
                return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(backLongPressRunnable)
                if (backLongPressed) {
                    backLongPressed = false
                    return true
                }
                if (hud.visibility == View.VISIBLE) {
                    hud.visibility = View.GONE
                    handler.removeCallbacks(hideHudRunnable)
                    toggleCursorMode(true, silent = true)
                    return true
                }
                finish()
                return true
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            // Hardware media keys work in both WebView & Cursor modes
            when (code) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    forwardMediaCommand("if(v.paused)v.play();else v.pause();")
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    forwardMediaCommand("v.currentTime=Math.min(v.duration||99999,v.currentTime+10);")
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    forwardMediaCommand("v.currentTime=Math.max(0,v.currentTime-10);")
                    return true
                }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                    if (hud.visibility == View.VISIBLE) {
                        hud.visibility = View.GONE
                        toggleCursorMode(true, silent = true)
                    } else {
                        toggleCursorMode(false, silent = true)
                        showHud()
                    }
                    return true
                }
            }

            // Cursor air-mouse navigation mode (auto-enabled on open)
            if (cursorMode) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { cursorX -= cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { cursorX += cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_UP -> { cursorY -= cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { cursorY += cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { dispatchTapAtCursor(); return true }
                }
            }

            if (hud.visibility != View.VISIBLE) {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    showHud()
                    return true
                }
            } else {
                scheduleHideHud()
            }
        }
        return super.dispatchKeyEvent(event)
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            ImageLoader.clear()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(streamWatchdogRunnable)
        handler.removeCallbacks(autoNextServerRunnable)
        webView.onPause()
        webView.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        webView.resumeTimers()
        webView.onResume()
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideHudRunnable)
        handler.removeCallbacks(hideLoaderRunnable)
        handler.removeCallbacks(streamWatchdogRunnable)
        handler.removeCallbacks(autoNextServerRunnable)
        handler.removeCallbacks(pendingHandoffRunnable)
        handler.removeCallbacks(backLongPressRunnable)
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
                if (!streamHealthy && !sniffer.handedOff) {
                    autoNextServer(reason.ifBlank { "unavailable" })
                }
            }
        }
    }

    inner class StreamJsonBridge {
        @JavascriptInterface
        fun onJson(jsonStr: String) {
            sniffer.recordJsonQualities(jsonStr, currentEmbedUrl)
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
