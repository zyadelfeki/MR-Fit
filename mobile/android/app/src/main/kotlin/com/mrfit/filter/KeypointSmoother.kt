package com.mrfit.vision.filter

import com.mrfit.vision.pose.COCO_KEYPOINTS
import kotlin.math.max

/**
 * Smooths the 17 keypoints and flags occluded ones, without allocating.
 *
 * Keypoints arrive normalised to 0..1, where speeds are far too small for the filter to open up:
 * it would lag by about 140 ms. They are therefore filtered in pixels of a frame whose longer
 * side is [REFERENCE_SIDE], which also makes the tuning independent of camera resolution.
 *
 * Not thread-safe: use it on the inference thread.
 */
class KeypointSmoother(minCutoffHz: Float = 1.0f, beta: Float = 0.05f) {
    private val filters = Array(COCO_KEYPOINTS * 2) { OneEuroFilter(minCutoffHz, beta) }
    private var lastTimestampMs = Double.NaN

    /**
     * Reads [raw] and writes [smoothed], both [17 * 3] = (x_norm, y_norm, confidence), and sets
     * [occlusionMask] where confidence is below [OCCLUDED_BELOW]. Occluded positions are still
     * filtered, not hidden, so consumers must check the mask.
     *
     * Skip frames in which no person was found. After a gap longer than [MAX_GAP_MS] the
     * filters restart instead of gliding over from a stale position.
     */
    fun smooth(
        raw: FloatArray,
        frameWidth: Int,
        frameHeight: Int,
        timestampMs: Double,
        smoothed: FloatArray,
        occlusionMask: BooleanArray,
    ) {
        val gapMs = timestampMs - lastTimestampMs
        if (gapMs > MAX_GAP_MS) reset()
        lastTimestampMs = timestampMs
        val dt = (gapMs / 1000.0).toFloat()

        val scale = REFERENCE_SIDE / max(frameWidth, frameHeight)
        val scaleX = frameWidth * scale
        val scaleY = frameHeight * scale
        for (k in 0 until COCO_KEYPOINTS) {
            val at = k * 3
            smoothed[at] = filters[k * 2].filter(raw[at] * scaleX, dt) / scaleX
            smoothed[at + 1] = filters[k * 2 + 1].filter(raw[at + 1] * scaleY, dt) / scaleY
            smoothed[at + 2] = raw[at + 2]
            occlusionMask[k] = raw[at + 2] < OCCLUDED_BELOW
        }
    }

    /** Call when a set starts or the camera or pose backend changes. */
    fun reset() {
        filters.forEach(OneEuroFilter::reset)
        lastTimestampMs = Double.NaN
    }

    companion object {
        const val OCCLUDED_BELOW = 0.35f
        const val MAX_GAP_MS = 500.0
        private const val REFERENCE_SIDE = 640f
    }
}
