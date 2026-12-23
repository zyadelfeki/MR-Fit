package com.mrfit.vision.pose

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet

enum class ExecutionProvider { QNN, NNAPI, CPU }

/**
 * RTMPose-s (SimCC) on ONNX Runtime. Input and output tensors are allocated once and reused.
 *
 * [preferred] is tried first and CPU is used if this build or device does not support it;
 * [provider] reports which one is running. QNN requires the onnxruntime-android-qnn artifact.
 */
class RtmPoseEstimator(
    model: ByteArray,
    preferred: ExecutionProvider = ExecutionProvider.NNAPI,
) : PoseEstimator {
    var provider: ExecutionProvider = preferred
        private set

    private val environment = OrtEnvironment.getEnvironment()
    private val session = createSession(model)

    private val input = directFloats(3 * RtmPoseSpec.INPUT_HEIGHT * RtmPoseSpec.INPUT_WIDTH)
    private val simccX = directFloats(COCO_KEYPOINTS * RtmPoseSpec.BINS_X)
    private val simccY = directFloats(COCO_KEYPOINTS * RtmPoseSpec.BINS_Y)
    private val inputs = mapOf(
        "input" to tensor(input, 3, RtmPoseSpec.INPUT_HEIGHT, RtmPoseSpec.INPUT_WIDTH),
    )
    private val outputs = mapOf(
        "simcc_x" to tensor(simccX, COCO_KEYPOINTS, RtmPoseSpec.BINS_X),
        "simcc_y" to tensor(simccY, COCO_KEYPOINTS, RtmPoseSpec.BINS_Y),
    )

    override fun estimate(frame: RgbaFrame, roi: Roi, timestampMs: Long, out: PoseEstimate): Boolean {
        out.clear()
        RoiPreprocessor.fill(frame, roi, input)
        session.run(inputs, emptySet(), outputs).close()
        SimccDecoder.decode(simccX, simccY, out.keypoints2D)

        val scaleX = roi.width / RtmPoseSpec.INPUT_WIDTH
        val scaleY = roi.height / RtmPoseSpec.INPUT_HEIGHT
        val left = roi.centerX - roi.width / 2
        val top = roi.centerY - roi.height / 2
        for (k in 0 until COCO_KEYPOINTS) {
            out.keypoints2D[k * 3] = (left + out.keypoints2D[k * 3] * scaleX) / frame.width
            out.keypoints2D[k * 3 + 1] = (top + out.keypoints2D[k * 3 + 1] * scaleY) / frame.height
        }
        return true
    }

    override fun close() {
        inputs.values.forEach(OnnxTensor::close)
        outputs.values.forEach(OnnxTensor::close)
        session.close()
    }

    private fun createSession(model: ByteArray): OrtSession {
        if (provider != ExecutionProvider.CPU) {
            try {
                return openSession(model, provider)
            } catch (_: OrtException) {
                provider = ExecutionProvider.CPU
            }
        }
        return openSession(model, ExecutionProvider.CPU)
    }

    private fun openSession(model: ByteArray, target: ExecutionProvider): OrtSession =
        OrtSession.SessionOptions().use { options ->
            when (target) {
                ExecutionProvider.QNN -> options.addQnn(mapOf("backend_path" to "libQnnHtp.so"))
                // Runs the float layers in FP16. The weights are already stored at that precision.
                ExecutionProvider.NNAPI -> options.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                ExecutionProvider.CPU -> Unit
            }
            environment.createSession(model, options)
        }

    private fun tensor(buffer: FloatBuffer, vararg shape: Int): OnnxTensor =
        OnnxTensor.createTensor(environment, buffer, longArrayOf(1, *shape.map(Int::toLong).toLongArray()))

    private fun directFloats(size: Int): FloatBuffer =
        ByteBuffer.allocateDirect(size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()
}
