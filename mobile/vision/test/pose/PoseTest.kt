package com.mrfit.vision.pose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.max

class PoseTest {
    /** Activation whose softmax(10x) is a Gaussian (sigma 5 bins) at [center]. */
    private fun FloatBuffer.putPeak(keypoint: Int, bins: Int, center: Float, height: Float = 1f) {
        for (i in 0 until bins) {
            val d = i - center
            val at = keypoint * bins + i
            put(at, max(get(at), height - d * d / 50f / 10f))
        }
    }

    private fun scores(bins: Int): FloatBuffer =
        FloatBuffer.allocate(COCO_KEYPOINTS * bins).also { for (i in 0 until it.capacity()) it.put(i, -1000f) }

    private fun decode(fill: (FloatBuffer, FloatBuffer) -> Unit): FloatArray {
        val x = scores(RtmPoseSpec.BINS_X)
        val y = scores(RtmPoseSpec.BINS_Y)
        fill(x, y)
        return FloatArray(COCO_KEYPOINTS * 3).also { SimccDecoder.decode(x, y, it) }
    }

    @Test
    fun decodesSubBinPositionOfTheRightKeypoint() {
        val out = decode { x, y ->
            x.putPeak(16, RtmPoseSpec.BINS_X, 201.3f)
            y.putPeak(16, RtmPoseSpec.BINS_Y, 77.8f, height = 0.4f)
        }
        assertEquals(100.65f, out[48], 0.02f)
        assertEquals(38.9f, out[49], 0.02f)
        assertEquals("score is the weaker axis", 0.4f, out[50], 0.01f)
    }

    @Test
    fun distantSecondModeDoesNotDragTheEstimate() {
        val out = decode { x, y ->
            x.putPeak(0, RtmPoseSpec.BINS_X, 100f)
            x.putPeak(0, RtmPoseSpec.BINS_X, 300f, height = 0.99f)
            y.putPeak(0, RtmPoseSpec.BINS_Y, 511f)
        }
        assertEquals(50f, out[0], 0.01f)
        assertEquals("border peak stays in range", 255.5f, out[1], 0f)
    }

    @Test
    fun preprocessorHonoursStrideChannelOrderAndBlackBorder() {
        val stride = 192 * 4 + 64
        val pixels = ByteBuffer.allocateDirect(stride * 256)
        val at = 10 * stride + 20 * 4
        pixels.put(at, 255.toByte()).put(at + 1, 100).put(at + 2, 50)
        val tensor = FloatBuffer.allocate(3 * 192 * 256)
        // Identity-scale ROI shifted 5 px left, so column 0 samples outside the frame.
        RoiPreprocessor.fill(RgbaFrame(pixels, 192, 256, stride), Roi(91f, 128f, 192f, 256f), tensor)
        val index = 10 * 192 + 25
        assertEquals((255 - 123.675f) / 58.395f, tensor[index], 1e-4f)
        assertEquals((100 - 116.28f) / 57.12f, tensor[192 * 256 + index], 1e-4f)
        assertEquals((50 - 103.53f) / 57.375f, tensor[2 * 192 * 256 + index], 1e-4f)
        assertEquals(-123.675f / 58.395f, tensor[0], 1e-4f)
    }

    @Test
    fun roiKeepsModelAspectAndCentre() {
        val roi = Roi.fromPersonBox(100f, 50f, 300f, 90f)
        assertEquals(250f, roi.centerX, 0f)
        assertEquals(95f, roi.centerY, 0f)
        assertEquals(375f, roi.width, 0f)
        assertEquals(500f, roi.height, 1e-3f)
    }

    private class Fake : PoseEstimator {
        var closed = false
        override fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate) = true
        override fun close() { closed = true }
    }

    @Test
    fun toggleSwapsBackendsOnTheNextFrameAndClosesTheOldOne() {
        val created = mutableListOf<Pair<PoseBackend, Fake>>()
        val switchable = SwitchablePoseEstimator { backend -> Fake().also { created += backend to it } }
        val frame = RgbaFrame(ByteBuffer.allocateDirect(4), 1, 1)
        val roi = Roi(0f, 0f, 1f, 1f)
        fun step(t: Long) = switchable.estimate(frame, roi, t, PoseEstimate())

        assertNull(switchable.active)
        step(0)
        step(1)
        assertEquals(1, created.size)
        switchable.select(PoseBackend.BLAZEPOSE)
        assertFalse("swap waits for the inference thread", created[0].second.closed)
        step(2)
        assertTrue(created[0].second.closed)
        assertEquals(listOf(PoseBackend.RTMPOSE, PoseBackend.BLAZEPOSE), created.map { it.first })
        assertEquals(PoseBackend.BLAZEPOSE, switchable.active)
        switchable.close()
        assertTrue(created[1].second.closed)
    }

    @Test
    fun blazePoseMapsToCocoOrder() {
        // left_shoulder, right_hip and right_ankle in BlazePose numbering.
        assertEquals(11, BlazePoseEstimator.COCO_FROM_BLAZEPOSE[5])
        assertEquals(24, BlazePoseEstimator.COCO_FROM_BLAZEPOSE[12])
        assertEquals(28, BlazePoseEstimator.COCO_FROM_BLAZEPOSE[16])
        assertEquals(COCO_KEYPOINTS, BlazePoseEstimator.COCO_FROM_BLAZEPOSE.toSet().size)
    }
}
