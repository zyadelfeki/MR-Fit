package com.mrfit.vision.filter

import kotlin.math.PI
import kotlin.math.abs

/**
 * One-Euro filter for a single coordinate: heavy smoothing at rest, little lag in motion.
 *
 * The cutoff is [minCutoffHz] + [beta] * speed, so [beta] depends on the unit of the input.
 * The defaults are for pixels; see [KeypointSmoother], which handles the conversion.
 */
class OneEuroFilter(
    private val minCutoffHz: Float = 1.0f,
    private val beta: Float = 0.05f,
    private val speedCutoffHz: Float = 1.0f,
) {
    private var value = 0f
    private var speed = 0f
    private var started = false

    fun reset() {
        started = false
    }

    /** [dtSeconds] is the time since the previous sample. It is ignored for the first one. */
    fun filter(sample: Float, dtSeconds: Float): Float {
        if (!started) {
            value = sample
            speed = 0f
            started = true
            return value
        }
        require(dtSeconds > 0f) { "timestamps must increase" }
        speed += alpha(speedCutoffHz, dtSeconds) * ((sample - value) / dtSeconds - speed)
        value += alpha(minCutoffHz + beta * abs(speed), dtSeconds) * (sample - value)
        return value
    }

    private fun alpha(cutoffHz: Float, dt: Float): Float = 1f / (1f + 1f / (2f * PI.toFloat() * dt * cutoffHz))
}
