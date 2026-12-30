package com.mrfit.vision.pose

import java.nio.ByteBuffer

const val COCO_KEYPOINTS = 17
const val BLAZEPOSE_LANDMARKS = 33

/**
 * An upright RGBA_8888 camera frame in a direct buffer. The buffer is only borrowed for the
 * duration of [PoseEstimator.estimate]: estimators never keep, store or transmit pixels.
 */
class RgbaFrame(
    val pixels: ByteBuffer,
    val width: Int,
    val height: Int,
    val rowStride: Int = width * 4,
) {
    init {
        require(pixels.isDirect) { "pixels must be a direct buffer" }
        require(rowStride >= width * 4) { "rowStride is smaller than one row" }
        require(pixels.capacity() >= rowStride * (height - 1) + width * 4) { "pixels is smaller than the frame" }
    }
}

/** Region of the frame to run pose estimation on, in pixels. */
data class Roi(val centerX: Float, val centerY: Float, val width: Float, val height: Float) {
    companion object {
        private const val PADDING = 1.25f
        private const val ASPECT = RtmPoseSpec.INPUT_WIDTH.toFloat() / RtmPoseSpec.INPUT_HEIGHT

        /** Pads a person box (left, top, width, height) and grows it to the model's 3:4 aspect. */
        fun fromPersonBox(left: Float, top: Float, width: Float, height: Float): Roi {
            var w = width * PADDING
            var h = height * PADDING
            if (w > h * ASPECT) h = w / ASPECT else w = h * ASPECT
            return Roi(left + width / 2, top + height / 2, w, h)
        }
    }
}

/** Reusable output of [PoseEstimator.estimate]. Copy the arrays before publishing them. */
class PoseEstimate {
    /** COCO-17 as (x_norm, y_norm, confidence), normalised by frame width and height, unsmoothed. */
    val keypoints2D = FloatArray(COCO_KEYPOINTS * 3)

    /** BlazePose-33 as (x, y, z, visibility) in metres relative to the hip midpoint. */
    val keypoints3D = FloatArray(BLAZEPOSE_LANDMARKS * 4)

    /** True only when the active backend filled [keypoints3D] for this frame. */
    var has3D = false
        internal set

    internal fun clear() {
        keypoints2D.fill(0f)
        keypoints3D.fill(0f)
        has3D = false
    }
}

/** Not thread-safe: create, use and close an estimator on the same inference thread. */
interface PoseEstimator : AutoCloseable {
    /**
     * Fills [out] and returns true, or clears [out] and returns false if no person was found.
     * [timestampMs] must increase from frame to frame.
     */
    fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate): Boolean
}
