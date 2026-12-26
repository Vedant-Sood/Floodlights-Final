# Models

Model downloads are explicit and are verified before use. The runtime reads them locally.
The three Wave 1 weights total 47,011,811 bytes. Provider and artifact selection is
tracked in the [registry](floodlight/models/registry.yaml), including exact file sizes,
pinned revisions, input shapes, preprocessing, and SHA-256 checksums.

- **Object detection.** Megvii YOLOX Nano 0.1.1rc0 FP32, Apache-2.0.
  [Upstream license](https://github.com/Megvii-BaseDetection/YOLOX/blob/0.1.1rc0/LICENSE) ·
  [Digest-matched mirror](https://huggingface.co/inference4j/yolox-nano/tree/4c44ccc2c002e2b466fdccb67f3213ef4d6194e2)
- **Relative depth.** Depth Anything V2 Small, ONNX Community UINT8 export, Apache-2.0.
  [Canonical model](https://huggingface.co/depth-anything/Depth-Anything-V2-Small) ·
  [Pinned ONNX model card](https://huggingface.co/onnx-community/depth-anything-v2-small/tree/4472b7362082ad9968fee890ca0f1e5aca36b93d)
- **Audio events.** YAMNet, zeropointnine ONNX export, Apache-2.0.
  [Canonical source](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet) ·
  [Pinned ONNX model card](https://huggingface.co/zeropointnine/yamnet-onnx/tree/ac2ca3bd45d12ec1f19f1144205ea529b4e9dedf)
- **Optional Piper speech.** ⚠ Piper's current upstream engine is GPL-3.0.
  Users supply a local executable and voice with its own license. The default uses pyttsx3.
  [Piper license](https://github.com/OHF-Voice/piper1-gpl/blob/main/LICENSE.md)

## Phase 2 optional files

The [optional manifest](floodlight/models/optional.yaml) records exact source
revisions, byte counts and SHA-256 digests. These files require explicit
provisioning. No weights are bundled.

- [Whisper tiny.en](https://huggingface.co/onnx-community/whisper-tiny.en/tree/794207fec2761281fe63a23a94b7e9f53a4efbc1) quantized encoder, decoder and vocabulary. Export metadata lists Apache-2.0. See also [upstream MIT terms](https://github.com/openai/whisper/blob/main/LICENSE).
- [YuNet MIT](https://huggingface.co/opencv/face_detection_yunet/blob/3cc26e7f1014a5ee5d74a42acee58bafc9d0a310/LICENSE) and [SFace Apache-2.0](https://huggingface.co/opencv/face_recognition_sface/blob/3d7082438a6e4551e840c9b2bb60b71e8da4b524/LICENSE) use the OpenCV exports.

These labels do not establish training data permissions or packaged
redistribution rights. Tesseract and its English language data are external
system prerequisites for reading text. Review the installed distribution separately.

### Optional evaluation model

YOLOX Tiny 0.1.1rc0 FP32, Apache-2.0 per the
[COCO export card](https://huggingface.co/inference4j/yolox-tiny/tree/26fe469d123768f9644f692b7870915d74994bdc).
Revision, byte count and SHA-256 are in floodlight/models/optional.yaml.
The offline evaluator compares this export with Nano. No live detector
switch or redistribution of model weights is included.

### Optional snapshot bundle

`floodlight models pull --id vlm` installs four pinned files from
[SmolVLM-256M-Instruct](https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/tree/d039ab0d4b9311b617e8ffec1d06c8464364aeb3).
The upstream model card lists Apache-2.0. The
[snapshot manifest](floodlight/models/multimodal.yaml) records each digest
and size. The Q4 vision encoder and merged decoder, INT8 token embeddings
and tokenizer JSON total 182,281,968 bytes. No remote Python code is used.

| Locally installed selection | Artifact bytes |
| --- | ---: |
| Core detector, depth and sound | 47,011,811 |
| Core plus snapshot | 229,293,779 |
| Core, snapshot and English voice | 270,878,646 |
| Above plus YuNet and SFace | 309,807,588 |
| All of the above plus evaluation-only Tiny | 330,027,250 |

File sizes exclude the runtime, dependencies, staging files and memory.
The last two sets exceed 300 MB. Review model and training data terms
separately before distributing weights. See [measurements](docs/MODEL_SELECTION.md).

### Android text reading

Copy these files to `mobile/android/live-models/models/` as `text-find.onnx` and
`text-read.onnx`. The desktop app does not use them. Both are Apache-2.0.

| Model | Bytes | SHA-256 |
| --- | ---: | --- |
| [PP-OCRv5 mobile detection](https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det_onnx) | 4826518 | `a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d` |
| [PP-OCRv5 mobile English recognition](https://huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx) | 7848423 | `b5f833dfc5d0eb71da397b4efa06ebeee9b431b690a47d6af40d77d8eabc557f` |

On a generated sign they read every line on desktop and on one phone, upright and
sideways. Real signs, handwriting and other languages were not evaluated.

### Android spoken commands and rooms

Spoken commands use two recognizers. Copy these to the same folder under the names shown.

| Model, copied as | Bytes | SHA-256 |
| --- | ---: | --- |
| [Whisper base.en encoder, quantized](https://huggingface.co/onnx-community/whisper-base.en/resolve/51eefc0af78b103839eda9e7e4f4186acc6517fe/onnx/encoder_model_quantized.onnx), `voice-encoder.onnx` | 23201320 | `6e8001198c490bbae018c0044f630c2915efb826bad957006ce36152d0ab2a10` |
| [Whisper base.en decoder, quantized](https://huggingface.co/onnx-community/whisper-base.en/resolve/51eefc0af78b103839eda9e7e4f4186acc6517fe/onnx/decoder_model_quantized.onnx), `voice-decoder.onnx` | 53309666 | `88f4ffae377556e6326125226c0797f6d08d6075b4cb9891df709404d33ca067` |
| Whisper vocabulary, the desktop `vocab` file, `voice-vocab.json` | 999186 | `f6bd25a65e4e63ca31360e9fb11c7e4f9a391a78385d640acd814092dd6eee4f` |
| [Vosk small Indian English 0.4](https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip), `voice-list.zip` | 37573330 | `20663dcac4d5cb783a579c54d98339344a688e4ec6e1b4a4b059fd1235454cc7` |

The Vosk page lists its model as Apache-2.0. The Whisper export's page shows no license; the
original model is OpenAI's. Check the terms before distributing either.

The build adds the libraries `vosk-android` 0.3.75 and `jna` 5.18.1 and refuses files that do
not match the inspected ones. They request no permissions, and a search of the native code
found no networking functions or service addresses. That is not an observation of the running
library. The app itself has no internet permission.

| Model, copied as `rooms.onnx` | Bytes | SHA-256 |
| --- | ---: | --- |
| [Places365 ResNet18, ONNX conversion](https://huggingface.co/mlboydaisuke/Places365-ResNet18-OpenVINO/resolve/807a738ad0bf6c700d89c1f14f345b6e2877a940/places_fp16.onnx) | 45500025 | `c076eeab9d1cc9679ffa08f93c2e3cb5c74734577b2c7221a60f53c57567042a` |

The repository marks it MIT, from [CSAILVision](https://github.com/CSAILVision/places365).
A third party converted it; the original weights were not compared.

The first version used Whisper tiny.en alone. Through the phone's microphone, with a computer
speaking aloud at low volume, none of three commands was understood, and a tester reported
that Indian accents are not understood. The present pair was tried on 26 December 2026 with
six generated voices played aloud to one phone in one quiet room, 80 commands for each accent.
Right at once, or after a "Did you say" question: US 74 and 4, UK 67 and 11, Indian 58 and 12.
No wrong action was taken, and none of 60 ordinary sentences was taken for a command. An
earlier run with unexplained noise and part of the present rule gave 56 and 6, 52 and 9, and 38
and 13, with three wrong actions. The rule was adjusted on the first run and the same clips were used again,
so expect worse results from people. No person has been tested. On six generated voices with and without steady noise, the
first yes-or-no rule left 8 wrong actions in 720 commands, against 13 for Whisper base.en alone and 23 for
tiny.en. The rule was designed on those same clips. On the phone's own voice, 11 of 11
commands were understood. Treat spoken commands as unreliable.

For rooms, 84 photos from Wikimedia Commons were tried. The app would have named a room
for 45 of them, 41 correctly, and stayed silent for 39, including all ten street pictures.
The rule was chosen on these photos, so expect worse results elsewhere. Bedrooms and shops
were always right. Kitchens and living rooms were mostly left unnamed (6 of 10 and 7 of 10).
One hallway was called stairs. These counts come from the model on a computer, one photo at
a time, without the clues from recognized things that the app also uses.

## Download inventory

Each link identifies the exact revision used by the downloader. The columns
give the export's declared license, byte count and SHA-256 digest. The
weights, datasets and upstream implementations may have separate terms.

| Artifact | Export license | Bytes | SHA-256 |
|---|---|---:|---|
| [detector](https://huggingface.co/inference4j/yolox-nano/resolve/4c44ccc2c002e2b466fdccb67f3213ef4d6194e2/model.onnx) | Apache-2.0 | 3659407 | `c789161ed43c8269fcd4e67c67eeeb4e80c622da2eb296a20bc6007bd18a0b7d` |
| [depth](https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx/model_quantized.onnx) | Apache-2.0 | 27258801 | `fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d` |
| [audio](https://huggingface.co/zeropointnine/yamnet-onnx/resolve/ac2ca3bd45d12ec1f19f1144205ea529b4e9dedf/yamnet.onnx) | Apache-2.0 | 16093603 | `1510041dce24a2e9e84ec546807ac408ae496da6d1ed41bc3ccba649623f8e19` |
| [yunet](https://huggingface.co/opencv/face_detection_yunet/resolve/3cc26e7f1014a5ee5d74a42acee58bafc9d0a310/face_detection_yunet_2023mar.onnx) | MIT | 232589 | `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4` |
| [sface](https://huggingface.co/opencv/face_recognition_sface/resolve/3d7082438a6e4551e840c9b2bb60b71e8da4b524/face_recognition_sface_2021dec.onnx) | Apache-2.0 | 38696353 | `0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79` |
| [voice](https://huggingface.co/onnx-community/whisper-tiny.en/resolve/794207fec2761281fe63a23a94b7e9f53a4efbc1/onnx/encoder_model_quantized.onnx) | Apache-2.0 (export metadata) | 10124993 | `e93ec822f16a8fd264e7de972ad17d615ea7334b75a52d54c50c2e18dd503a25` |
| [decoder](https://huggingface.co/onnx-community/whisper-tiny.en/resolve/794207fec2761281fe63a23a94b7e9f53a4efbc1/onnx/decoder_model_quantized.onnx) | Apache-2.0 (export metadata) | 30460688 | `2adcd415dd1ddfdd7a5a55d303a0925612869f7b0f7b810eada6069837128d1d` |
| [vocab](https://huggingface.co/onnx-community/whisper-tiny.en/resolve/794207fec2761281fe63a23a94b7e9f53a4efbc1/vocab.json) | Apache-2.0 (export metadata) | 999186 | `f6bd25a65e4e63ca31360e9fb11c7e4f9a391a78385d640acd814092dd6eee4f` |
| [tiny](https://huggingface.co/inference4j/yolox-tiny/resolve/26fe469d123768f9644f692b7870915d74994bdc/model.onnx) | Apache-2.0 | 20219662 | `427cc366d34e27ff7a03e2899b5e3671425c262ea2291f88bb942bc1cc70b0f7` |
| [smol_vision](https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/resolve/d039ab0d4b9311b617e8ffec1d06c8464364aeb3/onnx/vision_encoder_q4.onnx) | Apache-2.0 | 63784987 | `95814e6629ec465e7cf98a44edcee67abc06d41faa0d1acc410cf8a956cab488` |
| [smol_embed](https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/resolve/d039ab0d4b9311b617e8ffec1d06c8464364aeb3/onnx/embed_tokens_int8.onnx) | Apache-2.0 | 28385824 | `4b919b829fe2bf225e42431230c56891116f0149e5170e36c99bcc0cfae0d2ef` |
| [smol_decoder](https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/resolve/d039ab0d4b9311b617e8ffec1d06c8464364aeb3/onnx/decoder_model_merged_q4.onnx) | Apache-2.0 | 86562901 | `e3fd81130e30715580cf148398e48e2925b6219bff75e17d2a77add35a363f65` |
| [smol_tokenizer](https://huggingface.co/HuggingFaceTB/SmolVLM-256M-Instruct/resolve/d039ab0d4b9311b617e8ffec1d06c8464364aeb3/tokenizer.json) | Apache-2.0 | 3548256 | `5ece781dc8d2b2f3e2f289ca0ae50b17cfc27dd27bfe7971bb8241e0b964331a` |

## Android warning-sound rules

The desktop app checks a sound window every 480 ms and warns when two of the last three reach
0.35, or one horn score reaches 0.8. The Android app checks every 240 ms and has its own rules:
horns need two of three at 0.25 or one at 0.8, sirens three of four at 0.35 or one at 0.8,
and the others three of four at 0.35. They were compared on 26 December 2026 on
[ESC-50](https://github.com/karolpiczak/ESC-50) (K. J. Piczak, 2015, CC BY-NC 3.0): 2,000
five-second recordings with faint noise added, at full level and ten times quieter. The
recordings are not part of this repository or the app.

| Recordings (40 each) | Caught, desktop rule | Caught, Android rule | Middle delay, ms |
| --- | ---: | ---: | ---: |
| Car horn | 61% | 85% | 500 → 600 |
| Car horn, quieter | 49% | 70% | 1,180 → 840 |
| Siren | 95% | 95% | 1,200 → 960 |
| Siren, quieter | 88% | 90% | 1,440 → 960 |
| Clock alarm | 60% | 55% | 960 → 720 |
| Clock alarm, quieter | 39% | 42% | 1,120 → 800 |
| Breaking glass | 62% | 62% | 960 → 820 |
| Breaking glass, quieter | 46% | 48% | 960 → 720 |

Delay runs from the start of the sound to the end of the window that decided. Of 1,840 other
recordings, about 26 caused some warning with the desktop rule and 34 with the new one; 11 and 12
when quieter. The horn and siren rules were chosen on three of the five folds, and the other two agreed.
The table covers all five, so it flatters the new rules a little. These are mostly clear
recordings, without traffic, wind or a phone in a pocket. They do not show how many real
horns are heard in a street. Shouts and engines getting louder were not tested.
