package com.techhelperz.helperztv

import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Multi-screen: watch 2 (default) or 4 live channels at once.
 * Tap a tile for sound, Change / long-press to pick another channel.
 * Players come from PlayerFactory so buffer/decoder/User-Agent settings
 * match the main player. Player-only: the user's own playlist.
 */
class MultiScreenActivity : AppCompatActivity() {

    private class Tile(var entry: Entry?) {
        var player: ExoPlayer? = null
        var container: FrameLayout? = null
        var label: TextView? = null
    }

    private val tiles = mutableListOf<Tile>()
    private var focused = 0
    private lateinit var grid: GridLayout

    private val bgColor = Color.parseColor("#100A24")
    private val cardColor = Color.parseColor("#1E1742")
    private val teal = Color.parseColor("#00C2A8")
    private val muted = Color.parseColor("#B9B3D9")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        TvSupport.applyLandscapeIfTv(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        TvSupport.applyOverscanPadding(this, root, 8, 8)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val maxScreens = TvSupport.maxMultiScreens(this)
        bar.addView(smallButton("◀ Back") { finish() })
        bar.addView(smallButton("2 screens") { setTileCount(2) })
        if (maxScreens >= 4) {
            bar.addView(smallButton("4 screens") { setTileCount(4) })
        }
        bar.addView(smallButton("Add screen") {
            if (tiles.size >= maxScreens) {
                toast(
                    if (maxScreens < 4) {
                        "Maximum $maxScreens screens on this device (low memory)"
                    } else {
                        "Maximum 4 screens"
                    }
                )
            } else {
                setTileCount(tiles.size + 1)
            }
        })
        bar.addView(smallButton("Swap") { swapFocused() })
        root.addView(bar)

        root.addView(TextView(this).apply {
            text = if (TvSupport.isTv(this@MultiScreenActivity)) {
                "Remote: OK = sound • MENU = change channel • " +
                    "Change/✕ buttons on each screen"
            } else {
                "Tap a screen for sound • Change or long-press to pick a channel"
            }
            textSize = if (TvSupport.isTv(this@MultiScreenActivity)) 14f else 12f
            setTextColor(muted)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        })

        grid = GridLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(grid)
        setContentView(root)

        val live = liveEntries()
        val first = LiveHolder.initial ?: live.firstOrNull()
        tiles.add(Tile(first))
        tiles.add(Tile(live.firstOrNull { it.key() != first?.key() } ?: first))
        rebuild()
    }

    private fun liveEntries(): List<Entry> =
        LiveHolder.entries.filter { it.section == Section.LIVE }
            .ifEmpty { LiveHolder.entries }

    private fun setTileCount(count: Int) {
        val target = count.coerceIn(1, TvSupport.maxMultiScreens(this))
        while (tiles.size > target) {
            releasePlayer(tiles.removeAt(tiles.size - 1))
        }
        val live = liveEntries()
        while (tiles.size < target) {
            val used = tiles.mapNotNull { it.entry?.key() }.toSet()
            val next = live.firstOrNull { it.key() !in used } ?: live.firstOrNull()
            tiles.add(Tile(next))
        }
        if (focused >= tiles.size) focused = 0
        rebuild()
    }

    private fun swapFocused() {
        if (tiles.size < 2) return
        val other = if (focused == 0) 1 else 0
        val a = tiles[focused]
        val b = tiles[other]
        val tmp = a.entry
        a.entry = b.entry
        b.entry = tmp
        rebuild()
    }

