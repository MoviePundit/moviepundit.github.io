package com.moviepundit.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView

/**
 * Native Media3 / ExoPlayer activity for Android TV.
 * Receives a sniffed HLS/DASH/MP4 stream + exact WebView headers (Referer, Origin, Cookie, UA)
 * with low-RAM buffering tuned for Google TV / Fire TV sticks, plus in-player Server, Quality,
 * and Subtitle/Audio pickers.
 */
@OptIn(UnstableApi::class)
class NativePlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SWITCH_PROVIDER_INDEX = "switchProviderIndex"
        private const val TARGET_BUFFER_BYTES = 24 * 1024 * 1024 // 24 MB cap: light for Google TV, smooth for 1080p
    }

    private lateinit var playerView: PlayerView
    private lateinit var topBar: View
    private lateinit var seekBadge: TextView
    private lateinit var bufferingView: ProgressBar
    private lateinit var btnQuality: Button
    private lateinit var btnServer: Button

    private data class QualityChoice(
        val label: String,
        val height: Int,
        val url: String,
        val mimeType: String,
        val referer: String,
        val origin: String,
        val cookie: String
    )

    private var player: ExoPlayer? = null
    private var mediaItem: MediaItem = MediaItem(0, "movie", "Untitled")
    private var season = 1
    private var episode = 1
    private var activeProviderIndex = 0
    private var providers: List<StreamProvider> = emptyList()
    private var extraQualities: List<QualityChoice> = emptyList()
    private var initialChoice: QualityChoice? = null
    private var activeQualityUrl = ""
    private var activeQualityLabel = ""
    private var currentUserAgent = ""
    private var currentSubtitles: List<Media3Item.SubtitleConfiguration> = emptyList()
    private var fallbackNotified = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideSeekBadgeRunnable = Runnable { seekBadge.visibility = View.GONE }
    private val hideTopBarRunnable = Runnable { topBar.visibility = View.GONE }
    private val saveProgressRunnable = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 8000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Free poster bitmap cache before allocating hardware video buffers on low-RAM Google TV
        ImageLoader.clear()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_native_player)
        hideSystemUi()

        playerView = findViewById(R.id.exoPlayerView)
        topBar = findViewById(R.id.nativeTopBar)
        seekBadge = findViewById(R.id.nativeSeekBadge)
        bufferingView = findViewById(R.id.nativeBuffering)
        btnQuality = findViewById(R.id.btnNativeQuality)
        btnServer = findViewById(R.id.btnNativeServer)

        val streamUrl = intent.getStringExtra("streamUrl").orEmpty()
        if (streamUrl.isBlank()) {
            finish()
            return
        }
        val mimeType = intent.getStringExtra("mimeType") ?: MimeTypes.APPLICATION_M3U8
        val referer = intent.getStringExtra("referer").orEmpty()
        val origin = intent.getStringExtra("origin").orEmpty()
        val userAgent = intent.getStringExtra("userAgent").orEmpty()
            .ifBlank { "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36" }
        val cookie = intent.getStringExtra("cookie").orEmpty()
        val subtitleUrls = intent.getStringArrayListExtra("subtitleUrls") ?: arrayListOf()
        val subtitleLabels = intent.getStringArrayListExtra("subtitleLabels") ?: arrayListOf()
        val subtitleMimes = intent.getStringArrayListExtra("subtitleMimes") ?: arrayListOf()

        val qUrls = intent.getStringArrayListExtra("qualityUrls") ?: arrayListOf()
        val qLabels = intent.getStringArrayListExtra("qualityLabels") ?: arrayListOf()
        val qHeights = intent.getIntegerArrayListExtra("qualityHeights") ?: arrayListOf()
        val qMimes = intent.getStringArrayListExtra("qualityMimes") ?: arrayListOf()
        val qReferers = intent.getStringArrayListExtra("qualityReferers") ?: arrayListOf()
        val qOrigins = intent.getStringArrayListExtra("qualityOrigins") ?: arrayListOf()
        val qCookies = intent.getStringArrayListExtra("qualityCookies") ?: arrayListOf()
        extraQualities = qUrls.mapIndexedNotNull { idx, qUrl ->
            if (qUrl.isBlank()) null else QualityChoice(
                label = qLabels.getOrNull(idx).orEmpty().ifBlank { "Quality ${idx + 1}" },
                height = qHeights.getOrNull(idx) ?: 0,
                url = qUrl,
                mimeType = qMimes.getOrNull(idx).orEmpty().ifBlank { MimeTypes.VIDEO_MP4 },
                referer = qReferers.getOrNull(idx).orEmpty().ifBlank { referer },
                origin = qOrigins.getOrNull(idx).orEmpty().ifBlank { origin },
                cookie = qCookies.getOrNull(idx).orEmpty().ifBlank { cookie }
            )
        }
        activeQualityUrl = streamUrl
        activeQualityLabel = intent.getStringExtra("initialQualityLabel").orEmpty()
            .ifBlank { extraQualities.firstOrNull { it.url == streamUrl }?.label.orEmpty() }
        initialChoice = QualityChoice(
            label = activeQualityLabel.ifBlank { "Default" },
            height = extraQualities.firstOrNull { it.url == streamUrl }?.height ?: 0,
            url = streamUrl,
            mimeType = mimeType,
            referer = referer,
            origin = origin,
            cookie = cookie
        )
        currentUserAgent = userAgent

        providers = Store.getEnabledProviders(this)
        activeProviderIndex = intent.getIntExtra("providerIndex", 0)
            .coerceIn(0, (providers.size - 1).coerceAtLeast(0))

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

        val serverName = providers.getOrNull(activeProviderIndex)?.name ?: "Server"
        findViewById<TextView>(R.id.nativeTitle).text =
            if (mediaItem.mediaType == "tv") {
                "${mediaItem.title}  ·  S$season E$episode  ·  $serverName"
            } else {
                "${mediaItem.title}  ·  $serverName"
            }
        btnServer.text = "Server: $serverName"
        if (activeQualityLabel.isNotBlank()) {
            btnQuality.text = "Quality: $activeQualityLabel"
        }

        btnServer.setOnClickListener { showServerDialog() }
        btnQuality.setOnClickListener { showQualityDialog() }
        findViewById<Button>(R.id.btnNativeTracks).setOnClickListener { showTrackDialog() }
        findViewById<Button>(R.id.btnNativeWebFallback).setOnClickListener { finish() }

        initPlayer(streamUrl, mimeType, referer, origin, userAgent, cookie, subtitleUrls, subtitleLabels, subtitleMimes)
        showTopBarBriefly()
    }

    private fun initPlayer(
        streamUrl: String,
        mimeType: String,
        referer: String,
        origin: String,
        userAgent: String,
        cookie: String,
        subtitleUrls: List<String>,
        subtitleLabels: List<String>,
        subtitleMimes: List<String>
    ) {
        val headers = mutableMapOf<String, String>()
        if (referer.isNotBlank()) headers["Referer"] = referer
        if (origin.isNotBlank()) headers["Origin"] = origin
        if (cookie.isNotBlank()) headers["Cookie"] = cookie

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)

        // Slim buffer budget tuned for low-RAM Google TV / Fire TV sticks
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 25_000, 2_000, 4_000)
            .setTargetBufferBytes(TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val subs = subtitleUrls.mapIndexed { idx, sUrl ->
            val label = subtitleLabels.getOrNull(idx) ?: "Subtitle ${idx + 1}"
            val sMime = subtitleMimes.getOrNull(idx) ?: MimeTypes.TEXT_VTT
            Media3Item.SubtitleConfiguration.Builder(Uri.parse(sUrl))
                .setMimeType(sMime)
                .setLabel(label)
                .setSelectionFlags(if (idx == 0) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        currentSubtitles = subs

        val item = Media3Item.Builder()
            .setUri(Uri.parse(streamUrl))
            .setMimeType(mimeType)
            .setSubtitleConfigurations(subs)
            .build()

        val trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setViewportSizeToPhysicalDisplaySize(this@NativePlayerActivity, true)
                .setMaxVideoBitrate(Int.MAX_VALUE)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .build()
        }

        val exo = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                bufferingView.visibility =
                    if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    val hasOverride = exo.trackSelectionParameters.overrides.values
                        .any { it.type == C.TRACK_TYPE_VIDEO }
                    btnQuality.text = if (hasOverride) {
                        "Quality: ${videoSize.height}p"
                    } else {
                        "Quality: Auto (${videoSize.height}p)"
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val fallback = initialChoice
                if (fallback != null && activeQualityUrl != fallback.url) {
                    Toast.makeText(
                        this@NativePlayerActivity,
                        "Selected quality failed (${error.errorCodeName}) — restoring default stream",
                        Toast.LENGTH_SHORT
                    ).show()
                    switchToQuality(fallback)
                    return
                }
                if (!fallbackNotified) {
                    fallbackNotified = true
                    Toast.makeText(
                        this@NativePlayerActivity,
                        "Native player failed (${error.errorCodeName}) — returning to WebView",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
            }
        })

        val startAt = Store.getSavedStartSeconds(this, mediaItem.id, mediaItem.mediaType, season, episode)
        exo.setMediaItem(item)
        if (startAt > 15) {
            exo.seekTo(startAt * 1000L)
        }
        exo.playWhenReady = true
        exo.prepare()

        player = exo
        playerView.player = exo
        handler.postDelayed(saveProgressRunnable, 8000)
    }

    private fun saveProgress() {
        val exo = player ?: return
        val durMs = exo.duration
        if (durMs <= 0 || durMs == C.TIME_UNSET) return
        val posSec = exo.currentPosition / 1000.0
        val durSec = durMs / 1000.0
        Store.upsertHistory(
            this,
            mediaItem.copy(season = season, episode = episode, progressSeconds = posSec, durationSeconds = durSec)
        )
    }

    private fun showSeekFeedback(deltaSeconds: Int) {
        seekBadge.text = if (deltaSeconds > 0) "+${deltaSeconds}s ⏩" else "⏪ ${deltaSeconds}s"
        seekBadge.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeekBadgeRunnable)
        handler.postDelayed(hideSeekBadgeRunnable, 900)
    }

    private fun showTopBarBriefly() {
        topBar.visibility = View.VISIBLE
        handler.removeCallbacks(hideTopBarRunnable)
        handler.postDelayed(hideTopBarRunnable, 5500)
    }

    private fun showServerDialog() {
        if (providers.isEmpty()) return
        val labels = providers.mapIndexed { idx, p ->
            val mark = if (idx == activeProviderIndex) " ✓" else ""
            "${p.name} · ${p.tag}$mark"
        }.toTypedArray()

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Switch Server")
            .setItems(labels) { _, which ->
                if (which != activeProviderIndex) {
                    saveProgress()
                    setResult(
                        Activity.RESULT_OK,
                        Intent().putExtra(EXTRA_SWITCH_PROVIDER_INDEX, which)
                    )
                    finish()
                }
            }
            .show()
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val hasVideoOverride = exo.trackSelectionParameters.overrides.values
            .any { it.type == C.TRACK_TYPE_VIDEO }

        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        labels.add(if (!hasVideoOverride) "Auto (Adaptive) ✓" else "Auto (Adaptive)")
        actions.add {
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .build()
            btnQuality.text = "Quality: Auto"
        }

        val candidates = mutableListOf<Triple<Int, String, () -> Unit>>()
        exo.currentTracks.groups.forEach { group ->
            if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    val fmt = group.getTrackFormat(i)
                    val h = fmt.height
                    val w = fmt.width
                    val resLabel = when {
                        h > 0 -> "${h}p"
                        w > 0 -> "${w}w"
                        else -> "Video ${i + 1}"
                    }
                    val mbps = if (fmt.bitrate > 0) String.format(" · %.1f Mbps", fmt.bitrate / 1_000_000.0) else ""
                    val selected = if (hasVideoOverride && group.isTrackSelected(i)) " ✓" else ""
                    val sortKey = if (h > 0) h * 10000 + (fmt.bitrate / 1000) else fmt.bitrate
                    val label = "$resLabel$mbps$selected"
                    candidates.add(Triple(sortKey, label) {
                        exo.trackSelectionParameters = exo.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                        btnQuality.text = "Quality: $resLabel"
                    })
                }
            }
        }

        if (candidates.size <= 1 && extraQualities.size > 1) {
            val qLabels = extraQualities.map { q ->
                val mark = if (q.url == activeQualityUrl || (activeQualityLabel.isNotBlank() && q.label == activeQualityLabel)) " ✓" else ""
                "${q.label}$mark"
            }.toTypedArray()
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Video Quality")
                .setItems(qLabels) { _, which ->
                    val chosen = extraQualities[which]
                    if (chosen.url != activeQualityUrl) {
                        switchToQuality(chosen)
                    }
                }
                .show()
            return
        }

        if (candidates.isEmpty()) {
            Toast.makeText(this, "Only one video quality available for this stream", Toast.LENGTH_SHORT).show()
            return
        }

        candidates.sortedByDescending { it.first }.forEach { (_, label, action) ->
            labels.add(label)
            actions.add(action)
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Video Quality")
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    private fun switchToQuality(choice: QualityChoice) {
        val exo = player ?: return
        val posMs = exo.currentPosition
        val resumePlaying = exo.playWhenReady
        activeQualityUrl = choice.url
        activeQualityLabel = choice.label
        btnQuality.text = "Quality: ${choice.label}"

        val headers = mutableMapOf<String, String>()
        if (choice.referer.isNotBlank()) headers["Referer"] = choice.referer
        if (choice.origin.isNotBlank()) headers["Origin"] = choice.origin
        if (choice.cookie.isNotBlank()) headers["Cookie"] = choice.cookie

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(currentUserAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)

        val item = Media3Item.Builder()
            .setUri(Uri.parse(choice.url))
            .setMimeType(choice.mimeType)
            .setSubtitleConfigurations(currentSubtitles)
            .build()

        exo.setMediaSource(DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(item))
        if (posMs > 0) exo.seekTo(posMs)
        exo.playWhenReady = resumePlaying
        exo.prepare()
        Toast.makeText(this, "Switched to ${choice.label}", Toast.LENGTH_SHORT).show()
    }

    private fun showTrackDialog() {
        val exo = player ?: return
        val groups = exo.currentTracks.groups
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        labels.add("Subtitles: Off")
        actions.add {
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }

        groups.forEach { group ->
            if (group.type == C.TRACK_TYPE_TEXT || group.type == C.TRACK_TYPE_AUDIO) {
                val typeName = if (group.type == C.TRACK_TYPE_TEXT) "Sub" else "Audio"
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    val title = fmt.label ?: fmt.language ?: "Track ${i + 1}"
                    val selected = if (group.isTrackSelected(i)) " ✓" else ""
                    labels.add("$typeName: $title$selected")
                    actions.add {
                        exo.trackSelectionParameters = exo.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(group.type, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                    }
                }
            }
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Subtitles & Audio")
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val exo = player
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (exo != null && topBar.visibility != View.VISIBLE) {
                        exo.seekForward()
                        showSeekFeedback(+10)
                        playerView.showController()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (exo != null && topBar.visibility != View.VISIBLE) {
                        exo.seekBack()
                        showSeekFeedback(-10)
                        playerView.showController()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (exo != null && topBar.visibility != View.VISIBLE) {
                        if (exo.isPlaying) {
                            exo.pause()
                            playerView.showController()
                        } else {
                            exo.play()
                            playerView.hideController()
                        }
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (topBar.visibility != View.VISIBLE) {
                        showTopBarBriefly()
                        btnServer.requestFocus()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (topBar.visibility == View.VISIBLE) {
                        topBar.visibility = View.GONE
                        playerView.showController()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MENU -> {
                    showTopBarBriefly()
                    btnQuality.requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (topBar.visibility == View.VISIBLE) {
                        topBar.visibility = View.GONE
                        return true
                    }
                    saveProgress()
                    finish()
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
                window.insetsController?.hide(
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
        saveProgress()
        player?.pause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideSeekBadgeRunnable)
        handler.removeCallbacks(hideTopBarRunnable)
        handler.removeCallbacks(saveProgressRunnable)
        player?.release()
        player = null
        super.onDestroy()
    }
}
