package com.mrfit.vision.calibration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramingValidatorTest {
    private val events = mutableListOf<FramingState>()
    private val validator = FramingValidator(Exercise.SQUAT) { events += it }
    private var now = 0.0

    /** Standing person in a 480x640 frame; [shoulderWidth] is a fraction of the frame width. */
    private fun person(shoulderWidth: Float = 0.05f) = FloatArray(51).also { k ->
        for ((left, y) in listOf(5 to 0.25f, 11 to 0.45f, 13 to 0.65f, 15 to 0.85f)) {
            for (side in 0..1) {
                k[(left + side) * 3] = 0.5f + (if (side == 0) 0.5f else -0.5f) * shoulderWidth
                k[(left + side) * 3 + 1] = y
                k[(left + side) * 3 + 2] = 0.8f
            }
        }
    }

    private fun FloatArray.hide(vararg joints: Int) = apply { joints.forEach { this[it * 3 + 2] = 0.1f } }

    private fun FloatArray.moveDown(by: Float) = apply { for (i in 1 until 51 step 3) this[i] += by }

    private fun show(keypoints: FloatArray, ms: Int = 1500) {
        repeat(ms / 33) {
            validator.update(keypoints, 480, 640, now)
            now += 33.0
        }
    }

    @Test
    fun acceptsAfterAboutOneSecondAndFiresOnce() {
        show(person(), 700)
        assertTrue(validator.isFullBodyFramed)
        assertTrue("too early", events.isEmpty())
        show(person(), 3000)
        assertEquals(listOf(FramingState.FRAMING_OK), events)
    }

    @Test
    fun sideViewWithTheFarSideHiddenIsAccepted() {
        show(person().hide(6, 12, 14, 16))
        assertEquals(FramingState.FRAMING_OK, validator.state)
    }

    @Test
    fun oneCompleteSideIsNeededNotAMixOfBoth() {
        show(person().hide(13, 16))
        assertEquals(FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN, validator.state)
    }

    @Test
    fun hiddenOrCutOffFeetPromptStepBackThenRecover() {
        show(person().hide(15, 16))
        assertFalse(validator.isFullBodyFramed)
        show(person())
        show(person().moveDown(0.12f))
        assertEquals(
            listOf(
                FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN,
                FramingState.FRAMING_OK,
                FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN,
            ),
            events,
        )
    }

    @Test
    fun onlyTheUpperBodyInViewPromptsStepBack() {
        show(person().hide(11, 12, 13, 14, 15, 16))
        assertEquals(listOf(FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN), events)
    }

    @Test
    fun emptyFrameStaysSilent() {
        show(FloatArray(51), 3000)
        assertTrue(events.isEmpty())
        assertEquals(CameraView.UNKNOWN, validator.cameraView)
    }

    @Test
    fun occasionalBadFramesDoNotBlockOrFlicker() {
        repeat(100) { i -> show(if (i % 10 == 9) person().hide(15, 16) else person(), 33) }
        assertEquals(listOf(FramingState.FRAMING_OK), events)
    }

    @Test
    fun oneLongStallCannotDecideTheState() {
        show(person(), 66)
        now += 5000
        show(person(), 33)
        assertTrue(events.isEmpty())
    }

    @Test
    fun estimatesCameraView() {
        // Torso is 0.2 * 640 = 128 px, so these are shoulder/torso ratios of 0.19, 0.41 and 0.68.
        for ((width, view) in listOf(0.05f to CameraView.SIDE, 0.11f to CameraView.OBLIQUE, 0.18f to CameraView.FRONT)) {
            show(person(width), 33)
            assertEquals(view, validator.cameraView)
        }
    }
}
