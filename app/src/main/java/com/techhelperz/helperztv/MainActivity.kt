package com.techhelperz.helperztv

import android.content.Intent
import android.graphics.Color
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.UUID

/**
 * Helperz TV home: Live TV / Movies / Series / Favorites / Recent,
 * categories, search, provider management (M3U link/file, Xtream,
 * Stalker), EPG guide, multi-screen, recordings and settings.
 * Player-only app — see About in Settings for the disclaimer.
 */
class MainActivity : AppCompatActivity() {

    private enum class Tab { LIVE, MOVIES, SERIES, FAVORITES, RECENT }

    private lateinit var listView: RecyclerView
    private lateinit var categoryView: RecyclerView
    private lateinit var statusView: TextView
    private lateinit var emptyView: TextView
    private lateinit var loadingView: ProgressBar
    private lateinit var playlistNameView: TextView
    private lateinit var viewButton: Button
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var entryAdapter: EntryAdapter

    private var entries: List<Entry> = emptyList()
    private var displayed: List<Entry> = emptyList()
    private var tab: Tab = Tab.LIVE
    private var selectedCategory: String = ALL
    private var query: String = ""
    private var loadGeneration = 0
    private var appliedThemeMode: String = ""
    private var autoplayDone = false
    private lateinit var continueAdapter: EntryAdapter

    private var appliedGridView: Boolean? = null
    private val searchHandler = Handler(Looper.getMainLooper())
    private var searchRunnable: Runnable? = null

    private var pendingLocalName: String = ""
    private var pendingLocalEditId: String? = null

