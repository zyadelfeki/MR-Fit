package com.mrfit.vision.camera

/** One processed camera frame: the contract with Engineers 3 and 4 (Roles.txt, section 4). */
class VisionFramePacket(
    val frameIndex: Long,
    /** Capture time on the phone's monotonic clock: elapsedRealtimeNanos / 1e6. */
    val timestampMs: Double,
    val inferenceLatencyMs: Float,
    /** [17 * 3] = (x_norm, y_norm, confidence), smoothed. */
    val keypoints2D: FloatArray,
    /** [17 * 3], before smoothing. */
    val rawKeypoints2D: FloatArray,
    /** [33 * 4] = (x, y, z, visibility) in metres, only with the BlazePose backend. */
    val keypoints3D: FloatArray?,
    /** [17], true where confidence is below 0.35. */
    val occlusionMask: BooleanArray,
    /** One complete side of the body is in the guide; see mobile/vision/README.md. */
    val isFullBodyFramed: Boolean,
)
