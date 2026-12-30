package com.mrfit.vision.camera

import com.mrfit.vision.calibration.CameraView
import com.mrfit.vision.calibration.Exercise
import com.mrfit.vision.calibration.FramingState
import com.mrfit.vision.calibration.FramingValidator
import com.mrfit.vision.filter.KeypointSmoother
import com.mrfit.vision.pose.COCO_KEYPOINTS
import com.mrfit.vision.pose.PoseEstimate
import com.mrfit.vision.pose.PoseEstimator
import com.mrfit.vision.pose.RgbaFrame

/**
 * Camera frame in, [VisionFramePacket] out: pose, smoothing, framing check. Has no Android
 * dependency. Everything except [setTargetFps] must be called on the inference thread.
 */
class FrameProcessor(
    private val estimator: PoseEstimator,
    exercise: Exercise,
    private val nanoTime: () -> Long = System::nanoTime,
    private val onFramingChange: (FramingState) -> Unit = {},
) : AutoCloseable {
    private val governor = FrameRateGovernor()
    private val smoother = KeypointSmoother()
    private val estimate = PoseEstimate()
    private var guide = exercise.guide
    private var validator = FramingValidator(exercise, onFramingChange)
    private var frameIndex = 0L

    val framing: FramingState get() = validator.state
    val cameraView: CameraView get() = validator.cameraView

    /** Whether the last frame shows a person at all, framed or not. */
    var isPersonVisible = false
        private set

    fun setTargetFps(fps: Int) {
        governor.targetFps = fps
    }

    /** Switches the guide box and restarts smoothing and the framing check. */
    fun setExercise(exercise: Exercise) {
        guide = exercise.guide
        validator = FramingValidator(exercise, onFramingChange)
        smoother.reset()
    }

    /** Returns null when the frame is dropped to hold the target rate. */
    fun process(frame: RgbaFrame, captureNs: Long): VisionFramePacket? {
        if (!governor.accept(captureNs)) return null
        val started = nanoTime()
        val timestampMs = captureNs / 1e6
        val found = estimator.estimate(frame, guide.toRoi(frame.width, frame.height), captureNs / 1_000_000, estimate)

        val smoothed = FloatArray(COCO_KEYPOINTS * 3)
        val occluded = BooleanArray(COCO_KEYPOINTS) { true }
        if (found) {
            smoother.smooth(estimate.keypoints2D, frame.width, frame.height, timestampMs, smoothed, occluded)
        }
        validator.update(smoothed, frame.width, frame.height, timestampMs)
        isPersonVisible = occluded.count { !it } >= MIN_VISIBLE_KEYPOINTS
        return VisionFramePacket(
            frameIndex = frameIndex++,
            timestampMs = timestampMs,
            inferenceLatencyMs = (nanoTime() - started) / 1e6f,
            keypoints2D = smoothed,
            rawKeypoints2D = estimate.keypoints2D.copyOf(),
            keypoints3D = if (estimate.has3D) estimate.keypoints3D.copyOf() else null,
            occlusionMask = occluded,
            isFullBodyFramed = validator.isFullBodyFramed,
        )
    }

    override fun close() = estimator.close()

    private companion object {
        /** On COCO, 89% of people but only 7% of empty scenes have this many confident points. */
        const val MIN_VISIBLE_KEYPOINTS = 6
    }
}
