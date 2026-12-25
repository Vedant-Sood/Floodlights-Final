# Decisions

- D-001. Use CPU ONNX Runtime as the baseline so models can run on both desktop targets and later on phones.
- D-002. Keep the attached brief as the existing repository's work.md and scope this delivery to Wave 1.
- D-003. Use the pinned upstream YOLOX Nano FP32 and Depth Anything V2 Small UINT8 exports plus YAMNet ONNX. The three verified weights fit within the 300 MB model budget.
- D-004. Use independent latest-sample queues and a cancellable desktop speech subprocess to keep slow model inference and speech off the alert loop.
- D-005. Permit configuration of mount pitch and report unknown distance when monocular estimates disagree. Retain a corridor warning for large clipped detections.
- D-006. Keep real-world verification and performance gates open until audio hardware, the reference laptop, and labeled clips are available.
- D-007. Follow the amended Wave 1 safety spec. Retain signal colors only in opt-in diagnostics, require directional evidence for association, and expire observations before dispatch.
- D-008. Switch from the initial 640-square YOLOX INT8 to YOLOX Nano FP32 after measuring model inference; keep the selected operating point provisional.
- D-009. Start each model on first input and take the latest sample again after loading. A missing sensor should never leave an unused ONNX session initializing at shutdown.
- D-010. Use capture age for output health and gate state updates after inference. A responsive worker may return only expired samples.
- D-011. Select quantized Whisper tiny.en ONNX over Wav2Vec2 for short English commands after generated speech comparisons. Retain keyboard control and require typed confirmation for sensitive actions.
- D-012. Use local saved routes for offline guidance. Remote routing requires explicit provider selection. Avoid persistent provider caches pending a terms review.
- D-013. Gate enrollment on consent, consistent observations and encrypted storage. Reject unusable keyrings without automatic fallback.
- D-014. Use system Tesseract through bounded local pipes for optional OCR. This desktop exception avoids another model download and requires separate mobile review.
- D-015. Use successful 100 ms reads to monitor live capture separately from completed model windows. Keep the 500 ms stall limit and independent inference freshness checks.
- D-016. Let one bounded voice request run off the command worker. Only the command worker acts on recognized text. A typed command cancels the pending voice result.

- D-017. Use the pinned Nano export input contract and keep diagnostic observation separate from alert delivery. See PERCEPTION.md.

- D-018. Recover from overload throttling only after sustained fast inference, with growing waits after relapses, to avoid repeated terrain pause and resume notices.
- D-019. Require a post-resumption depth capture before clearing the terrain pause. Discard audio overlap and temporal evidence across overflows. Recheck route announcements against the current location at dispatch.

- D-020. Keep the default detector on Nano. Compare Tiny separately with the same labels. Generated fixtures cannot rank field accuracy.
- D-021. Use an aligned vision encoder and language decoder only on request. A short-lived ONNX process trades repeated startup cost for cancellation and memory release. Restrict output to one permitted noun with uncertainty. Keep hazard decisions independent.

- D-022. Record structured kind, capture stamp and metric validity at hazard dispatch. Keep the silent evaluation recorder separate from physical playback. Count late and duplicate alerts separately, and exclude degraded negatives from the usable background rate.
- D-023. Evaluate dynamic 8-bit exports outside the deployment cache. Both conversions missed the two generated chairs in the development probe. The default FP32 detector saw both. Keep the current detector and sound model pending independent labels and target hardware timings.

- D-024. Keep the existing age limits and CPU defaults. The 640 × 360 benchmark missed the 10 FPS target on this shared host. See PERFORMANCE.md for each open target and mitigation. Capture and inference do not establish audible delivery.

- D-025. Build a console wheel plus an unsigned one-file Windows test artifact. Keep PyInstaller and pipx in the separate locked packaging group. Use the same CLI and fixed speech and snapshot worker roles, with private data on pipes. Provision weights independently.
- D-026. Exercise the installed program on generated inputs using the same pinned models as the source replay. Limit CI uploads to explicit distribution files and notices, on project pushes only. Keep hardware acceptance independent.

- D-027. Keep an offline check path that substitutes an inert runtime stub, separate from the held Nox and model checks. A pass covers software logic only.
- D-028. Port Android hazard rules for the uncalibrated camera only. Compare them with desktop outputs on generated tracks, and keep them out of the capture path until the runtime and output gates are reviewed.
- D-029. On 2026-12-25 the owner allowed model downloads and runs within project scope, the full Nox check, CI and pushing this branch. B-006 stays open as a record. Road and unsupervised tests, releases and purchases remain excluded.
- D-030. Pin ONNX Runtime 1.28.0 on desktop and Android. It predates the built-in uploader found in 1.32.0. Verify the Android library digest on every build and raise the minimum Android version to 7.0 (API 24), which the library needs.
- D-031. Run live AI on Android only after an explicit start, in the foreground, with frames and sound kept in memory. Unknown capture time, lost audio or failed models are reported as unavailable. An empty result never means the way is clear.
- D-032. Speak Android alerts through the phone's system speech engine, only when the user selects it and only with a voice installed on the device. That engine is a separate app, so its own network behavior is not controlled or verified here.
- D-033. Flag unnamed objects by fitting a floor plane to relative inverse depth and looking for shapes that rise from it, on desktop and Android. Report a plain warning after three consistent depth pictures, never a distance or a critical stop. Without a visible floor the result is unknown.
- D-034. Name more COCO classes, such as tables, sofas and bags. Leave out size estimates for furniture whose size varies widely, so it gives warnings and no distance.
- D-035. Port saved-route guidance to Android with local GPX files and the phone's GPS, only after an explicit start and only in the foreground. Add no map service or network permission.
- D-036. Run the Android detector with the XNNPACK provider and rest between depth pictures. Skip copying camera frames the detector cannot use.
- D-037. Say distances in paces only after the user has measured their own pace. Estimate them from phone height and tilt where an object meets the floor, limited by its usual size. They add words to an alert and never change its severity.
- D-038. Plan Android walks from an OpenStreetMap file the user chooses, on the phone. Extend D-035 with notices for leaving, returning to and reversing along the route, and plan again when off it. Crossings come from the map and may be missing.
- D-039. Read text on Android with PP-OCRv5 mobile, one picture at a time and only when asked. Keep small findable objects such as cups out of hazard alerts.
- D-040. Accept video from another camera through one interface that delivers JPEG pictures and their age. Choose the connection later; add no Bluetooth, USB or network permission before then.
- D-041. Recognize spoken commands on Android with the desktop's Whisper files, only after a press, a held volume button or a headset button. Match a fixed list of commands. Require exact words where opposites sound alike, and never answer whether something is safe.
- D-042. Name rooms with Places365 only while Describe or Find runs, and say so only when one room clearly leads. Room names are information, not guidance.
