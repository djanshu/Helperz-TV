package com.techhelperz.helperztv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Tiny logo/poster loader with an in-memory cache — avoids pulling in a
 * heavy image library just for channel logos.
 */
object ImageLoader {

    // Cache sized to the heap so 1–2 GB TV boxes are not squeezed:
    // 1/16 of max heap, between 4 MB and 16 MB.
    private val cacheKb = (Runtime.getRuntime().maxMemory() / 1024 / 16)
        .toInt().coerceIn(4 * 1024, 16 * 1024)
    private val cache = object : LruCache<String, Bitmap>(cacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val executor = Executors.newFixedThreadPool(4)

    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

    fun load(url: String?, imageView: ImageView) {
        imageView.setImageDrawable(null)
        if (url.isNullOrBlank()) {
            imageView.tag = null
            return
        }
        imageView.tag = url
        cache.get(url)?.let {
            imageView.setImageBitmap(it)
            return
        }
        executor.execute {
            val bitmap = runCatching { download(url) }.getOrNull() ?: return@execute
            cache.put(url, bitmap)
            imageView.post {
                // Only apply if this view still wants the same image
                // (RecyclerView rows are recycled while scrolling).
                if (imageView.tag == url) imageView.setImageBitmap(bitmap)
            }
        }
    }

    private fun download(url: String): Bitmap? {
        var current = url
        repeat(4) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "HelperzTV/1.0 (Android)")
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) return null
                current = URL(URL(current), location).toString()
            } else if (code in 200..299) {
                // Bounded read: a huge "logo" must not OOM a TV box.
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_IMAGE_BYTES) return null
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
                conn.disconnect()
                return decodeDownsampled(bytes, 384)
            } else {
                conn.disconnect()
                return null
            }
        }
        return null
    }

    private fun decodeDownsampled(bytes: ByteArray, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
