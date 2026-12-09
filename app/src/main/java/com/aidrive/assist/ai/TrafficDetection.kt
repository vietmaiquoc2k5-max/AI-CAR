package com.aidrive.assist.ai

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.camera.core.ImageProxy

enum class TrafficModelState { LOADING, LOADED, UNAVAILABLE, ERROR }
enum class TrafficBackend { GPU, CPU, UNAVAILABLE }

data class TrafficModelStatus(
    val state: TrafficModelState,
    val message: String,
    val backend: TrafficBackend = TrafficBackend.UNAVAILABLE,
)

enum class TrafficObjectType { SPEED_LIMIT_40, SPEED_LIMIT_50, SPEED_LIMIT_60, SPEED_LIMIT_80, STOP, NO_ENTRY, TRAFFIC_LIGHT }
enum class TrafficLightState { RED, YELLOW, GREEN, UNKNOWN }

/** Bounding boxes use raw ImageProxy coordinates for camera frames and upright bitmap coordinates for MP4. */
data class TrafficDetection(
    val bounds: RectF,
    val type: TrafficObjectType,
    val confidence: Float,
    val lightState: TrafficLightState = TrafficLightState.UNKNOWN,
) {
    val vietnameseLabel: String
        get() = when (type) {
            TrafficObjectType.SPEED_LIMIT_40 -> "Tốc độ tối đa 40 km/h"
            TrafficObjectType.SPEED_LIMIT_50 -> "Tốc độ tối đa 50 km/h"
            TrafficObjectType.SPEED_LIMIT_60 -> "Tốc độ tối đa 60 km/h"
            TrafficObjectType.SPEED_LIMIT_80 -> "Tốc độ tối đa 80 km/h"
            TrafficObjectType.STOP -> "Biển dừng (STOP)"
            TrafficObjectType.NO_ENTRY -> "Cấm đi ngược chiều"
            TrafficObjectType.TRAFFIC_LIGHT -> when (lightState) {
                TrafficLightState.RED -> "Đèn đỏ"
                TrafficLightState.YELLOW -> "Đèn vàng"
                TrafficLightState.GREEN -> "Đèn xanh"
                TrafficLightState.UNKNOWN -> "Đèn giao thông · UNKNOWN"
            }
        }
}

/** Synchronous input so CameraX ImageProxy remains valid until the shared worker finishes. */
sealed interface TrafficFrameInput {
    val width: Int
    val height: Int
    val rotationDegrees: Int

    data class Camera(val image: ImageProxy) : TrafficFrameInput {
        override val width: Int get() = image.width
        override val height: Int get() = image.height
        override val rotationDegrees: Int get() = image.imageInfo.rotationDegrees
    }

    data class Video(val bitmap: Bitmap) : TrafficFrameInput {
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height
        override val rotationDegrees: Int = 0 // PixelCopy returns the displayed, upright VideoView frame.
    }
}

data class TrafficModuleResult(
    val detections: List<TrafficDetection>,
    val preprocessingMs: Double,
    val inferenceMs: Double,
    val postprocessingMs: Double,
)
