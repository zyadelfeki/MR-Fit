import numpy as np
import pytest

import export_rtmpose
import preprocess
import simcc


def gaussian(center: float, bins: int, sigma: float = 5.0) -> np.ndarray:
    """Log-softmax-shaped activation whose softmax(10x) is a Gaussian at `center`."""
    t = np.arange(bins)
    return (1.0 - (t - center) ** 2 / (2 * sigma**2) / simcc.SOFTMAX_BETA).astype(np.float32)


def test_expectation_recovers_sub_bin_position():
    x, y = 201.3, 77.8
    kx, ky = gaussian(x, 384)[None], gaussian(y, 512)[None]
    peak = simcc.decode(kx, ky, expectation=False)[0]
    fine = simcc.decode(kx, ky)[0]
    assert peak[:2] == pytest.approx([100.5, 39.0])
    assert fine[:2] == pytest.approx([x / 2, y / 2], abs=0.02)


def test_expectation_ignores_distant_second_mode():
    kx = np.maximum(gaussian(100, 384), gaussian(300, 384) - 0.01)[None]
    assert simcc.decode(kx, gaussian(50, 512)[None])[0, 0] == pytest.approx(50.0, abs=0.01)


def test_borders_stay_in_range():
    out = simcc.decode(gaussian(0, 384)[None], gaussian(511, 512)[None])[0]
    assert out[:2] == pytest.approx([0.0, 255.5])


def test_score_is_weaker_axis_and_clamped():
    kx, ky = np.zeros((2, 384), np.float32), np.zeros((2, 512), np.float32)
    kx[0, 5], ky[0, 9] = 0.9, 0.4
    kx[1, 5], ky[1, 9] = 1.3, 1.2
    assert simcc.decode(kx, ky)[:, 2] == pytest.approx([0.4, 1.0])


@pytest.mark.parametrize("box", [(100, 50, 40, 200), (100, 50, 300, 90)])
def test_roi_keeps_aspect_centre_and_covers_box(box):
    cx, cy, w, h = preprocess.fit_roi(*box)
    assert w / h == pytest.approx(192 / 256)
    assert (cx, cy) == (box[0] + box[2] / 2, box[1] + box[3] / 2)
    assert w >= box[2] * 1.25 - 1e-6 and h >= box[3] * 1.25 - 1e-6


def test_crop_and_to_image_are_inverse():
    image = np.zeros((480, 640, 3), np.uint8)
    image[238:243, 318:323] = 255
    roi = preprocess.fit_roi(260, 140, 120, 220)
    patch = preprocess.crop(image, roi)[0, 0]
    bright = np.argwhere(patch > patch.max() - 0.01)
    v, u = bright.mean(0)
    assert preprocess.to_image(np.array([u, v, 1.0]), roi)[:2] == pytest.approx([320, 240], abs=1.0)


@pytest.mark.parametrize("path", [export_rtmpose.FP32, export_rtmpose.FP16, export_rtmpose.INT8], ids=["fp32", "fp16", "int8"])
def test_exported_model_contract(path):
    if not path.exists():
        pytest.skip(f"{path.name} has not been exported")
    import onnxruntime as ort

    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    assert [(i.name, i.shape) for i in session.get_inputs()] == [("input", [1, 3, 256, 192])]
    assert {o.name: o.shape for o in session.get_outputs()} == {
        "simcc_x": [1, 17, 384],
        "simcc_y": [1, 17, 512],
    }


def test_bundled_models_fit_the_size_budget():
    bundled = [export_rtmpose.INT8, export_rtmpose.FALLBACK]
    if not all(p.exists() for p in bundled):
        pytest.skip("models have not been exported")
    assert sum(p.stat().st_size for p in bundled) < 15_000_000
