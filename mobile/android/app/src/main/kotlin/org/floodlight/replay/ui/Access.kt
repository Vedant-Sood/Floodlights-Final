package org.floodlight.replay.ui

import android.view.View
import kotlin.math.pow

/** WCAG contrast between two opaque colors, from 1 to 21. */
fun contrast(a: Int, b: Int): Double {
    fun light(color: Int): Double {
        fun part(shift: Int): Double {
            val c = (color shr shift and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
    }
    val x = light(a); val y = light(b)
    return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
}

/** Columns for [count] tabs so that the [widest] label is not broken; halves the columns until it fits. */
fun tabColumns(widest: Float, width: Int, count: Int): Int {
    var columns = count
    while (columns > 1 && widest > width / columns) columns = (columns + 1) / 2
    return columns
}

/** Speaks through a running screen reader, also when [this] is on a hidden page. */
@Suppress("DEPRECATION")
fun View.announce(text: CharSequence) = rootView.announceForAccessibility(text)
