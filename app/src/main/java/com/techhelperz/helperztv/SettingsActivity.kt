package com.techhelperz.helperztv

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

/**
 * Settings screen, fully programmatic (no layout XML). Dark purple/teal
 * by default, light palette when the theme resolves to light.
 *
 * Backup export/import use the system file picker. After a successful
 * import this activity finishes so MainActivity reloads everything on
 * resume.
 */
class SettingsActivity : AppCompatActivity() {

    // Palette, recomputed in buildUi() from Store.themeMode.
    private var bgColor = Color.parseColor("#100A24")
    private var cardColor = Color.parseColor("#1D1440")
    private var textColor = Color.WHITE
    private var mutedColor = Color.parseColor("#B9B2D9")
    private val accentColor = Color.parseColor("#00C2A8")

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val backup = runCatching { Store.exportBackup() }.getOrElse {
            toast("Export failed: ${it.message}")
            return@registerForActivityResult
        }
        Thread {
            val result = runCatching {
                val stream = contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open the file")
                stream.use { it.write(backup.toByteArray(Charsets.UTF_8)) }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { toast("Backup exported. Keep it private.") }
                    .onFailure { toast("Export failed: ${it.message}") }
            }
        }.start()
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val result = runCatching {
                val stream = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the file")
                val json = stream.use {
                    it.readBytes().toString(Charsets.UTF_8)
                }
                Store.importBackup(json)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { count ->
                    if (count > 0) {
                        toast("Backup imported ($count playlist(s))")
                        // Finish so MainActivity reloads on resume.
                        finish()
                    } else {
                        toast("No playlists found in that backup")
                    }
                }.onFailure {
                    toast("Import failed: ${it.message}")
                }
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        applyNightMode()
        buildUi()
    }

