package com.aidrive.assist.distance

import org.junit.Assert.*
import org.junit.Test

/** Synthetic tensors verify contracts only; these are not model accuracy measurements. */
class VehicleDistanceEstimatorTest {
    private val key=SourceKey(SourceKind.VIDEO,"sha256:test-fixture",1)
    private val box=Box(10f,10f,40f,60f)
    private fun frame(stamp: Long=0,values: FloatArray=FloatArray(10000) {10f},capture: Long=0,keyOverride: SourceKey=key)=
        DepthFrame(keyOverride,stamp,capture,DepthGeometry.centerSquare(100,100,100),values,"model-test")
    private fun vehicle(id: Int=1,b: Box=box,missed: Int=0)=VehicleSample(id,2,b,.9f,missed)

    @Test fun missingCalibrationNeverReturnsMetres() {
        val r=VehicleDistanceEstimator().estimate(frame(),listOf(vehicle()),100).single()
        assertNull(r.axialMeters); assertEquals("UNVALIDATED_SCALE",r.status); assertEquals(10f,r.researchRawDepth!!,.001f)
    }
    @Test fun onlyMatchingProfileAndValidationAllowMetres() {
        val profile=CameraCalibrationProfile("synthetic",SourceKind.VIDEO,key.identity,100,100,100.0,100.0,50.0,50.0,true,"synthetic unit fixture")
        val approval=MetricApproval(profile.id,"model-test","synthetic unit test only")
        assertNotNull(VehicleDistanceEstimator().estimate(frame(),listOf(vehicle()),100,profile,approval).single().axialMeters)
        assertNull(VehicleDistanceEstimator().estimate(frame(),listOf(vehicle()),100,profile.copy(sourceKind=SourceKind.CAMERA),approval).single().axialMeters)
        assertNull(VehicleDistanceEstimator().estimate(frame(),listOf(vehicle()),100,profile,approval.copy(modelSha256="other")).single().axialMeters)
    }
    @Test fun cameraProfileCannotCalibrateOtherVideo() {
        val p=CameraCalibrationProfile("raw",SourceKind.CAMERA,"0",100,100,100.0,100.0,50.0,50.0)
        assertFalse(p.matches(key,100,100)); assertFalse(p.usableIntrinsics)
        assertNull(p.groundContactZ(50.0,80.0,true))
    }
    @Test fun measuredPlaneNeedsPoseAndVerifiedContact() {
        val p=CameraCalibrationProfile("synthetic",SourceKind.FIXTURE,"test",100,100,100.0,100.0,50.0,50.0,true,"synthetic",1.5,0.0,0.0)
        assertEquals(5.0,p.groundContactZ(50.0,80.0,true)!!,.0001)
        assertNull(p.groundContactZ(50.0,50.0,true)); assertNull(p.groundContactZ(50.0,80.0,false))
    }
    @Test fun staleAndFutureTimestampsFail() {
        assertEquals("STALE",VehicleDistanceEstimator().estimate(frame(),listOf(vehicle()),1501).single().status)
        assertEquals("STALE",VehicleDistanceEstimator().estimate(frame(capture=10),listOf(vehicle()),9).single().status)
    }
    @Test fun noVehiclesGivesNoDistances() { assertTrue(VehicleDistanceEstimator().estimate(frame(),emptyList(),1).isEmpty()) }
    @Test fun failedModelAndNanCannotInventDepth() {
        assertNull(VehicleDistanceEstimator().estimate(frame(values=FloatArray(5)),listOf(vehicle()),1).single().researchRawDepth)
        assertNull(VehicleDistanceEstimator().estimate(frame(values=FloatArray(10000){Float.NaN}),listOf(vehicle()),1).single().researchRawDepth)
    }
    @Test fun medianRejectsSinglePixelContamination() {
        val values=FloatArray(10000){10f}; values[3030]=79f
        assertEquals(10f,VehicleDistanceEstimator().estimate(frame(values=values),listOf(vehicle()),1).single().researchRawDepth!!,.001f)
    }
    @Test fun tracksNeverShareFilterState() {
        val values=FloatArray(10000){i->if(i%100<50)10f else 30f}
        val r=VehicleDistanceEstimator().estimate(frame(values=values),listOf(vehicle(),vehicle(2,Box(60f,10f,90f,60f))),1)
        assertEquals(listOf(10f,30f),r.map {it.researchRawDepth})
    }
    @Test fun overlapReturnsUnknown() {
        val r=VehicleDistanceEstimator().estimate(frame(),listOf(vehicle(),vehicle(2,box)),1)
        assertTrue(r.all {it.status=="OVERLAPPING_VEHICLES"})
    }
    @Test fun trackLossResetsSmoothing() {
        val e=VehicleDistanceEstimator(); e.estimate(frame(),listOf(vehicle()),1)
        e.estimate(frame(1),emptyList(),2)
        val r=e.estimate(frame(2,FloatArray(10000){30f}),listOf(vehicle()),3).single()
        assertEquals(30f,r.researchRawDepth!!,.001f)
    }
    @Test fun outlierDoesNotKeepOldDistance() {
        val e=VehicleDistanceEstimator(); e.estimate(frame(),listOf(vehicle()),1)
        assertEquals("TEMPORAL_OUTLIER",e.estimate(frame(1,FloatArray(10000){40f}),listOf(vehicle()),2).single().status)
    }
    @Test fun seekSourceAndSessionAreExplicitResets() {
        val e=VehicleDistanceEstimator(); e.reset(key)
        assertEquals("SOURCE_SESSION_MISMATCH",e.estimate(frame(keyOverride=key.copy(session=2)),listOf(vehicle()),1).single().status)
        e.estimate(frame(10),listOf(vehicle()),1)
        assertEquals("OUT_OF_ORDER",e.estimate(frame(9),listOf(vehicle()),1).single().status)
        e.reset(key); assertNotNull(e.estimate(frame(),listOf(vehicle()),1).single().researchRawDepth)
    }
    @Test fun cropMarginsAreNotExtrapolated() {
        val g=DepthGeometry.centerSquare(200,100,100)
        assertEquals(0f,DepthGeometry.centerSquare(101,100,100).crop.left,0f)
        assertEquals(Pair(0f,0f),g.point(50f,0f)); assertEquals(Pair(100f,100f),g.point(150f,100f))
        val f=frame().copy(geometry=g)
        assertEquals("OUTSIDE_DEPTH_CROP",VehicleDistanceEstimator().estimate(f,listOf(vehicle()),1).single().status)
    }
    @Test fun rotationAndLetterboxRoundTripCoordinates() {
        assertEquals(Pair(79f,10f),DepthGeometry.rotate(10f,20f,200,100,90))
        assertEquals(Pair(189f,79f),DepthGeometry.rotate(10f,20f,200,100,180))
        assertEquals(Pair(20f,189f),DepthGeometry.rotate(10f,20f,200,100,270))
        assertEquals(Pair(10f,20f),DepthGeometry.undoLetterbox(52f,104f,2f,32,64))
    }
    @Test fun tinyAndDuplicateTrackBoxesAreRejected() {
        assertNull(VehicleDistanceEstimator().estimate(frame(),listOf(vehicle(b=Box(1f,1f,3f,3f))),1).single().researchRawDepth)
        assertTrue(VehicleDistanceEstimator().estimate(frame(),listOf(vehicle(),vehicle()),1).all {it.axialMeters==null && it.researchRawDepth==null})
    }
    @Test fun malformedGeometryFailsBeforeSampling() {
        assertThrows(IllegalArgumentException::class.java) { DepthGeometry(100,100,Box(-1f,0f,100f,100f),100,100) }
        assertThrows(IllegalArgumentException::class.java) { DepthGeometry(100,100,Box(0f,0f,Float.POSITIVE_INFINITY,100f),100,100) }
    }
    @Test fun latestFrameOnlyBoundsWorkAndRate() {
        val gate=LatestFrameGate(); assertTrue(gate.tryAcquire(0)); assertFalse(gate.tryAcquire(1000))
        gate.release(); assertFalse(gate.tryAcquire(999)); assertTrue(gate.tryAcquire(1000)); gate.release(); gate.reset(); assertTrue(gate.tryAcquire(0))
    }
}
