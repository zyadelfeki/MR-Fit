package com.mrfit.vision.camera

import com.mrfit.vision.calibration.Exercise
import com.mrfit.vision.calibration.FramingState
import com.mrfit.vision.pose.PoseEstimate
import com.mrfit.vision.pose.PoseEstimator
import com.mrfit.vision.pose.RgbaFrame
import com.mrfit.vision.pose.Roi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class FrameProcessorTest {
    private val frame = RgbaFrame(ByteBuffer.allocateDirect(480 * 640 * 4), 480, 640)

    /** Reports a standing person, or nobody when [present] is false. */
    private class FakeEstimator : PoseEstimator {
        var present = true
        var closed = false
        val rois = mutableListOf<Roi>()

        override fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate): Boolean {
            rois += roi
            out.keypoints2D.fill(0f)
            if (!present) return false
            for (k in 0 until 17) {
                out.keypoints2D[k * 3] = 0.5f
                out.keypoints2D[k * 3 + 1] = 0.1f + k * 0.05f
                out.keypoints2D[k * 3 + 2] = 0.8f
            }
            return true
        }

        override fun close() { closed = true }
    }

    private val estimator = FakeEstimator()
    private val framings = mutableListOf<FramingState>()
    private val processor = FrameProcessor(estimator, Exercise.SQUAT, onFramingChange = { framings += it })

    private fun accepted(fps: Int, frames: Int = 90): Int {
        processor.setTargetFps(fps)
        // 30 FPS camera with a little timing noise.
        return (0 until frames).count { processor.process(frame, it * 33_333_333L + (it % 3) * 1_000_000L) != null }
    }

    @Test
    fun runsEveryFrameInASet() {
        assertEquals(90, accepted(30))
    }

    @Test
    fun dropsToTenFpsAtRest() {
        assertEquals(30, accepted(10))
    }

    @Test
    fun repeatedTimestampsAreDropped() {
        assertNotNull(processor.process(frame, 5_000_000_000L))
        assertNull(processor.process(frame, 5_000_000_000L))
    }

    @Test
    fun packetFollowsTheContract() {
        val first = processor.process(frame, 1_000_000_000L)!!
        val second = processor.process(frame, 1_033_000_000L)!!
        assertEquals(0L, first.frameIndex)
        assertEquals(1L, second.frameIndex)
        assertEquals(1033.0, second.timestampMs, 1e-9)
        assertEquals(51, second.keypoints2D.size)
        assertNotSame("packets are immutable snapshots", first.keypoints2D, second.keypoints2D)
        assertNotSame(first.rawKeypoints2D, second.rawKeypoints2D)
        assertNull(second.keypoints3D)
        assertTrue(second.isFullBodyFramed)
        assertTrue(processor.isPersonVisible)
    }

    @Test
    fun emptySceneIsFullyOccludedAndRecoversCleanly() {
        estimator.present = false
        val empty = processor.process(frame, 0L)!!
        assertTrue(empty.occlusionMask.all { it })
        assertFalse(empty.isFullBodyFramed)
        assertFalse(processor.isPersonVisible)
        estimator.present = true
        val back = processor.process(frame, 33_000_000L)!!
        assertEquals("no smoothing towards the empty frame", 0.5f, back.keypoints2D[0], 1e-6f)
    }

    @Test
    fun framingIsReportedOnceAndRestartsWithTheExercise() {
        var t = 0L
        fun run(frames: Int) = repeat(frames) { processor.process(frame, t); t += 33_333_333L }
        run(60)
        assertEquals(listOf(FramingState.FRAMING_OK), framings)
        processor.setExercise(Exercise.PUSH_UP)
        assertEquals(FramingState.SEARCHING, processor.framing)
        run(1)
        assertTrue("the guide box drives the ROI", estimator.rois.last() != estimator.rois.first())
    }

    @Test
    fun closeFreesTheModel() {
        processor.close()
        assertTrue(estimator.closed)
    }
}
