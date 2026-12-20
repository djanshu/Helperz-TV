package com.techhelperz.helperztv

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Helperz TV data model + on-device storage.
 *
 * Helperz TV is a player only: it ships with one built-in playlist of free,
 * official public streams ("Helperz Free Channels") and otherwise plays
 * only providers the user adds themselves (M3U link/file, Xtream Codes
 * account or Stalker/Ministra portal).
 */

enum class Section(val label: String) {
    LIVE("Live TV"),
    MOVIES("Movies"),
    SERIES("Series")
}

/**
 * A user provider/playlist. type: "m3u" (URL), "m3u_file" (local file
 * copied into app storage, url = file name), "xtream" (url = server base)
 * or "stalker" (url = portal URL, mac = MAC address).
 */
data class Playlist(
    val id: String,
    var name: String,
    val type: String,
    var url: String,
    var username: String = "",
    var password: String = "",
    var epgUrl: String = "",
    var mac: String = "",
    var userAgent: String = "",
    var epgShiftHours: Int = 0,
    var autoUpdateHours: Int = 0,
    var lastUpdatedMs: Long = 0L
) {
    val isXtream: Boolean get() = type == "xtream"
    val isStalker: Boolean get() = type == "stalker"
    val isLocalFile: Boolean get() = type == "m3u_file"
    val typeLabel: String
        get() = when (type) {
            "xtream" -> "Xtream"
            "stalker" -> "Stalker"
            "m3u_file" -> "M3U file"
            else -> "M3U"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type).put("url", url)
        .put("username", username).put("password", password).put("epgUrl", epgUrl)
        .put("mac", mac).put("userAgent", userAgent)
        .put("epgShiftHours", epgShiftHours).put("autoUpdateHours", autoUpdateHours)
        .put("lastUpdatedMs", lastUpdatedMs)

    companion object {
        fun fromJson(o: JSONObject): Playlist = Playlist(
            id = o.optString("id"),
            name = o.optString("name", "Playlist"),
            type = o.optString("type", "m3u"),
            url = o.optString("url"),
            username = o.optString("username"),
            password = o.optString("password"),
            epgUrl = o.optString("epgUrl"),
            mac = o.optString("mac"),
            userAgent = o.optString("userAgent"),
            epgShiftHours = o.optInt("epgShiftHours", 0),
            autoUpdateHours = o.optInt("autoUpdateHours", 0),
            lastUpdatedMs = o.optLong("lastUpdatedMs", 0L)
        )
    }
}

/** One playable item (live channel, movie, series show or episode). */
data class Entry(
    val name: String,
    val url: String, // empty for an Xtream series show (episodes fetched on tap)
    val logo: String? = null,
    val category: String = "General",
    val section: Section = Section.LIVE,
    val tvgId: String? = null,
    val seriesId: String? = null,
    val plot: String? = null,
    val playlistId: String = "",
    val streamId: String? = null,
    val catchupDays: Int = 0,
    val catchupType: String? = null,
    val catchupSource: String? = null
) {
    /** Stable identity for favorites / recents / resume / locks. */
    fun key(): String =
        "$playlistId|${section.name}|${seriesId ?: streamId ?: url}|$name"

    val needsStalkerResolve: Boolean get() = url.startsWith("stalker://")

    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("url", url).put("logo", logo ?: "")
        .put("category", category).put("section", section.name)
        .put("tvgId", tvgId ?: "").put("seriesId", seriesId ?: "")
        .put("plot", plot ?: "").put("playlistId", playlistId)
        .put("streamId", streamId ?: "").put("catchupDays", catchupDays)
        .put("catchupType", catchupType ?: "").put("catchupSource", catchupSource ?: "")

    companion object {
        fun fromJson(o: JSONObject): Entry = Entry(
            name = o.optString("name"),
            url = o.optString("url"),
            logo = o.optString("logo").ifBlank { null },
            category = o.optString("category", "General"),
            section = runCatching { Section.valueOf(o.optString("section", "LIVE")) }
                .getOrDefault(Section.LIVE),
            tvgId = o.optString("tvgId").ifBlank { null },
            seriesId = o.optString("seriesId").ifBlank { null },
            plot = o.optString("plot").ifBlank { null },
            playlistId = o.optString("playlistId"),
            streamId = o.optString("streamId").ifBlank { null },
            catchupDays = o.optInt("catchupDays", 0),
            catchupType = o.optString("catchupType").ifBlank { null },
            catchupSource = o.optString("catchupSource").ifBlank { null }
        )
    }
}

