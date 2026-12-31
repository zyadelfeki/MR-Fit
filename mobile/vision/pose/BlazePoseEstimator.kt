package com.mrfit.vision.pose

import android.content.Context
import com.google.mediapipe.framework.image.ByteBufferImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.nio.ByteBuffer

/**
 * Version A fallback: MediaPipe BlazePose, which also yields hip-relative 3D in metres.
 *
 * MediaPipe finds and tracks the person itself, so the ROI is ignored. Its 33 landmarks are
 * reduced to COCO-17 for the shared 2D output. [model] holds a pose_landmarker_*.task file.
 */
class BlazePoseEstimator(context: Context, model: ByteArray) : PoseEstimator {
    private val landmarker = PoseLandmarker.createFromOptions(
        context,
        PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(direct(model)).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .build(),
    )

    private var scratch: ByteBuffer? = null

    override fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate): Boolean {
        out.clear()
        val image = ByteBufferImageBuilder(packed(frame), frame.width, frame.height, MPImage.IMAGE_FORMAT_RGBA).build()
        val result = image.use { landmarker.detectForVideo(it, timestampMs) }
        val image2D = result.landmarks().firstOrNull() ?: return false
        val world = result.worldLandmarks().firstOrNull() ?: return false

        for (k in 0 until COCO_KEYPOINTS) {
            val landmark = image2D[COCO_FROM_BLAZEPOSE[k]]
            out.keypoints2D[k * 3] = landmark.x()
            out.keypoints2D[k * 3 + 1] = landmark.y()
            out.keypoints2D[k * 3 + 2] = landmark.visibility().orElse(0f)
        }
        for (i in 0 until BLAZEPOSE_LANDMARKS) {
            val landmark = world[i]
            out.keypoints3D[i * 4] = landmark.x()
            out.keypoints3D[i * 4 + 1] = landmark.y()
            out.keypoints3D[i * 4 + 2] = landmark.z()
            out.keypoints3D[i * 4 + 3] = landmark.visibility().orElse(0f)
        }
        out.has3D = true
        return true
    }

    override fun close() = landmarker.close()

    /** MediaPipe needs rows without padding, which cameras do not guarantee. */
    private fun packed(frame: RgbaFrame): ByteBuffer {
        val rowBytes = frame.width * 4
        if (frame.rowStride == rowBytes) return frame.pixels.duplicate().apply { rewind() }
        val target = scratch?.takeIf { it.capacity() == rowBytes * frame.height }
            ?: ByteBuffer.allocateDirect(rowBytes * frame.height).also { scratch = it }
        target.clear()
        val source = frame.pixels.duplicate()
        for (y in 0 until frame.height) {
            source.limit(y * frame.rowStride + rowBytes).position(y * frame.rowStride)
            target.put(source)
        }
        target.rewind()
        return target
    }

    companion object {
        private fun direct(bytes: ByteArray): ByteBuffer =
            ByteBuffer.allocateDirect(bytes.size).apply { put(bytes).rewind() }

        /** BlazePose index of each COCO keypoint: nose, eyes, ears, then left/right limb pairs. */
        internal val COCO_FROM_BLAZEPOSE =
            intArrayOf(0, 2, 5, 7, 8, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)
    }
}
