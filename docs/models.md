# Models

Parameters are counted from the ONNX graph the app loads, unless a note says otherwise. Size is the
bytes the app bundles or downloads, in MB of 10⁶ bytes. Platform is Android (this repository),
Desktop (the multiplatform repository) or Both.

## Text

| Model                                             | Platform | Parameters |    Size | Weights |
| ------------------------------------------------- | -------- | ---------: | ------: | ------- |
| [en_PP-OCRv5_mobile_rec](#en_pp-ocrv5_mobile_rec) | Android  |      1.94M |  7.9 MB | F32     |
| [PP-OCRv5_mobile_det](#pp-ocrv5_mobile_det)       | Android  |      1.17M |  4.8 MB | F32     |
| [PP-OCRv6_small_rec](#pp-ocrv6_small_rec)         | Desktop  |      5.27M | 21.2 MB | F32     |
| [PP-OCRv6_small_det](#pp-ocrv6_small_det)         | Desktop  |      2.45M |  9.9 MB | F32     |

## Math

| Model                                         | Platform | Parameters |     Size | Weights |
| --------------------------------------------- | -------- | ---------: | -------: | ------- |
| [UniMERNet-T](#unimernet-t) (Android default) | Both     |     107.5M | 111.2 MB | I8      |
| [UniMERNet-S](#unimernet-s) (Desktop default) | Both     |     202.6M | 206.9 MB | I8      |
| [UniMERNet-B](#unimernet-b)                   | Both     |     325.3M | 330.2 MB | I8      |
| [PP-FormulaNet-S](#pp-formulanet-s)           | Both     |      57.9M | 231.9 MB | F32     |

I8 means int8 MatMul weights, uint8 embedding tables and F32 convolutions. Sizes leave out the
2.1 MB tokenizer each one downloads beside it.

## Other and multimodal

| Model                                | Platform | Parameters |       Size | Weights |
| ------------------------------------ | -------- | ---------: | ---------: | ------- |
| [PP-DocLayoutV3](#pp-doclayoutv3)    | Desktop  |      33.3M |   130.5 MB | F32     |
| [PaddleOCR-VL-1.6](#paddleocr-vl-16) | Desktop  |       959M | 1,817.5 MB | BF16    |

# Details

## en_PP-OCRv5_mobile_rec

- Does: reads a line of text from ink or an image
- Ships: bundled, `app/src/main/assets/ai/en_pp-ocrv5_mobile_rec.onnx` + `ppocrv5_en_dict.txt`
- Download: https://github.com/GreatV/oar-ocr/releases/tag/v0.3.0
- Upstream: https://huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec
- License: Apache-2.0
- SHA-256: `8307465d3c9ef2ba4055c3bd0be55aafe11f518630212b7598b70ccb376028ac`
- Notes: 1,941,658 parameters, all F32 (4 bytes each, hence 7.9 MB). Hugging Face's safetensors
  copy lists 5.58M; the inference graph the app ships has 1.94M. The desktop keeps it only as a
  test fixture.

## PP-OCRv5_mobile_det

- Does: finds the text lines in an image. Its only output is a per-pixel probability map;
  `model/ocr/TextDetection.kt` turns it into boxes.
- Ships: bundled, `app/src/main/assets/ai/pp-ocrv5_mobile_det.onnx`
- Download: https://github.com/GreatV/oar-ocr/releases/tag/v0.3.0
- Upstream: https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det
- License: Apache-2.0
- SHA-256: `1eb7b4f7ab657ebd1c66d5f79bca7497f29768a2e3c15e52daecbba1a8e4a039`
- Notes: 1,171,745 parameters. Hugging Face's safetensors copy lists 3.55M. The desktop keeps it
  only as a test fixture.

## PP-OCRv6_small_rec

- Does: reads a line of text from ink or an image, on the desktop
- Ships: bundled, `shared/src/jvmMain/resources/ai/pp-ocrv6_small_rec.onnx` + `ppocrv6_dict.txt`
  in the desktop repository
- Download: https://github.com/GreatV/oar-ocr/releases/tag/v0.7.0
- Upstream: https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec
- License: Apache-2.0
- SHA-256: `5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634`
- Notes: 5,267,732 parameters, all F32. Its dictionary is 74,947 bytes against v5's 1,416.

## PP-OCRv6_small_det

- Does: finds the text lines in an image, on the desktop. Same output as v5's detector.
- Ships: bundled, `shared/src/jvmMain/resources/ai/pp-ocrv6_small_det.onnx` in the desktop
  repository
- Download: https://github.com/GreatV/oar-ocr/releases/tag/v0.7.0
- Upstream: https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det
- License: Apache-2.0
- SHA-256: `d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e`
- Notes: 2,453,368 parameters, all F32.

## UniMERNet-T

- Does: reads a handwritten formula as LaTeX. Android's default; a launch fetches it unasked.
- Ships: downloaded, encoder 29.1 MB + decoder 82.1 MB
- Download: https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-tiny-v1
- Upstream: https://huggingface.co/wanderkid/unimernet_tiny, https://github.com/opendatalab/UniMERNet
- License: Apache-2.0
- SHA-256: encoder `cf6cc98a54c97254adee4e251f56af2da045062503663b001a254303dab2aa97`,
  decoder `b765a9c522f43cff7dcc6379e9c39dfc441d6ee189822cb71be8f5e7cd703a69`
- Notes: exported and quantized by `simulations/formula-models`. 107,500,596 parameters
  (encoder 26.1M, decoder 81.4M). The paper's Table 5 says 107M; its Table 4 says 100M.

## UniMERNet-S

- Does: reads a handwritten formula as LaTeX. The desktop's default; a launch there fetches it
  unasked.
- Ships: downloaded, encoder 62.0 MB + decoder 144.9 MB
- Download: https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-small-v1
- Upstream: https://huggingface.co/wanderkid/unimernet_small (revision `82cb854`)
- License: Apache-2.0
- SHA-256: encoder `4982c38cbed338e5bdc24420322128c63bef7199415eb8662c74a32fbdf665d8`,
  decoder `6fb715a5e9b840b0e4b8f9cb98dbe815f5563c18c49ed8938d630e145820140e`
- Notes: 202,601,550 parameters (encoder 58.5M, decoder 144.1M). On Android, whether a tablet is
  offered it is decided from its memory and CPU cores, not a list of chips: `smallModelFit` in
  `app/src/main/java/com/vivenotes/ai/ModelFit.kt`, and a tablet it suits fetches it unasked on
  Wi-Fi. The desktop serves its own copy of the tokenizer, `unimernet-small-tokenizer.json`.

## UniMERNet-B

- Does: reads a handwritten formula as LaTeX
- Ships: downloaded only when asked, encoder 107.8 MB + decoder 222.4 MB
- Download: https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-base-v1
- Upstream: https://huggingface.co/wanderkid/unimernet_base (revision `af898d4`)
- License: Apache-2.0
- SHA-256: encoder `fdef71244c267e49e358d8c82ac417ffa8ec0ef39c897454a7fd867232c3edb4`,
  decoder `9acc9f8fa8856bd9de6835c32b93983ac29bd2603f23eac182661f452ba5e218`
- Notes: the checkpoint has 325,073,896 parameters; the two graphs hold 325,269,608. Read fewer
  formulas exactly than S on the project's handwriting set (44/88 against 77/88).
  `simulations/formula-models/unimernet/README.md` has the run. Fit: `baseModelFit` in `ModelFit.kt`.

## PP-FormulaNet-S

- Does: reads a formula as LaTeX. The first math model; still selectable.
- Ships: downloaded, one graph
- Download: https://github.com/GreatV/oar-ocr/releases/download/v0.3.0/pp-formulanet-s.onnx
- Tokenizer: https://huggingface.co/PaddlePaddle/PP-FormulaNet-L_safetensors/resolve/main/tokenizer.json
  (2.1 MB)
- Upstream: https://huggingface.co/PaddlePaddle/PP-FormulaNet-S
- License: Apache-2.0
- SHA-256: graph `0ee32c7bfbd9e586364f89f71860476ccb5334e35674a61f3df5e0553d6a6dcc`,
  tokenizer `2811d82701ec97c192fa256aa2b4516929373870ae660326cc5b1dc879b95ff2`
- Notes: 57,916,120 parameters. PP-FormulaNet_plus-S has the same architecture and was tried on
  2026-08-10, then reverted: it read handwriting worse.

## PP-DocLayoutV3

- Does: Convert to text's layout model. Finds the parts of a picture and labels them (25 classes,
  among them title, paragraph, display and inline formula, table, drawing), with reading order in
  the same pass.
- Ships: desktop only, downloaded when the user asks (Settings → Models, or the first conversion),
  saved as `pp-doclayoutv3.onnx`
- Download: https://huggingface.co/PaddlePaddle/PP-DocLayoutV3_onnx/resolve/46bbdf188bb0a772c08aed74882ce7e51a8f1ea6/inference.onnx
  (130,502,049 bytes)
- Repository page (ONNX export): https://huggingface.co/PaddlePaddle/PP-DocLayoutV3_onnx
- Upstream (Paddle format): https://huggingface.co/PaddlePaddle/PP-DocLayoutV3
- License: Apache-2.0
- SHA-256: `45bf71750b00739a41fc209f132eb104a4d6b5bb29483c9078164d8b87cf28ba`
- Notes: the parameter count is Hugging Face's, from
  https://huggingface.co/PaddlePaddle/PP-DocLayoutV3_safetensors; the ONNX was not counted. Trained
  for photographed pages. Layout module of PaddleOCR-VL-1.5.

## PaddleOCR-VL-1.6

- Does: Convert to text's reader on the graphics card: text, tables and handwritten formulas in
  pictures
- Ships: desktop only, x86-64 only, downloaded when the user asks (Settings → Models → Multimodal)
  with the llama.cpp runtime that runs it
- Download: https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6-GGUF (revision `511b096`),
  language model `PaddleOCR-VL-1.6-GGUF.gguf` 935.8 MB + vision projector
  `PaddleOCR-VL-1.6-GGUF-mmproj.gguf` 881.8 MB
- Runtime: llama.cpp `b12823`, Vulkan build, https://github.com/ggml-org/llama.cpp/releases/tag/b12823
  (37.3 MB Linux, 39.4 MB Windows, not in the table's size)
- Upstream: https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.6
- License: Apache-2.0 (llama.cpp: MIT)
- SHA-256: model `f3ae46ec885050acf4b3d31944431e1fd90d50664fb09126af4a3c050ba14ee8`,
  projector `204d757d7610d9b3faab10d506d69e5b244e32bf765e2bab2d0167e65e0a058a`
- Notes: 958,588,736 parameters by Hugging Face's count; the GGUF pair holds 905.6M (466.7M
  language model, 438.9M vision encoder and projector). BF16, bar 1.9M norm and bias values kept
  in F32. Needs a graphics card of its own: peaks at 5.4 GB, so 6 GB is the least and 8 GB good.
  CER 0.206 on the whiteboard set against the bundled OCR's 0.308.
