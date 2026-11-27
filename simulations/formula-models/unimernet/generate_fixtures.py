"""Reproduce Android's 264-case formula-model corpus without writing to the Android checkout.

python generate_fixtures.py --output <fixtures-dir>
The original study is simulations/formula-models in this repository.
"""

import argparse
from pathlib import Path
import sys

import numpy as np
from PIL import Image


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--android-repo", type=Path, default=Path(__file__).resolve().parents[3])
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    sys.dont_write_bytecode = True
    sys.path.insert(0, str(args.android_repo.resolve() / "simulations" / "formula-models"))
    import compare
    import runner

    groups = compare.expressions()
    if list(args.output.glob("*.png")):
        parser.error("Use an empty output directory to avoid mixing fixture sets")
    args.output.mkdir(parents=True, exist_ok=True)
    for stem in (3, 4, 6):
        for seed in range(11):
            for expression, strokes in enumerate(groups, 1):
                raster = compare.render(runner.perturb(strokes, seed), stem)
                suffix = "" if seed == 0 else f"-seed{seed}"
                Image.fromarray(raster.astype(np.uint8)).save(
                    args.output / f"expr{expression}-stem{stem}{suffix}.png")
    import hashlib
    import json
    import subprocess

    repo = args.android_repo.resolve()
    sources = [
        "simulations/formula-models/compare.py",
        "simulations/formula-models/models.py",
        "simulations/formula-models/replay.py",
        "simulations/formula-render/runner.py",
        "simulations/formula-render/inksim.py",
        "simulations/formula-render/inkdecode.py",
        "app/src/main/assets/default_notebook/recognition_page_2.json",
    ]
    origin = {
        "android_revision": subprocess.check_output(["git", "-C", str(repo), "rev-parse", "HEAD"], text=True).strip(),
        "fixtures": 264,
        "stems": [3, 4, 6],
        "seeds": 11,
        "source_sha256": {name: hashlib.sha256((repo / name).read_bytes()).hexdigest() for name in sources},
    }
    (args.output / "origin.json").write_text(json.dumps(origin, indent=2) + "\n")
    print("Wrote 264 handwriting fixtures", flush=True)


if __name__ == "__main__":
    main()
