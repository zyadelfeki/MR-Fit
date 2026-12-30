// REAL SLOT — Android bridge for the native pipeline in mobile/vision/.
// The bridge owns the camera and returns the newest capture, so the Flutter
// session never moves camera pixels through the UI isolate.
//
// The Android side performs all five steps. This class only translates the
// channel payload into the domain contract used by the session controller.

import '../../../domain/vision/vision_models.dart';
import '../../../domain/vision/vision_pipeline.dart';

import 'package:flutter/services.dart';

class RealVisionPipeline implements VisionPipeline {
  RealVisionPipeline({MethodChannel? channel})
    : _channel = channel ?? const MethodChannel('mrfit/vision') {
    // Camera permission is requested by the Android bridge only when the real
    // source is selected. Mock mode never touches the channel.
    _invokeSafely('start');
  }

  final MethodChannel _channel;
  int _fps = 30;

  @override
  VisionCapabilities get capabilities => const VisionCapabilities(
    pipelineName: 'AndroidVisionPipeline',
    keypointSet: 'coco17',
    maxFps: 30,
  );

  @override
  Stream<VisionFrameResult> analyze(CameraFrame f) async* {
    Object? raw;
    try {
      raw = await _channel.invokeMethod<Object?>('latest', {
        'requestedNs': f.tMonoNs,
      });
    } on MissingPluginException {
      yield VisionFrameResult(
        tMonoNs: f.tMonoNs,
        keypoints: const <Keypoint>[],
        personInFrame: false,
        framingScore: 0,
        framingState: FramingState.searching,
      );
      return;
    } on PlatformException {
      yield VisionFrameResult(
        tMonoNs: f.tMonoNs,
        keypoints: const <Keypoint>[],
        personInFrame: false,
        framingScore: 0,
        framingState: FramingState.searching,
      );
      return;
    }
    if (raw is! Map) return;
    final map = Map<Object?, Object?>.from(raw);
    final points =
        (map['keypoints'] as List<Object?>?)
            ?.map((p) => Map<Object?, Object?>.from(p as Map))
            .map(
              (p) => Keypoint(
                (p['x'] as num).toDouble(),
                (p['y'] as num).toDouble(),
                (p['confidence'] as num).toDouble(),
                occluded: p['occluded'] == true,
              ),
            )
            .toList(growable: false) ??
        const <Keypoint>[];
    final state = switch (map['framingState']) {
      'FRAMING_OK' => FramingState.framingOk,
      'STEP_BACK_LOWER_LIMBS_HIDDEN' => FramingState.stepBackLowerLimbsHidden,
      'SEARCHING' => FramingState.searching,
      _ => null,
    };
    yield VisionFrameResult(
      tMonoNs: (map['tMonoNs'] as num?)?.toInt() ?? f.tMonoNs,
      keypoints: points,
      personInFrame: map['personInFrame'] == true,
      framingScore: (map['framingScore'] as num?)?.toDouble(),
      framingState: state,
    );
  }

  @override
  void setTargetFps(int fps) {
    _fps = fps.clamp(1, 60);
    _invokeSafely('setTargetFps', {'fps': _fps});
  }

  @override
  int get targetFps => _fps;

  Future<void> dispose() async {
    try {
      await _channel.invokeMethod<void>('stop');
    } on MissingPluginException {
      // Unit tests and non-Android targets have no native camera channel.
    } on PlatformException {
      // Camera teardown is best effort during provider disposal.
    } on Object {
      // ServicesBinding is absent in pure Dart tests.
    }
  }

  void _invokeSafely(String method, [Map<String, Object?>? arguments]) {
    try {
      _channel.invokeMethod<void>(method, arguments).catchError((_) {});
    } on MissingPluginException {
      // The real binding is only available on Android.
    } on PlatformException {
      // Keep the domain pipeline usable when the camera is unavailable.
    } on Object {
      // ServicesBinding is absent in pure Dart tests.
    }
  }
}
