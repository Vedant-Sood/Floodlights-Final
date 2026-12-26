package org.floodlight.replay.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    @Test fun contrastMatchesTheKnownExtremes() {
        assertEquals(21.0, contrast(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.001)
        assertEquals(1.0, contrast(Ui.SURFACE, Ui.SURFACE), 0.001)
    }

    /** Every text color on every background the app paints behind it. */
    @Test fun everyTextColorInThePaletteIsReadable() {
        val pairs = listOf(Ui.TEXT, Ui.SOFT).flatMap { ink -> listOf(Ui.BACKGROUND, Ui.SURFACE, Ui.RAISED).map { ink to it } } +
            listOf(Ui.ACCENT, Ui.DANGER, Ui.GOOD).map { Ui.INK to it }
        for ((ink, ground) in pairs) assertTrue("${ink.toUInt().toString(16)} on ${ground.toUInt().toString(16)}: ${contrast(ink, ground)}", contrast(ink, ground) >= 4.5)
    }

    @Test fun tabsWrapOnlyWhenTheWidestLabelWouldBreak() {
        assertEquals(4, tabColumns(80f, 340, 4))
        assertEquals(2, tabColumns(90f, 340, 4))
        assertEquals(1, tabColumns(200f, 340, 4))
    }
}
