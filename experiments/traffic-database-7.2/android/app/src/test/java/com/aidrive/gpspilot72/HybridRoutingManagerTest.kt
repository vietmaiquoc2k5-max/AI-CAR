package com.aidrive.gpspilot72

import org.junit.Assert.*
import org.junit.Test

class HybridRoutingManagerTest {
    private class Online : OnlineRoutingProvider {
        var calls=0; var cancelled=false
        override fun route(start: RoutePoint,end: RoutePoint): RoutingOutcome { calls++; return RoutingOutcome.Unavailable("test network failure") }
        override fun cancel() { cancelled=true }
    }
    private class Offline : OfflineRoutingProvider {
        var calls=0; var cancelled=false
        override fun route(start: RoutePoint,end: RoutePoint): RoutingOutcome { calls++; return RoutingOutcome.Unavailable("test graph unavailable") }
        override fun cancel() { cancelled=true }
    }
    private val a=RoutePoint(10.0,106.0)
    private val b=RoutePoint(10.1,106.1)
    @Test fun offlineNeverCallsOnline() {
        val on=Online(); val off=Offline(); HybridRoutingManager(on,off).route(a,b,MapMode.OFFLINE,true)
        assertEquals(0,on.calls); assertEquals(1,off.calls)
    }
    @Test fun onlineRequiresConsentAndDoesNotFallBack() {
        val on=Online(); val off=Offline(); val manager=HybridRoutingManager(on,off)
        manager.route(a,b,MapMode.ONLINE,false); assertEquals(0,on.calls)
        manager.route(a,b,MapMode.ONLINE,true); assertEquals(1,on.calls); assertEquals(0,off.calls)
    }
    @Test fun autoFallsBackOnlyToConfiguredOffline() {
        val on=Online(); val off=Offline(); HybridRoutingManager(on,off).route(a,b,MapMode.AUTO,true)
        assertEquals(1,on.calls); assertEquals(1,off.calls)
    }
    @Test fun noGraphKeepsActualOnlineFailure() {
        val result=HybridRoutingManager(Online(),null).route(a,b,MapMode.AUTO,true)
        assertEquals("test network failure",(result as RoutingOutcome.Unavailable).reason)
    }
    @Test fun cancelReachesBothProviders() {
        val on=Online(); val off=Offline(); HybridRoutingManager(on,off).cancel()
        assertTrue(on.cancelled); assertTrue(off.cancelled)
    }
}
