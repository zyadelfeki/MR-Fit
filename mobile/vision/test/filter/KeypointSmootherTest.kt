package com.mrfit.vision.filter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

class KeypointSmootherTest {
    private val out = FloatArray(51)
    private val mask = BooleanArray(17)

    private fun frame(x: Float, y: Float, confidence: Float = 0.9f) =
        FloatArray(51) { i -> when (i % 3) { 0 -> x; 1 -> y; else -> confidence } }

    private fun KeypointSmoother.step(raw: FloatArray, t: Double, width: Int = 480, height: Int = 640) =
        smooth(raw, width, height, t, out, mask)

    @Test
    fun matchesTheOneEuroFormula() {
        val filter = OneEuroFilter(minCutoffHz = 1f, beta = 0.05f, speedCutoffHz = 1f)
        assertEquals(100f, filter.filter(100f, Float.NaN), 0f)
        // dt 0.1: speed alpha 0.38587, speed 38.587, cutoff 2.92935, alpha 0.64795.
        assertEquals(106.4795f, filter.filter(110f, 0.1f), 1e-3f)
    }

    @Test
    fun removesMostJitterAtRest() {
        val smoother = KeypointSmoother()
        val random = Random(0)
        var rawStep = 0f
        var smoothStep = 0f
        var lastRaw = 0f
        var last = 0f
        for (i in 0 until 300) {
            val y = 0.5f + random.nextGaussian().toFloat() * 0.001f
            smoother.step(frame(0.5f, y), i * 33.3)
            if (i > 30) {
                rawStep += abs(y - lastRaw)
                smoothStep += abs(out[1] - last)
            }
            lastRaw = y
            last = out[1]
        }
        assertTrue("raw $rawStep smooth $smoothStep", smoothStep < rawStep / 4)
    }

    @Test
    fun fastConcentricLagsByLessThanOneFrame() {
        val smoother = KeypointSmoother()
        fun height(t: Double) = (0.6 + 0.12 * cos(PI * t.coerceIn(0.0, 0.8) / 0.8)).toFloat()
        var worst = 0f
        for (i in -30..23) {
            val t = i / 30.0
            smoother.step(frame(0.5f, height(t)), 5000 + t * 1000)
            // Behind by at most one frame: no further back than the position 33 ms ago.
            if (i in 8..20) worst = maxOf(worst, out[1] - height(t - 1 / 30.0))
        }
        assertTrue("overshoots the one-frame bound by $worst", worst <= 0f)
    }

    @Test
    fun resultDoesNotDependOnCameraResolution() {
        val small = KeypointSmoother()
        val large = KeypointSmoother()
        for (i in 0 until 20) {
            val raw = frame(0.3f + i * 0.01f, 0.4f + i * 0.02f)
            small.step(raw, i * 33.0, 480, 640)
            val expected = out.copyOf()
            large.step(raw, i * 33.0, 1080, 1440)
            assertArrayEquals(expected, out, 1e-5f)
        }
    }

    @Test
    fun flagsOcclusionBelowThresholdAndKeepsConfidence() {
        val raw = frame(0.5f, 0.5f)
        raw[13 * 3 + 2] = 0.34f
        raw[14 * 3 + 2] = 0.35f
        KeypointSmoother().step(raw, 0.0)
        assertEquals(listOf(13), mask.indices.filter { mask[it] })
        assertEquals(0.34f, out[13 * 3 + 2], 0f)
    }

    @Test
    fun restartsAfterALongGapAndRejectsRepeatedTimestamps() {
        val smoother = KeypointSmoother()
        smoother.step(frame(0.1f, 0.1f), 0.0)
        smoother.step(frame(0.9f, 0.9f), 501.0)
        assertEquals(0.9f, out[0], 1e-6f)
        assertThrows(IllegalArgumentException::class.java) { smoother.step(frame(0.9f, 0.9f), 501.0) }
    }
}
