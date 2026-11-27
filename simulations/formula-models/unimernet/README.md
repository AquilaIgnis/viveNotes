# UniMERNet Base release preparation

Produces a standalone package like
[`models-unimernet-small-v1`](https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-small-v1).
The prepared files are bundled as debug assets. The Android model catalog and dependencies are
unchanged, and the preparation commands do not publish anything.

The source is [`wanderkid/unimernet_base`](https://huggingface.co/wanderkid/unimernet_base/tree/af898d48ebb1765cd3511d88f5d5f7c92279c731),
revision `af898d48ebb1765cd3511d88f5d5f7c92279c731`, Apache-2.0. `source.json` pins every source file
by SHA-256; the checkpoint hash is also verified against the Hugging Face LFS metadata.

## Prepared result, 2026-11-27

The local package is `app/src/debug/assets/ai/dev/unimernet-base-v1/` (gitignored). Suggested tag:
`models-unimernet-base-v1`. No GitHub publication was performed during preparation.
All files needed for inference and publishing are in that debug assets directory. The
`.model-preparation/` directory contains disposable preparation files and can be deleted.

| Runtime artifact | Bytes |
|---|---:|
| `unimernet-base-encoder-int8.onnx` | 107,799,626 |
| `unimernet-base-decoder-int8.onnx` | 222,430,140 |
| `unimernet-base-tokenizer.json` | 2,140,013 |
| Total | 332,369,779 |

The 325,073,896-parameter checkpoint passed strict weight loading. FP32 matched PyTorch's token
IDs on **264/264** fixtures. INT8 matched on **224/264**; 39 differences were between incorrect
readings, and one turned a correct `x² − 4 = 0` into `x² − 1 = 0`
(`expr2-stem3-seed3.png`). Both graph pairs passed the Java runtime smoke check and all numeric
cache boundary checks.

| Stem | PyTorch / FP32 exact | INT8 exact | INT8 token similarity |
|---:|---:|---:|---:|
| 3 | 43/88 | 42/88 | 0.7873 |
| 4 | 44/88 | 44/88 | 0.7909 |
| 6 | 37/88 | 37/88 | 0.8076 |

**Base performed worse than small on this corpus** (44/88 versus 77/88 at stem 4), including
capitalized `x`, spelled-out `sin`, and missing matrix rows. The FP32/PyTorch agreement shows
these errors are inherited from the source model under this preprocessing. All 264 fixture PNGs
are identical by SHA-256 to those in the small package's validation report. Eight expressions in
one hand measure conversion regression and sensitivity to this handwriting; they do not establish
general model quality.

On a Ryzen 9 7900X, four CPU threads, ONNX Runtime 1.27.0, corpus median inference times were
1,020 ms PyTorch, 796 ms FP32 ONNX and 307 ms INT8 ONNX. A separate INT8-only smoke of
`expr2-stem4.png` (17 tokens, seven warm runs) took 223 ms median, with 719 MiB peak process RSS
and 640 ms session loading. These are desktop measurements. Android memory, latency and hardware
acceleration have not been measured for base.

## Prepare the package

Run these commands from the repository root. Downloads, environments, FP32 references and fixtures
stay in the gitignored `.model-preparation/` directory. The final package goes to debug assets.

```bash
uv venv --python 3.12 .model-preparation/unimernet-base-v1/env
uv pip install --python .model-preparation/unimernet-base-v1/env/bin/python \
  --index-url https://download.pytorch.org/whl/cpu torch==2.8.0+cpu torchvision==0.23.0+cpu
uv pip install --python .model-preparation/unimernet-base-v1/env/bin/python \
  -r simulations/formula-models/unimernet/requirements.txt

export UNIMERNET_PYTHON="$PWD/.model-preparation/unimernet-base-v1/env/bin/python"
export UNIMERNET_WORK="$PWD/.model-preparation/unimernet-base-v1"
export UNIMERNET_TOOLS="$PWD/simulations/formula-models/unimernet"
export UNIMERNET_RELEASE="$PWD/app/src/debug/assets/ai/dev/unimernet-base-v1"
export XDG_CACHE_HOME="$UNIMERNET_WORK/cache"
export MPLCONFIGDIR="$UNIMERNET_WORK/cache/matplotlib"

"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/prepare_release.py" source --directory "$UNIMERNET_WORK/source"
"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/export_unimernet.py" \
  --source "$UNIMERNET_WORK/source" --output "$UNIMERNET_WORK/reference" --threads 4
"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/export_unimernet.py" \
  --output "$UNIMERNET_WORK/reference" --quantize-only --threads 4
"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/generate_fixtures.py" --output "$UNIMERNET_WORK/fixtures"
"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/validate_unimernet.py" \
  --source "$UNIMERNET_WORK/source" --output "$UNIMERNET_WORK/reference" \
  --fixtures "$UNIMERNET_WORK/fixtures" --threads 4

curl -fL https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.27.0/onnxruntime-1.27.0.jar \
  -o "$UNIMERNET_WORK/onnxruntime-1.27.0.jar"
java --enable-native-access=ALL-UNNAMED -cp "$UNIMERNET_WORK/onnxruntime-1.27.0.jar" \
  "$UNIMERNET_TOOLS/CheckOnnx.java" "$UNIMERNET_WORK/reference"
"$UNIMERNET_PYTHON" "$UNIMERNET_TOOLS/prepare_release.py" package \
  --source "$UNIMERNET_WORK/source" --export "$UNIMERNET_WORK/reference" --output "$UNIMERNET_RELEASE"
```

The fixture generator and packager require empty output directories. The validator writes
`validation.partial.json` as it progresses and `validation.json` when the corpus finishes.
Packaging requires all 264 fixtures, complete FP32 token parity, numeric checks at cache lengths
0, 1, 2, 126, 127 and 511, and successful Python/Java inference. It verifies that the exported
graph hashes still match the validation report. INT8 changes are reported in `accuracy.json`.

Export and quantization run ONNX `full_check` on both graph pairs. The decoder supplies actual
cross-attention caches, including when the self-attention prefix reaches the encoder's 126-token
length. The implementation follows the exporter used for the small release in the desktop
checkout's `tools/unimernet`; it leaves the original tiny exporter in this repository unchanged.

## Use the local package

```bash
uv run --no-project --python 3.12 \
  --with numpy==1.26.4 --with pillow==13.0.0 --with onnxruntime==1.27.0 \
  python simulations/formula-models/unimernet/recognize.py \
  --directory app/src/debug/assets/ai/dev/unimernet-base-v1 --image /path/to/formula.png
```

The inference command uses an isolated cached environment with NumPy, Pillow and ONNX Runtime;
it does not depend on `.model-preparation/` or load PyTorch.
Add `--repeat 7 --threads 4` for warm CPU timing and Linux peak process memory. Input should be a
cropped formula with dark ink on a white background. Preprocessing crops margins, scales once
with bilinear interpolation, centers on black padding, and normalizes by mean 0.7931/std 0.1738.

| Tensor | Type | Shape |
|---|---|---|
| Encoder `pixels` | float32 | `[1, 1, 192, 672]` |
| Encoder output / decoder `memory` | float32 | `[1, 126, 1024]` |
| Decoder `token` | int64 | `[1, 1]` |
| Decoder `past_keys` | float32 | `[8, 1, 16, prefix, 32]` |
| Decoder `past_values` | float32 | `[8, 1, 16, prefix, 64]` |
| Decoder `next` | int64 | `[1]` |
| Decoder `keys`, `values` | float32 | Same cache shapes, with `prefix + 1` |

Start with token 0 and empty caches (`prefix = 0`); feed each `next` back with its returned caches
until token 2 (EOS), with a 512-step limit. Decode the other token IDs with the supplied tokenizer.
The inference contract matches small with wider hidden/cache dimensions. MatMul/Gather weights
are dynamically quantized to QInt8; convolutions and cache tensors remain FP32. CPU inference
does not require an NPU or a GPU execution provider.

## Release contents

Upload the contents of `app/src/debug/assets/ai/dev/unimernet-base-v1/` under the suggested tag
`models-unimernet-base-v1`. It includes the INT8 encoder/decoder, unchanged tokenizer, manifest,
Apache license, modification notice, original model card, scores, full validation report, JVM
result, source pins, complete Python environment versions, and `SHA256SUMS`.

`manifest.json` preserves the small release's fields, including artifact sizes/hashes, source
revision, tensor contract, tool versions and measured parity. FP32 graphs stay in `reference/`.
`unimernet-base-v1.json` beside this README records the prepared package's manifest for later use.

To check the package before uploading:

```bash
(cd app/src/debug/assets/ai/dev/unimernet-base-v1 && sha256sum -c SHA256SUMS)
```

To publish without changing the Latest release:

```bash
gh release create models-unimernet-base-v1 \
  --repo AquilaIgnis/viveNotes \
  --latest=false \
  --title "UniMERNet Base INT8" \
  --notes "ONNX opset 17 with INT8 weights. See manifest.json for checksums and the inference contract." \
  app/src/debug/assets/ai/dev/unimernet-base-v1/*
```

Keep model releases separate from application releases. Bundling these files does not add base
to the recognition model list or change the selected model. Release APKs do not include this
debug source set. The original checkpoint, FP32 references, ZIP, fixtures and export environment
in `.model-preparation/` are optional for using or publishing the retained package.
