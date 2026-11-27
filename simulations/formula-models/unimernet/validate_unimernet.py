"""Validate the exported graphs against original PyTorch inference on real handwriting.

python validate_unimernet.py --source <checkpoint-dir> --output <export-dir> --fixtures <fixtures-dir>

FP32 token parity and numerical/cache contracts must pass. INT8 differences are reported
separately, since quantization can change readings even when the conversion is correct.
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.metadata
import json
from pathlib import Path
import statistics
import time

from export_unimernet import Decoder, Encoder, HEIGHT, MAX_TOKENS, PREFIX, WIDTH, cache_shapes, load_model
import numpy as np
import onnxruntime as ort
from PIL import Image
import torch


def digest(path: Path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def preprocess(image: Image.Image):
    """The app's single bilinear resize, margin crop, black pad and grayscale normalization."""
    pixels = np.asarray(image.convert("L"), dtype=np.float32)
    low, high = float(pixels.min()), float(pixels.max())
    if high > low:
        mask = (pixels - low) / (high - low) * 255.0 < 200
        rows = np.flatnonzero(mask.any(axis=1))
        columns = np.flatnonzero(mask.any(axis=0))
        pixels = pixels[rows[0]:rows[-1] + 1, columns[0]:columns[-1] + 1]
    height, width = pixels.shape
    scale = min(HEIGHT / height, WIDTH / width)
    target = (max(1, min(WIDTH, int(width * scale))), max(1, min(HEIGHT, int(height * scale))))
    resized = np.asarray(Image.fromarray(pixels.astype(np.uint8)).resize(
        target, Image.Resampling.BILINEAR), dtype=np.float32)
    canvas = np.zeros((HEIGHT, WIDTH), dtype=np.float32)
    top, left = (HEIGHT - target[1]) // 2, (WIDTH - target[0]) // 2
    canvas[top:top + target[1], left:left + target[0]] = resized
    return (((canvas / 255.0) - 0.7931) / 0.1738)[None, None, ...]


def without_controls(tokens):
    tokens = [int(t) for t in tokens]
    if tokens and tokens[0] == 0:
        tokens = tokens[1:]
    if 2 not in tokens:
        raise AssertionError(f"Decoder did not terminate within {MAX_TOKENS} tokens")
    return tokens[:tokens.index(2)]


class OnnxReader:
    def __init__(self, directory: Path, suffix: str, threads: int):
        options = ort.SessionOptions()
        options.intra_op_num_threads = threads
        self.encoder = ort.InferenceSession(str(directory / f"{PREFIX}-encoder{suffix}.onnx"),
                                           options, providers=["CPUExecutionProvider"])
        self.decoder = ort.InferenceSession(str(directory / f"{PREFIX}-decoder{suffix}.onnx"),
                                           options, providers=["CPUExecutionProvider"])
        shapes = {item.name: item.shape for item in self.decoder.get_inputs()}
        self.key_shape = tuple(0 if isinstance(n, str) else n for n in shapes["past_keys"])
        self.value_shape = tuple(0 if isinstance(n, str) else n for n in shapes["past_values"])
        assert [i.name for i in self.encoder.get_inputs()] == ["pixels"]
        assert [i.name for i in self.decoder.get_inputs()] == ["token", "memory", "past_keys", "past_values"]
        assert [o.name for o in self.decoder.get_outputs()] == ["next", "keys", "values"]
        assert self.encoder.get_inputs()[0].shape == [1, 1, HEIGHT, WIDTH]

    def read(self, pixels):
        memory = self.encoder.run(None, {"pixels": pixels})[0]
        keys = np.zeros(self.key_shape, dtype=np.float32)
        values = np.zeros(self.value_shape, dtype=np.float32)
        token = 0
        ids = []
        for _ in range(MAX_TOKENS):
            following, keys, values = self.decoder.run(None, {
                "token": np.array([[token]], dtype=np.int64), "memory": memory,
                "past_keys": keys, "past_values": values,
            })
            token = int(following[0])
            if token == 2:
                return ids
            ids.append(token)
        raise AssertionError(f"ONNX decoder did not terminate within {MAX_TOKENS} tokens")


