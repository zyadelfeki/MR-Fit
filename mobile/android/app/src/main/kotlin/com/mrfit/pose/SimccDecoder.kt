package com.mrfit.vision.pose

import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.min

object RtmPoseSpec {
    const val INPUT_WIDTH = 192
    const val INPUT_HEIGHT = 256
    const val SPLIT_RATIO = 2
    const val BINS_X = INPUT_WIDTH * SPLIT_RATIO
    const val BINS_Y = INPUT_HEIGHT * SPLIT_RATIO
}

/**
 * Decodes RTMPose SimCC scores without allocating. Must match ai/vision_export/simcc.py.
 *
 * Each axis is the softmax expectation over a small window around the argmax bin. The window
 * is local so that a second mode (left/right confusion) cannot drag the estimate.
 */
object SimccDecoder {
    private const val SOFTMAX_BETA = 10f
    private const val RADIUS = 15

    /** Writes (x, y, score) per keypoint into [out], with x and y in model-input pixels. */
    fun decode(simccX: FloatBuffer, simccY: FloatBuffer, out: FloatArray) {
        for (k in 0 until COCO_KEYPOINTS) {
            val startX = k * RtmPoseSpec.BINS_X
            val startY = k * RtmPoseSpec.BINS_Y
            val peakX = argmax(simccX, startX, RtmPoseSpec.BINS_X)
            val peakY = argmax(simccY, startY, RtmPoseSpec.BINS_Y)
            out[k * 3] = refine(simccX, startX, RtmPoseSpec.BINS_X, peakX) / RtmPoseSpec.SPLIT_RATIO
            out[k * 3 + 1] = refine(simccY, startY, RtmPoseSpec.BINS_Y, peakY) / RtmPoseSpec.SPLIT_RATIO
            // A keypoint is only as certain as its less certain axis.
            out[k * 3 + 2] = min(simccX.get(startX + peakX), simccY.get(startY + peakY)).coerceIn(0f, 1f)
        }
    }

    private fun argmax(scores: FloatBuffer, start: Int, bins: Int): Int {
        var best = 0
        var bestScore = scores.get(start)
        for (i in 1 until bins) {
            val score = scores.get(start + i)
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    private fun refine(scores: FloatBuffer, start: Int, bins: Int, peak: Int): Float {
        // Shrinks symmetrically at the borders to stay unbiased.
        val half = min(min(peak, bins - 1 - peak), RADIUS)
        val top = scores.get(start + peak)
        var total = 0f
        var moment = 0f
        for (offset in -half..half) {
            val weight = exp(SOFTMAX_BETA * (scores.get(start + peak + offset) - top))
            total += weight
            moment += weight * offset
        }
        return peak + moment / total
    }
}