data class Program(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val description: String? = null
)

/** In-memory EPG for the currently loaded playlist (now/next lookups). */
object EpgStore {
    @Volatile
    var byChannel: Map<String, List<Program>> = emptyMap()

    fun programsFor(tvgId: String?): List<Program> {
        if (tvgId.isNullOrBlank()) return emptyList()
        return byChannel[tvgId] ?: byChannel[tvgId.lowercase()] ?: emptyList()
    }

    fun nowNext(tvgId: String?): Pair<Program?, Program?> {
        val list = programsFor(tvgId)
        if (list.isEmpty()) return null to null
        val now = System.currentTimeMillis()
        val current = list.firstOrNull { now in it.startMs until it.endMs }
        val next = list.firstOrNull { it.startMs > now }
        return current to next
    }

    /** Short "Now: … • Next: …" line, or null when no EPG matches. */
    fun line(entry: Entry): String? {
        val (now, next) = nowNext(entry.tvgId)
        if (now == null && next == null) return null
        return buildString {
            if (now != null) append("Now: ${now.title}")
            if (next != null) {
                if (isNotEmpty()) append("  •  ")
                append("Next: ${next.title}")
            }
        }
    }
}

/** Queue handed to the player without blowing the intent size limit. */
object PlayerQueue {
    var entries: List<Entry> = emptyList()
    var index: Int = 0
}

/** Live channels handed to the EPG guide / multi-screen. */
object LiveHolder {
    var entries: List<Entry> = emptyList()
    var initial: Entry? = null
}

