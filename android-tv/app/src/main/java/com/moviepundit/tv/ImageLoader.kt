package com.moviepundit.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Tiny LRU bitmap loader so the TV APK stays ultra-light with zero third-party image libraries.
 */
object ImageLoader {
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024L / 10L)
        .toInt()
        .coerceIn(4 * 1024, 10 * 1024)
    private val cache = object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun clear() {
        cache.evictAll()
    }

    fun load(url: String, target: ImageView, reqWidth: Int = 342) {
        target.tag = url
        if (url.isBlank()) {
            target.setImageDrawable(null)
            return
        }
        cache.get(url)?.let {
            target.setImageBitmap(it)
            return
        }
        target.setImageDrawable(null)
        executor.execute {
            val bmp = downloadScaled(url, reqWidth)
            if (bmp != null) {
                cache.put(url, bmp)
                mainHandler.post {
                    if (target.tag == url) {
                        target.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun downloadScaled(urlStr: String, reqWidth: Int): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > reqWidth * 2) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565 // 50% less RAM on low-memory TV sticks
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
