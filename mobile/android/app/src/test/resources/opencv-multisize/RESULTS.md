# Six-case synthetic OpenCV resize checkpoint

Reference: `reference.json`, supplied separately with generator and scope in `SOURCE.txt`.
The source reports OpenCV 5.1.0.95 (the version in `uv.lock`) and NumPy 2.5.5;
those generation conditions are supplied evidence, not reproduced by this test. Only
synthetic data is used. `opencv_multisize_extract.py` checks the source SHA-256 and
recreates `cases.tsv` without importing OpenCV. The JUnit test runs the actual
fixture adapters and prints the expected and actual whole-array SHA-256 values and
selected-point differences; it does not impose a numerical acceptance tolerance.

Inputs: 5x3, 6x4, 3x5, 4x7, 5x1, 1x6. All expected target dimensions matched.
For each case, all four hashes compare the complete array in the reference's byte
order. The observed matching-hash counts are:

| Array | Equal hashes |
| --- | --- |
| Detector BGR u8 HWC, 416x416 including padding | 0/6 |
| Depth resized RGB u8 HWC | 1/6 (4x7) |
| Depth normalized RGB f32 little-endian HWC | 1/6 (4x7) |
| Depth output linear resize f32 little-endian, 96x54 | 0/6 |

Across the supplied detector canvas/edge samples, the only nonzero signed
channel difference is +1 (actual minus reference): 4/126 canvas values and
9/126 resized-edge values differ. These sample sets overlap, so counts should
not be combined as independent observations. All 126 supplied depth RGB
channel samples match, as do all 126 normalized depth samples at the bit level.
Across 42 supplied depth-output samples, 5 differ at the bit level; the maximum
sample absolute difference is 1.1920928955078125e-7, and maximum sample relative
difference with a nonzero reference is 1.1663475151082825e-7. These statistics
are observations, not bounds on unsampled values or tolerances for acceptance.

A hash mismatch establishes nonidentity, but this reference includes only full-array
hashes and selected output values, not full output arrays. It therefore cannot
establish mismatch counts, maximum error or an error distribution for the complete
arrays. Set `FLOODLIGHT_AUDIT_DIR` when running the test to retain complete Kotlin
candidate byte arrays for later element-by-element comparison with separately supplied
reference arrays. Do not use an absence of differences at selected points to infer
full equality or model behavior. The production model path remains gated; no change
to algorithms is supported by these measurements alone. No ONNX, native model,
physical sensor, or field-validation evidence is provided by this checkpoint.
