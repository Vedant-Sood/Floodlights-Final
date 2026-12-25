Synthetic OpenCV adapter primitive reference — review fixture only

Desktop source inspected at 455f6326beda46fcea7171238aecfc809e52c05bb178075a5a8bfe212d055a44:
 detector.py SHA-256 bf452d4fae2a844a3aaa63b61257a23a333452c3d38be0882ac620514b6ba443
 depth.py SHA-256 b9b53526c586c08eca54a0dcc209edcf05e6b65dfe49123116c2758da37aaa08
Generated on Linux with OpenCV 5.1.0 and NumPy 2.5.5; Python uses float32 NumPy operations. No Floodlight module, ONNX, model, recording, or device is loaded. A Linux seccomp filter denies socket, connect and send syscalls before importing NumPy/OpenCV; the generator verifies socket creation fails. No download is performed.

opencv-reference.json contains all synthetic input values and resulting arrays: BGR uint8 linear resize to a toy 8x8 top-left 114-padded detector canvas (the production detector uses 416); explicit per-class NMSBoxes with score and IoU thresholds 0.0/0.5 and equal-score ties; BGR uint8 bicubic resize, RGB conversion and float32 normalization at toy long side 28 (production long side 224); Python ties-to-even dimension rounding; and linear resize of a synthetic float32 depth plane to both 6x4 and the production 96x54 dimensions. Width/height fields use OpenCV order, arrays are HWC or rows as named. The original 2x3 input gives production depth input size 224x154. Pixel conversion occurs before normalization, as in the desktop adapter. JSON float values are full Python representations of float32 results.

Android can consume the JSON and compare input/channel order, dimensions, uint8 arrays, class-grouped selected indices and numerical float32 results. Decide and document an appropriate float tolerance per platform before comparison; no cross-platform exact-float guarantee is asserted. Tiny arrays and toy input dimensions are primitive regression vectors, not a full 416/224 model tensor, decode-grid reference, performance test or proof of production parity. NMS ordering is observed for this OpenCV build; other builds may differ on ties. No Kotlin comparison or physical/device test was run.

Two consecutive executions yielded byte-identical JSON. Script SHA-256 d688f0b551604f2d058af3e90664b7b27b59bad0ccdd5ea7c8196c8d049fb161; JSON SHA-256 0f737b381ae6d98e153d7a0b45674fb90bddabbe377b82d68fd0eb7e71bd4f69.
