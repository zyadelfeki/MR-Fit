package com.mrfit.vision.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import com.mrfit.vision.pose.RgbaFrame
import java.util.concurrent.Executor

/**
 * Back camera frames, upright, 640x480, latest only. Frames live in memory for the length of
 * [onFrame] and are never stored or sent anywhere.
 *
 * Call every method on the main thread. [onFrame] runs on [analysisExecutor].
 */
class CameraSource(
    private val context: Context,
    private val analysisExecutor: Executor,
    private val onFrame: (frame: RgbaFrame, captureNs: Long) -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var owner: LifecycleOwner? = null

    @Volatile
    private var clockOffsetNs = 0L

    /** The camera pauses by itself whenever [lifecycleOwner] is stopped. */
    fun start(lifecycleOwner: LifecycleOwner) {
        if (owner != null) return
        owner = lifecycleOwner
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                // stop() may have been called while the camera service was starting.
                if (owner === lifecycleOwner) {
                    try {
                        bind(future.get(), lifecycleOwner)
                    } catch (e: Exception) {
                        stop()
                        onError(e)
                    }
                }
            },
            context.mainExecutor,
        )
    }

    fun stop() {
        analysis?.let { useCase ->
            useCase.clearAnalyzer()
            provider?.unbind(useCase)
        }
        analysis = null
        camera = null
        owner = null
    }

    /** Freezes exposure and white balance so gym lighting changes do not disturb the model. */
    @OptIn(ExperimentalCamera2Interop::class)
    fun lockExposure(locked: Boolean) {
        val control = camera?.cameraControl ?: return
        control.applyCamera2InteropAsync {
            setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
        }
    }

    private fun bind(cameraProvider: ProcessCameraProvider, lifecycleOwner: LifecycleOwner) {
        val useCase = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            // The camera delivers YUV_420_888; CameraX converts and rotates it natively.
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
            .build()
        useCase.setAnalyzer(analysisExecutor, ::analyze)
        provider = cameraProvider
        analysis = useCase
        val bound = cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
        camera = bound
        clockOffsetNs = clockOffset(bound)
    }

    private fun analyze(image: ImageProxy) = image.use {
        val plane = it.planes[0]
        val captureNs = it.imageInfo.timestamp + clockOffsetNs
        onFrame(RgbaFrame(plane.buffer, it.width, it.height, plane.rowStride), captureNs)
    }

    /**
     * Phones stamp frames with either elapsedRealtimeNanos or an unspecified clock, in practice
     * System.nanoTime, which stops in deep sleep. This maps the second kind onto the first.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun clockOffset(bound: Camera): Long {
        val source = bound.cameraInfo.cameraCharacteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
        if (source == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) return 0L
        // Fixed when the camera opens: re-reading it per frame would add noise to the timestamps.
        return SystemClock.elapsedRealtimeNanos() - System.nanoTime()
    }
}
