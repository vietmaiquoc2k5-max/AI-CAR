package com.aidrive.gpspilot72

import org.junit.Assert.*
import org.junit.Test

/** Synthetic geometry is a logic fixture, never route or field-driving evidence. */
class NavigationProgressTest {
    private val a=RoutePoint(10.0,106.0)
    private val b=RoutePoint(10.01,106.0)
    private val length=NavigationProgress.distance(a,b)
    private fun tracker()=NavigationProgress(RouteResult("fixture",listOf(a,b),length,120.0,listOf(TurnInstruction(0.0,"arrive","arrive",length)),"synthetic test"))
    private fun fix(lat: Double=10.001,lon: Double=106.0,time: Long=1000,age: Long=0,accuracy: Double=5.0)=NavigationProgress.Fix(RoutePoint(lat,lon),accuracy,time,age,0.0,8.0)
    @Test fun needsTwoConsistentFixes() { val t=tracker(); assertFalse(t.update(fix()).confirmed); assertTrue(t.update(fix(time=2000)).confirmed) }
    @Test fun weakAndStaleDoNotAdvance() {
        val t=tracker(); t.update(fix()); val acquired=t.update(fix(time=2000)); assertTrue(acquired.confirmed)
        assertFalse(t.update(fix(lat=10.009,time=3000,age=11000)).confirmed)
        assertFalse(t.update(fix(lat=10.009,time=4000,accuracy=50.0)).confirmed)
        assertEquals(acquired.progress,t.update(fix(time=5000)).progress,0.01)
    }
    @Test fun rejectsOutOfOrderFix() { val t=tracker(); t.update(fix(time=2000)); assertFalse(t.update(fix(time=1000)).confirmed) }
    @Test fun rejectsLargeProgressJump() { val t=tracker(); t.update(fix()); t.update(fix(time=2000)); assertFalse(t.update(fix(lat=10.009,time=3000)).confirmed) }
    @Test fun signalGapNeedsTwoNewFixesBeforeProgressCanJump() {
        val t=tracker(); t.update(fix()); val before=t.update(fix(time=2000))
        val first=t.update(fix(lat=10.009,time=23000))
        assertFalse(first.confirmed); assertEquals(before.progress,first.progress,0.01)
        val second=t.update(fix(lat=10.009,time=24000))
        assertTrue(second.confirmed); assertTrue(second.progress>before.progress+500)
    }
    @Test fun singleOffRouteNoiseDoesNotReroute() { val t=tracker(); t.update(fix()); t.update(fix(time=2000)); assertFalse(t.update(fix(lon=106.002,time=5000)).reroute) }
    @Test fun sustainedMovingDeviationReroutesOnce() {
        val t=tracker(); t.update(fix()); t.update(fix(time=2000))
        assertFalse(t.update(fix(lat=10.002,lon=106.002,time=5000)).reroute)
        assertFalse(t.update(fix(lat=10.0023,lon=106.002,time=9000)).reroute)
        assertTrue(t.update(fix(lat=10.0026,lon=106.002,time=13000)).reroute)
        assertFalse(t.update(fix(lat=10.003,lon=106.002,time=18000)).reroute)
        assertFalse(t.update(fix(lat=10.0033,lon=106.002,time=22000)).reroute)
        assertFalse(t.update(fix(lat=10.0036,lon=106.002,time=26000)).reroute)
    }
    @Test fun closeParallelPositionNeverReroutesFromDistanceAlone() {
        val t=tracker(); t.update(fix()); t.update(fix(time=2000))
        for(i in 1..6) assertFalse(t.update(fix(lon=106.00025,time=2000L+i*5000)).reroute)
    }
    @Test fun stationaryOffsetDoesNotReroute() {
        val t=tracker(); t.update(fix()); t.update(fix(time=2000))
        for(i in 1..6) assertFalse(t.update(fix(lon=106.002,time=2000L+i*5000).copy(speed=0.0)).reroute)
    }
    @Test fun oppositeHeadingIsUnconfirmed() {
        val t=tracker(); assertFalse(t.update(fix().copy(bearing=180.0)).confirmed)
        assertFalse(t.update(fix(time=3000).copy(bearing=180.0)).confirmed)
    }
    @Test fun headingWrapsAndCoordinatesValidate() {
        assertEquals(2.0,NavigationProgress.angle(359.0,1.0),0.001)
        assertTrue(runCatching { RoutePoint(Double.NaN,106.0) }.isFailure)
        assertTrue(runCatching { RoutePoint(10.0,181.0) }.isFailure)
    }
}