    private val localFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val result = runCatching {
                contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                } ?: throw IllegalStateException("Could not read file")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { content ->
                    if (!content.contains("#EXTINF") && !content.contains("#EXTM3U")) {
                        toast("That file does not look like an M3U playlist")
                        return@onSuccess
                    }
                    val editId = pendingLocalEditId
                    val id = editId ?: UUID.randomUUID().toString()
                    val fileName = Store.saveLocalPlaylistFile(id, content)
                    val existing = editId?.let { Store.playlistById(it) }
                    val playlist = Playlist(
                        id = id,
                        name = pendingLocalName.ifBlank {
                            existing?.name ?: "Local Playlist"
                        },
                        type = "m3u_file",
                        url = fileName,
                        epgUrl = existing?.epgUrl ?: "",
                        userAgent = existing?.userAgent ?: "",
                        epgShiftHours = existing?.epgShiftHours ?: 0,
                        autoUpdateHours = existing?.autoUpdateHours ?: 0
                    )
                    saveAndLoadPlaylist(playlist, isNew = editId == null)
                }.onFailure { toast("Could not read file: ${it.message}") }
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Store.init(this)
        appliedThemeMode = Store.themeMode
        AppCompatDelegate.setDefaultNightMode(
            when (Store.themeMode) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "system" -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                else -> AppCompatDelegate.MODE_NIGHT_YES
            }
        )
        super.onCreate(savedInstanceState)
        // TV / TV box / stick: landscape + overscan-safe padding.
        // Phone rotation and padding are unchanged.
        TvSupport.applyLandscapeIfTv(this)
        setContentView(R.layout.activity_main)
        TvSupport.applyOverscanPadding(
            this, findViewById(R.id.rootLayout), 16, 16
        )
        applyThemeColors()

        listView = findViewById(R.id.list)
        categoryView = findViewById(R.id.categories)
        statusView = findViewById(R.id.status)
        emptyView = findViewById(R.id.empty)
        loadingView = findViewById(R.id.loading)
        playlistNameView = findViewById(R.id.playlistName)
        viewButton = findViewById(R.id.viewButton)

        tab = when (Store.defaultSection) {
            Section.LIVE -> Tab.LIVE
            Section.MOVIES -> Tab.MOVIES
            Section.SERIES -> Tab.SERIES
        }

        categoryView.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        categoryAdapter = CategoryAdapter(
            onClick = { category ->
                selectedCategory = category
                applyFilter()
            },
            onLongClick = { category -> showCategoryMenu(category) }
        )
        categoryView.adapter = categoryAdapter

        setupEntryList()

        findViewById<Button>(R.id.tabLive).setOnClickListener { selectTab(Tab.LIVE) }
        findViewById<Button>(R.id.tabMovies).setOnClickListener { selectTab(Tab.MOVIES) }
        findViewById<Button>(R.id.tabSeries).setOnClickListener { selectTab(Tab.SERIES) }
        findViewById<Button>(R.id.tabFavorites)
            .setOnClickListener { selectTab(Tab.FAVORITES) }
        findViewById<Button>(R.id.tabRecent).setOnClickListener { selectTab(Tab.RECENT) }
        findViewById<Button>(R.id.playlistsButton)
            .setOnClickListener { showPlaylistsDialog() }
        findViewById<Button>(R.id.refreshButton).setOnClickListener {
            loadActivePlaylist(forceRefresh = true)
        }
        findViewById<Button>(R.id.settingsButton)
            .setOnClickListener {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        findViewById<Button>(R.id.guideButton).setOnClickListener {
            LiveHolder.entries = entries.filter { it.section == Section.LIVE }
            LiveHolder.initial = null
            startActivity(Intent(this, EpgGuideActivity::class.java))
        }
        findViewById<Button>(R.id.multiButton).setOnClickListener {
            LiveHolder.entries = entries.filter { it.section == Section.LIVE }
            LiveHolder.initial =
                LiveHolder.entries.firstOrNull { !Store.isEntryHidden(it) }
            startActivity(Intent(this, MultiScreenActivity::class.java))
        }
        findViewById<Button>(R.id.recordingsButton).setOnClickListener {
            startActivity(Intent(this, RecordingsActivity::class.java))
        }
        findViewById<Button>(R.id.sortButton).setOnClickListener {
            Store.sortAz = !Store.sortAz
            updateSortButton()
            applyFilter()
        }
        updateSortButton()
        setupContinueRow()
        viewButton.setOnClickListener {
            Store.gridView = !Store.gridView
            setupEntryList()
            applyFilter()
        }

        val searchField = findViewById<EditText>(R.id.search)
        searchField.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim()?.lowercase() ?: ""
                // Debounce: filtering up to 30k entries on every
                // keystroke janks low-end TV boxes.
                searchRunnable?.let { searchHandler.removeCallbacks(it) }
                val runnable = Runnable { applyFilter() }
                searchRunnable = runnable
                searchHandler.postDelayed(runnable, 250)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE
            ) {
                focusFirstResult()
                true
            } else {
                false
            }
        }

        updateTabSelection()
        loadActivePlaylist(forceRefresh = false)
        // Sensible first remote focus on TV (never the search box,
        // which would pop the on-screen keyboard immediately).
        TvSupport.requestInitialFocus(this, selectedTabButton())
    }

    private fun selectedTabButton(): Button = findViewById(
        when (tab) {
            Tab.LIVE -> R.id.tabLive
            Tab.MOVIES -> R.id.tabMovies
            Tab.SERIES -> R.id.tabSeries
            Tab.FAVORITES -> R.id.tabFavorites
            Tab.RECENT -> R.id.tabRecent
        }
    )

    private fun focusFirstResult() {
        listView.post {
            val holder = listView.findViewHolderForAdapterPosition(0)
            if (holder != null) {
                holder.itemView.requestFocus()
            } else {
                selectedTabButton().requestFocus()
            }
        }
    }

    /**
     * Remote MENU key outside a channel/category card opens the
     * providers menu (cards themselves handle MENU as long-press).
     * BACK first clears an active search instead of leaving the app.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> {
                    val focused = currentFocus
                    val inList = focused != null &&
                        (isDescendantOf(focused, listView) ||
                            isDescendantOf(focused, categoryView) ||
                            isDescendantOf(
                                focused,
                                findViewById(R.id.continueList)
                            ))
                    if (!inList) {
                        showPlaylistsDialog()
                        return true
                    }
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (query.isNotEmpty()) {
                        findViewById<EditText>(R.id.search).setText("")
                        query = ""
                        applyFilter()
                        selectedTabButton().requestFocus()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isDescendantOf(view: View, parent: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === parent) return true
            current = current.parent as? View
        }
        return false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Recompute grid columns for the new orientation/screen size.
        setupEntryList()
        applyFilter()
    }

    override fun onResume() {
        super.onResume()
        if (appliedThemeMode != Store.themeMode) {
            recreate()
            return
        }
        // Favorites/recents/settings may have changed elsewhere.
        // setupEntryList() is a no-op unless grid/list changed, so
        // returning from the player keeps remote focus and scroll.
        setupEntryList()
        applyFilter()
        if (TvSupport.isTv(this) && currentFocus == null) {
            TvSupport.requestInitialFocus(this, selectedTabButton())
        }
    }

    override fun onDestroy() {
        searchRunnable?.let { searchHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    private fun applyThemeColors() {
        val night = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (!night) {
            findViewById<View>(R.id.rootLayout).setBackgroundColor(
                Color.parseColor("#F4F2FA")
            )
            findViewById<TextView>(R.id.appTitle).setTextColor(
                Color.parseColor("#1A1430")
            )
            findViewById<TextView>(R.id.continueTitle).setTextColor(
                Color.parseColor("#1A1430")
            )
            findViewById<EditText>(R.id.search).setTextColor(
                Color.parseColor("#1A1430")
            )
        }
    }

    private fun updateSortButton() {
        findViewById<Button>(R.id.sortButton).text =
            if (Store.sortAz) "Sort: A–Z" else "Sort: Provider"
    }

    private fun setupContinueRow() {
        val list = findViewById<RecyclerView>(R.id.continueList)
        list.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        continueAdapter = EntryAdapter(
            grid = true,
            isFavorite = { Store.isFavorite(it) },
            onClick = { entry, _ ->
                Parental.guardEntry(this, entry) { play(listOf(entry), 0) }
            },
            onLongClick = { entry -> showEntryMenu(entry) }
        )
        list.adapter = continueAdapter
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun setupEntryList() {
        val grid = Store.gridView
        viewButton.text = if (grid) "Grid" else "List"
        if (appliedGridView == grid && ::entryAdapter.isInitialized) {
            // Same mode: keep adapter, focus and scroll position.
            // Only the column count may need updating (rotation/TV).
            val manager = listView.layoutManager
            if (grid && manager is GridLayoutManager) {
                manager.spanCount = gridColumns()
            }
            return
        }
        appliedGridView = grid
        listView.layoutManager = if (grid) {
            GridLayoutManager(this, gridColumns())
        } else {
            LinearLayoutManager(this)
        }
        entryAdapter = EntryAdapter(
            grid = grid,
            isFavorite = { Store.isFavorite(it) },
            onClick = { entry, position -> onEntryClicked(entry, position) },
            onLongClick = { entry -> showEntryMenu(entry) }
        )
        listView.adapter = entryAdapter
    }

    /** Grid columns from real width: phone 2–3, TV box/stick 5–7. */
    private fun gridColumns(): Int {
        val widthDp = resources.configuration.screenWidthDp
        val cardDp = if (TvSupport.isTv(this)) 175 else 180
        return (widthDp / cardDp).coerceIn(2, 7)
    }

    private fun selectTab(newTab: Tab) {
        tab = newTab
        selectedCategory = ALL
        updateTabSelection()
        applyFilter()
    }

    private fun updateTabSelection() {
        findViewById<Button>(R.id.tabLive).isSelected = tab == Tab.LIVE
        findViewById<Button>(R.id.tabMovies).isSelected = tab == Tab.MOVIES
        findViewById<Button>(R.id.tabSeries).isSelected = tab == Tab.SERIES
        findViewById<Button>(R.id.tabFavorites).isSelected = tab == Tab.FAVORITES
        findViewById<Button>(R.id.tabRecent).isSelected = tab == Tab.RECENT
    }

    private fun tabEntries(): List<Entry> = when (tab) {
        Tab.LIVE -> entries.filter { it.section == Section.LIVE }
        Tab.MOVIES -> entries.filter { it.section == Section.MOVIES }
        Tab.SERIES -> entries.filter { it.section == Section.SERIES }
        Tab.FAVORITES -> Store.favorites()
        Tab.RECENT -> Store.recents()
    }

    private fun applyFilter() {
        val source = tabEntries().filter {
            Store.showHidden || !Store.isEntryHidden(it)
        }
        val categories = when (tab) {
            Tab.FAVORITES -> listOf(ALL, "Live TV", "Movies", "Series") +
                Store.favoriteGroups()
            Tab.RECENT -> listOf(ALL)
            else -> listOf(ALL) + source.map { it.category }.distinct()
                .filter { Store.showHidden || it !in Store.hiddenCategories() }
                .sorted()
                .map {
                    if (Store.hasPin && it in Store.lockedCategories()) {
                        "🔒 $it"
                    } else {
                        it
                    }
                }
        }
        if (selectedCategory !in categories) selectedCategory = ALL
        categoryAdapter.submit(categories, selectedCategory)
        categoryView.visibility =
            if (tab == Tab.RECENT) View.GONE else View.VISIBLE

        val plainCategory = selectedCategory.removePrefix("🔒 ")
        displayed = source.filter { entry ->
            val categoryOk = when {
                selectedCategory == ALL -> true
                tab == Tab.FAVORITES -> when (selectedCategory) {
                    "Live TV" -> entry.section == Section.LIVE
                    "Movies" -> entry.section == Section.MOVIES
                    "Series" -> entry.section == Section.SERIES
                    else -> Store.favoriteGroup(entry) == selectedCategory
                }
                else -> entry.category == plainCategory
            }
            categoryOk &&
                (query.isEmpty() || entry.name.lowercase().contains(query) ||
                    entry.category.lowercase().contains(query))
        }
        if (Store.sortAz && tab != Tab.RECENT) {
            displayed = displayed.sortedBy { it.name.lowercase() }
        }
        // Remember remote focus inside the list so a refresh/filter
        // does not dump focus back to the top of the screen.
        val focusedChild = if (::listView.isInitialized) {
            listView.focusedChild
        } else {
            null
        }
        val focusedPosition = focusedChild?.let {
            listView.getChildAdapterPosition(it)
        } ?: -1
        entryAdapter.submit(displayed)
        if (focusedPosition >= 0 && displayed.isNotEmpty()) {
            listView.post {
                if (currentFocus == null ||
                    !isDescendantOf(currentFocus!!, listView)
                ) {
                    val target = focusedPosition
                        .coerceAtMost(displayed.lastIndex)
                    listView.findViewHolderForAdapterPosition(target)
                        ?.itemView?.requestFocus()
                }
            }
        }

        val continueItems = Store.continueWatching()
            .filter { Store.showHidden || !Store.isEntryHidden(it) }
        findViewById<View>(R.id.continueSection).visibility =
            if (continueItems.isNotEmpty() && query.isEmpty()) {
                View.VISIBLE
            } else {
                View.GONE
            }
        if (::continueAdapter.isInitialized) {
            continueAdapter.submit(continueItems.take(20))
        }

        emptyView.visibility = if (displayed.isEmpty()) View.VISIBLE else View.GONE
        emptyView.text = when {
            query.isNotEmpty() -> "No results for \"$query\"."
            tab == Tab.FAVORITES ->
                if (TvSupport.isTv(this)) {
                    "No favorites yet.\nPress MENU on a channel to add it here."
                } else {
                    "No favorites yet.\nLong-press a channel to add it here."
                }
            tab == Tab.RECENT -> "Nothing watched yet."
            tab == Tab.MOVIES ->
                "No movies in this playlist.\nAdd your own provider from Playlists."
            tab == Tab.SERIES ->
                "No series in this playlist.\nAdd your own provider from Playlists."
            else -> "No channels loaded.\nCheck your internet and tap Refresh."
        }
        val playlist = Store.activePlaylist()
        playlistNameView.text = playlist?.name ?: getString(R.string.tagline)
        if (loadingView.visibility != View.VISIBLE) {
            statusView.text = if (TvSupport.isTv(this)) {
                "${displayed.size} item(s) • MENU key = options"
            } else {
                "${displayed.size} item(s) • long-press = options"
            }
        }
    }

    // ---- Loading -----------------------------------------------------------

    private fun loadActivePlaylist(forceRefresh: Boolean) {
        val playlist = Store.activePlaylist()
        if (playlist == null) {
            entries = emptyList()
            applyFilter()
            return
        }
        playlistNameView.text = playlist.name
        val generation = ++loadGeneration

        // Show cached channels immediately (fast / offline tolerant).
        val cached = Store.loadCache(playlist.id)
        if (cached != null && cached.first.isNotEmpty()) {
            entries = cached.first
            LiveHolder.entries = entries.filter { it.section == Section.LIVE }
            applyFilter()
            fetchEpg(cached.second.ifBlank { playlist.epgUrl }, generation)
            // Auto-update interval: skip the network refresh while fresh.
            val intervalHours = if (playlist.autoUpdateHours > 0) {
                playlist.autoUpdateHours
            } else {
                Store.autoRefreshHours
            }
            val fresh = intervalHours > 0 && playlist.lastUpdatedMs > 0 &&
                System.currentTimeMillis() - playlist.lastUpdatedMs <
                intervalHours * 60L * 60 * 1000
            if (!forceRefresh && fresh) {
                statusView.text = "${entries.size} item(s) • up to date"
                maybeAutoplayLast()
                return
            }
            if (!forceRefresh) {
                statusView.text = "Loaded from cache • refreshing…"
            }
        } else {
            entries = emptyList()
            applyFilter()
        }

        loadingView.visibility = View.VISIBLE
        statusView.text = "Loading ${playlist.name}…"
        Thread {
            val result = runCatching { Parsers.loadPlaylist(playlist) }
            runOnUiThread {
                if (isDestroyed || generation != loadGeneration) return@runOnUiThread
                loadingView.visibility = View.GONE
                result.onSuccess { loaded ->
                    entries = loaded.entries
                    // Persist EPG URL discovered from the playlist header.
                    if (loaded.epgUrl.isNotBlank() && loaded.epgUrl != playlist.epgUrl) {
                        val all = Store.playlists().map {
                            if (it.id == playlist.id) it.copy(epgUrl = loaded.epgUrl) else it
                        }
                        Store.savePlaylists(all)
                    }
                    Store.saveCache(playlist.id, loaded.entries, loaded.epgUrl)
                    Store.markPlaylistUpdated(playlist.id)
                    LiveHolder.entries =
                        entries.filter { it.section == Section.LIVE }
                    applyFilter()
                    statusView.text = "${loaded.entries.size} item(s) loaded"
                    fetchEpg(loaded.epgUrl, generation)
                    maybeAutoplayLast()
                }.onFailure { error ->
                    if (entries.isEmpty()) {
                        applyFilter()
                        statusView.text =
                            "Could not load playlist. Check internet / playlist details."
                        toast("Load failed: ${error.message ?: "unknown error"}")
                    } else {
                        statusView.text = "Offline — showing cached channels"
                    }
                }
            }
        }.start()
    }

    private fun maybeAutoplayLast() {
        if (autoplayDone || !Store.autoplayLastChannel) return
        autoplayDone = true
        val last = Store.recents().firstOrNull { it.section == Section.LIVE }
            ?: return
        val live = entries.filter {
            it.section == Section.LIVE && it.url.isNotBlank() &&
                (Store.showHidden || !Store.isEntryHidden(it))
        }
        val index = live.indexOfFirst { it.key() == last.key() }
        if (index >= 0) {
            Parental.guardEntry(this, live[index]) { play(live, index) }
        }
    }

    private fun fetchEpg(epgUrl: String, generation: Int) {
        if (epgUrl.isBlank()) return
        val playlist = Store.activePlaylist()
        val intervalHours = Store.autoRefreshHours
        if (EpgStore.byChannel.isNotEmpty() && intervalHours > 0 &&
            System.currentTimeMillis() - Store.lastEpgFetchMs <
            intervalHours * 60L * 60 * 1000
        ) {
            return
        }
        Thread {
            val epg = Parsers.fetchEpg(
                epgUrl,
                shiftHours = playlist?.epgShiftHours ?: 0,
                headers = mapOf(
                    "User-Agent" to Store.userAgentFor(playlist)
                )
            )
            if (epg.isNotEmpty()) Store.lastEpgFetchMs = System.currentTimeMillis()
            runOnUiThread {
                if (isDestroyed || generation != loadGeneration) return@runOnUiThread
                if (epg.isNotEmpty()) {
                    EpgStore.byChannel = epg
                    applyFilter()
                }
            }
        }.start()
    }

    // ---- Playback ------------------------------------------------------------

    private fun onEntryClicked(entry: Entry, position: Int) {
        Parental.guardEntry(this, entry) {
            when {
                entry.url.isBlank() && entry.seriesId != null -> openSeries(entry)
                entry.url.isBlank() -> toast("This item has no playable link")
                entry.section == Section.MOVIES -> showVodDetails(entry, position)
                else -> playDisplayed(entry, position)
            }
        }
    }

    private fun playDisplayed(entry: Entry, position: Int) {
        // Queue = currently displayed playable items (live zapping / next-prev).
        val queue = displayed.filter { it.url.isNotBlank() }
        val index = queue.indexOfFirst { it.key() == entry.key() }
            .takeIf { it >= 0 }
            ?: position.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        play(queue.ifEmpty { listOf(entry) }, index)
    }

    /** Movie details (plot/rating/year/genre/duration/cast) before play. */
    private fun showVodDetails(entry: Entry, position: Int) {
        val playlist = Store.playlistById(entry.playlistId)
        fun show(info: Parsers.VodInfo?) {
            if (isDestroyed) return
            val lines = mutableListOf<String>()
            lines.add(entry.category)
            info?.rating?.let { lines.add("★ Rating: $it") }
            info?.year?.let { lines.add("Year: $it") }
            info?.genre?.let { lines.add("Genre: $it") }
            info?.duration?.let { lines.add("Duration: $it") }
            info?.cast?.let { lines.add("Cast: $it") }
            info?.director?.let { lines.add("Director: $it") }
            val plot = info?.plot ?: entry.plot
            if (!plot.isNullOrBlank()) lines.add("\n$plot")
            if (Store.isWatched(entry)) lines.add("\n✓ Watched")
            val resume = Store.resumePosition(entry)
            if (resume > 5_000) {
                lines.add("▶ Resume at ${resume / 60_000} min")
            }
            AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setMessage(lines.joinToString("\n"))
                .setPositiveButton("▶ Play") { _, _ ->
                    playDisplayed(entry, position)
                }
                .setNeutralButton(
                    if (Store.isWatched(entry)) "Mark unwatched" else "Mark watched"
                ) { _, _ ->
                    Store.setWatched(entry, !Store.isWatched(entry))
                    applyFilter()
                }
                .setNegativeButton("Close", null)
                .show()
        }
        if (playlist != null && playlist.isXtream && entry.streamId != null) {
            loadingView.visibility = View.VISIBLE
            Thread {
                val info = runCatching {
                    Parsers.fetchVodInfo(playlist, entry)
                }.getOrNull()
                runOnUiThread {
                    loadingView.visibility = View.GONE
                    show(info)
                }
            }.start()
        } else {
            show(null)
        }
    }

    /** Long-press menu: favorite/group, lock, hide, watched, multi-screen. */
    private fun showEntryMenu(entry: Entry) {
        val locked = entry.key() in Store.lockedKeys()
        val hidden = entry.key() in Store.hiddenKeys()
        val options = mutableListOf<String>()
        options.add(
            if (Store.isFavorite(entry)) {
                "★ Remove from Favorites"
            } else {
                "☆ Add to Favorites"
            }
        )
        options.add("Favorite group…")
        if (entry.section != Section.LIVE) {
            options.add(
                if (Store.isWatched(entry)) "Mark unwatched" else "✓ Mark watched"
            )
        }
        options.add(if (locked) "🔓 Unlock" else "🔒 Lock (parental PIN)")
        options.add(if (hidden) "Show again" else "Hide")
        if (entry.section == Section.LIVE) options.add("▦ Open in Multi-screen")
        AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "★ Remove from Favorites", "☆ Add to Favorites" -> {
                        val nowFavorite = Store.toggleFavorite(entry)
                        toast(
                            if (nowFavorite) {
                                "★ Added to Favorites"
                            } else {
                                "Removed from Favorites"
                            }
                        )
                        applyFilter()
                    }
                    "Favorite group…" -> showFavoriteGroupDialog(entry)
                    "✓ Mark watched", "Mark unwatched" -> {
                        Store.setWatched(entry, !Store.isWatched(entry))
                        applyFilter()
                    }
                    "🔒 Lock (parental PIN)", "🔓 Unlock" -> {
                        val action = {
                            val nowLocked =
                                Store.toggleInSet("locked_keys", entry.key())
                            toast(
                                if (nowLocked) {
                                    if (Store.hasPin) {
                                        "🔒 Locked"
                                    } else {
                                        "Locked — set a PIN in Settings to enforce it"
                                    }
                                } else {
                                    "🔓 Unlocked"
                                }
                            )
                            applyFilter()
                        }
                        if (locked) {
                            Parental.requirePin(this, "Enter PIN to unlock") {
                                action()
                            }
                        } else {
                            action()
                        }
                    }
                    "Hide", "Show again" -> {
                        val action = {
                            val nowHidden =
                                Store.toggleInSet("hidden_keys", entry.key())
                            toast(if (nowHidden) "Hidden" else "Shown again")
                            applyFilter()
                        }
                        if (hidden) {
                            Parental.requirePin(this, "Enter PIN") { action() }
                        } else {
                            action()
                        }
                    }
                    "▦ Open in Multi-screen" -> {
                        Parental.guardEntry(this, entry) {
                            LiveHolder.entries =
                                entries.filter { it.section == Section.LIVE }
                            LiveHolder.initial = entry
                            startActivity(
                                Intent(this, MultiScreenActivity::class.java)
                            )
                        }
                    }
                }
            }
            .show()
    }

    private fun showFavoriteGroupDialog(entry: Entry) {
        val groups = Store.favoriteGroups()
        val options = (groups + listOf("New group…", "No group")).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Favorite group")
            .setItems(options) { _, which ->
                when (val chosen = options[which]) {
                    "No group" -> {
                        Store.setFavoriteGroup(entry, null)
                        applyFilter()
                    }
                    "New group…" -> {
                        val field = inputField("Group name (e.g. Sports)")
                        AlertDialog.Builder(this)
                            .setTitle("New favorite group")
                            .setView(formLayout(field))
                            .setPositiveButton("Save") { _, _ ->
                                val name = field.text.toString().trim()
                                if (name.isNotBlank()) {
                                    if (!Store.isFavorite(entry)) {
                                        Store.toggleFavorite(entry)
                                    }
                                    Store.setFavoriteGroup(entry, name)
                                    toast("Added to group \"$name\"")
                                    applyFilter()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    else -> {
                        if (!Store.isFavorite(entry)) Store.toggleFavorite(entry)
                        Store.setFavoriteGroup(entry, chosen)
                        toast("Added to group \"$chosen\"")
                        applyFilter()
                    }
                }
            }
            .show()
    }

    /** Long-press a category chip: lock / hide the whole category. */
    private fun showCategoryMenu(category: String) {
        if (category == ALL || tab == Tab.FAVORITES || tab == Tab.RECENT) return
        val plain = category.removePrefix("🔒 ")
        val locked = plain in Store.lockedCategories()
        val hidden = plain in Store.hiddenCategories()
        val options = arrayOf(
            if (locked) "🔓 Unlock category" else "🔒 Lock category (PIN)",
            if (hidden) "Show category" else "Hide category"
        )
        AlertDialog.Builder(this)
            .setTitle(plain)
            .setItems(options) { _, which ->
                val action = {
                    if (which == 0) {
                        val now =
                            Store.toggleInSet("locked_categories", plain)
                        toast(
                            if (now) {
                                if (Store.hasPin) {
                                    "🔒 Category locked"
                                } else {
                                    "Locked — set a PIN in Settings to enforce it"
                                }
                            } else {
                                "🔓 Category unlocked"
                            }
                        )
                    } else {
                        val now =
                            Store.toggleInSet("hidden_categories", plain)
                        toast(if (now) "Category hidden" else "Category shown")
                    }
                    selectedCategory = ALL
                    applyFilter()
                }
                if ((which == 0 && locked) || (which == 1 && hidden)) {
                    Parental.requirePin(this, "Enter PIN") { action() }
                } else {
                    action()
                }
            }
            .show()
    }

    private fun play(queue: List<Entry>, index: Int) {
        if (queue.isEmpty()) return
        PlayerQueue.entries = queue
        PlayerQueue.index = index.coerceIn(0, queue.lastIndex)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun openSeries(show: Entry) {
        val playlist = Store.playlists().firstOrNull { it.id == show.playlistId }
            ?: Store.activePlaylist()
        if (playlist == null || !playlist.isXtream) {
            toast("Episodes need the Xtream playlist this series came from")
            return
        }
        loadingView.visibility = View.VISIBLE
        statusView.text = "Loading episodes…"
        Thread {
            val result = runCatching { Parsers.fetchEpisodes(playlist, show) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                loadingView.visibility = View.GONE
                applyFilter()
                result.onSuccess { episodes ->
                    if (episodes.isEmpty()) {
                        toast("No episodes found for ${show.name}")
                    } else {
                        val labels = episodes.map { it.name }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle(show.name)
                            .setItems(labels) { _, which -> play(episodes, which) }
                            .setNegativeButton("Close", null)
                            .show()
                    }
                }.onFailure {
                    toast("Could not load episodes: ${it.message}")
                }
            }
        }.start()
    }

    // ---- Playlists -----------------------------------------------------------

    private fun showPlaylistsDialog() {
        val playlists = Store.playlists()
        val activeId = Store.activePlaylist()?.id
        val labels = playlists.map {
            (if (it.id == activeId) "● " else "○ ") + it.name +
                " (" + it.typeLabel + ")"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Providers / Playlists")
            .setItems(labels) { _, which -> showPlaylistActions(playlists[which]) }
            .setPositiveButton("Add provider") { _, _ -> showAddProviderMenu() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAddProviderMenu() {
        val options = arrayOf(
            "M3U playlist link",
            "M3U file from device",
            "Xtream Codes account",
            "Stalker / Ministra portal (MAC)"
        )
        AlertDialog.Builder(this)
            .setTitle("Add provider")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddM3uDialog(null)
                    1 -> showAddLocalFileDialog()
                    2 -> showAddXtreamDialog(null)
                    3 -> showAddStalkerDialog(null)
                }
            }
            .show()
    }

    private fun showAddLocalFileDialog() {
        val nameField = inputField("Playlist name")
        AlertDialog.Builder(this)
            .setTitle("Add M3U file")
            .setMessage(
                "Pick an .m3u / .m3u8 file from this device. " +
                    "It is copied into the app, so the original can move."
            )
            .setView(formLayout(nameField))
            .setPositiveButton("Pick file") { _, _ ->
                pendingLocalName =
                    nameField.text.toString().trim().ifBlank { "Local Playlist" }
                pendingLocalEditId = null
                localFileLauncher.launch(arrayOf("*/*"))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPlaylistActions(playlist: Playlist) {
        val options = if (playlist.isLocalFile) {
            arrayOf(
                "Use this playlist", "Refresh", "Edit",
                "Replace M3U file", "Remove"
            )
        } else {
            arrayOf("Use this playlist", "Refresh", "Edit", "Remove")
        }
        AlertDialog.Builder(this)
            .setTitle(playlist.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        Store.setActivePlaylistId(playlist.id)
                        entries = emptyList()
                        loadActivePlaylist(forceRefresh = false)
                    }
                    1 -> {
                        Store.setActivePlaylistId(playlist.id)
                        loadActivePlaylist(forceRefresh = true)
                    }
                    2 -> when {
                        playlist.isXtream -> showAddXtreamDialog(playlist)
                        playlist.isStalker -> showAddStalkerDialog(playlist)
                        playlist.isLocalFile -> showEditLocalDialog(playlist)
                        else -> showAddM3uDialog(playlist)
                    }
                    3 -> if (playlist.isLocalFile) {
                        pendingLocalName = playlist.name
                        pendingLocalEditId = playlist.id
                        localFileLauncher.launch(arrayOf("*/*"))
                    } else {
                        confirmRemovePlaylist(playlist)
                    }
                    4 -> confirmRemovePlaylist(playlist)
                }
            }
            .show()
    }

    private fun confirmRemovePlaylist(playlist: Playlist) {
        AlertDialog.Builder(this)
            .setTitle("Remove playlist?")
            .setMessage("\"${playlist.name}\" will be removed from this device.")
            .setPositiveButton("Remove") { _, _ ->
                if (playlist.isLocalFile) {
                    Store.deleteLocalPlaylistFile(playlist.url)
                }
                val remaining = Store.playlists().filter { it.id != playlist.id }
                Store.savePlaylists(remaining)
                if (Store.activePlaylist()?.id == playlist.id || remaining.isNotEmpty()) {
                    remaining.firstOrNull()?.let { Store.setActivePlaylistId(it.id) }
                }
                entries = emptyList()
                if (remaining.isEmpty()) {
                    Store.init(this) // restores Helperz Free Channels
                }
                loadActivePlaylist(forceRefresh = false)
                toast("Playlist removed")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun inputField(hint: String, value: String = "", password: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_NEXT
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
        }

    private fun formLayout(vararg fields: EditText): ScrollView {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 24, 56, 8)
            fields.forEach { addView(it) }
        }
        // First field takes focus so a TV remote lands in the form,
        // not on the dialog's Save button.
        fields.firstOrNull()?.post { fields.first().requestFocus() }
        return ScrollView(this).apply {
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(layout)
        }
    }

    /** Optional per-provider fields shared by all provider forms. */
    private class ExtraFields(
        val epg: EditText, val userAgent: EditText,
        val shift: EditText, val autoUpdate: EditText
    )

    private fun extraFields(existing: Playlist?): ExtraFields = ExtraFields(
        epg = inputField("EPG XMLTV URL (optional)", existing?.epgUrl ?: ""),
        userAgent = inputField(
            "User-Agent (optional)", existing?.userAgent ?: ""
        ),
        shift = inputField(
            "EPG time shift hours, e.g. -2 or 3 (optional)",
            existing?.epgShiftHours?.takeIf { it != 0 }?.toString() ?: ""
        ),
        autoUpdate = inputField(
            "Auto-update every N hours, 0 = manual (optional)",
            existing?.autoUpdateHours?.takeIf { it > 0 }?.toString() ?: ""
        )
    )

    private fun showAddM3uDialog(existing: Playlist?) {
        val nameField = inputField("Playlist name", existing?.name ?: "")
        val urlField = inputField("M3U URL (https://…/playlist.m3u)", existing?.url ?: "")
        val extra = extraFields(existing)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add M3U playlist" else "Edit M3U playlist")
            .setView(
                formLayout(
                    nameField, urlField, extra.epg, extra.userAgent,
                    extra.shift, extra.autoUpdate
                )
            )
            .setPositiveButton("Save") { _, _ ->
                val url = urlField.text.toString().trim()
                if (url.isBlank()) {
                    toast("Enter the M3U URL")
                    return@setPositiveButton
                }
                val playlist = Playlist(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = nameField.text.toString().trim().ifBlank { "My Playlist" },
                    type = "m3u",
                    url = url,
                    epgUrl = extra.epg.text.toString().trim(),
                    userAgent = extra.userAgent.text.toString().trim(),
                    epgShiftHours = extra.shift.text.toString().trim()
                        .toIntOrNull() ?: 0,
                    autoUpdateHours = extra.autoUpdate.text.toString().trim()
                        .toIntOrNull()?.coerceAtLeast(0) ?: 0
                )
                saveAndLoadPlaylist(playlist, isNew = existing == null)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditLocalDialog(existing: Playlist) {
        val nameField = inputField("Playlist name", existing.name)
        val extra = extraFields(existing)
        AlertDialog.Builder(this)
            .setTitle("Edit M3U file playlist")
            .setView(
                formLayout(
                    nameField, extra.epg, extra.userAgent,
                    extra.shift, extra.autoUpdate
                )
            )
            .setPositiveButton("Save") { _, _ ->
                val playlist = existing.copy(
                    name = nameField.text.toString().trim()
                        .ifBlank { existing.name },
                    epgUrl = extra.epg.text.toString().trim(),
                    userAgent = extra.userAgent.text.toString().trim(),
                    epgShiftHours = extra.shift.text.toString().trim()
                        .toIntOrNull() ?: 0,
                    autoUpdateHours = extra.autoUpdate.text.toString().trim()
                        .toIntOrNull()?.coerceAtLeast(0) ?: 0
                )
                saveAndLoadPlaylist(playlist, isNew = false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddXtreamDialog(existing: Playlist?) {
        val nameField = inputField("Playlist name", existing?.name ?: "")
        val serverField = inputField("Server URL (http://host:port)", existing?.url ?: "")
        val userField = inputField("Username", existing?.username ?: "")
        val passField = inputField("Password", existing?.password ?: "", password = true)
        val extra = extraFields(existing)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add Xtream Codes" else "Edit Xtream Codes")
            .setView(
                formLayout(
                    nameField, serverField, userField, passField, extra.epg,
                    extra.userAgent, extra.shift, extra.autoUpdate
                )
            )
            .setPositiveButton("Save") { _, _ ->
                val server = serverField.text.toString().trim()
                val user = userField.text.toString().trim()
                val pass = passField.text.toString()
                if (server.isBlank() || user.isBlank() || pass.isBlank()) {
                    toast("Enter server, username and password")
                    return@setPositiveButton
                }
                val playlist = Playlist(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = nameField.text.toString().trim().ifBlank { "Xtream" },
                    type = "xtream",
                    url = Parsers.xtreamBase(server),
                    username = user,
                    password = pass,
                    epgUrl = extra.epg.text.toString().trim(),
                    userAgent = extra.userAgent.text.toString().trim(),
                    epgShiftHours = extra.shift.text.toString().trim()
                        .toIntOrNull() ?: 0,
                    autoUpdateHours = extra.autoUpdate.text.toString().trim()
                        .toIntOrNull()?.coerceAtLeast(0) ?: 0
                )
                saveAndLoadPlaylist(playlist, isNew = existing == null)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddStalkerDialog(existing: Playlist?) {
        val nameField = inputField("Provider name", existing?.name ?: "")
        val portalField = inputField(
            "Portal URL (http://host/c/ or http://host:port)",
            existing?.url ?: ""
        )
        val macField = inputField(
            "MAC address (00:1A:79:XX:XX:XX)", existing?.mac ?: ""
        )
        val extra = extraFields(existing)
        AlertDialog.Builder(this)
            .setTitle(
                if (existing == null) {
                    "Add Stalker / Ministra portal"
                } else {
                    "Edit Stalker portal"
                }
            )
            .setView(
                formLayout(
                    nameField, portalField, macField, extra.epg,
                    extra.userAgent, extra.shift, extra.autoUpdate
                )
            )
            .setPositiveButton("Save") { _, _ ->
                val portal = portalField.text.toString().trim()
                val mac = macField.text.toString().trim().uppercase()
                if (portal.isBlank() || mac.isBlank()) {
                    toast("Enter portal URL and MAC address")
                    return@setPositiveButton
                }
                if (!Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}").matches(mac)) {
                    toast("MAC address should look like 00:1A:79:12:34:56")
                    return@setPositiveButton
                }
                val playlist = Playlist(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = nameField.text.toString().trim().ifBlank { "Stalker" },
                    type = "stalker",
                    url = if (portal.startsWith("http://") ||
                        portal.startsWith("https://")
                    ) {
                        portal
                    } else {
                        "http://$portal"
                    },
                    mac = mac,
                    epgUrl = extra.epg.text.toString().trim(),
                    userAgent = extra.userAgent.text.toString().trim(),
                    epgShiftHours = extra.shift.text.toString().trim()
                        .toIntOrNull() ?: 0,
                    autoUpdateHours = extra.autoUpdate.text.toString().trim()
                        .toIntOrNull()?.coerceAtLeast(0) ?: 0
                )
                saveAndLoadPlaylist(playlist, isNew = existing == null)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Verifies a new/edited playlist loads before saving it. */
    private fun saveAndLoadPlaylist(playlist: Playlist, isNew: Boolean) {
        loadingView.visibility = View.VISIBLE
        statusView.text = "Checking ${playlist.name}…"
        Thread {
            val result = runCatching { Parsers.loadPlaylist(playlist) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                loadingView.visibility = View.GONE
                result.onSuccess { loaded ->
                    if (loaded.entries.isEmpty()) {
                        toast("No channels found in that playlist")
                        applyFilter()
                        return@onSuccess
                    }
                    val toSave = playlist.copy(
                        epgUrl = loaded.epgUrl.ifBlank { playlist.epgUrl }
                    )
                    val all = Store.playlists().toMutableList()
                    val index = all.indexOfFirst { it.id == toSave.id }
                    if (index >= 0) all[index] = toSave else all.add(toSave)
                    Store.savePlaylists(all)
                    Store.setActivePlaylistId(toSave.id)
                    Store.saveCache(toSave.id, loaded.entries, loaded.epgUrl)
                    entries = loaded.entries
                    Store.markPlaylistUpdated(toSave.id)
                    LiveHolder.entries =
                        entries.filter { it.section == Section.LIVE }
                    loadGeneration++
                    applyFilter()
                    statusView.text = "${loaded.entries.size} item(s) loaded"
                    fetchEpg(loaded.epgUrl, loadGeneration)
                    toast(if (isNew) "Playlist added" else "Playlist updated")
                }.onFailure {
                    applyFilter()
                    toast("Could not load playlist: ${it.message ?: "check details"}")
                }
            }
        }.start()
    }

    companion object {
        private const val ALL = "All"
    }
}
