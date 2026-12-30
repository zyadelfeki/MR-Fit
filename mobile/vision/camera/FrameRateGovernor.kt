package com.mrfit.vision.camera

/** Drops camera frames to hold a target rate: 30 FPS in a set, 10 at rest to stay cool. */
class FrameRateGovernor {
    @Volatile
    var targetFps = 30
        set(value) {
            field = value.coerceIn(1, 60)
        }

    private var lastNs = Long.MIN_VALUE

    /** Whether to process the frame captured at [captureNs]. Rejects repeated timestamps. */
    fun accept(captureNs: Long): Boolean {
        val due = lastNs == Long.MIN_VALUE ||
            captureNs - lastNs >= maxOf(1L, 1_000_000_000L / targetFps - TOLERANCE_NS)
        if (due) lastNs = captureNs
        return due
    }

    private companion object {
        /** Under half a 30 FPS frame, so timing noise does not cost a whole extra frame. */
        const val TOLERANCE_NS = 10_000_000L
    }
}
