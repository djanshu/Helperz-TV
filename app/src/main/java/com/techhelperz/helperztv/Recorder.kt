package com.techhelperz.helperztv

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records one live stream to Movies/HelperzTV as a .ts file.
 *
 * How it works:
 *  - Direct streams (e.g. Xtream .ts): bytes are copied as they arrive.
 *  - HLS (.m3u8): the media playlist is polled every ~3s and each new
 *    segment is appended. Segments are saved concatenated, which plays
 *    back fine in most players (including Helperz TV itself).
 *
 * Honest limitations:
 *  - Only one recording at a time.
 *  - Encrypted / DRM streams (HLS EXT-X-KEY, Widevine etc.) CANNOT be
 *    recorded and error out cleanly — nothing is decrypted or bypassed.
 *  - DASH (.mpd) is not recorded; most live playlists here are HLS/.ts.
 *  - If the app process is killed, the recording stops (no service).
 */
object Recorder {

    @Volatile
    var isRecording: Boolean = false

    @Volatile
    var currentName: String? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var activeInput: InputStream? = null

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    private class Output(
        val stream: OutputStream,
        val uri: Uri?,
        val file: File?,
        val resolver: ContentResolver
    )

    /**
     * Starts recording [entry] on a background thread.
     * Returns false (and calls [onError] on the main thread) when a
     * recording is already running. Later failures also go to [onError].
     */
    fun start(context: Context, entry: Entry, onError: (String) -> Unit): Boolean {
        synchronized(this) {
            if (isRecording) {
                postError(onError, "Already recording ${currentName ?: ""}".trim())
                return false
            }
            isRecording = true
            stopRequested = false
        }
        val appContext = context.applicationContext
        val displayName = buildDisplayName(entry.name)
        currentName = displayName
        val thread = Thread {
            record(appContext, entry, displayName, onError)
        }
        thread.isDaemon = true
        thread.name = "helperztv-recorder"
        thread.start()
        return true
    }

    /** Asks the recording thread to finish and close the file cleanly. */
    fun stop() {
        stopRequested = true
        try {
            activeInput?.close()
        } catch (e: Exception) {
            // Best effort: the read loop also checks stopRequested.
        }
        try {
            activeConnection?.disconnect()
        } catch (e: Exception) {
            // Best effort.
        }
    }

    private fun record(
        context: Context,
        entry: Entry,
        displayName: String,
        onError: (String) -> Unit
    ) {
        var output: Output? = null
        var bytesWritten = 0L
        var failure: String? = null
        try {
            val resolved = Parsers.resolveEntry(entry)
            if (resolved.url.isBlank()) throw IOException("No stream URL to record")
            val playlist = Store.playlistById(resolved.playlistId)
            val userAgent = Store.userAgentFor(playlist)
            output = openOutput(context, displayName)
            val out = output.stream
            val counting = CountingOutputStream(out) { bytesWritten = it }

            if (resolved.url.contains(".m3u8", ignoreCase = true)) {
                recordHls(resolved.url, userAgent, counting, null, null)
            } else {
                recordDirect(resolved.url, userAgent, counting)
            }
            counting.flush()
        } catch (e: Exception) {
            if (!stopRequested) {
                failure = e.message?.takeIf { it.isNotBlank() }
                    ?: "Recording failed"
            }
        } finally {
            // Keep whatever was captured (even on error) unless it is empty.
            val keep = bytesWritten > 0
            closeOutput(output, keep)
            activeInput = null
            activeConnection = null
            isRecording = false
            currentName = null
            if (failure != null) postError(onError, failure)
        }
    }

    // ---- Stream copying ---------------------------------------------------

