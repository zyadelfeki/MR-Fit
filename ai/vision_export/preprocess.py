"""Top-down crop and normalisation: reference for mobile/vision/pose/RoiPreprocessor.kt."""

from __future__ import annotations

import cv2
import numpy as np

INPUT_W, INPUT_H = 192, 256
BOX_PADDING = 1.25
MEAN = np.array([123.675, 116.28, 103.53], dtype=np.float32)
STD = np.array([58.395, 57.12, 57.375], dtype=np.float32)


def fit_roi(x: float, y: float, w: float, h: float, padding: float = BOX_PADDING):
    """Pad a person box and grow it to the 3:4 input aspect. Returns (cx, cy, roi_w, roi_h)."""
    cx, cy = x + w / 2, y + h / 2
    aspect = INPUT_W / INPUT_H
    w, h = w * padding, h * padding
    if w > h * aspect:
        h = w / aspect
    else:
        w = h * aspect
    return cx, cy, w, h


def crop(image_rgb: np.ndarray, roi) -> np.ndarray:
    """Bilinear-resample an ROI into a normalised [1, 3, 256, 192] float32 tensor.

    Input pixel u samples source position left + u * roi_w / INPUT_W. Samples outside
    the image are black, as in the MMPose training pipeline.
    """
    cx, cy, w, h = roi
    sx, sy = w / INPUT_W, h / INPUT_H
    inverse = np.array([[sx, 0, cx - w / 2], [0, sy, cy - h / 2]], dtype=np.float64)
    patch = cv2.warpAffine(
        image_rgb, inverse, (INPUT_W, INPUT_H), flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP
    )
    chw = ((patch.astype(np.float32) - MEAN) / STD).transpose(2, 0, 1)
    return np.ascontiguousarray(chw[None])


def to_image(keypoints: np.ndarray, roi) -> np.ndarray:
    """Map decoded (x, y, score) from model-input pixels back to source-image pixels."""
    cx, cy, w, h = roi
    out = np.array(keypoints, dtype=np.float32, copy=True)
    out[..., 0] = out[..., 0] * (w / INPUT_W) + cx - w / 2
    out[..., 1] = out[..., 1] * (h / INPUT_H) + cy - h / 2
    return out
