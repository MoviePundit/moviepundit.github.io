package com.moviepundit.tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
 * with built-in 3-layer ad/popup/redirect blocking and a virtual D-pad air-mouse cursor.
 */
class PlayerActivity : AppCompatActivity() {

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

    private lateinit var providers: List<StreamProvider>
    private var activeProviderIndex = 0
    private var mediaItem: MediaItem = MediaItem(0, "movie", "Untitled")
    private var season = 1
    private var episode = 1
    private var activeHost = ""
    private var adBlockMode = AdBlockMode.STRICT
    private val blockedCount = AtomicInteger(0)

    private var cursorMode = false
    private var cursorX = 640f
    private var cursorY = 360f
    private val cursorStep = 34f

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        if (!cursorMode) hud.visibility = View.GONE
    }
    private val hideLoaderRunnable = Runnable {
        if (!isFinishing) loadingView.visibility = View.GONE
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
                    val pName = providers[activeProviderIndex].name
                    Toast.makeText(
                        this@PlayerActivity,
                        "$pName failed to load — press Next Server",
                        Toast.LENGTH_LONG
                    ).show()
                    showHud()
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
                    val pName = providers[activeProviderIndex].name
                    val code = errorResponse?.statusCode ?: 0
                    Toast.makeText(
                        this@PlayerActivity,
                        "$pName returned HTTP $code — try Next Server",
                        Toast.LENGTH_LONG
                    ).show()
                    showHud()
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

    private fun loadActiveStream() {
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
        Store.upsertHistory(this, mediaItem.copy(season = season, episode = episode))
        updateHeaderText()
        webView.loadUrl(url)
        scheduleHideHud()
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

    private fun toggleCursorMode(enable: Boolean) {
        cursorMode = enable
        hudCursor.isSelected = enable
        if (enable) {
            hud.visibility = View.GONE
            handler.removeCallbacks(hideHudRunnable)
            cursorX = (webView.width.takeIf { it > 0 } ?: 1280) / 2f
            cursorY = (webView.height.takeIf { it > 0 } ?: 720) / 2f
            updateCursorPosition()
            virtualCursor.visibility = View.VISIBLE
            Toast.makeText(this, "Cursor ON: Arrows move · OK clicks · Back exits", Toast.LENGTH_SHORT).show()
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
        if (event.action == KeyEvent.ACTION_DOWN) {
            val code = event.keyCode

            // Cursor air-mouse navigation mode
            if (cursorMode) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { cursorX -= cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { cursorX += cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_UP -> { cursorY -= cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { cursorY += cursorStep; updateCursorPosition(); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { dispatchTapAtCursor(); return true }
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> { toggleCursorMode(false); showHud(); return true }
                }
            }

            // Summon/reset HUD auto-hide with remote keys
            if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO) {
                if (hud.visibility == View.VISIBLE) hud.visibility = View.GONE else showHud()
                return true
            }

            if (hud.visibility != View.VISIBLE) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER -> {
                        showHud()
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        finish()
                        return true
                    }
                }
            } else {
                scheduleHideHud()
                if (code == KeyEvent.KEYCODE_BACK) {
                    hud.visibility = View.GONE
                    handler.removeCallbacks(hideHudRunnable)
                    return true
                }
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

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        webView.onResume()
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideHudRunnable)
        handler.removeCallbacks(hideLoaderRunnable)
        webView.loadUrl("about:blank")
        webView.destroy()
        super.onDestroy()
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
