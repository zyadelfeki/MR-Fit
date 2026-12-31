/// REAL. Pose pipeline on the phone's back camera: RTMPose-s through the `mr_fit_vision`
/// plugin (mobile/vision/). The plugin owns the camera; pixels never reach Dart.
///
/// The session asks for results on a timer ([analyze]); each call answers with the newest
/// frame it has not returned yet, or with nothing. The interface has no "stop", so the
/// camera closes by itself once the session has stopped asking.
library;

import 'dart:async';

import 'package:mr_fit_vision/mr_fit_vision.dart' as native;
import 'package:permission_handler/permission_handler.dart';

import '../../../core/clock.dart';
import '../../../domain/vision/vision_models.dart';
import '../../../domain/vision/vision_pipeline.dart';
import '../../../domain/workout/workout_models.dart';

/// Thrown by [RealVisionPipeline.analyze]. The session shows the message of an
/// [UnimplementedError] and stops asking, which is what a missing camera needs too.
class VisionUnavailable extends UnimplementedError {
  VisionUnavailable(String super.message);
}

Future<bool> _askForCamera() async => (await Permission.camera.request()).isGranted;

class RealVisionPipeline implements VisionPipeline {
  RealVisionPipeline({
    required this.clock,
    required this.exercise,
    native.MrFitVision? vision,
    this.requestPermission = _askForCamera,
    this.idleTimeout = const Duration(seconds: 3),
  }) : _vision = vision ?? native.MrFitVision();

  final MonotonicClock clock;

  /// Current exercise; it selects the framing guide. Read on every [analyze].
  final Exercise? Function() exercise;
  final Future<bool> Function() requestPermission;
  final Duration idleTimeout;

  /// As in the native occlusion mask.
  static const _occludedBelow = 0.35;
  static const _maxAgeNs = 200 * 1000000;

  final native.MrFitVision _vision;
  final _aligner = native.ClockAligner();
  StreamSubscription<native.VisionPose>? _poses;
  Timer? _idle;
  Exercise? _runningExercise;
  VisionFrameResult? _newest;
  String? _failure;
  int _fps = 30;

  @override
  VisionCapabilities get capabilities => const VisionCapabilities(pipelineName: 'RTMPose-s');

  @override
  void setTargetFps(int fps) {
    _fps = fps.clamp(1, 30);
    if (_poses != null) unawaited(_vision.setTargetFps(_fps));
  }

  @override
  int get targetFps => _fps;

  @override
  Stream<VisionFrameResult> analyze(CameraFrame f) {
    if (_failure case final message?) {
      _failure = null; // the next session tries again
      throw VisionUnavailable(message);
    }
    _idle?.cancel();
    _idle = Timer(idleTimeout, stop);

    final wanted = exercise() ?? Exercise.squat;
    if (_poses == null) {
      _start(wanted);
    } else if (wanted != _runningExercise) {
      _runningExercise = wanted;
      _newest = null;
      unawaited(_vision.setExercise(wanted.wire));
    }

    final r = _newest;
    _newest = null;
    if (r == null || f.tMonoNs - r.tMonoNs > _maxAgeNs) return const Stream.empty();
    return Stream.value(r);
  }

  void stop() {
    _idle?.cancel();
    final poses = _poses;
    if (poses == null) return;
    _poses = null;
    _newest = null;
    unawaited(poses.cancel());
    unawaited(_vision.stop());
  }

  void _start(Exercise wanted) {
    _runningExercise = wanted;
    final poses = _poses = _vision.poses.listen(_onPose, onError: (Object e) => _fail('Camera: $e'));
    unawaited(() async {
      try {
        final granted = await requestPermission();
        if (_poses != poses) return; // stopped while the dialog was open
        if (!granted) return _fail('Allow camera access to track your movement');
        await _vision.start(exercise: _runningExercise!.wire, fps: _fps);
      } on Exception catch (e) {
        _fail('Camera: $e');
      }
    }());
  }

  void _fail(String message) {
    if (_poses == null) return;
    stop();
    _failure = message;
  }

  void _onPose(native.VisionPose p) {
    final now = clock.nowNs();
    _aligner.observe(sentNs: p.sentNs, receivedAppNs: now);
    final captured = _aligner.toAppNs(p.captureNs);
    _newest = VisionFrameResult(
      tMonoNs: captured < now ? captured : now,
      keypoints: [
        // Square coordinates: the engine computes angles from x and y directly.
        for (var i = 0; i < Coco17.count; i++)
          if (p.squarePosition(i) case (final x, final y)) Keypoint(x, y, p.confidence(i), occluded: p.confidence(i) < _occludedBelow),
      ],
      personInFrame: p.personVisible,
      framingScore: switch (p.framing) {
        native.FramingState.framingOk => 1.0,
        native.FramingState.stepBack => 0.5,
        native.FramingState.searching => 0.0,
      },
      framingState: switch (p.framing) {
        native.FramingState.framingOk => FramingState.framingOk,
        native.FramingState.stepBack => FramingState.stepBackLowerLimbsHidden,
        native.FramingState.searching => FramingState.searching,
      },
    );
  }
}
