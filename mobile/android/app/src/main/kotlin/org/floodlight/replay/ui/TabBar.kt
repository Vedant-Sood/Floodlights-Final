package org.floodlight.replay.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import kotlin.math.ceil

/** Tabs in one row, or in two or more when large text would break a label. Icons move beside the text then. */
class TabBar(context: Context) : ViewGroup(context) {
    private var columns = 1
    private var row = 0

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val full = MeasureSpec.getSize(widthSpec)
        val width = full - paddingLeft - paddingRight
        val tabs = (0 until childCount).map { getChildAt(it) as Button }
        val widest = tabs.maxOfOrNull { ceil(it.paint.measureText(it.text.toString())) + it.paddingLeft + it.paddingRight } ?: 0f
        columns = tabColumns(widest, width, tabs.size).coerceAtLeast(1)
        tabs.forEach { place(it, columns < tabs.size) }
        val cell = MeasureSpec.makeMeasureSpec(width / columns, MeasureSpec.EXACTLY)
        tabs.forEach { it.measure(cell, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
        row = tabs.maxOfOrNull { it.measuredHeight } ?: 0
        tabs.forEach { it.measure(cell, MeasureSpec.makeMeasureSpec(row, MeasureSpec.EXACTLY)) }
        setMeasuredDimension(full, paddingTop + paddingBottom + row * ((tabs.size + columns - 1) / columns))
    }

    private fun place(tab: Button, beside: Boolean) {
        val (left, top) = tab.compoundDrawables
        val icon = left ?: top ?: return
        if (beside == (left != null)) return
        tab.setCompoundDrawablesWithIntrinsicBounds(if (beside) icon else null, if (beside) null else icon, null, null)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        for (i in 0 until childCount) {
            val tab = getChildAt(i)
            val column = if (rtl) columns - 1 - i % columns else i % columns
            val x = paddingLeft + column * tab.measuredWidth
            val y = paddingTop + i / columns * row
            tab.layout(x, y, x + tab.measuredWidth, y + row)
        }
    }
}
