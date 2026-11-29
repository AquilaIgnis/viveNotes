# OCR ink and images

## en_pp-ocrv5_mobile_rec.onnx

text processing
7.9 MB has about 1.94M parameters (1,941,658). Since float32 weights take 4 bytes each.

## PP-DocLayoutV3

Find the parts of the page and label them (title, paragraph, formula, table, drawing), plus reading order

- Direct file: https://huggingface.co/PaddlePaddle/PP-DocLayoutV3_onnx/resolve/46bbdf188bb0a772c08aed74882ce7e51a8f1ea6/inference.onnx
  130,502,049 bytes, SHA-256 45bf71750b00739a41fc209f132eb104a4d6b5bb29483c9078164d8b87cf28ba. The app saves it as pp-doclayoutv3.onnx.
- Repository page (ONNX export): https://huggingface.co/PaddlePaddle/PP-DocLayoutV3_onnx
- Original model (Paddle format): https://huggingface.co/PaddlePaddle/PP-DocLayoutV3

# Math models

## unimernet tiny

100MB downloads from https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-tiny-v1

## unimernet Small

100MB downloads from https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-small-v1
Has a list of supported cpus see `app/src/main/java/com/vivenotes/ai/SmallModelFit.kT`

## unimernet Base

300 mb
https://github.com/AquilaIgnis/viveNotes/releases/tag/models-unimernet-base-v1
