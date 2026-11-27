"""Fetch pinned UniMERNet Base sources or assemble a validated release package.

No command changes an application or publishes a GitHub release.
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.metadata
import json
from pathlib import Path
import platform
import shutil
import sys
import urllib.request

HERE = Path(__file__).resolve().parent
PREFIX = "unimernet-base"
PIN = json.loads((HERE / "source.json").read_text())
SCOPE = "Eight handwritten expressions at three stems and eleven perturbations; a conversion regression corpus, not a representative accuracy benchmark."


def digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path: Path, value) -> None:
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


def source_files(directory: Path, download: bool = False) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    for name, expected in PIN["files"].items():
        target = directory / name
        if not target.exists() and download:
            if name == "LICENSE":
                url = f"https://raw.githubusercontent.com/opendatalab/UniMERNet/{PIN['project_revision']}/LICENSE"
            else:
                url = f"https://huggingface.co/{PIN['repository']}/resolve/{PIN['revision']}/{name}"
            temporary = target.with_name(name + ".part")
            print(f"Downloading {name}", flush=True)
            with urllib.request.urlopen(url, timeout=120) as response, temporary.open("wb") as output:
                shutil.copyfileobj(response, output, length=1024 * 1024)
            if digest(temporary) != expected:
                raise ValueError(f"Source checksum mismatch: {name}")
            temporary.replace(target)
        if digest(target) != expected:
            raise ValueError(f"Source checksum mismatch: {name}")
        print(f"Verified {name}", flush=True)


def package(source: Path, exported: Path, output: Path) -> None:
    source_files(source)
    report = json.loads((exported / "validation.json").read_text())
    rows = report["fixtures"]
    if len(rows) != 264 or len({row["name"] for row in rows}) != 264:
        raise ValueError("The complete 264-fixture validation is required")
    if any(not row["fp32"]["matches_pytorch"] for row in rows):
        raise ValueError("FP32 export changed token readings")
    if [case["prefix_length"] for case in report["numeric_contract"]["cache_cases"]] != [0, 1, 2, 126, 127, 511]:
        raise ValueError("Missing numeric cache boundary checks")
    jvm = json.loads((exported / "jvm-validation.json").read_text())
    if jvm["fp32"] != "passed" or jvm["int8"] != "passed":
        raise ValueError("Both JVM runtime checks must pass")
    for name, expected in report["artifact_sha256"].items():
        if digest(exported / name) != expected:
            raise ValueError(f"Model changed since validation: {name}")
    expected_graphs = {f"{PREFIX}-{part}{suffix}.onnx" for part in ("encoder", "decoder") for suffix in ("", "-int8")}
    if set(report["artifact_sha256"]) != expected_graphs:
        raise ValueError("Validation must cover both FP32 and INT8 graph pairs")
    if output.exists() and any(output.iterdir()):
        raise ValueError("Use an empty release directory")
    output.mkdir(parents=True, exist_ok=True)
    for part in ("encoder", "decoder"):
        name = f"{PREFIX}-{part}-int8.onnx"
        shutil.copyfile(exported / name, output / name)
    shutil.copyfile(source / "tokenizer.json", output / f"{PREFIX}-tokenizer.json")
    shutil.copyfile(source / "README.md", output / "SOURCE_MODEL_CARD.md")
    shutil.copyfile(source / "LICENSE", output / "LICENSE")
    shutil.copyfile(exported / "validation.json", output / "validation.json")
    shutil.copyfile(exported / "jvm-validation.json", output / "jvm-validation.json")
    if (exported / "desktop-cpu-smoke.json").exists():
        shutil.copyfile(exported / "desktop-cpu-smoke.json", output / "desktop-cpu-smoke.json")
    shutil.copyfile(HERE / "source.json", output / "source.json")
    (output / "requirements-frozen.txt").write_text(
        "# CPU PyTorch index: https://download.pytorch.org/whl/cpu\n"
        + "\n".join(sorted(f"{d.metadata['Name']}=={d.version}" for d in importlib.metadata.distributions())) + "\n"
    )
    (output / "NOTICE.txt").write_text(
        "UniMERNet Base ONNX conversion\n\n"
        f"Original model: {PIN['repository']}\nModel revision: {PIN['revision']}\n"
        "Source project: https://github.com/opendatalab/UniMERNet\n"
        "Model authors: Bin Wang, Zhuangcheng Gu, Guang Liang, Chao Xu, Bo Zhang, Botian Shi, Conghui He.\n"
        "License: Apache License 2.0 (see LICENSE).\n\n"
        "Changes: the original checkpoint was exported into separate encoder and cached single-step\n"
        "decoder graphs at ONNX opset 17. The files ending in -int8.onnx use dynamic INT8\n"
        "quantization for MatMul and Gather weights. Convolutions remain FP32.\n"
        "The tokenizer is copied unchanged from the pinned original model.\n\n"
        "Export and validation tooling: simulations/formula-models/unimernet in AquilaIgnis/viveNotes.\n"
        "See manifest.json for checksums, accuracy.json for scores, and validation.json for token parity.\n"
    )
    sys.path.insert(0, str(HERE.parent))
    from compare import GROUND_TRUTH, score

    by_stem = {}
    differences = []
    for stem in (3, 4, 6):
        stem_rows = [r for r in rows if f"-stem{stem}" in r["name"]]
        if len(stem_rows) != 88:
            raise ValueError(f"Expected 88 fixtures at stem {stem}")
        by_stem[str(stem)] = {}
        for variant in ("pytorch", "fp32", "int8"):
            scores = [score(r[variant]["text"], GROUND_TRUTH[int(r["name"].split("-")[0][4:]) - 1]) for r in stem_rows]
            by_stem[str(stem)][variant] = {
                "correct": sum(exact for _, exact in scores), "total": len(scores),
                "mean_token_similarity": sum(s for s, _ in scores) / len(scores),
            }
    for row in rows:
        if not row["int8"]["matches_pytorch"]:
            truth = GROUND_TRUTH[int(row["name"].split("-")[0][4:]) - 1]
            differences.append({"fixture": row["name"], "fp32": row["fp32"]["text"], "int8": row["int8"]["text"],
                                "fp32_correct": score(row["fp32"]["text"], truth)[1], "int8_correct": score(row["int8"]["text"], truth)[1]})
    accuracy = {"note": SCOPE, "scoring_source": "ViveNotes Android simulations/formula-models/compare.py",
                "android_revision": report["fixture_origin"]["android_revision"],
                "by_stem": by_stem, "int8_differences": differences}
    write_json(output / "accuracy.json", accuracy)

    def artifact(path):
        return {"file_name": path.name, "bytes": path.stat().st_size, "sha256": digest(path)}

    runtime_files = sorted(output.glob("*.onnx")) + [output / f"{PREFIX}-tokenizer.json"]
    manifest = {
        "model": "UniMERNet Base",
        "source": {"repository": PIN["repository"], "revision": PIN["revision"], "checkpoint": PIN["checkpoint"],
                   "sha256": PIN["files"][PIN["checkpoint"]], "url": f"https://huggingface.co/{PIN['repository']}/tree/{PIN['revision']}",
                   "license": PIN["license"]},
        "parameters": report["parameters"], "opset": 17,
        "inference": {
            "pixels": [1, 1, 192, 672], "memory": [1, 126, 1024],
            "past_keys": [8, 1, 16, "prefix", 32], "past_values": [8, 1, 16, "prefix", 64],
            "start_token": 0, "end_token": 2, "maximum_tokens": 512,
            "preprocessing": "grayscale; contrast-based margin crop; single bilinear resize to fit; centered black padding; mean 0.7931, standard deviation 0.1738",
            "decoding": "greedy; each decoder step consumes one token and carries the self-attention cache",
        },
        "quantization": {"weights": "QInt8", "operations": ["MatMul", "Gather"], "convolutions": "FP32"},
        "artifacts": [artifact(path) for path in runtime_files],
        "suggested_release_tag": "models-unimernet-base-v1",
        "release_status": "Prepared locally for user upload; not wired into the application model catalog",
        "export_toolchain": {"python": platform.python_version(), **report["versions"],
                             **{p: importlib.metadata.version(p) for p in ("torchvision", "numpy", "Pillow", "cairosvg", "tokenizers")},
                             "scripts": {path.name: digest(path) for path in sorted(HERE.iterdir())
                                         if path.suffix in (".py", ".java") or path.name in ("requirements.txt", "source.json")}},
        "validation": {
            "fixtures": len(rows), "fp32_matches_pytorch": report["summary"]["fp32"]["matches_pytorch"],
            "int8_matches_pytorch": report["summary"]["int8"]["matches_pytorch"],
            "accuracy_by_stem": by_stem, "numeric_cache_prefix_lengths": [0, 1, 2, 126, 127, 511],
            "onnx_checker": "Both FP32 and INT8 graphs passed full_check during export/quantization",
            "jvm_runtime": "Both variants passed handwritten formula inference through ONNX Runtime Java 1.27.0",
            "median_seconds_4_cpu_threads": {v: report["summary"][v]["median_seconds"] for v in ("pytorch", "fp32", "int8")},
            "scope": SCOPE,
        },
        "fp32_reference_artifacts": [artifact(exported / f"{PREFIX}-{part}.onnx") for part in ("encoder", "decoder")],
        "supporting_artifacts": [artifact(p) for p in sorted(output.iterdir()) if p not in runtime_files],
    }
    write_json(output / "manifest.json", manifest)
    (output / "SHA256SUMS").write_text("".join(f"{digest(p)}  {p.name}\n" for p in sorted(output.iterdir()) if p.is_file()))
    print(json.dumps({"output": str(output.resolve()), "bytes": sum(p.stat().st_size for p in runtime_files), "accuracy": by_stem}, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    fetch = commands.add_parser("source", help="Download/verify pinned original files")
    fetch.add_argument("--directory", type=Path, required=True)
    fetch.add_argument("--verify-only", action="store_true")
    release = commands.add_parser("package", help="Assemble upload-ready INT8 graphs and metadata")
    release.add_argument("--source", type=Path, required=True)
    release.add_argument("--export", dest="exported", type=Path, required=True)
    release.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.command == "source":
        source_files(args.directory, download=not args.verify_only)
    else:
        package(args.source, args.exported, args.output)


if __name__ == "__main__":
    main()
