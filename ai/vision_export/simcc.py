"""SimCC decoding: reference implementation for mobile/vision/pose/SimccDecoder.kt.

RTMPose emits two 1D score vectors per keypoint, one over W*k horizontal bins and one
over H*k vertical bins (k = 2, so each bin is half an input pixel). The values are raw
activations, not normalised probabilities. The training loss applies softmax(beta * x)
with beta = 10, so the same temperature is used for the expectation decode.
"""

from __future__ import annotations

import numpy as np

SPLIT_RATIO = 2.0
SOFTMAX_BETA = 10.0
# Half-width in bins of the expectation window: 3 sigma of the training targets. A narrower
# window truncates the peak and biases the result towards the argmax bin.
EXPECTATION_RADIUS = 15


def _refine(simcc: np.ndarray, peak: np.ndarray, radius: int) -> np.ndarray:
    """Softmax expectation over a window around the peak.

    The window shrinks symmetrically at the borders, which keeps the estimate unbiased,
    and stays local so a second mode (left/right confusion) cannot drag the result.
    """
    bins = simcc.shape[-1]
    half = np.minimum(np.minimum(peak, bins - 1 - peak), radius)
    offsets = np.arange(-radius, radius + 1)
    index = np.clip(peak[..., None] + offsets, 0, bins - 1)
    window = np.take_along_axis(simcc, index, axis=-1)
    top = np.take_along_axis(simcc, peak[..., None], axis=-1)
    weight = np.exp(SOFTMAX_BETA * (window - top))
    weight = np.where(np.abs(offsets) <= half[..., None], weight, 0.0)
    return peak + (weight * offsets).sum(-1) / weight.sum(-1)


def decode(
    simcc_x: np.ndarray,
    simcc_y: np.ndarray,
    split_ratio: float = SPLIT_RATIO,
    expectation: bool = True,
    radius: int = EXPECTATION_RADIUS,
) -> np.ndarray:
    """Decode [..., K, W*k] and [..., K, H*k] into [..., K, 3] = (x, y, score).

    x and y are in model-input pixels. score is min(max(P_x), max(P_y)) clamped to
    [0, 1]: a keypoint is only as certain as its less certain axis.
    """
    simcc_x = np.asarray(simcc_x, dtype=np.float32)
    simcc_y = np.asarray(simcc_y, dtype=np.float32)
    peak_x, peak_y = simcc_x.argmax(-1), simcc_y.argmax(-1)
    score = np.minimum(simcc_x.max(-1), simcc_y.max(-1))
    x, y = peak_x.astype(np.float32), peak_y.astype(np.float32)
    if expectation:
        x, y = _refine(simcc_x, peak_x, radius), _refine(simcc_y, peak_y, radius)
    return np.stack([x / split_ratio, y / split_ratio, np.clip(score, 0.0, 1.0)], axis=-1)