object Store {
    const val DEFAULT_PLAYLIST_ID = "helperz-free"
    const val DEFAULT_USER_AGENT = "HelperzTV/1.0 (Android)"
    const val DEFAULT_PLAYLIST_URL =
        "https://raw.githubusercontent.com/djanshu/helperzplaylist/main/playlist"

    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences("helperztv", Context.MODE_PRIVATE)
        if (playlists().isEmpty()) {
            savePlaylists(
                listOf(
                    Playlist(
                        id = DEFAULT_PLAYLIST_ID,
                        name = "Helperz Free Channels",
                        type = "m3u",
                        url = DEFAULT_PLAYLIST_URL
                    )
                )
            )
            setActivePlaylistId(DEFAULT_PLAYLIST_ID)
        }
    }

    // ---- Playlists -------------------------------------------------------

    fun playlists(): List<Playlist> {
        val raw = prefs.getString("playlists", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { Playlist.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("playlists", arr.toString()).apply()
    }

    fun activePlaylist(): Playlist? {
        val list = playlists()
        val id = prefs.getString("active_playlist", null)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun setActivePlaylistId(id: String) {
        prefs.edit().putString("active_playlist", id).apply()
    }

    fun playlistById(id: String): Playlist? = playlists().firstOrNull { it.id == id }

    fun markPlaylistUpdated(id: String) {
        savePlaylists(playlists().map {
            if (it.id == id) it.copy(lastUpdatedMs = System.currentTimeMillis()) else it
        })
    }

    /** Effective User-Agent: per-provider, else global, else default. */
    fun userAgentFor(playlist: Playlist?): String =
        playlist?.userAgent?.ifBlank { null }
            ?: globalUserAgent.ifBlank { DEFAULT_USER_AGENT }

    // ---- Local M3U files ---------------------------------------------------

    private fun localDir(): File =
        File(appContext.filesDir, "playlists").apply { mkdirs() }

    fun saveLocalPlaylistFile(playlistId: String, content: String): String {
        val fileName = "playlist_${playlistId.hashCode()}.m3u"
        File(localDir(), fileName).writeText(content)
        return fileName
    }

    fun readLocalPlaylistFile(fileName: String): String {
        val file = File(localDir(), File(fileName).name)
        if (!file.exists()) throw IllegalStateException("Local playlist file is missing")
        return file.readText()
    }

    fun deleteLocalPlaylistFile(fileName: String) {
        runCatching { File(localDir(), File(fileName).name).delete() }
    }

    // ---- Parsed-channel cache (fast, offline-tolerant reopen) ------------

    private fun cacheFile(playlistId: String): File =
        File(appContext.cacheDir, "entries_${playlistId.hashCode()}.json")

    fun saveCache(playlistId: String, entries: List<Entry>, epgUrl: String) {
        runCatching {
            val arr = JSONArray()
            entries.forEach { arr.put(it.toJson()) }
            val root = JSONObject().put("epgUrl", epgUrl).put("entries", arr)
            cacheFile(playlistId).writeText(root.toString())
        }
    }

    /** Returns cached entries + EPG URL, or null when nothing is cached. */
    fun loadCache(playlistId: String): Pair<List<Entry>, String>? {
        val file = cacheFile(playlistId)
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val arr = root.getJSONArray("entries")
            val entries = List(arr.length()) { Entry.fromJson(arr.getJSONObject(it)) }
            entries to root.optString("epgUrl")
        }.getOrNull()
    }

    fun clearCache() {
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    fun cacheSizeKb(): Long = runCatching {
        (appContext.cacheDir.listFiles()?.sumOf { it.length() } ?: 0L) / 1024
    }.getOrDefault(0L)

    // ---- Favorites / recents / resume ------------------------------------

    private fun entryListPref(key: String): MutableList<Entry> {
        val raw = prefs.getString(key, null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { Entry.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(mutableListOf())
    }

    private fun saveEntryListPref(key: String, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun favorites(): List<Entry> = entryListPref("favorites")

    fun isFavorite(entry: Entry): Boolean = favorites().any { it.key() == entry.key() }

    /** Toggles favorite; returns true when it is now a favorite. */
    fun toggleFavorite(entry: Entry): Boolean {
        val list = entryListPref("favorites")
        val existing = list.indexOfFirst { it.key() == entry.key() }
        return if (existing >= 0) {
            list.removeAt(existing)
            saveEntryListPref("favorites", list)
            false
        } else {
            list.add(0, entry)
            saveEntryListPref("favorites", list)
            true
        }
    }

    // Favorite groups: entry key -> group name.
    fun favoriteGroup(entry: Entry): String? = runCatching {
        JSONObject(prefs.getString("fav_groups", "{}") ?: "{}")
            .optString(entry.key()).ifBlank { null }
    }.getOrNull()

    fun setFavoriteGroup(entry: Entry, group: String?) {
        val obj = runCatching {
            JSONObject(prefs.getString("fav_groups", "{}") ?: "{}")
        }.getOrDefault(JSONObject())
        if (group.isNullOrBlank()) obj.remove(entry.key()) else obj.put(entry.key(), group)
        prefs.edit().putString("fav_groups", obj.toString()).apply()
    }

    fun favoriteGroups(): List<String> =
        favorites().mapNotNull { favoriteGroup(it) }.distinct().sorted()

    fun recents(): List<Entry> = entryListPref("recents")

    fun addRecent(entry: Entry) {
        val list = entryListPref("recents")
        list.removeAll { it.key() == entry.key() }
        list.add(0, entry)
        saveEntryListPref("recents", list.take(50))
    }

    fun resumePosition(entry: Entry): Long =
        prefs.getLong("resume_${entry.key().hashCode()}", 0L)

    fun resumeDuration(entry: Entry): Long =
        prefs.getLong("duration_${entry.key().hashCode()}", 0L)

    fun saveResumePosition(entry: Entry, positionMs: Long, durationMs: Long) {
        val key = "resume_${entry.key().hashCode()}"
        val durKey = "duration_${entry.key().hashCode()}"
        val editor = prefs.edit()
        val finished = durationMs > 0 && positionMs > durationMs - 10_000
        if (entry.section == Section.LIVE || positionMs <= 0 || finished) {
            editor.remove(key)
            if (finished && entry.section != Section.LIVE) {
                editor.putLong(durKey, durationMs)
            }
        } else {
            editor.putLong(key, positionMs)
            if (durationMs > 0) editor.putLong(durKey, durationMs)
        }
        editor.apply()
        if (finished && entry.section != Section.LIVE) setWatched(entry, true)
    }

    /** Movies/episodes started but not finished, newest first. */
    fun continueWatching(): List<Entry> = recents().filter {
        it.section != Section.LIVE && resumePosition(it) > 5_000 && !isWatched(it)
    }

    // ---- Watched / locked / hidden sets --------------------------------------

    private fun stringSetPref(key: String): MutableSet<String> =
        prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()

    private fun saveStringSetPref(key: String, set: Set<String>) {
        prefs.edit().putStringSet(key, set).apply()
    }

    fun isWatched(entry: Entry): Boolean = entry.key() in stringSetPref("watched")

    fun setWatched(entry: Entry, watched: Boolean) {
        val set = stringSetPref("watched")
        if (watched) set.add(entry.key()) else set.remove(entry.key())
        saveStringSetPref("watched", set)
        if (watched) {
            prefs.edit().remove("resume_${entry.key().hashCode()}").apply()
        }
    }

    fun lockedKeys(): Set<String> = stringSetPref("locked_keys")
    fun hiddenKeys(): Set<String> = stringSetPref("hidden_keys")
    fun lockedCategories(): Set<String> = stringSetPref("locked_categories")
    fun hiddenCategories(): Set<String> = stringSetPref("hidden_categories")

    fun toggleInSet(key: String, value: String): Boolean {
        val set = stringSetPref(key)
        val nowIn = if (value in set) {
            set.remove(value); false
        } else {
            set.add(value); true
        }
        saveStringSetPref(key, set)
        return nowIn
    }

    fun isEntryLocked(entry: Entry): Boolean =
        entry.key() in lockedKeys() || entry.category in lockedCategories() ||
            isAdult(entry.category) || isAdult(entry.name)

    fun isEntryHidden(entry: Entry): Boolean =
        entry.key() in hiddenKeys() || entry.category in hiddenCategories()

    private fun isAdult(text: String): Boolean {
        val hay = text.lowercase()
        return listOf("adult", "xxx", "18+", "porn", "erotic", "for adults")
            .any { hay.contains(it) }
    }

    var showHidden: Boolean
        get() = prefs.getBoolean("show_hidden", false)
        set(value) = prefs.edit().putBoolean("show_hidden", value).apply()

    // ---- Parental PIN (salted SHA-256 hash, never stored plain) ---------------

    private fun hashPin(pin: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    val hasPin: Boolean get() = prefs.getString("pin_hash", null) != null

    fun setPin(pin: String) {
        val salt = System.nanoTime().toString() + (0..99999).random()
        prefs.edit()
            .putString("pin_salt", salt)
            .putString("pin_hash", hashPin(pin, salt))
            .apply()
    }

    fun clearPin() {
        prefs.edit().remove("pin_hash").remove("pin_salt").apply()
    }

    fun checkPin(pin: String): Boolean {
        val salt = prefs.getString("pin_salt", null) ?: return false
        val stored = prefs.getString("pin_hash", null) ?: return false
        return hashPin(pin, salt) == stored
    }

    // ---- Settings ----------------------------------------------------------

    var gridView: Boolean
        get() = prefs.getBoolean("grid_view", true)
        set(value) = prefs.edit().putBoolean("grid_view", value).apply()

    var defaultSection: Section
        get() = runCatching {
            Section.valueOf(prefs.getString("default_section", "LIVE") ?: "LIVE")
        }.getOrDefault(Section.LIVE)
        set(value) = prefs.edit().putString("default_section", value.name).apply()

    var backgroundPlay: Boolean
        get() = prefs.getBoolean("background_play", false)
        set(value) = prefs.edit().putBoolean("background_play", value).apply()

    /** "system", "dark" or "light". */
    var themeMode: String
        get() = prefs.getString("theme_mode", "dark") ?: "dark"
        set(value) = prefs.edit().putString("theme_mode", value).apply()

    var sortAz: Boolean
        get() = prefs.getBoolean("sort_az", false)
        set(value) = prefs.edit().putBoolean("sort_az", value).apply()

    /** "default", "low" or "high". */
    var bufferPreset: String
        get() = prefs.getString("buffer_preset", "default") ?: "default"
        set(value) = prefs.edit().putString("buffer_preset", value).apply()

    /** "auto", "hardware" or "software". */
    var decoderPref: String
        get() = prefs.getString("decoder_pref", "auto") ?: "auto"
        set(value) = prefs.edit().putString("decoder_pref", value).apply()

    var autoplayLastChannel: Boolean
        get() = prefs.getBoolean("autoplay_last", false)
        set(value) = prefs.edit().putBoolean("autoplay_last", value).apply()

    /** Global playlist/EPG auto-refresh interval in hours; 0 = every open. */
    var autoRefreshHours: Int
        get() = prefs.getInt("auto_refresh_hours", 0)
        set(value) = prefs.edit().putInt("auto_refresh_hours", value).apply()

    var globalUserAgent: String
        get() = prefs.getString("global_user_agent", "") ?: ""
        set(value) = prefs.edit().putString("global_user_agent", value).apply()

    var lastEpgFetchMs: Long
        get() = prefs.getLong("last_epg_fetch", 0L)
        set(value) = prefs.edit().putLong("last_epg_fetch", value).apply()

    // ---- Backup / restore --------------------------------------------------

    // WARNING: a backup contains provider passwords/MAC and the PIN hash.
    // The UI warns the user to keep the file private.
    fun exportBackup(): String {
        val settings = JSONObject()
            .put("gridView", gridView)
            .put("defaultSection", defaultSection.name)
            .put("backgroundPlay", backgroundPlay)
            .put("themeMode", themeMode)
            .put("sortAz", sortAz)
            .put("bufferPreset", bufferPreset)
            .put("decoderPref", decoderPref)
            .put("autoplayLastChannel", autoplayLastChannel)
            .put("autoRefreshHours", autoRefreshHours)
            .put("globalUserAgent", globalUserAgent)
        return JSONObject()
            .put("app", "Helperz TV")
            .put("version", 2)
            .put("playlists", JSONArray().also { a -> playlists().forEach { a.put(it.toJson()) } })
            .put("favorites", JSONArray().also { a -> favorites().forEach { a.put(it.toJson()) } })
            .put("recents", JSONArray().also { a -> recents().forEach { a.put(it.toJson()) } })
            .put("settings", settings)
            .put("pinSalt", prefs.getString("pin_salt", "") ?: "")
            .put("pinHash", prefs.getString("pin_hash", "") ?: "")
            .put("lockedKeys", JSONArray(lockedKeys().toList()))
            .put("hiddenKeys", JSONArray(hiddenKeys().toList()))
            .put("lockedCategories", JSONArray(lockedCategories().toList()))
            .put("hiddenCategories", JSONArray(hiddenCategories().toList()))
            .put("watched", JSONArray(stringSetPref("watched").toList()))
            .put("favGroups", prefs.getString("fav_groups", "{}") ?: "{}")
            .toString(2)
    }

    /** Imports a backup; returns the number of playlists imported. */
    fun importBackup(json: String): Int {
        val root = JSONObject(json)
        val arr = root.optJSONArray("playlists") ?: JSONArray()
        val imported = List(arr.length()) { Playlist.fromJson(arr.getJSONObject(it)) }
            .filter { it.id.isNotBlank() && it.url.isNotBlank() }
        if (imported.isEmpty()) return 0
        savePlaylists(imported)
        setActivePlaylistId(imported.first().id)
        root.optJSONArray("favorites")?.let { favs ->
            saveEntryListPref(
                "favorites",
                List(favs.length()) { Entry.fromJson(favs.getJSONObject(it)) }
            )
        }
        root.optJSONArray("recents")?.let { recs ->
            saveEntryListPref(
                "recents",
                List(recs.length()) { Entry.fromJson(recs.getJSONObject(it)) }
            )
        }
        root.optJSONObject("settings")?.let { st ->
            gridView = st.optBoolean("gridView", gridView)
            defaultSection = runCatching {
                Section.valueOf(st.optString("defaultSection", "LIVE"))
            }.getOrDefault(Section.LIVE)
            backgroundPlay = st.optBoolean("backgroundPlay", backgroundPlay)
            themeMode = st.optString("themeMode", themeMode)
            sortAz = st.optBoolean("sortAz", sortAz)
            bufferPreset = st.optString("bufferPreset", bufferPreset)
            decoderPref = st.optString("decoderPref", decoderPref)
            autoplayLastChannel =
                st.optBoolean("autoplayLastChannel", autoplayLastChannel)
            autoRefreshHours = st.optInt("autoRefreshHours", autoRefreshHours)
            globalUserAgent = st.optString("globalUserAgent", globalUserAgent)
        }
        val pinHash = root.optString("pinHash")
        if (pinHash.isNotBlank()) {
            prefs.edit()
                .putString("pin_salt", root.optString("pinSalt"))
                .putString("pin_hash", pinHash)
                .apply()
        }
        fun restoreSet(jsonKey: String, prefKey: String) {
            root.optJSONArray(jsonKey)?.let { a ->
                saveStringSetPref(
                    prefKey,
                    (0 until a.length()).map { a.optString(it) }
                        .filter { it.isNotBlank() }.toSet()
                )
            }
        }
        restoreSet("lockedKeys", "locked_keys")
        restoreSet("hiddenKeys", "hidden_keys")
        restoreSet("lockedCategories", "locked_categories")
        restoreSet("hiddenCategories", "hidden_categories")
        restoreSet("watched", "watched")
        root.optString("favGroups").ifBlank { null }?.let {
            prefs.edit().putString("fav_groups", it).apply()
        }
        return imported.size
    }
}
