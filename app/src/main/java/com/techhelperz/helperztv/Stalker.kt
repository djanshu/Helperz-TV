package com.techhelperz.helperztv

import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stalker / Ministra portal client (MAG-box style), best-effort.
 *
 * Helperz TV is player-only: this only talks to a portal the user added
 * themselves, using the MAC address they entered for that playlist. No
 * portal, account or stream is bundled with the app.
 *
 * All functions here do blocking network I/O — call them off the main
 * thread. Portals vary a lot in the wild (endpoint layout, which sections
 * are enabled, response shapes), so endpoint discovery tries the standard
 * candidates and VOD/series loading is best-effort: a portal that only
 * serves live TV still loads its channels.
 *
 * EPG note: portal EPG (get_epg_info) is per-channel and would need one
 * request per channel, so it is skipped here. [load] returns the
 * playlist's own XMLTV EPG URL (if the user set one) instead.
 */
object Stalker {

    private const val MAX_ENTRIES = 30_000
    private const val MAX_PAGES = 20
    private const val SESSION_TTL_MS = 10 * 60 * 1000L

    /** Standard MAG set-top-box user agent; most portals require it. */
    private const val MAG_USER_AGENT =
        "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 " +
            "(KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"

    private data class Session(
        val token: String,
        val cookies: Map<String, String>,
        val endpoint: String,
        val createdMs: Long
    )

    /** Thrown when a portal answered but refused this MAC; retrying other
     *  endpoint candidates would not help, so this aborts discovery. */
    private class MacRejectedException(message: String) : IOException(message)

    /** Working endpoint per playlist id+url+mac, so repeat loads skip probing. */
    private val endpointCache = ConcurrentHashMap<String, String>()

    /** Last good session per playlist, reused for up to [SESSION_TTL_MS]. */
    private val sessionCache = ConcurrentHashMap<String, Session>()

    // ---- Public API --------------------------------------------------------

    /**
     * Loads live channels (required) plus movies/series (best-effort) from
     * the user's portal. Throws [IOException] with a readable message when
     * the portal cannot be reached, rejects the MAC, or returns no channels.
     */
    fun load(playlist: Playlist): Parsers.LoadResult {
        // A fresh handshake on load is safest: tokens are short-lived and
        // some portals bind them to the profile fetch.
        val session = obtainSession(playlist, forceFresh = true)
        val entries = mutableListOf<Entry>()

        val genres = runCatching { loadGenres(playlist, session) }
            .getOrDefault(emptyMap())
        loadChannels(playlist, session, genres, entries)
        if (entries.isEmpty()) {
            throw IOException(
                "Portal connected but returned no live channels. " +
                    "Check the MAC address is active on this portal."
            )
        }

        // Movies and series are optional on many portals; never fail the
        // whole playlist because one section is disabled or shaped oddly.
        runCatching {
            val categories = runCatching {
                loadCategories(playlist, session, "vod")
            }.getOrDefault(emptyMap())
            loadOrderedList(playlist, session, "vod", Section.MOVIES, categories, entries)
        }
        runCatching {
            val categories = runCatching {
                loadCategories(playlist, session, "series")
            }.getOrDefault(emptyMap())
            loadOrderedList(playlist, session, "series", Section.SERIES, categories, entries)
        }

        return Parsers.LoadResult(entries.take(MAX_ENTRIES), playlist.epgUrl)
    }

    /**
     * Resolves a stored portal command (the raw `cmd` from the channel /
     * movie list) into a playable stream URL via create_link.
     * Reuses a cached token for up to 10 minutes; on failure it
     * re-handshakes once and retries. Throws [IOException] if no playable
     * URL comes back.
     */
    fun createLink(playlist: Playlist, cmd: String): String {
        val rawCmd = cmd.trim()
        if (rawCmd.isEmpty()) throw IOException("This item has no stream command.")

        var lastError: Exception? = null
        // Attempt 0 may reuse a cached session; attempt 1 forces a fresh
        // handshake in case the cached token expired server-side.
        for (attempt in 0..1) {
            val session = try {
                obtainSession(playlist, forceFresh = attempt > 0)
            } catch (e: Exception) {
                lastError = e
                continue
            }
            for (type in linkTypesFor(rawCmd)) {
                try {
                    val url = tryCreateLink(playlist, session, rawCmd, type)
                    if (!url.isNullOrBlank()) return url
                } catch (e: Exception) {
                    lastError = e
                }
            }
            // Cached token may be dead even though it is young; drop it so
            // the next attempt really re-handshakes.
            sessionCache.remove(cacheKey(playlist))
        }

        // Some portals hand out a direct URL as the cmd itself; if
        // create_link failed but the cmd already contains one, use it.
        extractUrl(rawCmd)?.let { return it }

        throw IOException(
            "Portal could not create a stream link" +
                (lastError?.message?.let { ": $it" } ?: ".")
        )
    }

