package org.floodlight.replay.live

import android.media.AudioManager
import org.floodlight.replay.live.OutputWatch.Output
import org.junit.Assert.*
import org.junit.Test

class OutputWatchTest {
    private val arbiter = AlertArbiter()
    private fun alert(text: String, severity: AlertSeverity = AlertSeverity.WARNING, expires: Long = 3000, key: String = "horn") =
        LiveAlert(text, severity, key, 0, expires)

    @Test fun aWarningThatWasCutOffIsOfferedAgainWhileFresh() {
        arbiter.submit(alert("Horn."), 0)
        val cut = arbiter.pop(0, null)!!
        arbiter.missed(cut, 800)
        assertNull("not at once", arbiter.pop(1700, null))
        assertSame("a single horn is not lost", cut, arbiter.pop(1800, null))
        assertNull("only once", arbiter.pop(1900, null))
    }
    @Test fun aWarningThatWasCutOffIsNeverOfferedLate() {
        arbiter.submit(alert("Horn."), 0)
        arbiter.missed(arbiter.pop(0, null)!!, 2500)
        for (at in 2500L..20_000L step 100) assertNull("late at $at", arbiter.pop(at, null))
    }
    @Test fun aNewerReportReplacesTheOneThatWasCutOff() {
        arbiter.submit(alert("Chair, 3 meters."), 0)
        arbiter.missed(arbiter.pop(0, null)!!, 500)
        arbiter.submit(alert("Chair, 2 meters.", expires = 4000), 900)
        assertNull(arbiter.pop(900, null))
        assertEquals("Chair, 2 meters.", arbiter.pop(1500, null)!!.text)
        assertNull(arbiter.pop(1600, null))
    }
    @Test fun aCriticalWarningThatWasCutOffStillInterrupts() {
        arbiter.submit(alert("Stop.", AlertSeverity.CRITICAL), 0)
        val cut = arbiter.pop(0, null)!!
        arbiter.missed(cut, 200)
        arbiter.submit(alert("Chair.", key = "chair"), 300)
        assertEquals("the wait does not hold up others", "Chair.", arbiter.pop(300, null)!!.text)
        assertSame(cut, arbiter.pop(1200, AlertSeverity.WARNING))
    }

    private val watch = OutputWatch()
    private var now = 1000L
    private val good = Output(true)
    private val muted = Output(true, muted = true)
    private val off = Output(false)
    /** Runs for [ms] in half-second steps, as the app does, and returns what was said. */
    private fun run(ms: Long, o: Output): List<OutputWatch.Notice> {
        val out = mutableListOf<OutputWatch.Notice>()
        repeat((ms / 500).toInt()) { watch.observe(now, o)?.let { out += it; watch.said(it, now) }; now += 500 }
        return out
    }
    private fun List<OutputWatch.Notice>.starts(vararg start: String) {
        assertEquals(map { it.text }.toString(), start.size, size)
        zip(start).forEach { (notice, text) -> assertTrue(notice.text, notice.text.startsWith(text)) }
    }

    @Test fun workingOutputSaysNothing() {
        run(300_000, good).starts()
        assertNull(watch.showing); assertFalse(watch.silent)
    }
    @Test fun mutedVolumeIsToldAtOnceRepeatedRarelyAndClosed() {
        val first = run(500, muted)
        first.starts("Media volume is off")
        assertFalse("sound does not work", first[0].aloud); assertFalse(first[0].force)
        assertTrue(watch.silent); assertTrue(watch.showing!!.startsWith("Media volume is off"))
        run(119_000, muted).starts()
        run(119_000, muted).starts("Media volume is off")
        val back = run(60_000, good)
        back.starts("Media volume is on again")
        assertTrue(back[0].aloud && back[0].fixed)
        assertNull(watch.showing); assertFalse(watch.silent)
    }
    @Test fun turningTheVolumeThroughZeroIsNotReported() {
        run(5000, good); run(1500, muted).starts(); run(5000, good).starts()
        run(5000, muted).starts("Media volume is off")
    }
    @Test fun losingVibrationTooIsToldAndStillVibrates() {
        run(5000, muted).starts("Media volume is off")
        val worse = run(5000, muted.copy(vibrates = false))
        worse.starts("Media volume is off")
        assertTrue(worse[0].force); assertTrue("no vibration" in worse[0].text)
        run(5000, muted).starts()
    }
    @Test fun oneRefusalIsNotReportedButSeveralAre() {
        run(5000, good); run(20_000, good.copy(refusals = 1)).starts()
        run(5000, good.copy(refusals = 2)).starts("A call or another app")
        run(20_000, good).starts("Sound is available again")
    }
    @Test fun aBusyOutputIsTriedNowAndThen() {
        val busy = good.copy(refusals = 2)
        run(1000, busy).starts("A call or another app")
        var tries = 0
        repeat(120) { watch.observe(now, busy)?.let { assertTrue(it.fixed); tries++; watch.failed(now) }; now += 500 }
        assertTrue("$tries", tries in 5..6)
        run(40_000, busy.copy(call = true)).starts()
    }
    @Test fun aCallIsReportedAtTheStart() = run(1000, good.copy(call = true)).starts("A call or another app")

    @Test fun speechSwitchedOffIsOnlyMentionedAtTheStart() {
        val said = run(300_000, off)
        said.starts("Speak alerts is off")
        assertFalse("the user's own choice", said[0].force)
        run(5000, good).starts(); run(5000, off).starts()
        watch.reset()
        run(5000, good); run(60_000, off).starts()
        run(5000, muted).starts("Media volume is off")
        run(60_000, off).starts(); run(5000, good).starts()
    }
    @Test fun aMissingVoiceIsToldOnceAndAStartingOneIsNot() {
        run(9000, good.copy(voice = null)).starts(); run(5000, good).starts()
        val said = run(300_000, good.copy(voice = false))
        said.starts("This phone has no working")
        assertTrue("tones work", said[0].aloud)
        run(5000, good).starts("The voice works again")
        watch.reset()
        run(20_000, good.copy(voice = null)).starts("This phone has no working")
    }
    @Test fun anUndeliveredNoticeIsOfferedAgainAndResetForgets() {
        repeat(3) { assertNotNull(watch.observe(now, muted)); now += 500 }
        watch.reset()
        assertNull(watch.observe(now, good))
    }

    @Test fun onlyARealLossOfSoundEndsAWarning() {
        assertTrue(OutputWatch.loses(AudioManager.AUDIOFOCUS_LOSS)); assertTrue(OutputWatch.loses(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertFalse(OutputWatch.loses(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)); assertFalse(OutputWatch.loses(AudioManager.AUDIOFOCUS_GAIN))
    }
    @Test fun onlyNewOrLostOutputsAreAChange() {
        val routes = Routes(listOf(1, 2))
        assertFalse("Android lists existing outputs first", routes.added(listOf(1, 2)))
        assertTrue(routes.added(listOf(3))); assertFalse(routes.added(listOf(3)))
        assertTrue(routes.removed(listOf(3))); assertFalse(routes.removed(listOf(3))); assertFalse(routes.removed(emptyList()))
    }
}
