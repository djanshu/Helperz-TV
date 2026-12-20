package com.techhelperz.helperztv

import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recordings saved by [Recorder] in Movies/HelperzTV.
 * Tap to play in the normal player (seek/resume work), Delete or
 * long-press to remove. Works with MediaStore (API 29+) and the
 * app-specific folder used on older Android.
 */
class RecordingsActivity : AppCompatActivity() {

    private class Recording(
        val name: String,
        val sizeBytes: Long,
        val dateMs: Long,
        val uriString: String,
        val mediaUri: Uri?,
        val file: File?
    )

    private lateinit var container: LinearLayout
    private lateinit var backButton: Button
    private var refreshGeneration = 0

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
        TvSupport.applyOverscanPadding(this, root, 12, 10)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backButton = smallButton("◀ Back") { finish() }
        header.addView(backButton)
        header.addView(TextView(this).apply {
            text = "Recordings"
            textSize = if (TvSupport.isTv(this@RecordingsActivity)) 24f else 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        header.addView(smallButton("↻ Refresh") { refresh() })
        root.addView(header)

        if (Recorder.isRecording) {
            root.addView(TextView(this).apply {
                text = "● Recording now: ${Recorder.currentName ?: ""}"
                textSize = 13f
                setTextColor(teal)
                setPadding(0, dp(8), 0, 0)
            })
        }

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val scroll = ScrollView(this).apply {
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(container)
        }
        root.addView(scroll)
        setContentView(root)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::container.isInitialized) refresh()
    }

    private fun refresh() {
        // MediaStore query off the main thread (low-end TV boxes),
        // remote focus restored to the same recording afterwards.
        val focusedName = currentFocus?.contentDescription?.toString()
        val generation = ++refreshGeneration
        Thread {
            val recordings = loadRecordings()
            runOnUiThread {
                if (isFinishing || isDestroyed ||
                    generation != refreshGeneration
                ) {
                    return@runOnUiThread
                }
                container.removeAllViews()
                if (recordings.isEmpty()) {
                    container.addView(TextView(this).apply {
                        text = "No recordings yet.\n\n" +
                            "While watching a live channel, open the player's More menu " +
                            "and tap Record. Recordings are saved in the Movies/HelperzTV " +
                            "folder and will appear here."
                        textSize = if (TvSupport.isTv(this@RecordingsActivity)) {
                            17f
                        } else {
                            15f
                        }
                        setTextColor(muted)
                        setPadding(dp(8), dp(16), dp(8), dp(16))
                    })
                    TvSupport.requestInitialFocus(this, backButton)
                    return@runOnUiThread
                }
                var focusTarget: View? = null
                for (recording in recordings) {
                    val rowView = row(recording)
                    container.addView(rowView)
                    if (recording.name == focusedName) focusTarget = rowView
                }
                if (TvSupport.isTv(this)) {
                    val target = focusTarget ?: container.getChildAt(0)
                    target?.post { target.requestFocus() }
                }
            }
        }.start()
    }

    private fun row(recording: Recording): LinearLayout {
        val dateText = if (recording.dateMs > 0) {
            SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
                .format(Date(recording.dateMs))
        } else ""
        val sizeText = String.format(Locale.US, "%.1f MB", recording.sizeBytes / 1024.0 / 1024.0)

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(TextView(this@RecordingsActivity).apply {
                text = recording.name
                textSize = if (TvSupport.isTv(this@RecordingsActivity)) 17f else 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
            })
            addView(TextView(this@RecordingsActivity).apply {
                text = listOf(sizeText, dateText).filter { it.isNotBlank() }
                    .joinToString("  •  ")
                textSize = if (TvSupport.isTv(this@RecordingsActivity)) 14f else 12f
                setTextColor(muted)
                setPadding(0, dp(3), 0, 0)
            })
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = TvSupport.focusBackground(
                this@RecordingsActivity, cardColor, radiusDp = 12
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            contentDescription = recording.name
            setOnClickListener { play(recording) }
            setOnLongClickListener { confirmDelete(recording); true }
            // Remote MENU/INFO = long-press (delete).
            setOnKeyListener(
                TvSupport.menuKeyListener { confirmDelete(recording) }
            )
            TvSupport.makeFocusable(this, focusScale = 1.02f)
            addView(texts)
            addView(smallButton("▶") { play(recording) })
            addView(smallButton("Delete") { confirmDelete(recording) })
        }
    }

    private fun play(recording: Recording) {
        val entry = Entry(
            name = recording.name,
            url = recording.uriString,
            category = "Recordings",
            section = Section.MOVIES
        )
        PlayerQueue.entries = listOf(entry)
        PlayerQueue.index = 0
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun confirmDelete(recording: Recording) {
        AlertDialog.Builder(this)
            .setTitle("Delete recording?")
            .setMessage(recording.name)
            .setPositiveButton("Delete") { _, _ -> delete(recording) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun delete(recording: Recording) {
        var deleted = false
        try {
            val mediaUri = recording.mediaUri
            if (mediaUri != null) {
                deleted = contentResolver.delete(mediaUri, null, null) > 0
            }
            val file = recording.file
            if (file != null && file.exists()) {
                deleted = file.delete() || deleted
            }
        } catch (e: Exception) {
            deleted = false
        }
        Toast.makeText(
            this,
            if (deleted) "Recording deleted" else "Could not delete recording",
            Toast.LENGTH_SHORT
        ).show()
        refresh()
    }

    private fun loadRecordings(): List<Recording> {
        val result = mutableListOf<Recording>()
        val seenNames = mutableSetOf<String>()

        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val collection =
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_ADDED
                )
                val selection = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?"
                val args = arrayOf("%HelperzTV%")
                val sort = MediaStore.MediaColumns.DATE_ADDED + " DESC"
                contentResolver.query(collection, projection, selection, args, sort)
                    ?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val nameCol =
                            cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                        val dateCol =
                            cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                        while (cursor.moveToNext()) {
                            val name = cursor.getString(nameCol) ?: continue
                            val uri = ContentUris.withAppendedId(
                                collection, cursor.getLong(idCol)
                            )
                            result.add(
                                Recording(
                                    name = name,
                                    sizeBytes = cursor.getLong(sizeCol),
                                    dateMs = cursor.getLong(dateCol) * 1000L,
                                    uriString = uri.toString(),
                                    mediaUri = uri,
                                    file = null
                                )
                            )
                            seenNames.add(name)
                        }
                    }
            } catch (e: Exception) {
                // MediaStore unavailable: fall through to the app folder.
            }
        }

        try {
            val moviesDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            val dir = if (moviesDir != null) File(moviesDir, "HelperzTV") else null
            val files = dir?.listFiles()?.filter { it.isFile } ?: emptyList()
            for (file in files) {
                if (seenNames.contains(file.name)) continue
                result.add(
                    Recording(
                        name = file.name,
                        sizeBytes = file.length(),
                        dateMs = file.lastModified(),
                        uriString = Uri.fromFile(file).toString(),
                        mediaUri = null,
                        file = file
                    )
                )
                seenNames.add(file.name)
            }
        } catch (e: Exception) {
            // Ignore: whatever MediaStore gave us is still shown.
        }

        return result.sortedByDescending { it.dateMs }
    }

    private fun smallButton(label: String, onTap: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = if (TvSupport.isTv(this@RecordingsActivity)) 15f else 13f
            setTextColor(Color.WHITE)
            background = TvSupport.focusBackground(
                this@RecordingsActivity, cardColor, radiusDp = 10
            )
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), 0, 0, 0) }
            setOnClickListener { onTap() }
        }
    }


    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
