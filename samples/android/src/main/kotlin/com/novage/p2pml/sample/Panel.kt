package com.novage.p2pml.sample

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The button of the settings, the numbers and the events, as in the demos for iOS and macOS. */
class Panel(context: Context, onSettings: () -> Unit) {
    val view = ScrollView(context)
    private val values = HashMap<String, TextView>()
    private val rows = column(context)
    private val events = TextView(context).apply { textSize = SMALL_TEXT_SP }

    init {
        val content = column(context)
        content.setPadding(context.dp(PADDING_DP))
        content.addView(
            Button(context).apply {
                text = context.getString(R.string.settings)
                setOnClickListener { onSettings() }
            }
        )
        content.addView(rows)
        content.addView(
            TextView(context).apply {
                text = context.getString(R.string.events)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, context.dp(PADDING_DP), 0, 0)
            }
        )
        content.addView(events)
        view.addView(content)
    }

    fun show(playback: Playback) {
        for ((name, value) in playback.numbers()) {
            values.getOrPut(name) { addRow(name) }.text = value
        }
        val text = playback.events.asReversed().joinToString("\n")
        // Setting it also when it is the same would lay out the panel once a second.
        if (events.text.toString() != text) events.text = text
    }

    private fun addRow(name: String): TextView {
        val value = TextView(rows.context).apply { gravity = Gravity.END }
        val row = LinearLayout(rows.context)
        row.addView(TextView(rows.context).apply { text = name })
        row.addView(
            value,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        rows.addView(row)
        return value
    }

    private companion object {
        const val PADDING_DP = 16
        const val SMALL_TEXT_SP = 12f
    }
}

internal fun column(context: Context) =
    LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun LinearLayout.setPadding(all: Int) = setPadding(all, all, all, all)
