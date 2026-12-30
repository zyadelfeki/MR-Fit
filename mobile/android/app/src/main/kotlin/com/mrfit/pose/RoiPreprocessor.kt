package com.mrfit.vision.pose

import java.nio.FloatBuffer
import kotlin.math.floor

/**
 * Bilinear crop, resize and normalisation into an NCHW float tensor, without allocating.
 * Must match ai/vision_export/preprocess.py.
 */
object RoiPreprocessor {
    private val MEAN = floatArrayOf(123.675f, 116.28f, 103.53f)
    private val STD = floatArrayOf(58.395f, 57.12f, 57.375f)
    private const val PLANE = RtmPoseSpec.INPUT_WIDTH * RtmPoseSpec.INPUT_HEIGHT

    fun fill(frame: RgbaFrame, roi: Roi, tensor: FloatBuffer) {
        val stepX = roi.width / RtmPoseSpec.INPUT_WIDTH
        val stepY = roi.height / RtmPoseSpec.INPUT_HEIGHT
        val left = roi.centerX - roi.width / 2
        val top = roi.centerY - roi.height / 2
        for (v in 0 until RtmPoseSpec.INPUT_HEIGHT) {
            val sourceY = top + v * stepY
            val y0 = floor(sourceY).toInt()
            val fy = sourceY - y0
            for (u in 0 until RtmPoseSpec.INPUT_WIDTH) {
                val sourceX = left + u * stepX
                val x0 = floor(sourceX).toInt()
                val fx = sourceX - x0
                val index = v * RtmPoseSpec.INPUT_WIDTH + u
                for (c in 0 until 3) {
                    val upper = sample(frame, x0, y0, c) * (1 - fx) + sample(frame, x0 + 1, y0, c) * fx
                    val lower = sample(frame, x0, y0 + 1, c) * (1 - fx) + sample(frame, x0 + 1, y0 + 1, c) * fx
                    tensor.put(c * PLANE + index, (upper * (1 - fy) + lower * fy - MEAN[c]) / STD[c])
                }
            }
        }
    }

    /** Pixels outside the frame are black, as in training. */
    private fun sample(frame: RgbaFrame, x: Int, y: Int, channel: Int): Int {
        if (x < 0 || y < 0 || x >= frame.width || y >= frame.height) return 0
        return frame.pixels.get(y * frame.rowStride + x * 4 + channel).toInt() and 0xFF
    }
}