    // ---- Session / handshake -------------------------------------------------

    private fun cacheKey(playlist: Playlist): String =
        "${playlist.id}|${playlist.url}|${playlist.mac}"

    private fun obtainSession(playlist: Playlist, forceFresh: Boolean): Session {
        if (playlist.mac.isBlank()) {
            throw IOException("Enter the MAC address for this Stalker portal.")
        }
        val key = cacheKey(playlist)
        if (!forceFresh) {
            val cached = sessionCache[key]
            if (cached != null &&
                System.currentTimeMillis() - cached.createdMs < SESSION_TTL_MS
            ) {
                return cached
            }
        }

        val candidates = endpointCandidates(playlist.url).toMutableList()
        // Probe the endpoint that worked last time first.
        endpointCache[key]?.let { known ->
            candidates.remove(known)
            candidates.add(0, known)
        }

        var lastError: Exception? = null
        for (endpoint in candidates) {
            try {
                val session = handshake(playlist, endpoint)
                endpointCache[key] = endpoint
                sessionCache[key] = session
                return session
            } catch (e: MacRejectedException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException(
            "Could not connect to the Stalker portal. Check the portal URL " +
                "and MAC address" +
                (lastError?.message?.let { " ($it)" } ?: "") + "."
        )
    }

    /**
     * Builds candidate API endpoints from whatever the user pasted:
     * `http://host`, `http://host/c/`, `http://host/stalker_portal/c/`,
     * a full `.../portal.php` / `.../server/load.php`, etc.
     */
    private fun endpointCandidates(rawUrl: String): List<String> {
        var url = rawUrl.trim()
        if (url.isEmpty()) throw IOException("Enter the Stalker portal URL.")
        if (!url.contains("://")) url = "http://$url"
        url = url.trimEnd('/')

        if (url.endsWith("/portal.php") || url.endsWith("/load.php")) {
            return listOf(url)
        }
        // Strip the web-player path pieces users commonly copy.
        var base = url
        for (suffix in listOf("/c/index.html", "/index.html", "/c")) {
            if (base.endsWith(suffix)) {
                base = base.removeSuffix(suffix).trimEnd('/')
                break
            }
        }
        return listOf(
            "$base/portal.php",
            "$base/server/load.php",
            "$base/stalker_portal/server/load.php"
        ).distinct()
    }

    private fun handshake(playlist: Playlist, endpoint: String): Session {
        val cookies = mapOf(
            "mac" to playlist.mac.trim(),
            "stb_lang" to "en",
            "timezone" to "Europe/London"
        )

        val handshakeText = Net.getText(
            "$endpoint?type=stb&action=handshake&token=&JsHttpRequest=1-xml",
            headers(playlist, cookies, token = null)
        )
        val handshakeJs = jsObject(handshakeText)
        val token = handshakeJs?.let { stringOf(it, "token") }.orEmpty()
            .ifBlank {
                // A few portals put the token at the top level.
                runCatching { stringOf(JSONObject(handshakeText), "token") }
                    .getOrDefault("")
            }
        if (token.isBlank()) {
            throw IOException("Portal did not return a session token")
        }

        // get_profile activates the session on most portals and is where a
        // blocked / unknown MAC shows up.
        val metrics = JSONObject()
            .put("mac", playlist.mac.trim())
            .put("sn", "")
            .put("type", "STB")
            .put("model", "MAG250")
            .put("uid", "")
            .put("random", "")
            .toString()
        val profileQuery = "type=stb&action=get_profile&hd=1" +
            "&ver=" + enc(
                "ImageDescription: 0.2.18-r23-250; PORTAL version: 5.6.1; " +
                    "API Version: JS API version: 343; STB API version: 146"
            ) +
            "&num_banks=2&sn=&stb_type=MAG250&image_version=218" +
            "&video_out=hdmi&device_id=&device_id2=&signature=" +
            "&auth_second_step=0&hw_version=1.7-BD-00&not_valid_token=0" +
            "&metrics=" + enc(metrics) +
            "&JsHttpRequest=1-xml"
        val profileText = Net.getText(
            "$endpoint?$profileQuery",
            headers(playlist, cookies, token)
        )
        val profile = jsObject(profileText)
        if (profile == null || profile.length() == 0 ||
            intOf(profile, "block") == 1 || intOf(profile, "blocked") == 1
        ) {
            throw MacRejectedException(
                "Portal rejected this MAC address. Check the MAC is " +
                    "registered and active on the portal."
            )
        }

        return Session(
            token = token,
            cookies = cookies,
            endpoint = endpoint,
            createdMs = System.currentTimeMillis()
        )
    }

    private fun headers(
        playlist: Playlist,
        cookies: Map<String, String>,
        token: String?
    ): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        map["User-Agent"] = playlist.userAgent.trim().ifBlank { MAG_USER_AGENT }
        map["X-User-Agent"] = "Model: MAG250; Link: WiFi"
        map["Cookie"] = cookies.entries.joinToString("; ") { (k, v) ->
            "$k=${enc(v)}"
        }
        map["Accept"] = "*/*"
        if (!token.isNullOrBlank()) map["Authorization"] = "Bearer $token"
        return map
    }

    private fun apiGet(playlist: Playlist, session: Session, query: String): String =
        Net.getText(
            "${session.endpoint}?$query",
            headers(playlist, session.cookies, session.token)
        )

    // ---- Live TV ---------------------------------------------------------------

    private fun loadGenres(
        playlist: Playlist,
        session: Session
    ): Map<String, String> {
        val text = apiGet(
            playlist, session,
            "type=itv&action=get_genres&JsHttpRequest=1-xml"
        )
        val arr = jsArray(text) ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = stringOf(obj, "id")
            val title = stringOf(obj, "title").ifBlank { stringOf(obj, "name") }
            if (id.isNotBlank() && title.isNotBlank()) map[id] = title
        }
        return map
    }

