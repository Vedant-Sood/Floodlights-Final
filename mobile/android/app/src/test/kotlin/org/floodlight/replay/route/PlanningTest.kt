package org.floodlight.replay.route

import org.junit.Assert.*
import org.junit.Test

/** Made-up streets near 0,0. */
class PlanningTest {
    // A block: Main Street east along the bottom, a motorway shortcut, a footway with a crossing up the east side.
    private val xml = """<?xml version="1.0"?><osm version="0.6">
        <node id="1" lat="0" lon="0"/><node id="2" lat="0" lon="0.001"/>
        <node id="3" lat="0.0005" lon="0.001"><tag k="highway" v="crossing"/></node>
        <node id="4" lat="0.001" lon="0.001"/><node id="5" lat="0.001" lon="0"/>
        <node id="6" lat="0.00102" lon="0.0002"><tag k="name" v="Corner Library"/></node>
        <node id="7" lat="0.5" lon="0.5"><tag k="name" v="Far Library"/></node>
        <way id="1"><nd ref="1"/><nd ref="2"/><tag k="highway" v="residential"/><tag k="name" v="Main Street"/></way>
        <way id="2"><nd ref="2"/><nd ref="3"/><nd ref="4"/><tag k="highway" v="footway"/></way>
        <way id="3"><nd ref="4"/><nd ref="5"/><tag k="highway" v="residential"/><tag k="name" v="Park Road"/></way>
        <way id="4"><nd ref="1"/><nd ref="5"/><tag k="highway" v="motorway"/></way>
        <way id="5"><nd ref="1"/><nd ref="5"/><tag k="highway" v="service"/><tag k="access" v="private"/></way></osm>"""
    private val map = OsmMap.read(xml.byteInputStream())

    @Test fun plansAlongWalkableWaysWithCrossingsAndNames() {
        val place = map.search("library corner", null).single()
        val route = map.plan(Point(-0.00001, 0.0001), place.at)!!
        assertEquals(listOf("left", "crossing", "left", "arrive"), route.steps.map { it.action })
        assertEquals("Park Road", route.steps[2].onto)
        assertEquals(300.0, route.totalM, 8.0)
        val guide = Guidance(route)
        assertEquals("a passed crossing comes first", Guidance.CROSSING, guide.update(Fix(Point(0.0008, 0.001), 4.0, 0.0, 1000), 1000))
        guide.update(Fix(Point(0.0008, 0.001), 4.0, 0.0, 2000), 2000)
        assertEquals("In about 20 meters. Route bends left onto Park Road. Waypoint roughly ahead", guide.next)
    }
    @Test fun refusesUnreachableOrUnusableMaps() {
        assertNull(map.plan(Point(0.0, 0.0), map.search("far", null).single().at))
        assertTrue(map.search("", null).isEmpty()); assertEquals("Corner Library", map.search("library", Point(0.0, 0.0)).first().name)
        for (bad in listOf("<osm></osm>", "<!DOCTYPE x [<!ENTITY a 'b'>]><osm/>", "hello"))
            assertThrows(Exception::class.java) { OsmMap.read(bad.byteInputStream()) }
    }
    @Test fun sameStreetNeedsNoJunction() {
        val route = map.plan(Point(0.0, 0.0002), Point(0.0, 0.0008))!!
        assertEquals(66.7, route.totalM, 0.5); assertEquals(1, route.steps.size)
    }
    @Test fun saysWhenLeavingReturningAndGoingBack() {
        val drift = Deviation(RouteFile.build(listOf(Point(0.0, 0.0), Point(0.01, 0.0)), emptyMap()))
        fun at(lat: Double, lon: Double, t: Long, heading: Double? = null, accuracy: Double = 5.0) = drift.update(Fix(Point(lat, lon), accuracy, heading, t), t)
        assertNull(at(0.001, 0.0, 1000)); assertNull("GPS too weak to judge", at(0.001, 0.001, 2000, accuracy = 40.0))
        assertNull("one bad fix", at(0.001, 0.00018, 3000)); assertNull(at(0.0011, 0.0, 4000))
        assertNull(at(0.0012, 0.00018, 5000, 0.0))
        assertEquals("You are off the route. It is about 20 meters to your left.", at(0.0013, 0.00018, 8500, 0.0)); assertTrue(drift.away)
        assertNull(at(0.0013, 0.00018, 10000, 0.0))
        assertEquals("You are off the route. It is about 20 meters to the west.", at(0.0013, 0.00018, 24000))
        assertEquals("Back on the route.", at(0.0014, 0.0, 25000)); assertFalse(drift.away)
        assertNull(at(0.00135, 0.0, 26000))
        assertEquals("You may be walking the wrong way along the route.", at(0.0012, 0.0, 30000))
    }
}
