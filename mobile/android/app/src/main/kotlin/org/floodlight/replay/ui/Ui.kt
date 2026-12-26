package org.floodlight.replay.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.ViewCompat

/** One dark, high-contrast look with large text and touch targets. Sizes follow the phone's font setting. */
class Ui(val context: Context) {
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun shape(color: Int, radius: Int = 20, border: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (border != 0) setStroke(dp(2), border)
    }

    fun text(parent: LinearLayout, value: String, size: Float = 18f, color: Int = TEXT, bold: Boolean = false, top: Int = 0): TextView =
        TextView(context).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }.also { parent.addView(it, box(top)) }

    fun heading(parent: LinearLayout, value: String, size: Float = 22f, top: Int = 0): TextView =
        text(parent, value, size, bold = true, top = top).also { ViewCompat.setAccessibilityHeading(it, true) }

    /** Read aloud by a screen reader when it changes. */
    fun status(parent: LinearLayout, value: String, size: Float = 18f, top: Int = 8): TextView =
        text(parent, value, size, SOFT, top = top).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    fun card(parent: LinearLayout, top: Int = 16, color: Int = SURFACE): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(color)
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }.also { parent.addView(it, box(top)) }

    fun button(parent: LinearLayout, value: String, primary: Boolean = false, top: Int = 12): Button = Button(context).apply {
        text = value
        paint(this, primary)
        minHeight = dp(56); minimumHeight = dp(56)
    }.also { parent.addView(it, box(top)) }

    fun paint(button: Button, primary: Boolean, color: Int = if (primary) ACCENT else RAISED, size: Float = 18f, radius: Int = 16) {
        val ink = if (color == RAISED) TEXT else INK
        button.isAllCaps = false
        button.textSize = size
        button.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        button.setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(if (color == RAISED) SOFT else INK, ink)))
        button.background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape(color, radius), shape(Color.WHITE, radius))
        button.stateListAnimator = null
        button.setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    fun switch(parent: LinearLayout, value: String, top: Int = 0): Switch = Switch(context).apply {
        text = value; textSize = 18f; setTextColor(TEXT)
        minimumHeight = dp(56); gravity = Gravity.CENTER_VERTICAL
    }.also { parent.addView(it, box(top)) }

    /** A labelled text field. Typing is not learned by the keyboard or saved with the screen. */
    fun entry(parent: LinearLayout, name: String): EditText {
        val label = text(parent, name, 16f, SOFT, top = 14)
        return EditText(context).apply {
            id = View.generateViewId(); textSize = 20f; setTextColor(TEXT); setSingleLine(true); minimumHeight = dp(56)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING; isSaveEnabled = false
        }.also { parent.addView(it, box()); label.labelFor = it.id }
    }

    fun box(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    companion object {
        const val BACKGROUND = 0xFF0B1622.toInt()
        const val SURFACE = 0xFF15273A.toInt()
        const val RAISED = 0xFF27435F.toInt()
        const val TEXT = Color.WHITE
        const val SOFT = 0xFFC3D0DD.toInt()
        const val ACCENT = 0xFFFFC247.toInt()
        const val DANGER = 0xFFFF7A6B.toInt()
        const val GOOD = 0xFF6FDC9B.toInt()
        /** Text on accent, danger and good colors. */
        const val INK = 0xFF0B1622.toInt()
    }
}
