"""Build the RTMPose-s models that ship in the Android app.

    python export_rtmpose.py fp32               # download the official export, freeze shapes
    python coco.py --split train --images 150   # calibration images
    python export_rtmpose.py int8               # shipping model: mixed INT8 / FP16
    python export_rtmpose.py fp16               # reference: all weights FP16
    python export_rtmpose.py fallback           # MediaPipe BlazePose Lite

The source is OpenMMLab's own ONNX export of rtmpose-s body7 256x192, pinned by SHA-256,
so no MMPose/MMCV installation is needed.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import urllib.request
import zipfile
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

from preprocess import INPUT_H, INPUT_W

ARTIFACTS = Path(__file__).parent / "artifacts"
FP32 = ARTIFACTS / "rtmpose_s_256x192_fp32.onnx"
FP16 = ARTIFACTS / "rtmpose_s_256x192_fp16.onnx"
INT8 = ARTIFACTS / "rtmpose_s_256x192_int8_fp16.onnx"

SOURCE_URL = (
    "https://download.openmmlab.com/mmpose/v1/projects/rtmposev1/onnx_sdk/"
    "rtmpose-s_simcc-body7_pt-body7_420e-256x192-acd4a1ef_20230504.zip"
)
SOURCE_SHA256 = "7673922e531014906ca4f0f239b7e233b740146a10b632deaa2a28d45470d802"
FALLBACK = ARTIFACTS / "pose_landmarker_lite.task"
FALLBACK_URL = (
    "https://storage.googleapis.com/mediapipe-models/pose_landmarker/"
    "pose_landmarker_lite/float16/1/pose_landmarker_lite.task"
)
FALLBACK_SHA256 = "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a"

OPSET = 17
KEYPOINTS = 17
# The only convolutions that tolerate 8-bit activations and are big enough to be worth it.
# Quantising the whole backbone collapses COCO AP to about 0: some depthwise layers scale
# near-zero channels by weights above 100, which one 8-bit scale per tensor cannot represent
# (Conv_51 alone moves keypoints by 61 px). See README.md before changing this list.
INT8_CONVS = ("Conv_73", "Conv_113", "Conv_120", "Conv_129", "Conv_140")


def _download(url: str, sha256: str) -> bytes:
    with urllib.request.urlopen(url, timeout=120) as response:
        data = response.read()
    digest = hashlib.sha256(data).hexdigest()
    if digest != sha256:
        raise RuntimeError(f"checksum mismatch for {url}: {digest}")
    return data


def build_fp32() -> Path:
    ARTIFACTS.mkdir(exist_ok=True)
    archive = _download(SOURCE_URL, SOURCE_SHA256)
    with zipfile.ZipFile(io.BytesIO(archive)) as z:
        name = next(n for n in z.namelist() if n.endswith("end2end.onnx"))
        model = onnx.load_from_string(z.read(name))

    # NNAPI and QNN need fully static shapes.
    model.graph.input[0].type.tensor_type.shape.dim[0].dim_value = 1
    for output, bins in zip(model.graph.output, (INPUT_W * 2, INPUT_H * 2)):
        for dim, value in zip(output.type.tensor_type.shape.dim, (1, KEYPOINTS, bins)):
            dim.dim_value = value
    # Per-channel QuantizeLinear needs opset 13 or later.
    model = onnx.version_converter.convert_version(model, OPSET)
    raw = ARTIFACTS / "_raw.onnx"
    onnx.save(model, raw)
    _fold_constants(raw, FP32)
    raw.unlink()
    onnx.checker.check_model(onnx.load(FP32), full_check=True)
    return FP32


def _fold_constants(source: Path, target: Path) -> None:
    """Resolve the Shape/Slice/Reshape subgraph now that the batch size is fixed."""
    import onnxruntime as ort

    options = ort.SessionOptions()
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    options.optimized_model_filepath = str(target)
    options.log_severity_level = 3
    ort.InferenceSession(str(source), options, providers=["CPUExecutionProvider"])


def _store_as_fp16(model: onnx.ModelProto, nodes: set[str]) -> None:
    """Store the float weights of these nodes as FP16 followed by a Cast to FP32.

    ONNX Runtime folds the Cast at load, so every execution provider sees a plain FP32
    graph. NNAPI then runs it in FP16 because the app sets NNAPI_FLAG_USE_FP16.
    """
    used = {i for n in model.graph.node if n.name in nodes for i in n.input}
    casts = []
    for tensor in model.graph.initializer:
        if tensor.name not in used or tensor.data_type != TensorProto.FLOAT:
            continue
        values = numpy_helper.to_array(tensor)
        if values.size < 256:
            continue
        name = tensor.name
        tensor.CopyFrom(numpy_helper.from_array(values.astype(np.float16), name + "_fp16"))
        casts.append(helper.make_node("Cast", [name + "_fp16"], [name], name=name + "_cast", to=TensorProto.FLOAT))
    for cast in reversed(casts):
        model.graph.node.insert(0, cast)
    onnx.checker.check_model(model, full_check=True)


def build_fp16() -> Path:
    model = onnx.load(FP32)
    _store_as_fp16(model, {n.name for n in model.graph.node})
    onnx.save(model, FP16)
    return FP16


def quantize_convs(crops: np.ndarray, convs: list[str], source: Path, target: Path) -> None:
    """Static per-channel QDQ quantisation of the named convolutions."""
    from onnxruntime.quantization import CalibrationDataReader, QuantFormat, QuantType, quantize_static

    class Reader(CalibrationDataReader):
        def __init__(self):
            self.items = iter(crops)

        def get_next(self):
            crop = next(self.items, None)
            return None if crop is None else {"input": crop[None]}

    quantize_static(
        str(source),
        str(target),
        Reader(),
        quant_format=QuantFormat.QDQ,
        nodes_to_quantize=convs,
        per_channel=True,
        activation_type=QuantType.QUInt8,
        weight_type=QuantType.QInt8,
    )


def build_int8(crops: np.ndarray, convs=INT8_CONVS, target: Path = INT8) -> Path:
    quantize_convs(crops, list(convs), FP32, target)
    model = onnx.load(target)
    _store_as_fp16(model, {n.name for n in model.graph.node} - set(convs))
    onnx.save(model, target)
    return target


def fetch_fallback() -> Path:
    ARTIFACTS.mkdir(exist_ok=True)
    FALLBACK.write_bytes(_download(FALLBACK_URL, FALLBACK_SHA256))
    return FALLBACK


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("stage", choices=["fp32", "int8", "fp16", "fallback"])
    parser.add_argument("--calibration-crops", type=int, default=200)
    args = parser.parse_args()
    if args.stage != "int8":
        path = {"fp32": build_fp32, "fp16": build_fp16, "fallback": fetch_fallback}[args.stage]()
    else:
        import coco

        crops = [tensor for _, _, tensor in coco.person_crops("train", args.calibration_crops)]
        path = build_int8(np.concatenate(crops))
    print(f"{path}  {path.stat().st_size / 1e6:.2f} MB")


if __name__ == "__main__":
    main()
