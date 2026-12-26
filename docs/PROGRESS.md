> Publication note: historical local report JSON files were omitted from this source snapshot. References to those files describe prior evidence and do not link to available reports.

# Progress

Original scope was Wave 1 (M0–M6, M3.5, M11, and integrated review M11.5). Gate status reflects the verification
available in this environment. The voice, navigation, people, and OCR milestones
belong to Wave 2.

## M0 — Bootstrap

- [x] Set up uv, Nox, Ruff, mypy, and the Linux/Windows CI matrix.
- [x] Load validated YAML with environment overrides and local rotating logs. AT: tests/test_bootstrap.py::test_configuration_overrides
- [x] Add desktop CLI, doctor and state files. AT: tests/test_bootstrap.py::test_cli_entrypoint
- [x] Confirm the full GitHub Actions matrix. [Run](https://github.com/Vedant-Sood/floodlights/actions/runs/50270461084)

## M1 — Input

- [x] Define portable sensor, hazard, and announcement types.
- [x] Implement OpenCV live/file capture and mono microphone/WAV windows.
- [x] Test bounded queues and the shared replay timeline. AT: tests/test_sources.py

## M2 — Alert output

- [x] Implement arbiter, expiry, cooldowns, clock-face phrasing and severity escalation. AT: tests/test_alerts.py
- [x] Synthesize stereo earcons and add a desktop haptics interface.
- [x] Verify logical preemption of speech with a fake subprocess. AT: tests/test_alerts.py::test_output_cancels_speech_before_critical
- [ ] Verify Piper/eSpeak/SAPI and the 50 ms preemption budget through physical audio devices.

## M3 — Model runtime

- [x] Verify pinned detector, depth and YAMNet weight checksums and licenses.
- [x] Implement local registry and model CLI. AT: tests/test_model_runtime.py::test_registered_sizes_and_unique_models
- [x] Test resumable downloads and ORT provider fallback. AT: tests/test_model_runtime.py

## M3.5 — Integrated CLI

- [x] Exercise the production model, worker, replay, and alert path through the actual CLI.
- [x] Verify generated replay produces a camera degradation announcement. AT: tests/test_pipeline.py
- [ ] Confirm actual audio output on target hardware.

## M4 — Vision

- [x] Integrate YOLOX inference with IoU/Kalman tracking.
- [x] Implement camera bearings, guarded distance and TTC estimates.
- [x] Test cars, obstacles, crowds and signal consistency. AT: tests/test_hazard_scenarios.py
- [ ] Evaluate false alerts and recall on labeled real-world clips.

## M5 — Terrain

- [x] Integrate Depth Anything V2 Small inference.
- [x] Add configured terrain heuristics, temporal persistence and detection overlap filtering.
- [x] Verify generated positive and negative depth examples. AT: tests/test_hazard_scenarios.py::test_synthetic_terrain

## M6 — Audio and fusion

- [x] Integrate YAMNet and retain recent event confidence and RMS history.
- [x] Test sustained alarms and engine approach. AT: tests/test_hazard_scenarios.py::test_audio_two_of_three_and_approach
- [x] Test cross-modal escalation and behavior when audio is unavailable. AT: tests/test_hazard_scenarios.py::test_fusion_escalation_and_audio_loss

## M11 — Robustness

- [x] Wire independent capture/model workers, replay, alert arbitration and failure reporting.
- [x] Test degraded-state timing and recovery, restart limits, and overload transitions. AT: tests/test_health.py
- [ ] Verify capture and acoustic recovery on physical devices. See B-001 and B-002.

## M11.5 — Integrated review

- [x] Revisit safety assumptions and record verification boundaries. See docs/REVIEWS.md.
- [x] Measure model performance on generated input and compare detector candidates.
- [ ] Validate physical output, reference laptop performance, and field accuracy.

## Completed milestone checks

The hardware-independent gates for M1 and M3 through M6 pass locally.
The cross-platform, acoustic, and field verification tasks above remain open.

## Independent Wave 1 review

- Baseline `286a322` passed `uv run --locked nox -s check` on Linux Python 3.11 and 3.12 (39 tests each). All three pinned models downloaded and verified. Physical devices remain unavailable.
- Final locked Nox checks passed on both Linux interpreters (54 tests each). Verified model hashes, generated CLI replay, demo, benchmark, bounded soak and expected no-device errors. Next measure physical delivery and validate stale-result rates on the reference hardware.

- ALSA follow-up on 3fe1653. Locked Nox passed 61 tests. Retest physical device capture, camera startup and critical playback on Linux. See REVIEWS.md.

## Wave 2 — M7 through M10
- Started on local branch phase-2 from reviewed main 3fe1653. Locked baseline check passed 54 tests.
- Verified checksums and ran all three optional ONNX sessions on generated arrays. Added command grammar, saved-route and online adapters, encrypted store and offline OCR.
- Next connect the bounded command worker and CLI, verify failure paths and rerun locked checks. No physical hardware or consented dataset available.
- M7–M10 integrated. The first local speech model performed poorly on fixed windows. Verified the smaller Whisper tiny.en ONNX encoder, decoder and vocabulary and ran synthetic command comparisons. Linux locked checks passed 67 tests. Next exercise final command, failure and privacy tests and complete review.
- M7–M10 desktop checkpoint passed `uv run --locked nox -s check` on Linux Python 3.11 and 3.12 (74 tests each). Generated CLI navigation and interactive OCR completed. Voice matched 16/20 development prompts. Hardware gates remain open. Next validate output and load on supervised hardware.

- Audio compatibility and runtime update on a65eac7. Locked Nox passed 83 tests on each Linux interpreter. See REVIEWS.md. Next diagnose reported camera loss and verify mic, speech and CPU timings under actual load.

- Integrated Phase 2 with cde9fb7. Linux locked checks passed 83 tests on both interpreters, eight pinned files verified and offline GPX and manual route exercises completed. See [device tests](DEVICE_TESTS.md).

- Interactive input follow-up from b25d63a. Locked Nox passed on Linux 3.11 and 3.12 (93 tests each). Generated replay accepted keyboard commands with the microphone off. Next check mic-test and concurrent live input on the laptop.

- Phase 2.1 review branch from 5298df2. Verified two generated chairs, inspected rule candidates and ran 95 tests. Next validate with held-out scenes.

- Cloud review follow-up on d04d843. Rebased onto f37e909, which already fixed detector input and microphone stall timing. Seven further fixes. Locked Nox passed 109 tests on each Linux interpreter. Detector input sanity-checked on three real photos. See REVIEWS.md. Next recalibrate on labeled footage (B-004) and verify Windows startup and a live microphone.

- PR 4 follow-up from 04e1d49 and 13f5596. Fixed queued navigation, depth recovery and microphone continuity. Linux Python 3.12 passed `uv run --locked nox -s check` with 116 tests. Next verify live recovery and delivery under controlled conditions. See REVIEWS.md.

- The Linux microphone branch passed CI on Ubuntu and Windows. Live PipeWire
  checks remain open. Phase 2.2 recorded a generated comparison on Ubuntu
  in reports/detector-development.json. Next evaluate on authorized labels.

- Phase 2.3 at 3e16a13 passed Windows and Linux checks. Linux local
  `uv run --locked nox -s check` passed 139 tests with Tesseract.
  Generated CLI and voice results are in REVIEWS.md. Verify the final
  dispatch guard before advancing to M12. Hardware gates remain open.

## Wave 3 — M12 performance and M13 packaging

- [x] Resume from 5a31935 after four branch CI jobs and the local Linux check (139 tests). Preserve opt-in snapshots.
- [x] M12. Validate labelled scenarios, count dispatches one-to-one and test timing and uncertainty.
- [x] M12. Exercise offline production replay on generated inputs with the real ONNX files and save reports.
- [x] M12. Characterize dynamic 8-bit candidates and document target gaps without replacing the live weights.
- [x] M12. Review the production boundary, rerun checks and integrate after branch CI.
- [x] M13. Check wheel data, isolated command installation and the frozen subprocess entry points.
- [x] M13. Build and smoke-test a Windows one-file artifact in CI with no models or user data bundled.
- [x] M13. Update usage, safety, architecture, provenance and mobile guidance; accessibility testing remains open.
- [x] M13. Exercise generated end-to-end launch and regression checks; track outstanding human gates separately.

- M12 code 877630b passed Linux local checks (161 tests), 95% core and 77% overall line coverage. Windows and Ubuntu CI each ran the generated integration on Python 3.12. Reported throughput and remaining gaps are in PERFORMANCE.md. Next verify the evidence commit and start M13.

- M12 at 5466aca passed [branch](https://github.com/Vedant-Sood/floodlights/actions/runs/50771301763) and [main](https://github.com/Vedant-Sood/floodlights/actions/runs/50771582839) CI. M13 main at 558cabc passed [all four jobs](https://github.com/Vedant-Sood/floodlights/actions/runs/50774697819). Ubuntu Python 3.12 exercised an isolated pipx install and generated replay; Windows Python 3.12 exercised the unsigned one-file executable and generated replay. Python 3.11 packaging steps were skipped. These are synthetic integration checks; physical and release gates remain open. See REVIEWS.md and HUMAN_TODO.md.

- Desktop reliability work on a dirty checkout based on 558cabc passed locked
  Nox (188 tests) on Linux Python 3.12. A 30-second generated CLI soak was
  degraded: four unhealthy cycles, 35 accepted vision results over 22,421 ms
  of estimated replay (1.56/s); audio output was unavailable and results were
  missing or stale. An earlier concurrent-load run recorded a stuck depth
  worker and the child aborted at shutdown. The supervisor and timeout tests
  contain and report such failures; neither run validates a target device.

## Desktop follow-up and integration map

The isolated follow-up starts from PR #5 `23ee830`; see
[the milestone checklist](MILESTONE_CHECKLIST.md) for dependencies, exact
historical CI, implementation status, cross-lane order and remaining gates.
It adds no-fresh-result and live source termination reporting, bounded shutdown
tracking, a proposed Windows worker job, and generated CLI/privacy/OCR tests.
The follow-up has not run the full locked check or exact-head CI. The Windows
job is not yet exercised on Windows and its hard-crash gap remains open.

## Perception evaluation workstream

- Added paired generated stress fixtures and per-case comparison tooling, plus
  deterministic snapshot/voice contention tests. Focused fixture, comparison
  and contention tests passed (1, 3 and 2 tests). Lint and types passed on
  the full-check attempt; pytest completion is unconfirmed. The real snapshot
  probe and full check were stopped by automatic review after unexpected
  Microsoft telemetry connections of unknown payload. Model-backed paired
  results, branch CI and target-device validation remain outstanding. See
  PAIRED_EVALUATION.md. Preserve the existing detector and safety guards.

## Android follow-up (independent gates)

- Android replay baseline `0ff3a9a` passed [Android 15 emulator CI](https://github.com/Vedant-Sood/floodlights/actions/runs/50878309995). This does not test live sensing or alerts.
- Foreground-only sensor receipt diagnostics are implemented on the isolated follow-up branch. See [Android readiness](ANDROID_READINESS.md) for the exact milestone dependencies, remaining acceptance evidence, and human/device gates.
- Do not conflate the desktop M13 packaging checkpoint on main `558cabc` with Android M13, or generated tests with physical delivery or real-world performance.

- Android synthetic decision replay: pure Kotlin interfaces, generated desktop
  subset comparison and bounded simulator are separate from live sensing and
  warning output. See [Android readiness](ANDROID_READINESS.md); the Android
  M3.5/M4 and physical-device gates remain open. Android 15 software-emulator
  instrumentation passed the two replay buttons; it does not validate live
  sensing, warning delivery or the separate permission-dialog gate. See REVIEWS.md.

- Android replay capacity follow-up: priority-aware synthetic queue and cooldown
  history overflow policies record the latest decision and a latched degradation
  count. Nineteen targeted JVM tests and the existing non-overflow desktop
  fixture passed. These simulation choices are not cleared for live warning use.

- Android M3 contract-only follow-up: a three-entry metadata registry, bounded
  offline snapshot verifier and fixture adapter/session lifecycle are independently
  exercised with generated bytes. This does not implement or validate model
  inference, target performance, production provenance, or the wider Android
  software skeleton. See [Android readiness](ANDROID_READINESS.md).

- Android vision fixture contract: normalized finite boxes, explicit orientation
  and approximate bearing, and capture/result generation and freshness checks
  are separate from live sensing, models and warnings. Source-clock integration,
  tracking, inference and physical validation remain open.

- Android relative-depth terrain fixture adapter: bounded relative data,
  desktop central-occupancy parity and explicit unavailable/uncertain/stale
  states are replay-only. The tracker and actual terrain classification remain
  unimplemented; see [Android readiness](ANDROID_READINESS.md).

- Android replay tracker: bounded class-aware last-box IoU association, expiry,
  missing frames and restart handling are fixture-only. Every identity is
  uncertain; desktop Kalman prediction and full tracking parity remain open.

- Android audio fixture contract: overlapping mono window timestamps, bounded
  scores and independent visual/audio evidence are exercised without audio
  capture or alerts. Actual classification, directional fusion, source-clock
  integration and physical validation remain open.

- Android integrated JVM replay harness joins existing model-neutral contracts
  under one fixture clock and generation. Only explicitly injected notices use
  simulated arbitration; model, device and real output integration remain open.

- Android replay output fixture: fake dispatch, completion, preemption, route,
  expiry, cancellation and polled timeout are exercised without device output.
  Real focus, fallback, audible delivery and device gates remain open.

- Android fake-output replay now reserves before simulated dispatch, commits
  cooldown only on acceptance, bounds definite-rejection retries and quarantines
  ambiguous or absent acknowledgment. This remains a fixture policy; no audible
  delivery or field reliability is established.

- Android source-clock fixture: synthetic paired clock samples produce bounded
  intervals and explicit unknown, stale and discontinuity states. Real platform
  timestamp domains, scheduling, suspend and device validation remain open.

- Android launcher exposes a fixed integrated synthetic diagnostic. Its pass
  status is fixture-only; live sensing, inference and audible delivery remain
  open device/runtime gates. See [Android readiness](ANDROID_READINESS.md).

- Android YOLOX Nano arithmetic fixture: bounded generated BGR preprocessing and
  supplied-tensor geometry/NMS decoding are JVM-only preparation. OpenCV numeric
  parity and the separately reviewed real runtime/model path remain open.

- Android Depth Anything fixture preparation: target-shape/RGB normalization,
  supplied relative-plane and percentile handling feed only fake terrain replay.
  At `d1e3b63`, bicubic resizing was unavailable; the later fixture-only
  approximation is separately documented. Real execution and device performance remain open.

- Android YAMNet fixture preparation: bounded generated 16 kHz mono windows and
  supplied 521-class score mapping are independent of model execution. Real
  resampling, inference, microphone clocks and device validation remain open.

- Android typed model-I/O fixture replay joins generated YOLOX, depth and YAMNet
  data through bounded fake sessions and existing tracker/terrain/audio replay.
  It does not implement real inference, runtime shape compatibility or alerts.

- Android launcher exposes a separate background generated model-I/O fixture with
  accessible unavailable/unverified status. It is not live sensing, inference
  or output; exact launcher verification is recorded in the handoff evidence.

- Optional Android M7 text fixture: bounded status/help/repeat/cancel intent
  parsing and keyboard-control values are independently JVM-tested and isolated
  from execution. Live speech, keyboard UI and device/accessibility gates remain.

- Android compared supplied synthetic OpenCV 5.1.0 toy vectors with Kotlin
  fixtures: selected NMS order, RGB normalization and linear depth examples
  matched within documented tolerances; detector resize has 19 one-level
  differences; at `7cada22` depth bicubic was unsupported. See Android readiness
  for the later fixture-only approximation.

- Android depth now has an explicit fixture-only bicubic approximation. Its
  supplied OpenCV toy comparison differs at 31/1,176 values by at most one;
  bit-exact preprocessing, native model integration and device validation
  remain open.

- Android 0.2-diagnostic: vision hazard rules and wording match the desktop on 900
  generated tracks; seven practice earcons match sampled desktop values; typed
  status, help, repeat and cancel are available in the launcher. Generated data
  only. No sensor feeds the rules and no hazard output exists.
- Offline checks: `tools/offline_checks/run.py` covers lint, types, unit tests and
  Android parity fixtures without ONNX Runtime. The one test that must execute a
  real model stays held under B-006.

- Android fixes after an outside review of `b2d9c2a`: floor warnings need fresh object
  results; stuck models are not freed while running; an alert that could not be played is
  tried again after a second; alerts that expire during their tone are not spoken; long
  answers pause to listen; GPX gaps are refused; stopping guidance drops waiting cues; old
  speed is not shown; speech asks for consent; camera-only mode. Generated inputs and one
  phone; no trial with users.

- Android spoken commands use Whisper base.en with Vosk limited to the app's own phrases.
  Commands that start or stop something need both to agree or a spoken yes. Distances use
  the tilt at the moment of the picture. Phone test logs name the app and model files.

- Android says aloud when the camera, floor checks or microphone stop being useful, reminds
  the user while it lasts and says when they work again. Failed starts and heat stops are
  spoken too. Checked with fakes and by stopping the microphone results on one phone; the
  real camera was not covered and no user has tried it.

- Android round of 26 December 2026: sources that stop are restarted a limited number of
  times; the app shows and vibrates when a warning cannot be heard; it measures its own
  stages; desktop rules for sound and picture together were ported; the installed package is
  checked. An independent review found eight problems, all fixed. A quiet room is no longer
  reported as a blocked microphone. On one phone a really blocked microphone, a camera taken
  away and the volume at 0 were reported. Generated voices were played to the phone's
  microphone; see MODELS.md. Horn and siren rules were chosen on public recordings and
  reminders were shortened, because the app cannot listen while it speaks. Milestones that need users, labelled footage, audible timing or
  other phones stay open.
