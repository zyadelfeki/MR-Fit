"""Fetch small COCO 2017 keypoint subsets and iterate over their person crops.

    python coco.py --split train --images 150
    python coco.py --split val --images 500

train2017 calibrates the quantiser and val2017 scores it, so the two never overlap.
"""

from __future__ import annotations

import argparse
import json
import os
import random
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import cv2

import preprocess

# Set MRFIT_VISION_DATA to keep the ~500 MB cache out of a synced folder such as OneDrive.
DATA = Path(os.environ.get("MRFIT_VISION_DATA", Path(__file__).parent / "data"))
ANNOTATIONS_URL = "http://images.cocodataset.org/annotations/annotations_trainval2017.zip"


def subset_path(split: str) -> Path:
    return DATA / f"{split}_subset.json"


def fetch(split: str, images: int, seed: int = 0) -> None:
    DATA.mkdir(parents=True, exist_ok=True)
    source = DATA / f"person_keypoints_{split}2017.json"
    if not source.exists():
        archive = DATA / "annotations.zip"
        if not archive.exists():
            partial = archive.with_suffix(".part")
            urllib.request.urlretrieve(ANNOTATIONS_URL, partial)
            partial.rename(archive)
        with zipfile.ZipFile(archive) as z:
            source.write_bytes(z.read(f"annotations/{source.name}"))
    full = json.loads(source.read_text())

    labelled = sorted({a["image_id"] for a in full["annotations"] if a["num_keypoints"] > 0})
    chosen = set(random.Random(seed).sample(labelled, images))
    subset = {
        "images": [i for i in full["images"] if i["id"] in chosen],
        "annotations": [a for a in full["annotations"] if a["image_id"] in chosen],
        "categories": full["categories"],
    }
    folder = DATA / split
    folder.mkdir(exist_ok=True)

    def download(image: dict) -> None:
        target = folder / image["file_name"]
        if not target.exists():
            partial = target.with_suffix(".part")
            urllib.request.urlretrieve(image["coco_url"], partial)
            partial.rename(target)

    with ThreadPoolExecutor(16) as pool:
        list(pool.map(download, subset["images"]))
    subset_path(split).write_text(json.dumps(subset))


def person_crops(split: str, limit: int | None = None):
    """Yield (annotation, roi, tensor) for each labelled person, using ground-truth boxes."""
    subset = json.loads(subset_path(split).read_text())
    files = {i["id"]: i["file_name"] for i in subset["images"]}
    people = [a for a in subset["annotations"] if a["num_keypoints"] > 0 and not a["iscrowd"]]
    if split == "train":
        # Lifters fill the frame, so calibrate on people with most joints visible.
        people = [a for a in people if a["num_keypoints"] >= 10]
    cached_id, image = None, None
    for person in people[:limit]:
        if person["image_id"] != cached_id:
            cached_id = person["image_id"]
            image = cv2.imread(str(DATA / split / files[cached_id]))[:, :, ::-1].copy()
        roi = preprocess.fit_roi(*person["bbox"])
        yield person, roi, preprocess.crop(image, roi)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--split", choices=["train", "val"], required=True)
    parser.add_argument("--images", type=int, required=True)
    args = parser.parse_args()
    fetch(args.split, args.images)
    print(f"{args.split}: {args.images} images in {DATA / args.split}")
