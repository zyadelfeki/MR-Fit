package com.mrfit.vision.calibration

import com.mrfit.vision.pose.Roi

/** On-screen framing guide, as fractions of the frame. */
data class GuideBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    /** Region to run pose estimation on while the lifter is inside the guide. */
    fun toRoi(frameWidth: Int, frameHeight: Int): Roi = Roi.fromPersonBox(
        left * frameWidth,
        top * frameHeight,
        (right - left) * frameWidth,
        (bottom - top) * frameHeight,
    )
}

/** The four supported exercises. Guides assume an upright phone and need checking in a gym. */
enum class Exercise(val guide: GuideBox) {
    SQUAT(GuideBox(0.10f, 0.05f, 0.90f, 0.95f)),
    DEADLIFT(GuideBox(0.10f, 0.05f, 0.90f, 0.95f)),
    BENCH_PRESS(GuideBox(0.03f, 0.25f, 0.97f, 0.85f)),
    PUSH_UP(GuideBox(0.03f, 0.25f, 0.97f, 0.85f)),
}
