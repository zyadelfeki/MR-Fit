/// Camera pose pipeline: opens the back camera, finds 17 body points on the phone and
/// streams them. Pixels never leave the native side.
library;

import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/services.dart';

enum FramingState { searching, framingOk, stepBack }

enum CameraView { side, oblique, front, unknown }

enum PoseBackend { rtmpose, blazepose }

/// One processed camera frame.
class VisionPose {
  const VisionPose({
    required this.keypoints,
    required this.width,
    required this.height,
    required this.captureNs,
    required this.sentNs,
    required this.framing,
    required this.cameraView,
    required this.personVisible,
    required this.latencyMs,
  });

  factory VisionPose.fromEvent(Map<Object?, Object?> e) => VisionPose(
    keypoints: e['keypoints']! as Float32List,
    width: e['width']! as int,
    height: e['height']! as int,
    captureNs: e['captureNs']! as int,
    sentNs: e['sentNs']! as int,
    framing: switch (e['framing']) {
      'FRAMING_OK' => FramingState.framingOk,
      'STEP_BACK_LOWER_LIMBS_HIDDEN' => FramingState.stepBack,
      _ => FramingState.searching,
    },
    cameraView: switch (e['cameraView']) {
      'SIDE' => CameraView.side,
      'OBLIQUE' => CameraView.oblique,
      'FRONT' => CameraView.front,
      _ => CameraView.unknown,
    },
    personVisible: e['personVisible']! as bool,
    latencyMs: e['latencyMs']! as double,
  );

  /// COCO-17 as (x, y, confidence) triples, 0..1 of the frame width and height, smoothed.
  final Float32List keypoints;
  final int width;
  final int height;

  /// Capture and send time on Android's elapsedRealtimeNanos clock.
  final int captureNs;
  final int sentNs;
  final FramingState framing;
  final CameraView cameraView;
  final bool personVisible;
  final double latencyMs;

  double confidence(int keypoint) => keypoints[keypoint * 3 + 2];

  /// Position in a square with the frame centred in it, 0..1 on both axes and clamped.
  ///
  /// Angles must be computed from these: [keypoints] scale x and y differently (480 against
  /// 640 pixels), which distorts every angle.
  (double x, double y) squarePosition(int keypoint) {
    final side = math.max(width, height);
    double map(double v, int size) => ((v * size + (side - size) / 2) / side).clamp(0.0, 1.0);
    return (map(keypoints[keypoint * 3], width), map(keypoints[keypoint * 3 + 1], height));
  }
}

/// Converts Android clock times to the app's own monotonic clock.
///
/// Every message arrives a little late, so the smallest difference seen is the best estimate.
/// The estimate restarts if the clocks jump apart, as they do when the phone sleeps.
class ClockAligner {
  int? _offsetNs;

  static const _jumpNs = 1000000000;

  void observe({required int sentNs, required int receivedAppNs}) {
    final offset = receivedAppNs - sentNs;
    final current = _offsetNs;
    if (current == null || offset < current || offset - current > _jumpNs) _offsetNs = offset;
  }

  /// Valid after the first [observe].
  int toAppNs(int androidNs) => androidNs + _offsetNs!;
}

/// Controls the native pipeline. The app must hold the camera permission before [start].
class MrFitVision {
  static const _control = MethodChannel('mr_fit_vision/control');
  static const _poses = EventChannel('mr_fit_vision/poses');

  /// Emits a [PlatformException] and stops the camera if the camera or the model fails.
  late final Stream<VisionPose> poses = _poses.receiveBroadcastStream().map(
    (e) => VisionPose.fromEvent(e as Map<Object?, Object?>),
  );

  /// [exercise] is squat, deadlift, bench_press or push_up; it selects the framing guide.
  Future<void> start({required String exercise, int fps = 30, PoseBackend backend = PoseBackend.rtmpose}) =>
      _control.invokeMethod('start', {'exercise': exercise, 'fps': fps, 'backend': backend.name});

  Future<void> stop() => _control.invokeMethod('stop');

  /// Also restarts the framing check and unlocks exposure.
  Future<void> setExercise(String exercise) => _control.invokeMethod('setExercise', {'exercise': exercise});

  Future<void> setTargetFps(int fps) => _control.invokeMethod('setTargetFps', {'fps': fps});

  Future<void> setBackend(PoseBackend backend) => _control.invokeMethod('setBackend', {'backend': backend.name});
}
