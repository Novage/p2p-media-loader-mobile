package com.novage.p2pml.sample

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

/** Asks for the settings of the next run. What the dialog does not show stays as in [settings]. */
class SettingsDialog(
    private val context: Context,
    private val settings: Settings,
    private val onPlay: (Settings) -> Unit,
) {
    private val form = column(context).apply { setPadding(context.dp(PADDING_DP)) }
    private val heights = (listOf(null, HD, SD) + settings.maxHeight).distinct()

    private val streams = Settings.STREAMS
    private val stream =
        addList(
            R.string.stream,
            streams.map { it.title } + context.getString(R.string.other),
            // The last one, "Other", for a URL that is not in the list.
            streams.indexOfFirst { it.url == settings.stream }.takeIf { it >= 0 } ?: streams.size,
        )
    private val url = addText(R.string.url, settings.stream)
    private val swarm = addText(R.string.swarm, settings.swarm.orEmpty())
    private val height =
        addList(
            R.string.quality,
            heights.map {
                if (it == null) context.getString(R.string.auto)
                else context.getString(R.string.at_most, it)
            },
            heights.indexOf(settings.maxHeight),
        )
    private val highest =
        CheckBox(context).apply {
            text = context.getString(R.string.highest)
            isChecked = settings.highest
            form.addView(this)
        }
    private val mode = addList(R.string.p2p, Mode.entries.map { it.title }, settings.mode.ordinal)

    fun show() {
        stream.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, index: Int, id: Long) {
                    streams.getOrNull(index)?.let { url.setText(it.url) }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        // In the form, not in the dialog's own row of buttons: a TV remote then reaches it after
        // the last setting. Back closes the dialog.
        val play = Button(context).apply { text = context.getString(R.string.play) }
        form.addView(play)
        val dialog =
            AlertDialog.Builder(context)
                .setTitle(R.string.settings)
                .setView(ScrollView(context).apply { addView(form) })
                .show()
        play.setOnClickListener {
            dialog.dismiss()
            onPlay(chosen())
        }
    }

    private fun chosen() =
        settings.copy(
            stream = url.text.toString().trim().ifEmpty { settings.stream },
            swarm = swarm.text.toString().trim().ifEmpty { null },
            mode = Mode.entries[mode.selectedItemPosition],
            highest = highest.isChecked,
            maxHeight = heights[height.selectedItemPosition],
        )

    private fun addList(title: Int, items: List<String>, selected: Int): Spinner {
        val list = Spinner(context)
        list.adapter =
            ArrayAdapter(context, android.R.layout.simple_spinner_item, items).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
        list.setSelection(selected)
        add(title, list)
        return list
    }

    private fun addText(title: Int, value: String): EditText {
        val text = EditText(context)
        text.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        text.setText(value)
        add(title, text)
        return text
    }

    private fun add(title: Int, view: View) {
        view.id = View.generateViewId()
        form.addView(
            TextView(context).apply {
                text = context.getString(title)
                labelFor = view.id
            }
        )
        form.addView(view)
    }

    private companion object {
        const val PADDING_DP = 24
        const val HD = 720
        const val SD = 360
    }
}
