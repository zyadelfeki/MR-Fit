"""Score an exported model on the val2017 subset: COCO keypoint AP plus score statistics.

    python evaluate.py artifacts/rtmpose_s_256x192_int8_fp16.onnx

Uses ground-truth person boxes, so AP isolates the pose model from person detection and
is not directly comparable with published numbers that use a detector.
"""

from __future__ import annotations

import argparse
import contextlib
import io
import json
from concurrent.futures import ThreadPoolExecutor

import numpy as np
import onnxruntime as ort
from pycocotools.coco import COCO
from pycocotools.cocoeval import COCOeval

import coco as subset
import preprocess
import simcc


def run(model: str, limit: int | None = None, workers: int = 4) -> dict:
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    session = ort.InferenceSession(str(model), options, providers=["CPUExecutionProvider"])

    def infer(item):
        person, roi, tensor = item
        x, y = session.run(["simcc_x", "simcc_y"], {"input": tensor})
        return person, roi, x[0], y[0]

    # Session.run is thread-safe and releases the GIL, so one crop per core scales best.
    with ThreadPoolExecutor(workers) as pool:
        people, rois, xs, ys = zip(*pool.map(infer, subset.person_crops("val", limit)))
    return {"people": people, "rois": rois, "x": np.stack(xs), "y": np.stack(ys)}


def average_precision(output: dict, expectation: bool) -> dict:
    decoded = simcc.decode(output["x"], output["y"], expectation=expectation)
    results = []
    for person, roi, keypoints in zip(output["people"], output["rois"], decoded):
        in_image = preprocess.to_image(keypoints, roi)
        results.append(
            {
                "image_id": person["image_id"],
                "category_id": 1,
                "keypoints": [float(v) for v in in_image.reshape(-1)],
                "score": float(in_image[:, 2].mean()),
            }
        )
    with contextlib.redirect_stdout(io.StringIO()):
        truth = COCO(str(subset.subset_path("val")))
        evaluation = COCOeval(truth, truth.loadRes(results), "keypoints")
        evaluation.params.imgIds = sorted({p["image_id"] for p in output["people"]})
        evaluation.evaluate()
        evaluation.accumulate()
        evaluation.summarize()
    return {"AP": round(float(evaluation.stats[0]), 4), "AP50": round(float(evaluation.stats[1]), 4)}


def score_statistics(output: dict) -> dict:
    """How scores separate visible (v=2), occluded (v=1) and unlabelled (v=0) joints."""
    scores = simcc.decode(output["x"], output["y"])[..., 2]
    visibility = np.array([p["keypoints"] for p in output["people"]]).reshape(-1, 17, 3)[..., 2]
    table = {}
    for name, value in (("visible", 2), ("occluded", 1), ("unlabelled", 0)):
        group = scores[visibility == value]
        table[name] = {
            "n": int(group.size),
            "median": round(float(np.median(group)), 3),
            "below_0.35": round(float((group < 0.35).mean()), 3),
            "above_0.65": round(float((group > 0.65).mean()), 3),
        }
    return table


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("model")
    parser.add_argument("--limit", type=int, help="score only the first N people")
    args = parser.parse_args()
    output = run(args.model, args.limit)
    print(
        json.dumps(
            {
                "people": len(output["people"]),
                "argmax": average_precision(output, False),
                "expectation": average_precision(output, True),
                "scores": score_statistics(output),
            },
            indent=2,
        )
    )