    private fun applyNightMode() {
        AppCompatDelegate.setDefaultNightMode(
            when (Store.themeMode) {
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    private fun isLightTheme(): Boolean = when (Store.themeMode) {
        "light" -> true
        "dark" -> false
        else -> (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_NO
    }

    // ---- UI construction -----------------------------------------------------

    private fun buildUi() {
        if (isLightTheme()) {
            bgColor = Color.parseColor("#F4F2FA")
            cardColor = Color.WHITE
            textColor = Color.parseColor("#1A1430")
            mutedColor = Color.parseColor("#5D5578")
        } else {
            bgColor = Color.parseColor("#100A24")
            cardColor = Color.parseColor("#1D1440")
            textColor = Color.WHITE
            mutedColor = Color.parseColor("#B9B2D9")
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
            setBackgroundColor(bgColor)
        }

        // Header with back button.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 26f
            setTextColor(accentColor)
            setPadding(0, dp(4), dp(16), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Settings"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
        }
        header.addView(back)
        header.addView(title)
        content.addView(header)

        // ---- Appearance ---------------------------------------------------
        sectionHeader(content, "Appearance")
        row(
            content, "Theme",
            when (Store.themeMode) {
                "dark" -> "Dark"
                "light" -> "Light"
                else -> "System"
            }
        ) {
            val values = listOf("system", "dark", "light")
            choice(
                "Theme",
                listOf("System", "Dark", "Light"),
                values.indexOf(Store.themeMode).coerceAtLeast(0)
            ) { picked ->
                Store.themeMode = values[picked]
                applyNightMode()
                recreate()
            }
        }
        row(content, "View", if (Store.gridView) "Grid" else "List") {
            choice(
                "View", listOf("Grid", "List"),
                if (Store.gridView) 0 else 1
            ) { picked ->
                Store.gridView = picked == 0
                buildUi()
            }
        }
        row(
            content, "Sort channels",
            if (Store.sortAz) "A–Z" else "Provider order"
        ) {
            choice(
                "Sort channels", listOf("Provider order", "A–Z"),
                if (Store.sortAz) 1 else 0
            ) { picked ->
                Store.sortAz = picked == 1
                buildUi()
            }
        }

        // ---- Playback -------------------------------------------------------
        sectionHeader(content, "Playback")
        val sections = listOf(Section.LIVE, Section.MOVIES, Section.SERIES)
        row(content, "Start section", Store.defaultSection.label) {
            choice(
                "Start section",
                sections.map { it.label },
                sections.indexOf(Store.defaultSection).coerceAtLeast(0)
            ) { picked ->
                Store.defaultSection = sections[picked]
                buildUi()
            }
        }
        row(
            content, "Buffer size",
            when (Store.bufferPreset) {
                "low" -> "Low"
                "high" -> "High"
                else -> "Default"
            },
            "Applies from the next playback"
        ) {
            val values = listOf("default", "low", "high")
            choice(
                "Buffer size", listOf("Default", "Low", "High"),
                values.indexOf(Store.bufferPreset).coerceAtLeast(0)
            ) { picked ->
                Store.bufferPreset = values[picked]
                buildUi()
            }
        }
        row(
            content, "Decoder",
            when (Store.decoderPref) {
                "hardware" -> "Hardware"
                "software" -> "Software"
                else -> "Auto"
            },
            "Applies from the next playback"
        ) {
            val values = listOf("auto", "hardware", "software")
            choice(
                "Decoder", listOf("Auto", "Hardware", "Software"),
                values.indexOf(Store.decoderPref).coerceAtLeast(0)
            ) { picked ->
                Store.decoderPref = values[picked]
                buildUi()
            }
        }
        row(
            content, "Background play",
            if (Store.backgroundPlay) "On" else "Off",
            "Keep audio playing when you leave the player"
        ) {
            onOff("Background play", Store.backgroundPlay) { on ->
                Store.backgroundPlay = on
                if (on) requestNotificationPermissionIfNeeded()
                buildUi()
            }
        }
        row(
            content, "Autoplay last channel",
            if (Store.autoplayLastChannel) "On" else "Off"
        ) {
            onOff("Autoplay last channel", Store.autoplayLastChannel) { on ->
                Store.autoplayLastChannel = on
                buildUi()
            }
        }

        // ---- Playlists --------------------------------------------------------
        sectionHeader(content, "Playlists")
        val refreshOptions = listOf(
            0 to "Every open",
            6 to "Every 6 hours",
            12 to "Every 12 hours",
            24 to "Every 24 hours",
            168 to "Every 7 days"
        )
        row(
            content, "Playlist / EPG auto-refresh",
            refreshOptions.firstOrNull { it.first == Store.autoRefreshHours }
                ?.second ?: "Every ${Store.autoRefreshHours} hours"
        ) {
            choice(
                "Playlist / EPG auto-refresh",
                refreshOptions.map { it.second },
                refreshOptions.indexOfFirst { it.first == Store.autoRefreshHours }
                    .coerceAtLeast(0)
            ) { picked ->
                Store.autoRefreshHours = refreshOptions[picked].first
                buildUi()
            }
        }
        row(
            content, "Global User-Agent",
            Store.globalUserAgent.ifBlank { "Default" }.take(28),
            "Used when a playlist has no User-Agent of its own"
        ) {
            promptUserAgent()
        }

        // ---- Parental -----------------------------------------------------------
        sectionHeader(content, "Parental")
        row(
            content, "Parental PIN",
            if (Store.hasPin) "Set" else "Not set",
            "Adult categories lock automatically when a PIN is set"
        ) {
            if (Store.hasPin) {
                AlertDialog.Builder(this)
                    .setTitle("Parental PIN")
                    .setItems(arrayOf("Change PIN", "Remove PIN")) { _, which ->
                        if (which == 0) {
                            Parental.promptChangePin(this) { buildUi() }
                        } else {
                            Parental.promptRemovePin(this) { buildUi() }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                Parental.promptSetPin(this) { buildUi() }
            }
        }
        row(
            content, "Show hidden items",
            if (Store.showHidden) "On" else "Off",
            "Turning this on needs the parental PIN"
        ) {
            onOff("Show hidden items", Store.showHidden) { on ->
                if (on && !Store.showHidden) {
                    Parental.requirePin(this, "Show hidden items") {
                        Store.showHidden = true
                        buildUi()
                    }
                } else {
                    Store.showHidden = on
                    buildUi()
                }
            }
        }

        // ---- Data -----------------------------------------------------------------
        sectionHeader(content, "Data")
        row(content, "Export backup", "") {
            AlertDialog.Builder(this)
                .setTitle("Export backup?")
                .setMessage(
                    "The backup file contains your playlist details, " +
                        "including provider passwords and MAC addresses, " +
                        "and your parental PIN hash. Anyone with the file " +
                        "could use your accounts, so keep it private and " +
                        "do not share it."
                )
                .setPositiveButton("Export") { _, _ ->
                    exportLauncher.launch("helperz-tv-backup.json")
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        row(
            content, "Import backup", "",
            "Replaces current playlists and settings"
        ) {
            AlertDialog.Builder(this)
                .setTitle("Import backup?")
                .setMessage(
                    "Importing replaces your current playlists and " +
                        "settings with the ones in the backup file."
                )
                .setPositiveButton("Choose file") { _, _ ->
                    importLauncher.launch(
                        arrayOf(
                            "application/json",
                            "text/plain",
                            "application/octet-stream"
                        )
                    )
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        row(content, "Clear cache", "${Store.cacheSizeKb()} KB") {
            AlertDialog.Builder(this)
                .setTitle("Clear cache?")
                .setMessage(
                    "Cached channel lists and images will be removed. " +
                        "Playlists and settings stay."
                )
                .setPositiveButton("Clear") { _, _ ->
                    Store.clearCache()
                    toast("Cache cleared")
                    buildUi()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // ---- About ------------------------------------------------------------------
        sectionHeader(content, "About")
        row(content, "About Helperz TV", "1.0.0") {
            AlertDialog.Builder(this)
                .setTitle("Helperz TV 1.0.0")
                .setMessage(
                    "Helperz TV is a player only. It does not provide, " +
                        "host or sell any channels, movies or series. " +
                        "You add your own playlists and providers, and " +
                        "you are responsible for having the right to " +
                        "play the content you add."
                )
                .setPositiveButton("OK", null)
                .show()
        }
        row(content, "Telegram", "@techmalayalamz") {
            openLink("https://t.me/techmalayalamz")
        }
        row(content, "YouTube", "@TECHHELPERZ") {
            openLink("https://www.youtube.com/@TECHHELPERZ")
        }
        row(content, "Instagram", "@tech_helperz") {
            openLink("https://www.instagram.com/tech_helperz")
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bgColor)
            isFillViewport = true
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(scroll)
    }

    // ---- Row / dialog helpers ---------------------------------------------------

    private fun sectionHeader(parent: LinearLayout, text: String) {
        val header = TextView(this).apply {
            this.text = text.uppercase()
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
            setPadding(dp(4), dp(22), dp(4), dp(8))
        }
        parent.addView(header)
    }

    private fun row(
        parent: LinearLayout,
        title: String,
        value: String,
        subtitle: String? = null,
        onClick: () -> Unit
    ) {
        val rowLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(12), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(cardColor)
            }
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { onClick() }
        }

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(textColor)
        })
        if (!subtitle.isNullOrBlank()) {
            texts.addView(TextView(this).apply {
                text = subtitle
                textSize = 13f
                setTextColor(mutedColor)
                setPadding(0, dp(2), dp(8), 0)
            })
        }
        rowLayout.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        if (value.isNotBlank()) {
            rowLayout.addView(TextView(this).apply {
                text = value
                textSize = 15f
                setTextColor(mutedColor)
                gravity = Gravity.END
            })
        }
        rowLayout.addView(TextView(this).apply {
            text = "›"
            textSize = 20f
            setTextColor(accentColor)
            setPadding(dp(8), 0, 0, 0)
        })

        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        parent.addView(rowLayout, params)
    }

    private fun choice(
        title: String,
        options: List<String>,
        selected: Int,
        onPick: (Int) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun onOff(title: String, current: Boolean, onChange: (Boolean) -> Unit) {
        choice(title, listOf("On", "Off"), if (current) 0 else 1) { picked ->
            onChange(picked == 0)
        }
    }

    private fun promptUserAgent() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            hint = Store.DEFAULT_USER_AGENT
            setText(Store.globalUserAgent)
            setSelection(text.length)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        AlertDialog.Builder(this)
            .setTitle("Global User-Agent")
            .setMessage("Leave blank to use the default.")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                Store.globalUserAgent = input.text.toString().trim()
                buildUi()
            }
            .setNeutralButton("Use default") { _, _ ->
                Store.globalUserAgent = ""
                buildUi()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATIONS
            )
        }
    }

    private fun openLink(url: String) {
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (!opened) toast("No app found to open this link")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}
