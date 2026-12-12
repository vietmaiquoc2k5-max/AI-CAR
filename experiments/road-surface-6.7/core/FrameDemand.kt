package com.aidrive.assist.road

/** Empty polls cannot queue more demand while the producer is already converting. */
class FrameDemand {
    private val state = java.util.concurrent.atomic.AtomicInteger(0)
    fun request() { state.compareAndSet(0,1) }
    fun begin(): Boolean = state.compareAndSet(1,2)
    fun complete() { state.set(0) }
}
