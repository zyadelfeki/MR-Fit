import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mr_fit_vision/mr_fit_vision.dart';

Map<Object?, Object?> event(Float32List keypoints) => {
  'keypoints': keypoints,
  'width': 480,
  'height': 640,
  'captureNs': 1000,
  'sentNs': 2000,
  'framing': 'STEP_BACK_LOWER_LIMBS_HIDDEN',
  'cameraView': 'SIDE',
  'personVisible': true,
  'latencyMs': 12.5,
};

void main() {
  test('decodes a native event', () {
    final p = VisionPose.fromEvent(event(Float32List(51)..[2] = 0.75));
    expect(p.framing, FramingState.stepBack);
    expect(p.cameraView, CameraView.side);
    expect(p.confidence(0), 0.75);
    expect(p.latencyMs, 12.5);
  });

  test('square positions keep a right angle right', () {
    // Points at (240, 320), (340, 420) and (140, 420) px: 90 degrees at the first.
    final k = Float32List(51)
      ..setAll(0, [240 / 480, 320 / 640, 1])
      ..setAll(3, [340 / 480, 420 / 640, 1])
      ..setAll(6, [140 / 480, 420 / 640, 1]);
    final p = VisionPose.fromEvent(event(k));
    final (ax, ay) = p.squarePosition(0);
    final (bx, by) = p.squarePosition(1);
    final (cx, cy) = p.squarePosition(2);
    final angle = (math.atan2(by - ay, bx - ax) - math.atan2(cy - ay, cx - ax)).abs() * 180 / math.pi;
    expect(angle, closeTo(90, 0.01));
    expect((ax, ay), (0.5, 0.5));
  });

  test('positions outside the frame are clamped', () {
    final p = VisionPose.fromEvent(event(Float32List(51)..setAll(0, [-0.5, 1.4, 0.1])));
    expect(p.squarePosition(0), (0.0, 1.0));
  });

  test('clock aligner uses the fastest message and follows a jump', () {
    final c = ClockAligner();
    c.observe(sentNs: 1000, receivedAppNs: 1000 + 500 + 9);
    c.observe(sentNs: 2000, receivedAppNs: 2000 + 500 + 1);
    c.observe(sentNs: 3000, receivedAppNs: 3000 + 500 + 7);
    expect(c.toAppNs(10000), 10501);
    c.observe(sentNs: 4000, receivedAppNs: 4000 + 5000000000);
    expect(c.toAppNs(0), 5000000000);
  });

  test('commands use the names the native side expects', () async {
    TestWidgetsFlutterBinding.ensureInitialized();
    final calls = <MethodCall>[];
    const channel = MethodChannel('mr_fit_vision/control');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c);
      return null;
    });
    final v = MrFitVision();
    await v.start(exercise: 'push_up', fps: 10);
    await v.setBackend(PoseBackend.blazepose);
    expect(calls.map((c) => c.method), ['start', 'setBackend']);
    expect(calls.first.arguments, {'exercise': 'push_up', 'fps': 10, 'backend': 'rtmpose'});
    expect(calls.last.arguments, {'backend': 'blazepose'});
  });
}
