package com.mrfit.mr_fit

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var visionBridge: VisionBridge? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        visionBridge = VisionBridge(this)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "mrfit/vision")
            .setMethodCallHandler(visionBridge)
    }

    override fun onDestroy() {
        visionBridge?.stop()
        visionBridge = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7001 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            visionBridge?.start()
        }
    }
}
