package com.aidrive.assist.ai

import java.io.Closeable

/** Model adapter for the six explicitly supported Vietnamese traffic sign classes. */
interface TrafficSignDetector : Closeable {
    val status: TrafficModelStatus

    /** Return only detections decoded from real model output in the input frame's coordinate space. */
    fun detect(frame: TrafficFrameInput): TrafficModuleResult
}