@torch.no_grad()
def numeric_contract(model, reader: OnnxReader, pixels):
    tensor = torch.from_numpy(pixels)
    memory = Encoder(model).eval()(tensor)
    actual_memory = reader.encoder.run(None, {"pixels": pixels})[0]
    np.testing.assert_allclose(actual_memory, memory.numpy(), atol=2e-3, rtol=1e-3)
    cases = []
    # Includes the prefix equal to encoder memory length, where confusing self and cross
    # caches corrupts decoding, and the final step allowed by the app's 512-token limit.
    for length in (0, 1, 2, memory.shape[1], memory.shape[1] + 1, MAX_TOKENS - 1):
        prefix = torch.tensor([[0] + [10] * length], dtype=torch.long)
        expected = model.decoder(input_ids=prefix, encoder_hidden_states=memory,
                                 use_cache=True, return_dict=True)
        if length:
            past = model.decoder(input_ids=prefix[:, :-1], encoder_hidden_states=memory,
                                 use_cache=True, return_dict=True).past_key_values
            keys = torch.stack([layer[0] for layer in past])
            values = torch.stack([layer[1] for layer in past])
        else:
            key_shape, value_shape = cache_shapes(model, 0)
            keys, values = torch.zeros(key_shape), torch.zeros(value_shape)
        expected_next = expected.logits[:, -1, :].argmax(dim=-1).numpy()
        expected_keys = torch.stack([layer[0] for layer in expected.past_key_values]).numpy()
        expected_values = torch.stack([layer[1] for layer in expected.past_key_values]).numpy()
        wrapped = Decoder(model).eval()(prefix[:, -1:], memory, keys, values)
        actual = reader.decoder.run(None, {
            "token": prefix[:, -1:].numpy(), "memory": memory.numpy(),
            "past_keys": keys.numpy(), "past_values": values.numpy(),
        })
        for results in (tuple(t.numpy() for t in wrapped), actual):
            np.testing.assert_array_equal(results[0], expected_next)
            np.testing.assert_allclose(results[1], expected_keys, atol=2e-3, rtol=1e-3)
            np.testing.assert_allclose(results[2], expected_values, atol=2e-3, rtol=1e-3)
        assert actual[1].shape[3] == length + 1
        cases.append({"prefix_length": int(length), "next_token": int(actual[0][0]),
                      "max_key_error": float(np.max(np.abs(actual[1] - expected_keys))),
                      "max_value_error": float(np.max(np.abs(actual[2] - expected_values)))})
    return {"encoder_max_error": float(np.max(np.abs(actual_memory - memory.numpy()))),
            "cache_cases": cases}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--fixtures", type=Path, default=Path(__file__).parent / "fixtures")
    parser.add_argument("--threads", type=int, default=4)
    args = parser.parse_args()
    torch.set_num_threads(args.threads)
    torch.manual_seed(0)
    wrapper = load_model(args.source)
    model = wrapper.model.model
    readers = {name: OnnxReader(args.output, suffix, args.threads)
               for name, suffix in (("fp32", ""), ("int8", "-int8"))}
    fixtures = sorted(args.fixtures.glob("*.png"))
    if not fixtures:
        parser.error("No handwriting fixtures found")
    first = preprocess(Image.open(fixtures[0]))
    report = {"threads": args.threads, "provider": "CPUExecutionProvider",
              "parameters": sum(p.numel() for p in wrapper.parameters()),
              "artifact_sha256": {p.name: digest(p) for p in sorted(args.output.glob(f"{PREFIX}-*.onnx"))},
              "fixture_origin": json.loads((args.fixtures / "origin.json").read_text()),
              "versions": {p: importlib.metadata.version(p) for p in
                           ("torch", "unimernet", "onnx", "onnxruntime", "transformers")},
              "numeric_contract": numeric_contract(model, readers["fp32"], first), "fixtures": []}
    for path in fixtures:
        pixels = preprocess(Image.open(path))
        start = time.perf_counter()
        with torch.no_grad():
            generated = model.generate(pixel_values=torch.from_numpy(pixels).repeat(1, 3, 1, 1),
                                       max_new_tokens=MAX_TOKENS, do_sample=False, num_beams=1)
        reference_seconds = time.perf_counter() - start
        reference = without_controls(generated[0].tolist())
        row = {"name": path.name, "sha256": digest(path), "pytorch": {
            "ids": reference, "text": wrapper.tokenizer.tokenizer.decode(reference, skip_special_tokens=True).strip(),
            "seconds": reference_seconds}}
        for name, reader in readers.items():
            start = time.perf_counter()
            ids = reader.read(pixels)
            row[name] = {"ids": ids, "text": wrapper.tokenizer.tokenizer.decode(ids, skip_special_tokens=True).strip(),
                         "seconds": time.perf_counter() - start, "matches_pytorch": ids == reference}
        report["fixtures"].append(row)
        (args.output / "validation.partial.json").write_text(json.dumps(report, indent=2) + "\n")
        print(f"{path.name}: FP32 {'match' if row['fp32']['matches_pytorch'] else 'DIFF'}, "
              f"INT8 {'match' if row['int8']['matches_pytorch'] else 'DIFF'}", flush=True)
        # Also provide a plain little-endian input and expected tokens for the JVM contract check.
        if path.name == "expr2-stem4.png":
            pixels.astype("<f4").tofile(args.output / "jvm-fixture.f32")
            for name, suffix in (("fp32", ""), ("int8", "-int8")):
                (args.output / f"jvm-fixture{suffix}-ids.txt").write_text(
                    ",".join(map(str, row[name]["ids"])) + "\n")
    report["summary"] = {"fixtures": len(fixtures)}
    for name in ("pytorch", "fp32", "int8"):
        report["summary"][name] = {
            "median_seconds": statistics.median(row[name]["seconds"] for row in report["fixtures"]),
            "matches_pytorch": sum(row[name].get("matches_pytorch", True) for row in report["fixtures"]),
        }
    (args.output / "validation.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report["summary"], indent=2), flush=True)
    assert report["summary"]["fp32"]["matches_pytorch"] == len(fixtures), "FP32 export changed token readings"


if __name__ == "__main__":
    main()
