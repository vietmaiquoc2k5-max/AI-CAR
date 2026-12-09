package com.aidrive.assist.ai

import java.io.Closeable

/** Model adapter for locating signal heads and classifying RED/YELLOW/GREEN/UNKNOWN. */
interface TrafficLightDetector : Closeable {
    val status: TrafficModelStatus

    /**
     * Return boxes from a detector and state from a trained ROI classifier. Use
     * TrafficLightDecisionFilter for quality, glare, occlusion, ambiguity and temporal checks.
     * Never infer which signal applies to the observed vehicle here.
     */
    fun detect(frame: TrafficFrameInput): TrafficModuleResult
}