    private fun loadChannels(
        playlist: Playlist,
        session: Session,
        genres: Map<String, String>,
        entries: MutableList<Entry>
    ) {
        val text = try {
            apiGet(
                playlist, session,
                "type=itv&action=get_all_channels&JsHttpRequest=1-xml"
            )
        } catch (e: Exception) {
            throw IOException("Portal did not return its channel list: ${e.message}")
        }
        var data = jsDataArray(text)
        if (data == null || data.length() == 0) {
            // Some portals only serve channels through the ordered list.
            val fallback = runCatching {
                apiGet(
                    playlist, session,
                    "type=itv&action=get_ordered_list&genre=*&fav=0" +
                        "&sortby=number&hd=0&p=1&JsHttpRequest=1-xml"
                )
            }.getOrNull()
            if (fallback != null) data = jsDataArray(fallback)
        }
        if (data == null) return

        for (i in 0 until data.length()) {
            if (entries.size >= MAX_ENTRIES) break
            val obj = data.optJSONObject(i) ?: continue
            val cmd = stringOf(obj, "cmd")
            if (cmd.isBlank()) continue
            val name = stringOf(obj, "name")
                .ifBlank { stringOf(obj, "o_name") }
                .ifBlank { "Channel ${entries.size + 1}" }
            val genreId = stringOf(obj, "tv_genre_id")
                .ifBlank { stringOf(obj, "genre_id") }
            var category = genres[genreId]
                ?: stringOf(obj, "genre").ifBlank { "General" }
            if (intOf(obj, "censored") == 1) category = markAdult(category)

            val archiveEnabled = intOf(obj, "enable_tv_archive") == 1 ||
                intOf(obj, "archive") == 1
            val archiveHours = intOf(obj, "tv_archive_duration")
            val catchupDays = when {
                archiveHours > 0 -> maxOf(1, archiveHours / 24)
                archiveEnabled -> 7
                else -> 0
            }

            entries.add(
                Entry(
                    name = name,
                    url = "stalker://" + URLEncoder.encode(cmd, "UTF-8"),
                    logo = resolveLogo(session.endpoint, stringOf(obj, "logo")),
                    category = category,
                    section = Section.LIVE,
                    tvgId = stringOf(obj, "xmltv_id"),
                    seriesId = "",
                    plot = "",
                    playlistId = playlist.id,
                    streamId = stringOf(obj, "id"),
                    catchupDays = catchupDays,
                    // Archive days are reported for display, but portal
                    // archive playback needs create_link archive params,
                    // so no catchupSource template is offered here.
                    catchupType = if (catchupDays > 0) "stalker" else "",
                    catchupSource = ""
                )
            )
        }
    }

