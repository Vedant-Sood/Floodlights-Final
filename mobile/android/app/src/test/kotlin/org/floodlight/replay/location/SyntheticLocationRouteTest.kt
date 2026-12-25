package org.floodlight.replay.location

import org.junit.Assert.*
import org.junit.Test

class SyntheticLocationRouteTest {
    private val origin = SyntheticCoordinate(0.0, 0.0)
    private fun fix(t: Long, accuracy: Double? = 5.0, generation: Long = 0, c: SyntheticCoordinate = origin) =
        SyntheticFix(generation, t, c, accuracy)
    private fun route(vararg coordinates: SyntheticCoordinate) = coordinates.mapIndexed { i, c -> ImportedSyntheticPoint(i, c) }

    @Test fun coordinateBoundsAndNonfinite() {
        for (c in listOf(SyntheticCoordinate(-90.0, -180.0), SyntheticCoordinate(90.0, 180.0), origin)) assertTrue(c.valid())
        for (c in listOf(SyntheticCoordinate(-90.0001, 0.0), SyntheticCoordinate(90.0001, 0.0),
            SyntheticCoordinate(0.0, -180.0001), SyntheticCoordinate(0.0, 180.0001),
            SyntheticCoordinate(Double.NaN, 0.0), SyntheticCoordinate(0.0, Double.POSITIVE_INFINITY))) assertFalse(c.valid())
    }
    @Test fun desktopCoordinateGuardFixtureParity() {
        val lines = javaClass.classLoader!!.getResourceAsStream("location/desktop-coordinate.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(10, lines.size)
        for (line in lines) {
            val fields = line.split(',')
            assertEquals(line, fields[2].toBoolean(), SyntheticCoordinate(fields[0].toDouble(), fields[1].toDouble()).valid())
        }
    }
    @Test fun freshnessAndAccuracyFollowDocumentedDesktopBoundaries() {
        val s = SyntheticLocationReplay()
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(0, 30.0), 5000))
        assertEquals(FixState.FRESH, s.state(5000)); assertEquals(FixState.STALE, s.state(5001))
        assertEquals(FixState.UNAVAILABLE, s.state(5001))
        assertEquals(FixAcceptance.STALE, s.submit(fix(1), 5002))
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(5002, 30.0001), 5002))
        assertEquals(FixState.WEAK, s.state(5002))
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(5003, null), 5003))
        assertEquals(FixState.UNKNOWN_ACCURACY, s.state(5003))
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(5004, 0.0), 5004))
        assertEquals(FixState.FRESH, s.state(5004))
        s.unavailable(); assertEquals(FixState.UNAVAILABLE, s.state(5004))
    }
    @Test fun invalidFutureDuplicateAndClockRegressionFailClosed() {
        val s = SyntheticLocationReplay()
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(10), 10))
        assertEquals(FixAcceptance.OUT_OF_ORDER, s.submit(fix(10), 10))
        assertEquals(FixState.UNAVAILABLE, s.state(10))
        assertEquals(FixAcceptance.FUTURE, s.submit(fix(12), 11))
        for (v in listOf(fix(12, -1.0), fix(12, Double.NaN), fix(12, Double.POSITIVE_INFINITY), fix(12, c = SyntheticCoordinate(91.0, 0.0)))) {
            assertEquals(FixAcceptance.INVALID, s.submit(v, 12))
        }
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(12), 12))
        assertEquals(FixAcceptance.CLOCK_ERROR, s.submit(fix(13), 11))
        assertEquals(FixState.UNAVAILABLE, s.state(12))
    }
    @Test fun restartInvalidatesOldGenerationAndPreventsOverflow() {
        val s = SyntheticLocationReplay(); assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(Long.MAX_VALUE - 1), Long.MAX_VALUE - 1))
        assertEquals(FixState.FRESH, s.state(Long.MAX_VALUE)); assertTrue(s.restart())
        assertEquals(FixState.UNAVAILABLE, s.state(0))
        assertEquals(FixAcceptance.OLD_GENERATION, s.submit(fix(0), 0))
        assertEquals(FixAcceptance.FUTURE_GENERATION, s.submit(fix(0, generation = 2), 0))
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(0, generation = 1), 0))
        assertEquals(FixState.FRESH, s.state(0))
    }
    @Test fun routeCopiesOrderAndCancellationPreventsRestart() {
        val a = SyntheticCoordinate(0.00036, 0.0); val b = SyntheticCoordinate(0.00072, 0.0)
        val r = SyntheticSavedRoute(); val input = route(origin, a, b).toMutableList()
        assertEquals(RouteImport.ACCEPTED, r.importPoints(input)); input.reverse()
        assertEquals(listOf(origin, a, b), r.snapshot()); assertEquals(RouteState.READY, r.state)
        assertTrue(r.start()); assertFalse(r.start()); assertEquals(RouteState.ACTIVE, r.state)
        r.cancel(); assertEquals(RouteState.CANCELLED, r.state); assertTrue(r.snapshot().isEmpty()); assertFalse(r.start())
    }
    @Test fun rejectsInvalidImportAndClearsExistingRoute() {
        val r = SyntheticSavedRoute(); assertEquals(RouteImport.ACCEPTED, r.importPoints(route(origin, origin)))
        assertTrue(r.start()); assertEquals(RouteImport.INVALID_ORDER, r.importPoints(listOf(ImportedSyntheticPoint(0, origin), ImportedSyntheticPoint(0, origin))))
        assertEquals(RouteState.EMPTY, r.state); assertTrue(r.snapshot().isEmpty())
        assertEquals(RouteImport.INVALID_ORDER, r.importPoints(listOf(ImportedSyntheticPoint(1, origin), ImportedSyntheticPoint(0, origin))))
        assertEquals(RouteImport.INVALID_SIZE, r.importPoints(route(origin)))
        assertEquals(RouteImport.INVALID_SIZE, r.importPoints(List(SyntheticSavedRoute.MAX_POINTS + 1) { ImportedSyntheticPoint(it, origin) }))
        assertEquals(RouteImport.INVALID_COORDINATE, r.importPoints(route(origin, SyntheticCoordinate(Double.NaN, 0.0))))
        assertEquals(RouteImport.ACCEPTED, r.importPoints(List(SyntheticSavedRoute.MAX_POINTS) { ImportedSyntheticPoint(it, origin) }))
        assertEquals(SyntheticSavedRoute.MAX_POINTS, r.snapshot().size)
    }
    @Test fun routeStateAndLocationStateAreIndependent() {
        val r = SyntheticSavedRoute(); val s = SyntheticLocationReplay()
        r.importPoints(route(origin, SyntheticCoordinate(0.001, 0.0))); r.start()
        assertEquals(FixAcceptance.ACCEPTED, s.submit(fix(1), 1)); r.cancel()
        assertEquals(FixState.FRESH, s.state(1)); s.unavailable(); assertEquals(RouteState.CANCELLED, r.state)
    }
}
