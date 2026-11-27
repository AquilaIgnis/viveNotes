"""Export UniMERNet Base using the existing two-graph inference contract.

Run with the dependencies in requirements.txt:
  python export_unimernet.py --source <checkpoint-dir> --output <output-dir>
  python export_unimernet.py --output <output-dir> --quantize-only

The source directory must contain config.json, tokenizer*.json, preprocessor_config.json and
pytorch_model.pth from wanderkid/unimernet_base. Downloads and publishing are separate steps.
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path

os.environ.setdefault("NO_ALBUMENTATIONS_UPDATE", "1")
os.environ.setdefault("HF_HUB_OFFLINE", "1")
os.environ.setdefault("TRANSFORMERS_OFFLINE", "1")

import torch
from torch import nn

HEIGHT = 192
WIDTH = 672
PREFIX = "unimernet-base"
MAX_TOKENS = 512


def load_model(source: Path):
    """Load every checkpoint weight strictly, on CPU, without downloading remote code."""
    from omegaconf import OmegaConf
    from unimernet.models.unimernet.unimernet import UniMERModel

    source = source.resolve()
    config = OmegaConf.create({
        "model_config": {"model_name": str(source), "max_seq_len": MAX_TOKENS},
        "tokenizer_config": {"path": str(source)},
        "load_pretrained": False,
    })
    wrapper = UniMERModel.from_config(config)
    checkpoint = torch.load(source / "pytorch_model.pth", map_location="cpu", weights_only=True)
    wrapper.load_state_dict(checkpoint.get("model", checkpoint), strict=True)
    return wrapper.float().eval()


class Encoder(nn.Module):
    def __init__(self, model: nn.Module):
        super().__init__()
        self.encoder = model.encoder
        if model.encoder.config.hidden_size != model.decoder.config.hidden_size:
            raise ValueError("This export requires matching encoder and decoder hidden sizes")

    def forward(self, pixels):
        return self.encoder(pixel_values=pixels.repeat(1, 3, 1, 1)).last_hidden_state


class Decoder(nn.Module):
    def __init__(self, model: nn.Module):
        super().__init__()
        self.decoder = model.decoder

    def forward(self, token, memory, past_keys, past_values):
        # Supply real cross-attention caches. A self-only pair is ambiguous when the prefix
        # length equals the encoder sequence length; the library would reuse self keys as cross
        # keys in that case. Recomputing these projections keeps Android's four-input contract.
        past = []
        for i, layer in enumerate(self.decoder.model.decoder.layers):
            attention = layer.encoder_attn
            cross_keys = attention._shape_qk(attention.k_proj(memory), -1, memory.shape[0])
            cross_values = attention._shape_v(attention.v_proj(memory), -1, memory.shape[0])
            past.append((past_keys[i], past_values[i], cross_keys, cross_values))
        output = self.decoder.model.decoder(
            input_ids=token,
            encoder_hidden_states=memory,
            past_key_values=tuple(past),
            use_cache=True,
            return_dict=True,
        )
        logits = self.decoder.lm_head(output.last_hidden_state[:, -1, :])
        return (
            logits.argmax(dim=-1),
            torch.stack([layer[0] for layer in output.past_key_values]),
            torch.stack([layer[1] for layer in output.past_key_values]),
        )


def cache_shapes(model: nn.Module, length: int):
    layers = model.decoder.model.decoder.layers
    attention = layers[0].self_attn
    return (
        (len(layers), 1, attention.num_heads, length, attention.squeeze_head_dim),
        (len(layers), 1, attention.num_heads, length, attention.head_dim),
    )


def export(source: Path, output: Path):
    import onnx

    wrapper = load_model(source)
    model = wrapper.model.model
    output.mkdir(parents=True, exist_ok=True)
    encoder = Encoder(model).eval()
    pixels = torch.zeros(1, 1, HEIGHT, WIDTH)
    with torch.no_grad():
        memory = encoder(pixels)
        torch.onnx.export(
            encoder, (pixels,), str(output / f"{PREFIX}-encoder.onnx"),
            input_names=["pixels"], output_names=["memory"],
            opset_version=17, dynamo=False,
        )
        key_shape, value_shape = cache_shapes(model, 2)
        torch.onnx.export(
            Decoder(model).eval(),
            (torch.zeros(1, 1, dtype=torch.long), memory,
             torch.zeros(key_shape), torch.zeros(value_shape)),
            str(output / f"{PREFIX}-decoder.onnx"),
            input_names=["token", "memory", "past_keys", "past_values"],
            output_names=["next", "keys", "values"],
            dynamic_axes={
                "past_keys": {3: "past"}, "past_values": {3: "past"},
                "keys": {3: "length"}, "values": {3: "length"},
            },
            opset_version=17, dynamo=False,
        )
    for part in ("encoder", "decoder"):
        path = output / f"{PREFIX}-{part}.onnx"
        onnx.checker.check_model(str(path), full_check=True)
        print(f"Checked {path.name}: {path.stat().st_size:,} bytes", flush=True)
    print(f"memory {tuple(memory.shape)}; cache keys {key_shape}, values {value_shape}", flush=True)


def quantize(output: Path):
    import onnx
    from onnxruntime.quantization import QuantType, quantize_dynamic

    for part in ("encoder", "decoder"):
        source = output / f"{PREFIX}-{part}.onnx"
        target = output / f"{PREFIX}-{part}-int8.onnx"
        quantize_dynamic(
            str(source), str(target), weight_type=QuantType.QInt8,
            op_types_to_quantize=["MatMul", "Gather"],
        )
        onnx.checker.check_model(str(target), full_check=True)
        print(f"Checked {target.name}: {source.stat().st_size:,} → {target.stat().st_size:,} bytes",
              flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--quantize-only", action="store_true")
    args = parser.parse_args()
    if args.threads < 1:
        parser.error("--threads must be positive")
    torch.set_num_threads(args.threads)
    torch.manual_seed(0)
    if args.quantize_only:
        quantize(args.output)
    else:
        if args.source is None:
            parser.error("--source is required for export")
        export(args.source, args.output)


if __name__ == "__main__":
    main()
