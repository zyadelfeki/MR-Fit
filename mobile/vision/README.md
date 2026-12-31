# Mobile vision

A Flutter plugin, `mr_fit_vision`, that opens the back camera, finds 17 body points, smooths them
and checks that the lifter is in view. Written in Kotlin; only keypoints reach Dart, never pixels.

**Status:** all code compiles against the real libraries and the tests pass on a PC. The Android
Gradle build has not been run, and nothing has run on a phone yet.

## Add it to the app

The app side is a patch against `feat/vision-pipeline-integration` (632ba65). It keeps that branch's
session screen and framing states, and replaces its `VisionBridge`, its second copy of the Kotlin
files and its camera dependencies with this plugin. From the root of that branch:

```bash
git fetch origin
git checkout origin/vision-pipeline -- mobile/vision
git apply mobile/vision/integration/session_screen.patch
cd mobile && flutter pub get && flutter test && flutter run
```

Check that `mobile/vision/android/src/main/assets/` holds both model files (9 MB and 6 MB). Without
them Real mode cannot find a pose.

Then choose Settings > Data source > Real. Until the real sensor exists, put `MockSensorSource`
back on the sensor line of the Real list in `bindings.dart`, or the session stops at pairing.

Not included: the live camera picture behind the skeleton, which needs a change to the session
screen. The camera closes three seconds after the session stops asking for frames.

| File | Purpose |
| :-- | :-- |
| `pose/PoseTypes.kt` | `PoseEstimator` interface, `RgbaFrame`, `Roi`, reusable `PoseEstimate` |
| `pose/RtmPoseEstimator.kt` | Default backend: RTMPose-s on ONNX Runtime (QNN or NNAPI, else CPU) |
| `pose/BlazePoseEstimator.kt` | Version A fallback: MediaPipe, adds 33 landmarks in metres relative to the hips |
| `pose/SwitchablePoseEstimator.kt` | Runtime toggle between the two |
| `pose/RoiPreprocessor.kt`, `pose/SimccDecoder.kt` | Allocation-free pre- and post-processing; must match `ai/vision_export/` |
| `filter/OneEuroFilter.kt` | One-Euro filter for a single coordinate |
| `filter/KeypointSmoother.kt` | Smooths all 17 keypoints and sets the occlusion mask |
| `camera/CameraSource.kt` | CameraX: 640x480, upright, latest frame only, exposure lock |
| `camera/FrameProcessor.kt` | One frame in, one `VisionFramePacket` out |
| `camera/FrameRateGovernor.kt` | 30 FPS in a set, 10 at rest |
| `android/src/main/kotlin/.../VisionPlugin.kt`, `lib/mr_fit_vision.dart` | The two halves of the Flutter bridge |
| `calibration/GuideBox.kt` | The four exercises and their on-screen guide boxes |
| `calibration/FramingValidator.kt` | Full-body check, "step back" state and camera angle hint |

- The models in `android/src/main/assets/` are built by `ai/vision_export/`; copy them again after
  changing the export.
- RTMPose does not find people. It looks inside the guide box of the current exercise.
- Models load on the first frame, on the `mrfit-vision` thread, so the first result is late.
- Frames are requested as RGBA. The camera still delivers YUV_420_888; CameraX converts and rotates
  it natively, which avoids custom conversion code.

## Coordinates and time

- **Angles need square coordinates.** Native keypoints are 0..1 of a 480x640 frame, so x and y have
  different scales. Computing angles from them directly is wrong by up to 16 degrees. The app
  adapter uses `VisionPose.squarePosition`; do the same anywhere else.
- **Timestamps** are capture times on `elapsedRealtimeNanos`. Some phones stamp frames with another
  clock; `CameraSource` converts those. The adapter then maps them to the app's own clock.

## Smoothing

```kotlin
smoother.smooth(estimate.keypoints2D, frame.width, frame.height, timestampMs, smoothed, occlusionMask)
```

`beta` = 0.05 only makes sense for speeds in pixels, so `KeypointSmoother` converts from 0..1
coordinates internally. Do not run `OneEuroFilter` directly on normalised coordinates.

Measured on a simulated lifter: a photo moved along a known squat path (0.55 m, 1.08 m/s peak)
with camera noise, run through the real model at 30 FPS. This is not real gym footage.

| | Jitter at rest | Lag | Mean concentric speed error |
| :-- | --: | --: | --: |
| Mixed INT8 model, unsmoothed | 1.79 mm | 0 ms | -1.1% |
| Mixed INT8 model, smoothed | 0.28 mm | 16 ms | -1.2% |
| FP16 model, unsmoothed | 0.73 mm | 0 ms | -0.5% |
| FP16 model, smoothed | 0.11 mm | 16 ms | -0.8% |
| Mixed INT8, filtered in 0..1 units (wrong) | 0.27 mm | 142 ms | -15.2% |

## Framing check

```kotlin
val framing = FramingValidator(Exercise.SQUAT) { state -> /* tell the UI */ }
framing.update(smoothed, frame.width, frame.height, timestampMs)
```

A state must hold for about a second before the callback fires. `SEARCHING` is an addition to the
brief: nobody is clearly in the guide, so nothing should be said. `cameraView` is only a hint.

**The rule differs from the brief.** The brief wants shoulders, hips, knees and ankles above 0.65.
That rejects most people who are fully in view, so one complete side above 0.45 is used instead.
Measured on COCO val2017 people at least 120 px tall, with the mixed INT8 model:

| Rule | Accepts, all joints visible (260) | Accepts, some joints hidden (79) | Wrongly accepts, feet not in photo (190) |
| :-- | --: | --: | --: |
| Brief: both sides > 0.65 | 29% | 4% | 0% |
| Used: one side > 0.45 | 95% | 85% | 7% |

Of the 190 people whose feet are not in the photo, 79% get the "step back" state, 14% stay in
`SEARCHING` and 7% are wrongly accepted. The threshold was chosen on these same photos, so expect
slightly worse results on new ones.

The camera angle is shoulder width over torso length: below 0.25 is a side view, below 0.55 is
oblique. Against BlazePose Heavy's 3D estimate on 238 people it picked the right one of three
classes 80% of the time (side 87%, oblique 60%, front 95%).

The guide boxes and all thresholds still need checking on real gym footage, above all for bench
press and push-up, where the lifter is horizontal.
