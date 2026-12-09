package com.aidrive.assist.ai

/** Stateless policy shared by CameraX and MP4 presentation. Traffic detections are never tracked. */
object CocoTrafficDemo {
    const val TRAFFIC_LIGHT_ID = 9
    const val STOP_SIGN_ID = 11
    val labels = mapOf(TRAFFIC_LIGHT_ID to "Traffic Light", STOP_SIGN_ID to "Stop Sign")

    fun visible(detections: List<Detection>, enabled: Boolean): List<Detection> =
        if (enabled) detections.filter { it.classId in labels } else emptyList()

    fun counts(detections: List<Detection>, enabled: Boolean): Pair<Int, Int> {
        val visible = visible(detections, enabled)
        return visible.count { it.classId == TRAFFIC_LIGHT_ID } to visible.count { it.classId == STOP_SIGN_ID }
    }
}
