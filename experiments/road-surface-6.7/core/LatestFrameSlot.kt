package com.aidrive.assist.road

/** Owns at most one pending frame. A taken frame belongs solely to the consumer. */
class LatestFrameSlot<T>(private val dispose: (T) -> Unit) : AutoCloseable {
    private var pending: T? = null
    private var closed = false
    var replaced: Long = 0
        private set

    @Synchronized fun offer(frame: T) {
        if (closed) { dispose(frame); return }
        pending?.let { replaced++; dispose(it) }
        pending = frame
    }

    @Synchronized fun take(): T? = pending.also { pending = null }

    @Synchronized override fun close() {
        closed = true
        pending?.let(dispose)
        pending = null
    }
}
