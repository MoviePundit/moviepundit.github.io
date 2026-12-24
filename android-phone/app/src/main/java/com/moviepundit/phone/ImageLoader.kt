package com.moviepundit.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Fast 2-tier (memory LRU + disk) bitmap loader with smooth fade-in and zero third-party deps.
 */
object ImageLoader {
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024L / 6L)
        .toInt()
        .coerceIn(12 * 1024, 32 * 1024)
    private val memCache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val executor = Executors.newFixedThreadPool(6)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = ConcurrentHashMap<String, MutableList<Pair<ImageView, Int>>>()
    @Volatile private var diskDir: File? = null

    fun init(ctx: Context) {
        if (diskDir == null) {
            val dir = File(ctx.applicationContext.cacheDir, "mp_img_cache")
            if (!dir.exists()) dir.mkdirs()
            diskDir = dir
        }
    }

    fun clearMemory() {
        memCache.evictAll()
    }

    fun load(url: String, target: ImageView, reqWidth: Int = 342) {
        target.animate().cancel()
        target.tag = url
        if (url.isBlank()) {
            target.alpha = 1f
            target.setImageDrawable(null)
            return
        }
        val cacheKey = "$url|$reqWidth"
        memCache.get(cacheKey)?.let {
            target.alpha = 1f
            target.setImageBitmap(it)
            return
        }

        target.alpha = 0f
        target.setImageDrawable(null)

        val waiters = inFlight[cacheKey]
        if (waiters != null) {
            synchronized(waiters) {
                waiters.add(target to reqWidth)
            }
            return
        }

        val newWaiters = mutableListOf(target to reqWidth)
        if (inFlight.putIfAbsent(cacheKey, newWaiters) != null) {
            inFlight[cacheKey]?.let { existing ->
                synchronized(existing) { existing.add(target to reqWidth) }
            }
            return
        }

        executor.execute {
            val bmp = readFromDisk(url, reqWidth) ?: downloadAndCache(url, reqWidth)
            if (bmp != null) {
                memCache.put(cacheKey, bmp)
            }
            val deliver = inFlight.remove(cacheKey).orEmpty()
            mainHandler.post {
                if (bmp == null) return@post
                deliver.forEach { (iv, _) ->
                    if (iv.tag == url) {
                        iv.setImageBitmap(bmp)
                        iv.animate().alpha(1f).setDuration(150L).start()
                    }
                }
            }
        }
    }

    private fun diskFileFor(url: String): File? {
        val dir = diskDir ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.img")
    }

    private fun readFromDisk(url: String, reqWidth: Int): Bitmap? {
        return try {
            val f = diskFileFor(url) ?: return null
            if (!f.exists() || f.length() < 64) return null
            val bytes = f.readBytes()
            decodeSampled(bytes, reqWidth)
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadAndCache(urlStr: String, reqWidth: Int): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 6000
                useCaches = true
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size < 64) return null
            try {
                diskFileFor(urlStr)?.writeBytes(bytes)
            } catch (_: Exception) {
            }
            decodeSampled(bytes, reqWidth)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeSampled(bytes: ByteArray, reqWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > reqWidth * 2) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
