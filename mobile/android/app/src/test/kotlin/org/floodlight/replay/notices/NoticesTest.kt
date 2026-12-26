package org.floodlight.replay.notices

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesTest {
    private val asset = File(System.getProperty("fixtureDir")!!, Notices.ASSET).readText()

    @Test fun splitsIntoHeadingsItemsAndParagraphs() {
        assertEquals(listOf(Notice("Title", true), Notice("one two", false), Notice("a", false), Notice("b more", false), Notice("last", false)),
            Notices.parse("# Title\none\ntwo\n- a\n- b\n  more\n\nlast\n"))
    }

    @Test fun everyLibraryInTheReleaseAppIsListedWithItsVersion() {
        val shipped = System.getProperty("releaseArtifacts")!!.split(' ').filter { it.isNotEmpty() }
        assertTrue("no libraries were reported", shipped.size > 10)
        val listed = Notices.parse(asset).map { it.text.substringBefore(',') }.toSet()
        assertEquals("add these to ${Notices.ASSET}", emptyList<String>(), shipped.filter { it !in listed })
        assertEquals("no longer shipped", emptyList<String>(), listed.filter { Regex("[\\w.-]+:[\\w.-]+:[\\w.-]+").matches(it) && it !in shipped })
    }

    @Test fun carriesTheApacheText() {
        assertTrue("END OF TERMS AND CONDITIONS" in asset)
    }
}
