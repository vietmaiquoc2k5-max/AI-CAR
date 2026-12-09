package com.aidrive.assist.ai

import android.graphics.RectF
import androidx.camera.core.ImageProxy

/** Contracts for a future on-device perception pipeline. No implementation is shipped yet. */
data class VehicleDetection(val bounds: RectF, val className: String, val confidence: Float)
data class TrackedVehicle(val trackId: Long, val detection: VehicleDetection)

interface YoloVehicleDetector {
    fun detect(frame: ImageProxy): List<VehicleDetection>
}

interface VehicleTracker {
    fun update(detections: List<VehicleDetection>, timestampMillis: Long): List<TrackedVehicle>
}

data class DriveFrameAnalysis(
    val vehicles: List<TrackedVehicle>,
    val analyzedAtMillis: Long,
)

/** Connects real detector implementations when supplied; absent models must remain unavailable. */
class DriveAnalysisPipeline(
    private val vehicleDetector: YoloVehicleDetector?,
    private val tracker: VehicleTracker?,
) {
    val isReady: Boolean get() = vehicleDetector != null && tracker != null

    fun analyze(frame: ImageProxy, timestampMillis: Long): DriveFrameAnalysis? {
        val detector = vehicleDetector ?: return null
        val vehicleTracker = tracker ?: return null
        val tracked = vehicleTracker.update(detector.detect(frame), timestampMillis)
        return DriveFrameAnalysis(tracked, timestampMillis)
    }
}