    private fun recordDirect(url: String, userAgent: String, out: OutputStream) {
        val connection = open(url, userAgent)
        activeConnection = connection
        try {
            val contentType = connection.contentType ?: ""
            val finalUrl = connection.url?.toString() ?: url
            val input = connection.inputStream
            activeInput = input
            if (contentType.contains("mpegurl", ignoreCase = true) ||
                finalUrl.contains(".m3u8", ignoreCase = true)
            ) {
                // Redirected to an HLS playlist without .m3u8 in the URL.
                val text = input.readBytes().toString(Charsets.UTF_8)
                recordHls(finalUrl, userAgent, out, text, finalUrl)
                return
            }
            copy(input, out)
        } finally {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }

    /**
     * Polls an HLS media playlist, appending new segments.
     * [firstText]/[firstBase] let the direct path hand over a playlist it
     * already downloaded instead of fetching it again.
     */
    private fun recordHls(
        startUrl: String,
        userAgent: String,
        out: OutputStream,
        firstText: String?,
        firstBase: String?
    ) {
        var playlistUrl = startUrl
        var pendingText = firstText
        var pendingBase = firstBase
        val seen = LinkedHashSet<String>()
        var consecutiveSegmentFailures = 0

        while (!stopRequested) {
            val text: String
            val base: String
            if (pendingText != null) {
                text = pendingText
                base = pendingBase ?: playlistUrl
                pendingText = null
                pendingBase = null
            } else {
                text = fetchText(playlistUrl, userAgent)
                base = playlistUrl
            }

            if (text.contains("#EXT-X-STREAM-INF")) {
                // Master playlist: follow the highest-bandwidth variant.
                playlistUrl = pickVariant(text, base)
                    ?: throw IOException("No playable variant in HLS playlist")
                continue
            }
            if (isEncrypted(text)) {
                throw IOException(
                    "This stream is encrypted (DRM) and cannot be recorded"
                )
            }

            val segments = text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { resolveUrl(base, it) }
                .toList()
            for (segment in segments) {
                if (stopRequested) break
                if (seen.contains(segment)) continue
                try {
                    downloadSegment(segment, userAgent, out)
                    consecutiveSegmentFailures = 0
                } catch (e: Exception) {
                    if (stopRequested) break
                    // One expired segment should not kill the recording,
                    // but a stream that keeps failing should error out.
                    consecutiveSegmentFailures++
                    if (consecutiveSegmentFailures >= 10) throw e
                }
                seen.add(segment)
                // Keep memory bounded on very long recordings.
                if (seen.size > 5000) {
                    val iterator = seen.iterator()
                    repeat(1000) { if (iterator.hasNext()) { iterator.next(); iterator.remove() } }
                }
            }
            out.flush()
            if (text.contains("#EXT-X-ENDLIST")) break

            // Wait ~3s before polling again, staying responsive to stop().
            var waited = 0
            while (waited < 3000 && !stopRequested) {
                Thread.sleep(200)
                waited += 200
            }
        }
    }

    private fun isEncrypted(playlistText: String): Boolean {
        return playlistText.lineSequence().any { line ->
            val trimmed = line.trim()
            trimmed.startsWith("#EXT-X-KEY") &&
                !trimmed.contains("METHOD=NONE", ignoreCase = true)
        }
    }

    private fun pickVariant(masterText: String, base: String): String? {
        var bestUrl: String? = null
        var bestBandwidth = -1L
        var pendingBandwidth = 0L
        val bandwidthRegex = Regex("BANDWIDTH=(\\d+)")
        for (rawLine in masterText.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> {
                    pendingBandwidth = bandwidthRegex.find(line)
                        ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    if (bestUrl == null || pendingBandwidth > bestBandwidth) {
                        bestBandwidth = pendingBandwidth
                        bestUrl = resolveUrl(base, line)
                    }
                    pendingBandwidth = 0L
                }
            }
        }
        return bestUrl
    }

    private fun downloadSegment(url: String, userAgent: String, out: OutputStream) {
        val connection = open(url, userAgent)
        activeConnection = connection
        try {
            val input = connection.inputStream
            activeInput = input
            copy(input, out)
        } finally {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }

    private fun copy(input: InputStream, out: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (!stopRequested) {
            val read = try {
                input.read(buffer)
            } catch (e: Exception) {
                if (stopRequested) return
                throw e
            }
            if (read < 0) return
            if (read > 0) out.write(buffer, 0, read)
        }
    }

    // ---- HTTP --------------------------------------------------------------

    private fun open(url: String, userAgent: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = true
        if (userAgent.isNotBlank()) {
            connection.setRequestProperty("User-Agent", userAgent)
        }
        connection.setRequestProperty("Accept", "*/*")
        val code = connection.responseCode
        if (code !in 200..299) {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                // Ignore.
            }
            throw IOException("Stream returned HTTP $code")
        }
        return connection
    }

    private fun fetchText(url: String, userAgent: String): String {
        val connection = open(url, userAgent)
        activeConnection = connection
        try {
            val input = connection.inputStream
            activeInput = input
            return input.readBytes().toString(Charsets.UTF_8)
        } finally {
            try {
                connection.disconnect()
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }

    private fun resolveUrl(base: String, ref: String): String {
        return try {
            URL(URL(base), ref).toString()
        } catch (e: Exception) {
            ref
        }
    }

    // ---- Output file --------------------------------------------------------

    private fun buildDisplayName(channelName: String): String {
        val safe = channelName
            .replace(Regex("[^A-Za-z0-9 _-]"), "_")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(40)
            .ifBlank { "channel" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "HelperzTV_${safe}_$stamp.ts"
    }

    private fun openOutput(context: Context, displayName: String): Output {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp2t")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/HelperzTV")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection =
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IOException("Could not create recording file")
            val stream = resolver.openOutputStream(uri, "w")
                ?: throw IOException("Could not open recording file")
            return Output(stream, uri, null, resolver)
        }
        val moviesDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: throw IOException("No storage available for recording")
        val dir = File(moviesDir, "HelperzTV")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, displayName)
        return Output(FileOutputStream(file), null, file, resolver)
    }

    private fun closeOutput(output: Output?, keep: Boolean) {
        if (output == null) return
        try {
            output.stream.flush()
        } catch (e: Exception) {
            // Ignore.
        }
        try {
            output.stream.close()
        } catch (e: Exception) {
            // Ignore.
        }
        val uri = output.uri
        if (uri != null) {
            try {
                if (keep) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    output.resolver.update(uri, values, null, null)
                } else {
                    output.resolver.delete(uri, null, null)
                }
            } catch (e: Exception) {
                // Best effort: a pending empty row is harmless.
            }
        }
        val file = output.file
        if (file != null && !keep) {
            try {
                file.delete()
            } catch (e: Exception) {
                // Ignore.
            }
        }
    }

    private fun postError(onError: (String) -> Unit, message: String) {
        Handler(Looper.getMainLooper()).post { onError(message) }
    }

    /** Counts bytes so empty recordings can be cleaned up. */
    private class CountingOutputStream(
        private val delegate: OutputStream,
        private val onCount: (Long) -> Unit
    ) : OutputStream() {
        private var total = 0L

        override fun write(b: Int) {
            delegate.write(b)
            total += 1
            onCount(total)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            total += len
            onCount(total)
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}
