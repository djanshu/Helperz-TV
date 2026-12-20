package com.techhelperz.helperztv

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Programme guide: one row per live channel, programme chips scrolling
 * sideways for the selected day. Tap a programme for details, Watch
 * (live now), Catch-up (ended, when the provider supports it) or
 * "Remind me" (future). Player-only: plays the user's own playlist.
 */
class EpgGuideActivity : AppCompatActivity() {

    private var dayOffset = 0
    private var query = ""
    private lateinit var dateLabel: TextView
    private lateinit var noteLabel: TextView
    private lateinit var adapter: GuideAdapter
    private lateinit var guideList: RecyclerView
    private lateinit var backButton: Button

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
            text = "EPG Guide"
            textSize = if (TvSupport.isTv(this@EpgGuideActivity)) 24f else 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, 0, 0)
        })
        root.addView(header)

        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        dayRow.addView(smallButton("◀") {
            if (dayOffset > -7) { dayOffset--; refresh() }
        })
        dateLabel = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        dayRow.addView(dateLabel)
        dayRow.addView(smallButton("▶") {
            if (dayOffset < 7) { dayOffset++; refresh() }
        })
        root.addView(dayRow)

        val search = EditText(this).apply {
            hint = "Search channels…"
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            background = TvSupport.focusBackground(
                this@EpgGuideActivity, cardColor, radiusDp = 10,
                focusedColor = cardColor
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim().orEmpty()
                    refresh()
                }
            })
        }
        root.addView(search)

        noteLabel = TextView(this).apply {
            textSize = if (TvSupport.isTv(this@EpgGuideActivity)) 14f else 12f
            setTextColor(muted)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(noteLabel)

        adapter = GuideAdapter()
        guideList = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@EpgGuideActivity)
            adapter = this@EpgGuideActivity.adapter
            // Focus goes to programme chips, never the list itself.
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(guideList)
        setContentView(root)
        refresh()
        // First remote focus: first programme chip, else Back.
        if (TvSupport.isTv(this)) {
            guideList.post {
                val holder = guideList.findViewHolderForAdapterPosition(0)
                    as? GuideAdapter.Holder
                val firstChip = holder?.chips?.getChildAt(0)
                if (firstChip != null && firstChip.isFocusable) {
                    firstChip.requestFocus()
                } else {
                    backButton.requestFocus()
                }
            }
        }
    }

    private fun dayStartMs(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        return cal.timeInMillis
    }

    private fun refresh() {
        val start = dayStartMs()
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
        dateLabel.text = when (dayOffset) {
            0 -> "Today • " + fmt.format(Date(start))
            1 -> "Tomorrow • " + fmt.format(Date(start))
            -1 -> "Yesterday • " + fmt.format(Date(start))
            else -> fmt.format(Date(start))
        }

        val live = LiveHolder.entries.filter { it.section == Section.LIVE }
            .ifEmpty { LiveHolder.entries }
        val withEpg = live.filter { EpgStore.programsFor(it.tvgId).isNotEmpty() }
        val base = if (withEpg.isNotEmpty()) withEpg else live
        val matching = if (query.isBlank()) base
            else base.filter { it.name.contains(query, ignoreCase = true) }
        val shown = matching.take(MAX_ROWS)

        noteLabel.text = buildString {
            if (live.isEmpty()) append("No live channels loaded yet. Open a playlist first.")
            else if (withEpg.isEmpty()) append("No EPG data for this playlist — showing all channels.")
            else append("${withEpg.size} channels with EPG")
            if (matching.size > shown.size) {
                append(" • showing first ${shown.size} of ${matching.size} — search to narrow down")
            } else if (matching.isNotEmpty()) {
                append(" • ${matching.size} shown")
            }
        }
        adapter.setRows(shown, start)
    }

    private fun showProgram(entry: Entry, program: Program) {
        val now = System.currentTimeMillis()
        val timeFmt = SimpleDateFormat("EEE dd MMM, HH:mm", Locale.getDefault())
        val endFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val body = TextView(this).apply {
            text = buildString {
                append(entry.name).append("\n")
                append(timeFmt.format(Date(program.startMs)))
                append(" – ").append(endFmt.format(Date(program.endMs)))
                if (!program.description.isNullOrBlank()) {
                    append("\n\n").append(program.description)
                }
            }
            setTextColor(Color.WHITE)
            textSize = if (TvSupport.isTv(this@EpgGuideActivity)) 17f else 15f
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        container.addView(body)
        val scroll = ScrollView(this).apply { addView(container) }

        val dialog = AlertDialog.Builder(this)
            .setTitle(program.title)
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()

        fun action(label: String, block: () -> Unit) {
            container.addView(Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                background = TvSupport.focusBackground(
                    this@EpgGuideActivity, teal, radiusDp = 10
                )
                minHeight = dp(52)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(16), dp(6), dp(16), dp(6)) }
                setOnClickListener { dialog.dismiss(); block() }
            })
        }

        if (now in program.startMs until program.endMs) {
            action("▶ Watch") {
                Parental.guardEntry(this, entry) { playLive(entry) }
            }
        }
        if (program.endMs <= now) {
            val catchup = runCatching { Parsers.catchupUrl(entry, program) }.getOrNull()
            if (catchup != null) {
                action("⏪ Catch-up") {
                    Parental.guardEntry(this, entry) {
                        val item = entry.copy(
                            url = catchup,
                            name = entry.name + " • " + program.title,
                            section = Section.MOVIES
                        )
                        playSingle(item)
                    }
                }
            }
        }
        if (program.startMs > now) {
            action("🔔 Remind me") { setReminder(entry, program) }
        }
        dialog.show()
    }

    private fun setReminder(entry: Entry, program: Program) {
        try {
            val intent = Intent(this, ReminderReceiver::class.java).apply {
                putExtra("title", program.title)
                putExtra("channel", entry.name)
                putExtra("startMs", program.startMs)
            }
            val requestCode = (entry.name + "|" + program.title + "|" + program.startMs)
                .hashCode() and 0x7fffffff
            val pending = PendingIntent.getBroadcast(
                this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val trigger = maxOf(System.currentTimeMillis() + 1000L, program.startMs - 60_000L)
            val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            // Inexact on purpose: no SCHEDULE_EXACT_ALARM permission needed.
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            Toast.makeText(
                this, "Reminder set for ${program.title}", Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not set reminder", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playLive(entry: Entry) {
        if (entry.needsStalkerResolve) {
            playSingle(entry)
            return
        }
        val live = LiveHolder.entries.filter { it.section == Section.LIVE }
            .ifEmpty { LiveHolder.entries }
        val idx = live.indexOfFirst { it.key() == entry.key() }
        PlayerQueue.entries = if (idx >= 0) live else listOf(entry)
        PlayerQueue.index = if (idx >= 0) idx else 0
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    /** Resolves stalker:// entries off the main thread, then plays. */
    private fun playSingle(entry: Entry) {
        if (!entry.needsStalkerResolve) {
            PlayerQueue.entries = listOf(entry)
            PlayerQueue.index = 0
            startActivity(Intent(this, PlayerActivity::class.java))
            return
        }
        Toast.makeText(this, "Loading…", Toast.LENGTH_SHORT).show()
        Thread {
            val resolved = runCatching { Parsers.resolveEntry(entry) }.getOrDefault(entry)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                PlayerQueue.entries = listOf(resolved)
                PlayerQueue.index = 0
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }.start()
    }

    private inner class GuideAdapter : RecyclerView.Adapter<GuideAdapter.Holder>() {
        private var rows: List<Entry> = emptyList()
        private var dayStart: Long = 0L

        fun setRows(newRows: List<Entry>, start: Long) {
            rows = newRows
            dayStart = start
            notifyDataSetChanged()
        }

        inner class Holder(val root: LinearLayout, val name: TextView, val chips: LinearLayout) :
            RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val name = TextView(parent.context).apply {
                textSize = if (TvSupport.isTv(parent.context)) 17f else 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            }
            val chips = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val scroller = HorizontalScrollView(parent.context).apply {
                isHorizontalScrollBarEnabled = false
                // D-pad focus must land on chips, not the scroller.
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                clipChildren = false
                clipToPadding = false
                addView(chips)
            }
            val root = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(cardColor, dp(12).toFloat())
                setPadding(dp(12), dp(8), dp(12), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                addView(name)
                addView(scroller)
            }
            return Holder(root, name, chips)
        }

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = rows[position]
            holder.name.text = entry.name
            holder.chips.removeAllViews()
            val dayEnd = dayStart + 24L * 60L * 60L * 1000L
            val programs = EpgStore.programsFor(entry.tvgId)
                .filter { it.startMs < dayEnd && it.endMs > dayStart }
                .sortedBy { it.startMs }
            if (programs.isEmpty()) {
                holder.chips.addView(chip("No EPG", false, null))
                return
            }
            val now = System.currentTimeMillis()
            val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            for (program in programs) {
                val isNow = now in program.startMs until program.endMs
                val label = fmt.format(Date(program.startMs)) + "  " + program.title
                holder.chips.addView(chip(label, isNow) { showProgram(entry, program) })
            }
        }

        private fun chip(label: String, highlight: Boolean, onTap: (() -> Unit)?): TextView {
            return TextView(this@EpgGuideActivity).apply {
                text = label
                textSize = if (TvSupport.isTv(this@EpgGuideActivity)) 15f else 13f
                maxLines = 2
                setTextColor(Color.WHITE)
                // Focused chip = teal + white ring, obvious on TV.
                background = TvSupport.focusBackground(
                    this@EpgGuideActivity,
                    if (highlight) teal else Color.parseColor("#2A2060"),
                    radiusDp = 10
                )
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), dp(8), 0) }
                if (onTap != null) {
                    isClickable = true
                    TvSupport.makeFocusable(this, focusScale = 1.06f)
                    setOnClickListener { onTap() }
                } else {
                    isFocusable = false
                }
            }
        }
    }

    private fun smallButton(label: String, onTap: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = if (TvSupport.isTv(this@EpgGuideActivity)) 16f else 14f
            setTextColor(Color.WHITE)
            background = TvSupport.focusBackground(
                this@EpgGuideActivity, cardColor, radiusDp = 10
            )
            minHeight = dp(48)
            setOnClickListener { onTap() }
        }
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(color)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val MAX_ROWS = 300
    }
}