    /** Rebuilds tile views and players from scratch (simple + leak-free). */
    private fun rebuild() {
        for (tile in tiles) releasePlayer(tile)
        grid.removeAllViews()

        val landscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val columns = when {
            tiles.size >= 3 -> 2
            tiles.size == 2 && landscape -> 2
            else -> 1
        }
        val rows = (tiles.size + columns - 1) / columns
        grid.columnCount = columns
        grid.rowCount = rows

        tiles.forEachIndexed { index, tile ->
            val container = buildTile(index, tile)
            tile.container = container
            val params = GridLayout.LayoutParams(
                GridLayout.spec(index / columns, 1f),
                GridLayout.spec(index % columns, 1f)
            ).apply {
                width = 0
                height = 0
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(container, params)
        }
        applyFocus()
        tiles.forEachIndexed { index, tile ->
            tile.entry?.let { startTile(index, it) }
        }
        // Rebuilding tiles must not lose remote focus.
        if (TvSupport.isTv(this)) {
            tiles.getOrNull(focused)?.container?.let { container ->
                container.post { container.requestFocus() }
            }
        }
    }

    private fun buildTile(index: Int, tile: Tile): FrameLayout {
        val container = FrameLayout(this).apply {
            setPadding(dp(3), dp(3), dp(3), dp(3))
            setBackgroundColor(cardColor)
            // White foreground ring = remote focus; teal background
            // (applyFocus) = the tile with sound. Both can show.
            foreground = TvSupport.focusForeground(this@MultiScreenActivity)
            isClickable = true
            contentDescription = tile.entry?.name ?: "Screen ${index + 1}"
            setOnClickListener { setFocus(index) }
            setOnLongClickListener { pickChannel(index); true }
            // Remote MENU/INFO = long-press (change channel).
            setOnKeyListener(
                TvSupport.menuKeyListener { pickChannel(index) }
            )
        }
        TvSupport.makeFocusable(container, focusScale = 1.015f)

        val playerView = PlayerView(this).apply {
            useController = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            keepScreenOn = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(playerView)
        // Stash the view on the container tag so startTile can attach a player.
        container.tag = playerView

        val label = TextView(this).apply {
            text = tile.entry?.name ?: "No channel"
            textSize = if (TvSupport.isTv(this@MultiScreenActivity)) 15f else 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setBackgroundColor(Color.argb(140, 16, 10, 36))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        }
        tile.label = label
        container.addView(label)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
        }
        buttons.addView(smallButton("Change") { pickChannel(index) })
        buttons.addView(smallButton("✕") { closeTile(index) })
        container.addView(buttons)
        return container
    }

    private fun closeTile(index: Int) {
        if (tiles.size <= 1) {
            toast("At least one screen must stay")
            return
        }
        releasePlayer(tiles.removeAt(index))
        if (focused >= tiles.size) focused = tiles.size - 1
        rebuild()
    }

    private fun setFocus(index: Int) {
        focused = index
        applyFocus()
    }

    private fun applyFocus() {
        tiles.forEachIndexed { index, tile ->
            tile.container?.setBackgroundColor(if (index == focused) teal else cardColor)
            tile.player?.volume = if (index == focused) 1f else 0f
        }
    }

    private fun pickChannel(index: Int) {
        val live = liveEntries()
        if (live.isEmpty()) {
            toast("No live channels loaded yet")
            return
        }
        val shown = live.take(MAX_PICKER)
        val names = shown.map { it.name }.toTypedArray()
        val title = if (live.size > shown.size)
            "Choose channel (first ${shown.size} of ${live.size})"
        else "Choose channel"
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(names) { _, which ->
                val entry = shown[which]
                Parental.guardEntry(this, entry) {
                    if (index in tiles.indices) {
                        tiles[index].entry = entry
                        rebuild()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Resolves stalker:// off-thread, then builds the tile's player. */
    private fun startTile(index: Int, entry: Entry) {
        if (!entry.needsStalkerResolve) {
            attachPlayer(index, entry)
            return
        }
        Thread {
            val resolved = runCatching { Parsers.resolveEntry(entry) }.getOrDefault(entry)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // Tile may have been changed/closed while resolving.
                if (index in tiles.indices && tiles[index].entry?.key() == entry.key()) {
                    attachPlayer(index, resolved)
                }
            }
        }.start()
    }

    private fun attachPlayer(index: Int, entry: Entry) {
        if (index !in tiles.indices) return
        val tile = tiles[index]
        val container = tile.container ?: return
        val playerView = container.tag as? PlayerView ?: return
        releasePlayer(tile)
        if (entry.url.isBlank()) return
        val playlist = Store.playlistById(entry.playlistId)
        val player = PlayerFactory.build(this, playlist)
        tile.player = player
        playerView.player = player
        player.setMediaItem(MediaItem.fromUri(entry.url))
        player.volume = if (index == focused) 1f else 0f
        player.prepare()
        player.playWhenReady = true
        tile.label?.text = entry.name
    }

    private fun releasePlayer(tile: Tile) {
        try {
            (tile.container?.tag as? PlayerView)?.player = null
        } catch (e: Exception) {
            // View already gone; releasing the player below is what matters.
        }
        try {
            tile.player?.stop()
            tile.player?.release()
        } catch (e: Exception) {
            // Best effort.
        }
        tile.player = null
    }

    override fun onPause() {
        super.onPause()
        tiles.forEach { it.player?.pause() }
    }

    override fun onResume() {
        super.onResume()
        tiles.forEach { it.player?.play() }
    }

    override fun onDestroy() {
        tiles.forEach { releasePlayer(it) }
        super.onDestroy()
    }

    private fun smallButton(label: String, onTap: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = if (TvSupport.isTv(this@MultiScreenActivity)) 15f else 13f
            setTextColor(Color.WHITE)
            background = TvSupport.focusBackground(
                this@MultiScreenActivity, cardColor, radiusDp = 10
            )
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(6), 0) }
            setOnClickListener { onTap() }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val MAX_PICKER = 1000
    }
}
