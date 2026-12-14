package com.aidrive.assist.ai

import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

data class SignYuvPlane(val bytes: ByteArray, val rowStride: Int, val pixelStride: Int)

data class SignYuvSnapshot(
    val width: Int, val height: Int, val rotation: Int,
    val y: SignYuvPlane, val u: SignYuvPlane, val v: SignYuvPlane,
)

/** Owned bytes, relative to the source buffer's position. Reuse only after inference releases them. */
class SignPlaneCache {
    private var bytes = ByteArray(0)

    fun copy(source: ByteBuffer, rowStride: Int, pixelStride: Int): SignYuvPlane {
        val input = source.duplicate()
        if (bytes.size != input.remaining()) bytes = ByteArray(input.remaining())
        input.get(bytes)
        return SignYuvPlane(bytes, rowStride, pixelStride)
    }
}

/** The caller must keep at most one snapshot in flight before writing these three buffers again. */
class SignYuvSnapshotCache {
    private val y = SignPlaneCache()
    private val u = SignPlaneCache()
    private val v = SignPlaneCache()

    fun copy(image: ImageProxy): SignYuvSnapshot {
        require(image.format == android.graphics.ImageFormat.YUV_420_888 && image.planes.size == 3)
        val planes = image.planes
        return SignYuvSnapshot(image.width, image.height, image.imageInfo.rotationDegrees,
            y.copy(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride),
            u.copy(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride),
            v.copy(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride))
    }
}
