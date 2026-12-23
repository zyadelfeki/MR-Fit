"""Draw the 17 body points on a photo of one person.

    python demo.py my_photo.jpg
    python demo.py my_photo.jpg --box 120 40 300 600   # left top width height, if several people

Everything runs on this computer; the photo is not uploaded. The result is saved in artifacts/.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

import preprocess
import simcc
from export_rtmpose import ARTIFACTS, INT8

NAMES = (
    "nose", "left eye", "right eye", "left ear", "right ear", "left shoulder", "right shoulder",
    "left elbow", "right elbow", "left wrist", "right wrist", "left hip", "right hip",
    "left knee", "right knee", "left ankle", "right ankle",
)  # fmt: skip
BONES = (
    (0, 1), (0, 2), (1, 3), (2, 4), (5, 6), (5, 7), (7, 9), (6, 8), (8, 10),
    (5, 11), (6, 12), (11, 12), (11, 13), (13, 15), (12, 14), (14, 16),
)  # fmt: skip
MIN_CONFIDENCE = 0.35
GREEN, ORANGE, WHITE = (80, 220, 80), (0, 140, 255), (255, 255, 255)


def find_points(session: ort.InferenceSession, image_bgr: np.ndarray, box=None) -> np.ndarray:
    """Return [17, 3] = (x, y, confidence) in photo pixels."""

    def locate(person_box):
        roi = preprocess.fit_roi(*person_box)
        x, y = session.run(["simcc_x", "simcc_y"], {"input": preprocess.crop(image_rgb, roi)})
        return preprocess.to_image(simcc.decode(x[0], y[0]), roi)

    image_rgb = cv2.cvtColor(image_bgr, cv2.COLOR_BGR2RGB)
    if box is not None:
        return locate(box)
    # RTMPose expects a crop around the person. Look at the whole photo first, then zoom in.
    height, width = image_bgr.shape[:2]
    rough = locate((0, 0, width, height))
    sure = rough[rough[:, 2] >= MIN_CONFIDENCE, :2]
    if len(sure) < 6:
        return rough
    low, high = sure.min(0), sure.max(0)
    return locate((*low, *(high - low)))


def draw(image: np.ndarray, points: np.ndarray) -> np.ndarray:
    out = image.copy()
    size = max(2, round(max(image.shape[:2]) / 250))
    pixels = [(round(float(x)), round(float(y))) for x, y, _ in points]
    sure = points[:, 2] >= MIN_CONFIDENCE
    for a, b in BONES:
        if sure[a] and sure[b]:
            cv2.line(out, pixels[a], pixels[b], WHITE, size, cv2.LINE_AA)
    for pixel, ok in zip(pixels, sure):
        cv2.circle(out, pixel, size * 2, GREEN if ok else ORANGE, -1, cv2.LINE_AA)
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("photo", type=Path)
    parser.add_argument("--box", type=float, nargs=4, metavar=("LEFT", "TOP", "WIDTH", "HEIGHT"))
    parser.add_argument("--model", type=Path, default=INT8)
    args = parser.parse_args()
    if not args.model.exists():
        parser.error(f"{args.model} is missing; build it first (see README.md)")
    # imdecode rather than imread, which cannot open non-English file names on Windows.
    image = cv2.imdecode(np.fromfile(args.photo, np.uint8), cv2.IMREAD_COLOR) if args.photo.exists() else None
    if image is None:
        parser.error(f"cannot open {args.photo} as a photo")

    points = find_points(ort.InferenceSession(str(args.model), providers=["CPUExecutionProvider"]), image, args.box)
    for name, (x, y, confidence) in zip(NAMES, points):
        print(f"{name:15} x={x:6.0f}  y={y:6.0f}  confidence={confidence:.2f}{'' if confidence >= MIN_CONFIDENCE else '  (unsure)'}")
    ARTIFACTS.mkdir(exist_ok=True)
    target = ARTIFACTS / f"{args.photo.stem}_points.png"
    cv2.imencode(".png", draw(image, points))[1].tofile(target)
    print(f"\nSaved {target}")


if __name__ == "__main__":
    main()
