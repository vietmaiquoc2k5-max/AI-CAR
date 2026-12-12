package com.aidrive.assist.road

/** Maps media PTS to its original playback deadline, never to decoder completion time. */
data class PlaybackEpoch(val elapsedMs: Long, val sourceMs: Long = 0) {
    fun deadline(ptsMs: Long): Long = elapsedMs + (ptsMs - sourceMs)
    fun isBeforeSeek(ptsMs: Long): Boolean = ptsMs < sourceMs
}
