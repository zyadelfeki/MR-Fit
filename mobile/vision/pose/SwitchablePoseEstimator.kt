package com.mrfit.vision.pose

enum class PoseBackend {
    /** Default: RTMPose-s, 2D only. */
    RTMPOSE,

    /** Version A safe fallback: BlazePose, 2D plus metric 3D. */
    BLAZEPOSE,
}

/**
 * Runtime toggle between the two backends. Only one is loaded at a time, to keep memory down.
 *
 * [select] may be called from any thread, such as a settings screen; the swap happens at the
 * start of the next [estimate], on the inference thread. [create] builds the given backend.
 */
class SwitchablePoseEstimator(
    initial: PoseBackend = PoseBackend.RTMPOSE,
    private val create: (PoseBackend) -> PoseEstimator,
) : PoseEstimator {
    @Volatile
    private var requested = initial

    /** Backend that produced the most recent estimate, or null before the first one. */
    @Volatile
    var active: PoseBackend? = null
        private set

    private var estimator: PoseEstimator? = null

    fun select(backend: PoseBackend) {
        requested = backend
    }

    override fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate): Boolean =
        current().estimate(frame, roi, timestampMs, out)

    override fun close() {
        estimator?.close()
        estimator = null
        active = null
    }

    private fun current(): PoseEstimator {
        val target = requested
        estimator?.let { if (active == target) return it }
        close()
        return create(target).also {
            estimator = it
            active = target
        }
    }
}
