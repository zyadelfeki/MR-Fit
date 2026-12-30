package com.mrfit.vision.calibration

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class FramingState {
    /** Nobody is clearly in the guide yet. No prompt. */
    SEARCHING,

    /** Lock exposure and white balance, then advance to the 3-tap calibration. */
    FRAMING_OK,

    /** Prompt "Step back 2 meters - lower limbs not visible" and pause rep counting. */
    STEP_BACK_LOWER_LIMBS_HIDDEN,
}

enum class CameraView { SIDE, OBLIQUE, FRONT, UNKNOWN }

/**
 * Pre-set check that the lifter's whole body is in the guide box.
 *
 * One complete side of the body (shoulder, hip, knee, ankle) must be visible, not both: from the
 * side, the far limbs are hidden behind the near ones. See README.md for the measurements behind
 * this rule and its threshold.
 *
 * [onStateChange] fires on the calling thread, only when [state] changes. Not thread-safe.
 */
class FramingValidator(
    exercise: Exercise,
    private val onStateChange: (FramingState) -> Unit = {},
) {
    private val guide = exercise.guide
    private val votes = FloatArray(FramingState.entries.size)
    private var lastTimestampMs = Double.NaN

    /** Debounced state for the UI. */
    var state = FramingState.SEARCHING
        private set

    /** Result for the latest frame alone, for `VisionFramePacket.isFullBodyFramed`. */
    var isFullBodyFramed = false
        private set

    /** Camera angle in the latest frame. A hint for the UI: it does not affect [state]. */
    var cameraView = CameraView.UNKNOWN
        private set

    /** [keypoints] is [17 * 3] = (x_norm, y_norm, confidence); pass the smoothed ones. */
    fun update(keypoints: FloatArray, frameWidth: Int, frameHeight: Int, timestampMs: Double) {
        val observed = classify(keypoints)
        isFullBodyFramed = observed == FramingState.FRAMING_OK
        cameraView = classifyView(keypoints, frameWidth, frameHeight)

        val dt = (timestampMs - lastTimestampMs).toFloat()
        lastTimestampMs = timestampMs
        if (dt.isNaN()) return
        // Leaky vote: a state wins after about one second, and a few bad frames do not reset it.
        val gain = (dt / VOTE_TIME_MS).coerceIn(0f, MAX_VOTE_GAIN)
        for (i in votes.indices) {
            votes[i] += gain * ((if (i == observed.ordinal) 1f else 0f) - votes[i])
        }
        if (observed != state && votes[observed.ordinal] > VOTE_TO_SWITCH) {
            state = observed
            onStateChange(observed)
        }
    }

    private fun classify(k: FloatArray): FramingState {
        // A visible shoulder is enough to know someone is there: when the lifter is too close,
        // the hips near the edge of the picture score low as well.
        var someoneThere = false
        for (side in 0..1) {
            if (!inGuide(k, LEFT_SHOULDER + side)) continue
            someoneThere = true
            if (inGuide(k, LEFT_HIP + side) && inGuide(k, LEFT_KNEE + side) && inGuide(k, LEFT_ANKLE + side)) {
                return FramingState.FRAMING_OK
            }
        }
        return if (someoneThere) FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN else FramingState.SEARCHING
    }

    private fun inGuide(k: FloatArray, joint: Int): Boolean =
        k[joint * 3 + 2] > MIN_CONFIDENCE && guide.contains(k[joint * 3], k[joint * 3 + 1])

    /** Shoulder width over torso length: about 0.65 from the front and below 0.25 from the side. */
    private fun classifyView(k: FloatArray, width: Int, height: Int): CameraView {
        val weakest = min(
            min(k[LEFT_SHOULDER * 3 + 2], k[LEFT_SHOULDER * 3 + 5]),
            max(k[LEFT_HIP * 3 + 2], k[LEFT_HIP * 3 + 5]),
        )
        if (weakest < MIN_VIEW_CONFIDENCE) return CameraView.UNKNOWN
        val shoulders = hypot(delta(k, LEFT_SHOULDER, 0) * width, delta(k, LEFT_SHOULDER, 1) * height)
        val torso = hypot(
            (sum(k, LEFT_SHOULDER, 0) - sum(k, LEFT_HIP, 0)) / 2 * width,
            (sum(k, LEFT_SHOULDER, 1) - sum(k, LEFT_HIP, 1)) / 2 * height,
        )
        return when {
            torso < 1f -> CameraView.UNKNOWN
            shoulders < SIDE_BELOW * torso -> CameraView.SIDE
            shoulders < OBLIQUE_BELOW * torso -> CameraView.OBLIQUE
            else -> CameraView.FRONT
        }
    }

    /** COCO stores each right joint directly after its left one. */
    private fun delta(k: FloatArray, left: Int, axis: Int) = k[left * 3 + axis] - k[left * 3 + 3 + axis]

    private fun sum(k: FloatArray, left: Int, axis: Int) = k[left * 3 + axis] + k[left * 3 + 3 + axis]

    companion object {
        const val MIN_CONFIDENCE = 0.45f
        private const val MIN_VIEW_CONFIDENCE = 0.35f
        private const val SIDE_BELOW = 0.25f
        private const val OBLIQUE_BELOW = 0.55f
        private const val VOTE_TIME_MS = 600f
        private const val VOTE_TO_SWITCH = 0.8f
        private const val MAX_VOTE_GAIN = 0.25f
        private const val LEFT_SHOULDER = 5
        private const val LEFT_HIP = 11
        private const val LEFT_KNEE = 13
        private const val LEFT_ANKLE = 15
    }
}
