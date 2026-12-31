package com.mrfit.vision.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.LifecycleOwner
import com.mrfit.vision.calibration.Exercise
import com.mrfit.vision.calibration.FramingState
import com.mrfit.vision.camera.CameraSource
import com.mrfit.vision.camera.FrameProcessor
import com.mrfit.vision.pose.BlazePoseEstimator
import com.mrfit.vision.pose.PoseBackend
import com.mrfit.vision.pose.RgbaFrame
import com.mrfit.vision.pose.RtmPoseEstimator
import com.mrfit.vision.pose.SwitchablePoseEstimator
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Flutter side of the vision pipeline; the Dart half is lib/mr_fit_vision.dart. Only keypoints
 * cross into Dart, never pixels. The app must hold the CAMERA permission before `start`.
 */
class VisionPlugin : FlutterPlugin, ActivityAware, MethodChannel.MethodCallHandler, EventChannel.StreamHandler {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var context: Context
    private lateinit var methods: MethodChannel
    private lateinit var events: EventChannel

    private var lifecycleOwner: LifecycleOwner? = null
    private var sink: EventChannel.EventSink? = null
    private var session: Session? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        methods = MethodChannel(binding.binaryMessenger, "mr_fit_vision/control").also { it.setMethodCallHandler(this) }
        events = EventChannel(binding.binaryMessenger, "mr_fit_vision/poses").also { it.setStreamHandler(this) }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        stop()
        methods.setMethodCallHandler(null)
        events.setStreamHandler(null)
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        lifecycleOwner = binding.activity as? LifecycleOwner
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) = onAttachedToActivity(binding)

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()

    override fun onDetachedFromActivity() {
        stop()
        lifecycleOwner = null
    }

    override fun onListen(arguments: Any?, eventSink: EventChannel.EventSink) {
        sink = eventSink
    }

    override fun onCancel(arguments: Any?) {
        sink = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "start" -> {
                val owner = lifecycleOwner
                    ?: return result.error("no_activity", "The camera needs a visible activity", null)
                stop()
                session = Session(exercise(call), call.argument<Int>("fps") ?: 30, backend(call)).also { it.start(owner) }
            }
            "stop" -> stop()
            "setExercise" -> session?.setExercise(exercise(call))
            "setTargetFps" -> session?.setTargetFps(call.argument<Int>("fps") ?: 30)
            "setBackend" -> session?.setBackend(backend(call))
            else -> return result.notImplemented()
        }
        result.success(null)
    }

    private fun exercise(call: MethodCall) = when (call.argument<String>("exercise")) {
        "deadlift" -> Exercise.DEADLIFT
        "bench_press" -> Exercise.BENCH_PRESS
        "push_up" -> Exercise.PUSH_UP
        else -> Exercise.SQUAT
    }

    private fun backend(call: MethodCall) =
        if (call.argument<String>("backend") == "blazepose") PoseBackend.BLAZEPOSE else PoseBackend.RTMPOSE

    private fun stop() {
        session?.stop()
        session = null
    }

    /** One camera run. Models are loaded on its thread at the first frame and freed by [stop]. */
    private inner class Session(exercise: Exercise, fps: Int, backend: PoseBackend) {
        private val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "mrfit-vision") }
        private val estimator = SwitchablePoseEstimator(backend, ::createEstimator)
        private val processor = FrameProcessor(estimator, exercise, onFramingChange = ::onFramingChange)
            .apply { setTargetFps(fps) }
        private val camera = CameraSource(context, executor, ::onFrame, ::fail)

        fun start(owner: LifecycleOwner) = camera.start(owner)

        fun stop() {
            camera.stop()
            executor.execute(processor::close)
            executor.shutdown()
        }

        fun setExercise(exercise: Exercise) {
            camera.lockExposure(false)
            executor.execute { processor.setExercise(exercise) }
        }

        fun setTargetFps(fps: Int) = processor.setTargetFps(fps)

        fun setBackend(backend: PoseBackend) = estimator.select(backend)

        private fun onFrame(frame: RgbaFrame, captureNs: Long) {
            val packet = try {
                processor.process(frame, captureNs)
            } catch (e: Exception) {
                main.post { fail(e) }
                return
            } ?: return
            val event = mapOf(
                "keypoints" to packet.keypoints2D,
                "width" to frame.width,
                "height" to frame.height,
                "captureNs" to captureNs,
                "framing" to processor.framing.name,
                "cameraView" to processor.cameraView.name,
                "personVisible" to processor.isPersonVisible,
                "latencyMs" to packet.inferenceLatencyMs.toDouble(),
            )
            main.post {
                if (session === this) sink?.success(event + ("sentNs" to SystemClock.elapsedRealtimeNanos()))
            }
        }

        private fun onFramingChange(state: FramingState) {
            if (state == FramingState.FRAMING_OK) main.post { camera.lockExposure(true) }
        }

        /** Main thread. Stops the camera: a broken model or camera will not fix itself. */
        private fun fail(e: Exception) {
            if (session !== this) return
            this@VisionPlugin.stop()
            sink?.error("vision_failed", e.message ?: e.javaClass.simpleName, null)
        }
    }

    private fun createEstimator(backend: PoseBackend) = when (backend) {
        PoseBackend.RTMPOSE -> RtmPoseEstimator(asset("rtmpose_s_256x192_int8_fp16.onnx"))
        PoseBackend.BLAZEPOSE -> BlazePoseEstimator(context, asset("pose_landmarker_lite.task"))
    }

    private fun asset(name: String) = context.assets.open(name).use { it.readBytes() }
}
