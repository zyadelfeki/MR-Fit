# RTMPose-s export and quantisation

Produces the pose models for `mobile/vision/pose/`, plus the Python reference for the
preprocessing and SimCC decoding that the Kotlin code must match.

## Build

```bash
cd ai/vision_export
pip install -r requirements.txt
python export_rtmpose.py fp32               # official OpenMMLab export, pinned by SHA-256
python coco.py --split train --images 150   # calibration images
python export_rtmpose.py int8               # shipping model
python export_rtmpose.py fp16               # alternative: all weights FP16
python export_rtmpose.py fallback           # MediaPipe BlazePose Lite
python -m pytest tests

python coco.py --split val --images 500     # evaluation images
python evaluate.py artifacts/rtmpose_s_256x192_int8_fp16.onnx
```

To see the model work, draw the 17 points on a photo of one person (needs only the `int8` model):

```bash
python demo.py my_photo.jpg
```

Models go to `artifacts/` and images to `data/`; both are git-ignored. COCO annotations take
about 500 MB, so set `MRFIT_VISION_DATA` to a folder outside OneDrive or similar.

## Model contract

| | Name | Shape | Notes |
| :-- | :-- | :-- | :-- |
| Input | `input` | `[1, 3, 256, 192]` | RGB, NCHW, ImageNet mean/std on the 0-255 scale |
| Output | `simcc_x` | `[1, 17, 384]` | raw scores, 2 bins per input pixel |
| Output | `simcc_y` | `[1, 17, 512]` | raw scores, 2 bins per input pixel |

The input is 256 high by 192 wide, not 256x256: OpenMMLab's RTMPose-s body weights were
trained at that size.

## Measured results

COCO val2017, 500 images, 1,347 people, ground-truth boxes, ONNX Runtime CPU on a PC.
Jitter is how far keypoints move, in model-input pixels, when noise with a standard deviation
of 2 grey levels is added to the same crop (50 people).

| Model | Size | AP | Median jitter |
| :-- | --: | --: | --: |
| FP32 | 21.89 MB | 0.712 | not measured |
| FP16 | 10.96 MB | not run on the full set; 0.710 on the first 700 people, as FP32 | 0.45 px |
| **INT8 / FP16 mixed** | **9.19 MB** | **0.704** | **0.69 px** |
| INT8, whole backbone | 6.75 MB | 0.002 | unusable |

Phone latency has not been measured.

**Why only five layers are INT8.** Several depthwise layers scale near-zero channels by weights
above 100. One 8-bit scale per activation tensor rounds those channels to zero, so quantising
the whole backbone destroys the model; `Conv_51` alone moves keypoints by 61 px. Each layer was
quantised on its own to rank its error, and `INT8_CONVS` holds the large layers that save the
most bytes for the least error. Repeat that sweep if the weights are ever retrained.

**Size budget (15 MB).** Mixed RTMPose plus BlazePose Lite is 14.97 MB. BlazePose Full (9.40 MB)
or Heavy (30.66 MB) does not fit beside RTMPose and would have to be downloaded on demand.

## Confidence thresholds

A keypoint's score is the lower of its two axis peaks. It is a raw activation, not a probability.
For the mixed model on the 1,347 people:

| COCO label | Below 0.35 | Above 0.65 |
| :-- | --: | --: |
| Visible | 5.8% | 59.7% |
| Occluded, position labelled | 28.3% | 15.7% |

So `confidence < 0.35` misses about 70% of occluded joints, and requiring every landmark to pass
`> 0.65` rejects many good frames. Tune both on our own gym footage before relying on them.
