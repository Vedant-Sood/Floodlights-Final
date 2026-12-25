# Roadmap and evidence status

This is a held source snapshot, not an approved live product, release, crossing authority or substitute for mobility aids. No road or unsupervised tests, private recordings, participant outreach, spending or release are authorized by this snapshot. Historical checkmarks in older documents describe work at their named revisions, not acceptance of this branch.

## Source and evidence

The root was exported from local SHA-256 integration head `5405b850ab751be839f60bee6168d326ed61566550246f9460fcd286e25f6a37`, tree `0119e8020c4e1b0a0a2fb3caeffe7b53fba77352f0f0286cea2c8d4a230d71d7`. It includes desktop `455f632`, reconstructed perception patches, Android `1153ea7`, and nanosecond audio worker `95d7cff`. Git history was not copied; this new repository has a fresh initial snapshot commit. The exact prior main `558cabcc1717ab56c2f2be41d47152a6b5b4dc4f4150081e506095843493ab2e` is separately represented under `archive/legacy-main/` subject to the listed publication exclusions. `archive/OLD_TO_INTEGRATED_CHANGE_INDEX.tsv` is the original path-level comparison; see `archive/README.md` for scope.

Historical Android replay CI applies to old `0ff3a9a`, not this integrated head. The Android owner reported 19 focused JVM fixture tests on `1153ea7`; the perception owner reported three pure Java synthetic checks on `95d7cff`. Earlier 258/264 offline test counts belong to earlier states. This combined head has only static merge, ancestry and integrity checks; no combined build, CI, model, device or acoustic validation. The later development branch adds full checks and a live Android experiment; see `docs/HANDOFF.md`. Prior reported Android handset success was diagnostic only. Desktop earlier Linux/Windows CI and synthetic results are historical and do not establish final-head or physical-device behavior.

## Milestones

| ID | Current implementation or exercised work | Required acceptance still open |
|---|---|---|
| M0 bootstrap | Desktop config, CLI, packaging scaffolding and historical CI | Permitted exact-head setup, full checks and supported platforms. |
| M1 sources | Desktop source/replay and Android foreground capture skeleton | Real source clocks, frame color/crop, PCM alignment, loss/reconnect and shutdown on target devices. |
| M2 output | Desktop arbitration; Android live arbiter, alert tones and opt-in on-device system speech, exercised on one phone | Actual reviewed local speech, route/focus, audio failure and acoustic preemption, accessibility and microphone feedback. |
| M3 runtime | Desktop registry/guards; ONNX Runtime 1.28.0 on Android with digest-checked models matching desktop on one generated picture and tone | Reviewed exact runtime/model provenance, privacy and legitimate separately approved testing; no current clearance. |
| M3.5 integration | Desktop historical generated replay; Android synthetic diagnostics | Final-head installed and end-to-end supervised stationary checks and truthful failure states. |
| M4 vision | Desktop detector/tracking; Android live YOLOX, tracking and hazard rules matching desktop on generated tracks | Real Android camera inference including person/chair, source-clock integration, reviewed hazard policy, representative accuracy and missed/late/false-alert evidence. Preserve FP32 detector and alert guards. |
| M5 terrain | Desktop relative depth; Android live relative depth and terrain rules; floor-object rule on both | Actual relative-depth inference and calibrated, representative terrain evaluation; depth is not metric distance. |
| M6 audio/fusion | Desktop audio path; Android live YAMNet windows with loss and own-sound rejection; no fusion on Android | Real environmental-sound classification, timing, physical capture and evidence-based fusion; audio source association is not established. |
| M7 commands | Desktop command and keyboard/voice fallback; Android typed status, help, repeat and cancel | Natural speech, accessibility, physical microphones and contention. |
| M8 navigation | Desktop generated GPX/routes and freshness safeguards; Android offline planning, off-route notices and GPX guidance on made-up routes, not yet walked | Location/provider/privacy and separately authorized supervised evaluation; never claim safe crossing or route authority. |
| M9 local opt-in data | Desktop consent/storage/deletion paths with synthetic tests | Security, key management, opt-in and deletion validation; no biometric enrollment is authorized. |
| M10 reading/description | Desktop OCR/untrusted text boundaries and optional fixture paths | Real document usability, privacy, output and target performance. |
| M11 robustness | Bounded desktop cleanup and held Android failure/lifecycle scaffolding | Real restart/reconnect/long-run tests; Windows creation-time Job Object containment and installed/frozen validation. |
| M11.5 integration review | Source-only multi-lane checkpoint with explicit gates | Human review, permitted exact-head checks, safety/accessibility and device evidence. |
| M12 performance | Historical generated evaluations and comparisons | Target startup, FPS, memory, thermal and latency; representative independent evidence, not field accuracy claims from fixtures. |
| M13 packaging | Historical desktop packaging and Android build scaffolding | Exact-head packaging, license/redistribution provenance including pypiwin32, signing and release decisions; no purchase or release authorized. |

Android live feature requests—camera object detection (chair/person), relative depth, environmental sound classification, spoken obstacle warnings, live FPS and live memory—now run on one test phone but are **not accepted end to end**. Receipt diagnostics and synthetic tests are not inference, delivered warnings or proof of physical sensor timing. Existing rules accept supplied severity; generated detections do not establish a safe automated warning policy.

## Privacy, validation and safe continuation

An earlier automatic review denied a desktop snapshot/full Nox operation after an unexpected Microsoft telemetry connection. Source, payload and whether anything transferred remain unknown. The owner has since allowed model runs and CI (D-029); B-006 records the likely cause and the evidence. An app manifest without INTERNET does not establish no egress from dependencies or a separate speech engine. `Voice.isNetworkConnectionRequired` is not a no-network guarantee. Local speech must fail visibly and never silently fall back to an external engine.

No APK, logs, private diagnostics, recordings, credentials, private Library identifiers or model weights are published here. The Gradle wrapper is included with its embedded Apache license; synthetic reference vectors are marked in their source. CI is active on this branch. No release, signing purchase or external contact is authorized. Inspect the final exact APK, dependency licenses and permissions before any separately approved testing. See `docs/ANDROID_RUNTIME_SPEECH_GATE.md`, `docs/ANDROID_READINESS.md`, `docs/MILESTONE_CHECKLIST.md`, `docs/BLOCKERS.md`, `docs/SAFETY.md`, and `docs/HUMAN_TODO.md` for detail; historical sections are superseded by this current status where they conflict.
