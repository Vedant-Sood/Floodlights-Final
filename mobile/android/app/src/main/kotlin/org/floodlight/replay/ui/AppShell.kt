package org.floodlight.replay.ui

import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Pages above a bottom bar. All pages exist from the start; only one is visible. */
class AppShell(private val ui: Ui) {
    private class Page(val name: String, val scroll: ScrollView, val tab: Button?)
    val root = LinearLayout(ui.context).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BACKGROUND); tag = "app-shell"
    }
    private val frame = FrameLayout(ui.context)
    private val bar = LinearLayout(ui.context).apply { setBackgroundColor(Ui.SURFACE); setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6)) }
    /** Above the tabs on every page. */
    val dock = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.SURFACE); setPadding(ui.dp(12), ui.dp(4), ui.dp(12), 0) }
    private val pages = mutableListOf<Page>()
    var current = ""
        private set

    init {
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(dock, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // Android 15 draws behind the system bars; pad for them, cutouts and the keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /** A page without an [icon] has no tab; open it with [show]. */
    fun page(name: String, icon: Int): LinearLayout {
        val content = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(28))
        }
        val scroll = ScrollView(ui.context).apply { isFillViewport = true; visibility = View.GONE; addView(content) }
        if (Build.VERSION.SDK_INT >= 28) scroll.accessibilityPaneTitle = name
        frame.addView(scroll)
        val tab = if (icon == 0) null else Button(ui.context).apply {
            text = name; isAllCaps = false; textSize = 14f; gravity = Gravity.CENTER
            stateListAnimator = null; minimumHeight = ui.dp(60); minimumWidth = 0; minWidth = 0
            setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(6))
            setCompoundDrawablesWithIntrinsicBounds(null, ui.context.getDrawable(icon), null, null)
            compoundDrawablePadding = ui.dp(2)
            setOnClickListener { show(name) }
            bar.addView(this, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        pages += Page(name, scroll, tab)
        return content
    }

    fun show(name: String) {
        if (pages.none { it.name == name }) return
        current = name
        for (page in pages) {
            val chosen = page.name == name
            page.scroll.visibility = if (chosen) View.VISIBLE else View.GONE
            page.tab?.apply {
                isSelected = chosen
                val ink = if (chosen) Ui.INK else Ui.SOFT
                setTextColor(ink)
                compoundDrawables[1]?.mutate()?.setTint(ink)
                background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                    ui.shape(if (chosen) Ui.ACCENT else Ui.SURFACE, 16), ui.shape(Ui.TEXT, 16))
            }
        }
    }
}
