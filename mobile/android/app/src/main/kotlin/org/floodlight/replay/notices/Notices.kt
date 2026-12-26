package org.floodlight.replay.notices

import android.widget.LinearLayout
import java.io.IOException
import org.floodlight.replay.ui.Ui

/** One piece of the notices text; a screen reader reads each on its own. */
data class Notice(val text: String, val heading: Boolean)

object Notices {
    const val ASSET = "open-source-notices.txt"

    /** Blank lines, "# " headings and "- " items start a new piece; other lines are joined. */
    fun parse(text: String): List<Notice> {
        val pieces = mutableListOf<Notice>()
        var open = ""
        fun close() { if (open.isNotEmpty()) pieces += Notice(open, false); open = "" }
        for (line in text.lineSequence().map { it.trim() }) when {
            line.isEmpty() -> close()
            line.startsWith("# ") -> { close(); pieces += Notice(line.drop(2), true) }
            line.startsWith("- ") -> { close(); open = line.drop(2) }
            else -> open = if (open.isEmpty()) line else "$open $line"
        }
        close()
        return pieces
    }

    /** Builds the page from the packaged text. */
    @JvmStatic fun fill(ui: Ui, page: LinearLayout, title: String, back: Runnable) {
        ui.heading(page, title, 32f)
        ui.button(page, "Back to settings").setOnClickListener { back.run() }
        val text = try { ui.context.assets.open(ASSET).bufferedReader().use { it.readText() } }
        catch (_: IOException) { "The notices file is missing from this build." }
        for (piece in parse(text)) {
            if (piece.heading) ui.heading(page, piece.text, 22f, 24) else ui.text(page, piece.text, 16f, Ui.SOFT, top = 10)
        }
    }
}
