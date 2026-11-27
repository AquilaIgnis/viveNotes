"""Read a formula image with the standalone INT8 package, without PyTorch.

python recognize.py --directory <release-dir> --image formula.png
Use --repeat 7 to report warm CPU timing and Linux peak process memory.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import statistics
import sys
import time

import numpy as np
import onnxruntime as ort
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from models import Vocabulary, unimernet_tensor


class Reader:
    def __init__(self, directory: Path, threads: int):
        options = ort.SessionOptions()
        options.intra_op_num_threads = threads
        self.encoder = ort.InferenceSession(str(directory / "unimernet-base-encoder-int8.onnx"),
                                           options, providers=["CPUExecutionProvider"])
        self.decoder = ort.InferenceSession(str(directory / "unimernet-base-decoder-int8.onnx"),
                                           options, providers=["CPUExecutionProvider"])
        shapes = {item.name: item.shape for item in self.decoder.get_inputs()}
        self.key_shape = tuple(0 if isinstance(n, str) else n for n in shapes["past_keys"])
        self.value_shape = tuple(0 if isinstance(n, str) else n for n in shapes["past_values"])
        self.vocabulary = Vocabulary(str(directory / "unimernet-base-tokenizer.json"))

    def tokens(self, pixels):
        memory = self.encoder.run(None, {"pixels": pixels})[0]
        keys = np.zeros(self.key_shape, dtype=np.float32)
        values = np.zeros(self.value_shape, dtype=np.float32)
        token = 0
        ids = []
        for _ in range(512):
            following, keys, values = self.decoder.run(None, {
                "token": np.array([[token]], dtype=np.int64), "memory": memory,
                "past_keys": keys, "past_values": values,
            })
            token = int(following[0])
            if token == 2:
                return ids
            ids.append(token)
        raise RuntimeError("Decoder did not emit EOS within 512 steps")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, required=True)
    parser.add_argument("--image", type=Path, required=True)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--repeat", type=int, default=1)
    args = parser.parse_args()
    if args.threads < 1 or args.repeat < 1:
        parser.error("--threads and --repeat must be positive")
    with Image.open(args.image) as image:
        pixels = unimernet_tensor(np.asarray(image.convert("L"), dtype=np.uint8))
    start = time.perf_counter()
    reader = Reader(args.directory, args.threads)
    loaded_seconds = time.perf_counter() - start
    if args.repeat > 1:
        reader.tokens(pixels)
    timings = []
    for _ in range(args.repeat):
        start = time.perf_counter()
        ids = reader.tokens(pixels)
        timings.append(time.perf_counter() - start)
    result = {"text": reader.vocabulary.decode(ids), "tokens": len(ids), "threads": args.threads,
              "provider": "CPUExecutionProvider", "runtime": ort.__version__,
              "session_load_seconds": loaded_seconds, "median_seconds": statistics.median(timings),
              "repeats": args.repeat, "warmup_runs": int(args.repeat > 1)}
    if sys.platform == "linux":
        import resource
        result["peak_process_rss_mib"] = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024
        for line in Path("/proc/cpuinfo").read_text().splitlines():
            if line.startswith("model name"):
                result["cpu"] = line.split(":", 1)[1].strip()
                break
    result["scope"] = "One formula image; desktop CPU smoke test. Memory is process RSS, not Android app memory."
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
