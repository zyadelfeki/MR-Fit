package com.mrfit.mr_fit

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.mrfit.vision.calibration.Exercise
import com.mrfit.vision.calibration.FramingState
import com.mrfit.vision.calibration.FramingValidator
import com.mrfit.vision.filter.KeypointSmoother
import com.mrfit.vision.pose.PoseEstimate
import com.mrfit.vision.pose.PoseEstimator
import com.mrfit.vision.pose.Roi
import com.mrfit.vision.pose.RtmPoseEstimator
import com.mrfit.vision.pose.RtmPoseSpec
import com.mrfit.vision.pose.RgbaFrame
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** CameraX owner for the Flutter `mrfit/vision` channel.
 *
 * Frames are analyzed on one executor and only the newest pose crosses the
 * channel. No image is retained or written to disk. The RTMPose asset is
 * optional at build time so the app can still launch in mock mode.
 */
class VisionBridge(private val activity: Activity) : MethodChannel.MethodCallHandler {
    private val executor = Executors.newSingleThreadExecutor()
    private val smoother = KeypointSmoother()
    private val estimate = PoseEstimate()
    private val smooth = FloatArray(17 * 3)
    private val occluded = BooleanArray(17)
    private var estimator: PoseEstimator? = null
    private var validator = FramingValidator(Exercise.SQUAT)
    @Volatile private var latest: Map<String, Any?>? = null
    private var provider: ProcessCameraProvider? = null
    @Volatile private var targetFps = 30
    @Volatile private var lastAnalyzedNs = Long.MIN_VALUE

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "start" -> { start(); result.success(null) }
            "stop" -> { stop(); result.success(null) }
            "setTargetFps" -> { targetFps = (call.argument<Int>("fps") ?: 30).coerceIn(1, 60); result.success(null) }
            "latest" -> result.success(latest ?: mapOf("personInFrame" to false, "framingState" to "SEARCHING"))
            else -> result.notImplemented()
        }
    }

    fun start() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
            return
        }
        if (provider != null) return
        try {
            val model = activity.assets.open(MODEL_ASSET).use { it.readBytes() }
            estimator = RtmPoseEstimator(model)
        } catch (_: Exception) {
            // A release build may intentionally omit the model. Mock mode and
            // the rest of the application remain usable with SEARCHING output.
            estimator = null
        }
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            provider = future.get()
            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { image -> analyze(image) }
            provider?.unbindAll()
            provider?.bindToLifecycle(activity as androidx.lifecycle.LifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA, Preview.Builder().build(), analysis)
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stop() {
        provider?.unbindAll()
        provider = null
        estimator?.close()
        estimator = null
        latest = null
        smoother.reset()
    }

    private fun analyze(image: ImageProxy) {
        try {
            val nowNs = image.imageInfo.timestamp
            val minPeriod = 1_000_000_000L / targetFps
            if (lastAnalyzedNs != Long.MIN_VALUE && nowNs - lastAnalyzedNs < minPeriod) return
            lastAnalyzedNs = nowNs
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val frame = RgbaFrame(buffer, image.width, image.height, plane.rowStride)
            val model = estimator ?: return
            val roi = Roi(image.width / 2f, image.height / 2f, image.width.toFloat(), image.height.toFloat())
            if (!model.estimate(frame, roi, image.imageInfo.timestamp / 1_000_000L, estimate)) return
            smoother.smooth(estimate.keypoints2D, image.width, image.height,
                image.imageInfo.timestamp / 1_000_000.0, smooth, occluded)
            validator.update(smooth, image.width, image.height, image.imageInfo.timestamp / 1_000_000.0)
            val points = (0 until 17).map { k ->
                mapOf("x" to smooth[k * 3].coerceIn(0f, 1f).toDouble(),
                    "y" to smooth[k * 3 + 1].coerceIn(0f, 1f).toDouble(),
                    "confidence" to smooth[k * 3 + 2].coerceIn(0f, 1f).toDouble(),
                    "occluded" to occluded[k])
            }
            val state = validator.state
            latest = mapOf(
                "tMonoNs" to image.imageInfo.timestamp,
                "keypoints" to points,
                "personInFrame" to points.any { (it["confidence"] as Number).toDouble() >= KeypointSmoother.OCCLUDED_BELOW },
                "framingState" to state.name,
                "framingScore" to when (state) {
                    FramingState.FRAMING_OK -> 1.0
                    FramingState.STEP_BACK_LOWER_LIMBS_HIDDEN -> 0.5
                    FramingState.SEARCHING -> 0.0
                },
            )
        } finally {
            image.close()
        }
    }

    companion object {
        private const val CAMERA_REQUEST = 7001
        private const val MODEL_ASSET = "rtmpose_s_256x192_int8_fp16.onnx"
    }
}