    // ---- Movies / series (best-effort) -----------------------------------------

    private fun loadCategories(
        playlist: Playlist,
        session: Session,
        type: String
    ): Map<String, String> {
        val text = apiGet(
            playlist, session,
            "type=$type&action=get_categories&JsHttpRequest=1-xml"
        )
        val arr = jsArray(text) ?: jsDataArray(text) ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = stringOf(obj, "id")
            val title = stringOf(obj, "title").ifBlank { stringOf(obj, "name") }
            if (id.isNotBlank() && title.isNotBlank()) map[id] = title
        }
        return map
    }

    private fun loadOrderedList(
        playlist: Playlist,
        session: Session,
        type: String,
        section: Section,
        categories: Map<String, String>,
        entries: MutableList<Entry>
    ) {
        var collected = 0
        for (page in 1..MAX_PAGES) {
            if (entries.size >= MAX_ENTRIES) break
            val text = try {
                apiGet(
                    playlist, session,
                    "type=$type&action=get_ordered_list&category=*&fav=0" +
                        "&sortby=added&hd=0&p=$page&movie_id=0&season_id=0" +
                        "&episode_id=0&not_ended=0&JsHttpRequest=1-xml"
                )
            } catch (e: Exception) {
                if (page == 1) throw e
                break // keep what earlier pages gave us
            }
            val js = jsObject(text)
            val data = jsDataArray(text) ?: break
            if (data.length() == 0) break

            for (i in 0 until data.length()) {
                if (entries.size >= MAX_ENTRIES) break
                val obj = data.optJSONObject(i) ?: continue
                val cmd = stringOf(obj, "cmd").ifBlank { stringOf(obj, "url") }
                // Without a cmd there is nothing create_link can resolve;
                // skip rather than show an item that can never play. (For
                // series this means only directly-playable entries appear.)
                if (cmd.isBlank()) continue
                val name = stringOf(obj, "name")
                    .ifBlank { stringOf(obj, "o_name") }
                    .ifBlank { "Item ${entries.size + 1}" }
                val categoryId = stringOf(obj, "category_id")
                var category = categories[categoryId] ?: section.label
                if (intOf(obj, "censored") == 1) category = markAdult(category)
                val logoRaw = stringOf(obj, "screenshot_uri")
                    .ifBlank { stringOf(obj, "logo") }
                    .ifBlank { stringOf(obj, "cover") }

                entries.add(
                    Entry(
                        name = name,
                        url = "stalker://" + URLEncoder.encode(cmd, "UTF-8"),
                        logo = resolveLogo(session.endpoint, logoRaw),
                        category = category,
                        section = section,
                        tvgId = "",
                        seriesId = "",
                        plot = stringOf(obj, "description")
                            .ifBlank { stringOf(obj, "plot") },
                        playlistId = playlist.id,
                        streamId = stringOf(obj, "id"),
                        catchupDays = 0,
                        catchupType = "",
                        catchupSource = ""
                    )
                )
                collected++
            }

            val totalItems = js?.let { intOf(it, "total_items") } ?: 0
            val pageSize = js?.let { intOf(it, "max_page_items") } ?: 0
            if (totalItems > 0 && collected >= totalItems) break
            if (pageSize > 0 && data.length() < pageSize) break
            if (totalItems <= 0 && pageSize <= 0) break // single-page portal
        }
    }

    // ---- create_link -------------------------------------------------------------

    /** Which portal `type` values to try, most likely first. */
    private fun linkTypesFor(cmd: String): List<String> {
        val lower = cmd.lowercase()
        val looksLikeVod = lower.contains("/media/") ||
            listOf(".mp4", ".mkv", ".avi", ".mpg", ".mpeg", ".mov", ".wmv", ".webm")
                .any { lower.contains(it) }
        return if (looksLikeVod) listOf("vod", "itv") else listOf("itv", "vod")
    }

    private fun tryCreateLink(
        playlist: Playlist,
        session: Session,
        cmd: String,
        type: String
    ): String? {
        val text = apiGet(
            playlist, session,
            "type=$type&action=create_link&cmd=${enc(cmd)}&series=" +
                "&forced_storage=&disable_ad=0&download=0&JsHttpRequest=1-xml"
        )
        val js = jsObject(text)
        val raw = when {
            js != null -> stringOf(js, "cmd").ifBlank { stringOf(js, "url") }
            else -> (jsValue(text) as? String).orEmpty()
        }
        if (raw.isBlank()) return null
        // Responses look like "ffmpeg http://..." or "auto http://...".
        return extractUrl(raw) ?: raw.trim().takeIf { it.contains("://") }
    }

    /** Extracts the first http(s) URL from a portal command string. */
    private fun extractUrl(raw: String): String? {
        val httpIndex = raw.indexOf("http://")
        val httpsIndex = raw.indexOf("https://")
        val start = when {
            httpIndex < 0 -> httpsIndex
            httpsIndex < 0 -> httpIndex
            else -> minOf(httpIndex, httpsIndex)
        }
        if (start < 0) return null
        return raw.substring(start).trim()
            .trimEnd('"', '\'', ' ', '\t', '\n', '\r')
            .ifBlank { null }
    }

    // ---- JSON helpers --------------------------------------------------------------
    // Portal responses are usually {"js": {...}} but some endpoints return
    // the payload raw, and values flip between strings and numbers.

    private fun jsValue(text: String): Any? {
        val trimmed = text.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        val root = JSONObject(trimmed)
        return if (root.has("js")) root.opt("js") else root
    }

    private fun jsObject(text: String): JSONObject? =
        runCatching { jsValue(text) as? JSONObject }.getOrNull()

    private fun jsArray(text: String): JSONArray? =
        runCatching { jsValue(text) as? JSONArray }.getOrNull()

    /** The `data` array inside js, or js itself when it is an array. */
    private fun jsDataArray(text: String): JSONArray? {
        val value = runCatching { jsValue(text) }.getOrNull() ?: return null
        return when (value) {
            is JSONArray -> value
            is JSONObject -> value.optJSONArray("data")
                ?: value.optJSONArray("channels")
            else -> null
        }
    }

    private fun stringOf(obj: JSONObject, key: String): String {
        val value = obj.optString(key).trim()
        return if (value.equals("null", ignoreCase = true)) "" else value
    }

    /** Parses ints that may arrive as numbers, numeric strings or booleans. */
    private fun intOf(obj: JSONObject, key: String): Int {
        val raw = obj.optString(key).trim()
        if (raw.equals("true", ignoreCase = true)) return 1
        if (raw.equals("false", ignoreCase = true)) return 0
        return raw.toDoubleOrNull()?.toInt() ?: 0
    }

    // ---- Misc helpers ----------------------------------------------------------------

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** Appends an 18+ marker so parental auto-lock can spot censored items
     *  even when the portal's category name does not say so. */
    private fun markAdult(category: String): String {
        val lower = category.lowercase()
        return if (lower.contains("18+") || lower.contains("adult")) {
            category
        } else {
            "$category 18+"
        }
    }

    /** Resolves a possibly-relative logo path against the portal base. */
    private fun resolveLogo(endpoint: String, logo: String): String {
        val raw = logo.trim()
        if (raw.isEmpty() || raw.startsWith("http://") || raw.startsWith("https://")) {
            return raw
        }
        val base = endpoint
            .removeSuffix("/server/load.php")
            .removeSuffix("/portal.php")
        return runCatching { URL(URL("$base/"), raw).toString() }
            .getOrDefault(raw)
    }
}
