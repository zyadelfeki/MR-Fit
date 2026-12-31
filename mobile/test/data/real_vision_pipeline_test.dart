// RealVisionPipeline against a fake plugin: what the session relies on, without a camera.
import 'dart:async';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:mr_fit/core/clock.dart';
import 'package:mr_fit/data/vision/real/real_vision_pipeline.dart';
import 'package:mr_fit/domain/vision/vision_models.dart';
import 'package:mr_fit/domain/workout/workout_models.dart';
import 'package:mr_fit_vision/mr_fit_vision.dart' as native;

class FakeVision implements native.MrFitVision {
  final log = <String>[];
  final controller = StreamController<native.VisionPose>.broadcast(sync: true);

  @override
  Stream<native.VisionPose> get poses => controller.stream;
  @override
  Future<void> start({required String exercise, int fps = 30, native.PoseBackend backend = native.PoseBackend.rtmpose}) async =>
      log.add('start $exercise $fps');
  @override
  Future<void> stop() async => log.add('stop');
  @override
  Future<void> setExercise(String exercise) async => log.add('exercise $exercise');
  @override
  Future<void> setTargetFps(int fps) async => log.add('fps $fps');
  @override
  Future<void> setBackend(native.PoseBackend backend) async {}
}

const ms = 1000000;

/// Android's clock runs 5 s ahead of the app's.
native.VisionPose pose({required int capturedAppNs, required int sentAppNs, native.FramingState framing = native.FramingState.framingOk}) =>
    native.VisionPose(
      keypoints: Float32List.fromList([for (var i = 0; i < 17; i++) ...[0.0, i / 16, 0.9]]),
      width: 480,
      height: 640,
      captureNs: capturedAppNs + 5000 * ms,
      sentNs: sentAppNs + 5000 * ms,
      framing: framing,
      cameraView: native.CameraView.side,
      personVisible: true,
      latencyMs: 15,
    );

void main() {
  late FakeVision vision;
  late FakeClock clock;
  late Exercise? exercise;
  late bool granted;
  late RealVisionPipeline p;

  setUp(() {
    vision = FakeVision();
    clock = FakeClock(1000 * ms);
    exercise = Exercise.squat;
    granted = true;
    p = RealVisionPipeline(
        clock: clock, exercise: () => exercise, vision: vision, requestPermission: () async => granted);
    addTearDown(p.stop);
  });

  Future<List<VisionFrameResult>> ask() =>
      p.analyze(CameraFrame(tMonoNs: clock.nowNs(), width: 0, height: 0)).toList();

  test('opens the camera on the first request and returns each frame once, on the app clock', () async {
    expect(await ask(), isEmpty);
    await pumpEventQueue();
    expect(vision.log, ['start squat 30']);

    vision.controller.add(pose(capturedAppNs: 970 * ms, sentAppNs: 1000 * ms));
    final r = (await ask()).single;
    expect(r.tMonoNs, 970 * ms);
    expect(r.framingScore, 1.0);
    expect(r.framingState, FramingState.framingOk);
    expect(r.keypoints.first.occluded, isFalse);
    expect(await ask(), isEmpty, reason: 'not the same frame twice');
  });

  test('keypoints are in square coordinates: 480x640 is centred, not stretched', () async {
    await ask();
    vision.controller.add(pose(capturedAppNs: 990 * ms, sentAppNs: 1000 * ms));
    final k = (await ask()).single.keypoints;
    expect(k, hasLength(Coco17.count));
    expect(k.first.x, closeTo(80 / 640, 1e-9));
    expect(k.last.y, closeTo(1, 1e-9));
  });

  test('stale frames are not returned', () async {
    await ask();
    vision.controller.add(pose(capturedAppNs: 990 * ms, sentAppNs: 1000 * ms));
    clock.advance(const Duration(milliseconds: 300));
    expect(await ask(), isEmpty);
  });

  test('step back and searching stay below the session threshold of 0.8', () async {
    await ask();
    for (final (sent, expected) in [
      (native.FramingState.stepBack, FramingState.stepBackLowerLimbsHidden),
      (native.FramingState.searching, FramingState.searching),
    ]) {
      vision.controller.add(pose(capturedAppNs: 990 * ms, sentAppNs: 1000 * ms, framing: sent));
      final r = (await ask()).single;
      expect(r.framingScore, lessThan(0.8));
      expect(r.framingState, expected);
    }
  });

  test('follows the exercise and the frame rate', () async {
    await ask();
    await pumpEventQueue();
    exercise = Exercise.pushUp;
    await ask();
    p.setTargetFps(10);
    expect(p.targetFps, 10);
    expect(vision.log, ['start squat 30', 'exercise push_up', 'fps 10']);
  });

  test('a refused permission is reported once, then the next session can retry', () async {
    granted = false;
    await ask();
    await pumpEventQueue();
    expect(ask, throwsA(isA<UnimplementedError>()));
    granted = true;
    await ask();
    await pumpEventQueue();
    expect(vision.log.last, 'start squat 30');
  });

  test('a camera failure closes the camera and is reported', () async {
    await ask();
    await pumpEventQueue();
    vision.controller.addError(Exception('in use'));
    expect(vision.log.last, 'stop');
    expect(ask, throwsA(isA<VisionUnavailable>()));
  });

  testWidgets('closes the camera when the session stops asking', (tester) async {
    p.analyze(CameraFrame(tMonoNs: clock.nowNs(), width: 0, height: 0));
    await tester.pump(const Duration(seconds: 2));
    expect(vision.log, isNot(contains('stop')));
    await tester.pump(const Duration(seconds: 2));
    expect(vision.log, contains('stop'));
  });
}
