# On-device recognition artifacts

viveNotes includes or downloads the following machine-learning artifacts for offline recognition.

## en_PP-OCRv5_mobile_rec

- Upstream model: <https://huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec>
- Android ONNX conversion: <https://github.com/GreatV/oar-ocr>
- License: Apache License 2.0
- Bundled graph SHA-256:
  `8307465d3c9ef2ba4055c3bd0be55aafe11f518630212b7598b70ccb376028ac`
- Bundled dictionary SHA-256:
  `e025a66d31f327ba0c232e03f407ae8d105e1e709e7ccb3f408aa778c24e70d6`

## PP-OCRv5_mobile_det

- Upstream model: <https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det>
- Android ONNX conversion: <https://github.com/GreatV/oar-ocr>
- ONNX download: <https://github.com/GreatV/oar-ocr/releases/tag/v0.3.0>
- License: Apache License 2.0
- Bundled graph SHA-256:
  `1eb7b4f7ab657ebd1c66d5f79bca7497f29768a2e3c15e52daecbba1a8e4a039`

## UniMERNet-T

- Upstream model: <https://huggingface.co/wanderkid/unimernet_tiny>
- Upstream project: <https://github.com/opendatalab/UniMERNet>
- License: Apache License 2.0
- ONNX conversion and int8 weight quantization: `simulations/formula-models` in the viveNotes
  repository
- ONNX download: <https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-tiny-v1>
- Tokenizer: shared with PP-FormulaNet-S, byte-identical apart from a trailing newline
- Downloaded encoder SHA-256:
  `cf6cc98a54c97254adee4e251f56af2da045062503663b001a254303dab2aa97`
- Downloaded decoder SHA-256:
  `b765a9c522f43cff7dcc6379e9c39dfc441d6ee189822cb71be8f5e7cd703a69`

## UniMERNet-B

- Downloaded only when the user asks
- Upstream model: <https://huggingface.co/wanderkid/unimernet_base>
- Source revision: `af898d48ebb1765cd3511d88f5d5f7c92279c731`
- Upstream project: <https://github.com/opendatalab/UniMERNet>
- License: Apache License 2.0
- ONNX conversion and int8 weight quantization: `simulations/formula-models/unimernet` in the
  viveNotes repository
- ONNX download: <https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-base-v1>
- Tokenizer: shared with PP-FormulaNet-S, byte-identical apart from a trailing newline
- Downloaded encoder SHA-256:
  `fdef71244c267e49e358d8c82ac417ffa8ec0ef39c897454a7fd867232c3edb4`
- Downloaded decoder SHA-256:
  `9acc9f8fa8856bd9de6835c32b93983ac29bd2603f23eac182661f452ba5e218`

## PP-FormulaNet-S

- Upstream model: <https://huggingface.co/PaddlePaddle/PP-FormulaNet-S>
- Android ONNX conversion and tokenizer: <https://github.com/GreatV/oar-ocr>
- ONNX download: <https://github.com/GreatV/oar-ocr/releases/tag/v0.3.0>
- Byte-identical tokenizer mirror:
  <https://huggingface.co/PaddlePaddle/PP-FormulaNet-L_safetensors>
- License: Apache License 2.0
- Downloaded graph SHA-256:
  `0ee32c7bfbd9e586364f89f71860476ccb5334e35674a61f3df5e0553d6a6dcc`
- Downloaded tokenizer SHA-256:
  `2811d82701ec97c192fa256aa2b4516929373870ae660326cc5b1dc879b95ff2`

## ONNX Runtime

- Project: <https://github.com/microsoft/onnxruntime>
- Android package: `com.microsoft.onnxruntime:onnxruntime-android:1.27.0`
- License: MIT

The files are used locally. viveNotes does not upload ink or recognition results.
