# Wave 1 review

- Startup and CLI use real model loaders with hash checks. Fake adapters are
  test fixtures. Demonstration explicitly says live sensing is inactive.
- Signal colors never enter the hazard alert path. Mono audio cannot be
  associated with a visual track by timestamp alone. Unreliable distance
  and collision estimates are omitted.
- The first replay exposed an ONNX shutdown failure while daemon threads still
  ran. A bounded shutdown drain fixed the observed crash in subsequent runs.
  A permanently blocked native API may still survive until process exit.
- Stale or out-of-order results are rejected at the processing boundary used
  by the alert loop. Queue overflow and stale-result counts are recorded.
  Capture clock drift and definitive replay timestamps for variable frame
  rate media remain open.
- A failed output path reports separately through the terminal and keeps
  attempting bounded recovery. PortAudio and acoustic output were unavailable
  in the build environment. Test device changes, output buffering, haptics and
  priority deadlines on supported equipment.
- Resource gates remain open. The synthetic checks are deliberately independent
  of physical-device and real-world evaluation requirements.
- The final review removed queued notices when their condition clears, kept
  recovery notices tied to live sources and a viable output path, and added a
  regression test for canceling obsolete health messages without losing hazards.
- The first hosted CI run failed before tests because checkout v4 could not
  fetch the SHA-256 event revision. The workflow uses checkout v6, which
  negotiates Git's object format, and checks the fetched event ref against
  the expected commit before running tests. All four Ubuntu/Windows and
  Python 3.11/3.12 jobs passed after this change.
- A later PR run raced with the PR merge, so its synthetic
  `refs/pull/.../merge` ref was unavailable by checkout time. PR jobs now
  check out and verify the immutable PR head SHA; push jobs use `github.sha`.

## Independent Wave 1 pass

Reviewed main at `286a3228b2bc67f03795db6afe29f8a2614a5650bbeb00ab60c02b4b6aebab99`.
Both supported Python versions passed the original 39 tests locally on Linux.
Checked the CLI and workers, adapters, default configuration, manifest, locked
installation, CI definition, existing reports, documentation and tests.

- Expired input is discarded before inference. Late model outputs cannot
  update the vision tracker, terrain persistence or sound history. Mismatched
  capture stamps are rejected before arbitration. Watchdog freshness uses
  capture age even when the worker responds. A fresh empty result can restore
  processing. It makes no claim about the path.
- File and mixed replays identify recorded alerts. Replay stalls no longer
  describe hardware failure. Poor image quality cannot reset its outage
  timer by alternating darkness and blur. Readiness waits for all enabled
  models and is suppressed during replay or impairment.
- Current sound evidence is required even for two-of-three confirmation.
  A stricter configured threshold also applies to transient horns. Monophonic
  audio stays independent. Opt-in traffic colors stay in diagnostics.
- Profile creation preserves roll. Clipped boxes cannot support calibrated
  ground estimates. Ground-only estimates without object-size evidence stay
  out of speech. Ground contact remains an assumption. Relative terrain
  cannot determine metric distance.
- Missing PortAudio exposed concurrent import failure and an unnecessary
  model startup during sensor loss that outlasted shutdown. Model workers now
  wait for input. Initial loading can still drop samples. The no-device run
  reported both sensor failures and unavailable assistance and exited 1.
  Synthetic device removal tests exercise cleanup and retry. Speech failures
  no longer disable earcons. Earcon timing records software stream startup.
- Compared packaged AudioSet indices against the upstream YAMNet class map.
  The three pinned HTTPS models passed size and digest checks. The third-party
  inventory contained the checked locked distribution hashes. The Python
  offline guard also runs in the speech child. Native egress, optional Piper
  assets, build isolation dependencies, mutable CI action tags, accelerator
  installs and the Windows shim's license still need separate review.

The existing benchmark and soak JSON both identify revision `843779a`,
which is absent from the current main history. Attribution to `68bd5cc`
cannot be established from those files. Keep them as historical evidence.

## ALSA capture fallback on 3fe1653

Reproduced invalid sample rate with simulated devices. Retried formats on
the selected input only, preserving 100 ms reads and 16 kHz mono model input.
Locked Nox passed 58 tests on Linux Python 3.11 including native 16 kHz,
48 kHz mono, 44.1 kHz stereo, alias rejection, overlap and busy input.
Physical capture, timing, stereo phase cancellation and the reported camera
loss remain unverified. ALSA can print initial format errors during negotiation.

## Speech pacing and CPU follow-up

Default speech runs at 150 words/minute. Linux auto uses a cancellable
eSpeak NG process when available without a configured Piper voice. Tokens
are passed through stdin. Earcons use the reported output rate. A tone failure
does not establish speech failure. The CLI continues mirroring notices to text.
The detector normalizes pixels via a lookup table and CPU workers disable idle
spinning. The model, input resolution and thresholds are unchanged. Locked Nox
passed 61 tests on Linux Python 3.11 including identical detector tensors,
simulated speaker rate, speech arguments and critical interruption.
No physical speech, latency, phone or accuracy claim.

## Wave 2 independent integration checks on base 3fe1653

Reviewed command dispatch, confirmation boundaries, stale input, output
priority, offline startup, provider failures, model checks and storage.
Optional tasks run away from the hazard loop but share CPU and audio output.
Keyboard confirmation guards enrollment, deletion and emergency practice.
No crossing permission follows from a route instruction or signal detection.

- Tier A and generated integration tests passed with locked Nox on Linux Python 3.11 and 3.12 (74 each). Map HTTP was simulated.
- Tier B used pinned ORT CPU weights on generated input. Whisper matched 16/20 development prompts. Face sessions ran on arrays without any identity evaluation. Interactive video and WAV replay with GPX and speech disabled read PLATFORM 12 through system Tesseract and reached the example endpoint. An audio failure and depth stall were reported. No acoustic latency was measured.
- Tier C NOT EVALUATED. Windows, remote CI, device loss during speech, accessible field use and real route and person accuracy remain open. See WAVE_2.md for reproduction and BLOCKERS.md for limitations.

## Audio and runtime follow-up from a65eac7

On rejected rate or channel count, retry the same input at supported formats
and convert 100 ms reads to filtered mono 16 kHz. Simulated 44.1/48 kHz
and busy-device checks in test_mic_rates.py. Speaker tones use the output
rate. Linux auto can invoke eSpeak NG directly via stdin to avoid a separate
playback child. Speech defaults to 150 words/minute. Warnings still preempt
ordinary reading. Console copies are retained even when speech works.
Verified the beginning of partial command hops and compared the shortened
Whisper transform against full padding. The same 16 of 20 generated commands
matched. Recognition accuracy on human speech remains unknown.

Locked Nox passed 83 tests on Linux x86-64 Python 3.11 and 3.12.
Generated CPU replay with ORT 1.32 and the same pinned base models, using
`uv run --locked floodlight bench --max-seconds 10`, produced the following
p95 processing times in milliseconds. These short single runs are diagnostic.
They include no labeled field events or measured audible delivery.

| Build | Vision | Depth | Sound |
|---|---:|---:|---:|
| Before CPU changes | 136 | 723 | 30 |
| First CPU change run | 106 | 367 | 54 |
| Final run | 113 | 357 | 47 |

Sound processing was slower in both reruns. A depth stall was still reported.
The detector tensor regression verifies identical normalization and input
resolution. No model or thresholds were changed. The current manifests total
47,011,811 base bytes or 127,525,620 with optional files. This excludes the
runtime, OCR data and platform dependencies. Power, sustained latency,
accuracy, acoustic output, physical sensors and phone deployment remain open.

## Interactive microphone and keyboard follow-up from b25d63a

Reviewed live read activity versus model freshness, cancellation during
recognition, typed confirmation, shutdown and output priority. A microphone
failure or delayed voice result must not suppress typed status requests.
The input probe reports levels and format without persisting samples.
The no-microphone option explicitly announces loss of both sound features.
Console replies remain distinct from spoken delivery. A long OCR operation
or network request can still delay commands. Already running native inference
may complete after cancellation but its reply is discarded.

CLI replay with generated video, --no-mic and practice GPX accepted typed
help, status and next turn. The cloud host lacks audio hardware. The CLI
probe failed explicitly there as expected. The reported quiet microphone,
seated person and chair misses still require supervised device investigation.
No detection thresholds, model weights or collision rules changed.

## Phase 2.1 perception review

Verified detector input against the export card and two generated chairs.
Inspect-view produced chair labels then obstacle candidates on generated
MJPEG. Reviewed crowd suppression, motion, time gaps, clipped inputs, no
signal interpretation and the separation of rule candidates from playback.
The inspection tool is diagnostic only. See PERCEPTION.md for limits.

## Cloud review follow-up on d04d843

Nine findings were confirmed. Main at f37e909 had already fixed two of them,
detector input and microphone stall timing, and its versions are kept. The
tenth, a missing lockfile and tests in CI, came from the partial review branch.

- Independent check of the detector input. The old normalized RGB scored at or
  below 0.003 on three real photos. With BGR 0-255 the adapter found the visible
  people, bus, dog, bicycle and car with plausible boxes. This is a real-input
  sanity check, not Tier C accuracy evidence.
- Offline mode permits a loopback connect only inside socketpair, which the
  Windows event loop needs. Other loopback connects remain blocked. Tested
  with an emulated socketpair on Linux. Windows remains unverified.
- Throttling steps down after 30 s of vision p95 at or below 80 ms. A relapse
  within 60 s doubles the wait, up to 8 minutes. Depth freshness restarts when
  terrain resumes.
- Isolated microphone overflows are counted as mic_input_overflow. Ten in the
  last 20 reads still fail. No live microphone was used.
- Location loss notices survive other speech and are dropped on recovery.
  OSRM arrival modifiers are ignored. Spoken choices accept punctuation.
  OSRM and speech were simulated.
- Terrain persistence and depth staleness allow for the configured rate. At
  the default 5 Hz, streaks now tolerate 1000 ms gaps instead of 750 ms, and
  depth staleness is reported after 950 ms instead of 750 ms.

Locked Nox passed 109 tests on Linux Python 3.11 and 3.12 after rebasing.
Before rebasing, a 10 s generated bench on a 16-thread CPU gave p95 inference times of 15 ms vision, 98 ms depth
and 4 ms audio. This is not a comparison with earlier hardware.

## PR 4 recovery and continuity follow-up

Reviewed 04e1d49 with main at 13f5596. Four new cases reproduced the
navigation queue race, premature depth recovery and mixed microphone windows
at 16 and 48 kHz before the fixes. Seven new cases now cover these failures,
voice capture, repeat and a GPS fix arriving inside a navigation tick.

- Recheck automatic cues and location notices after draining worker replies
  and at dispatch. Revalidate typed and spoken turn requests and repeats.
  This cannot retract words already played.
- Keep the terrain pause active until a fresh capture from the new interval
  is accepted or a specific failure replaces it. Reject depth results from
  before resumption even when their nominal age is within budget.
- Keep the microphone open on isolated overflow. Restart the resampler,
  window overlap and sound confirmation history at the gap. Reject voice
  requests spanning segments. A new window requires 960 ms of continuous
  samples. Frequent gaps can prevent classification and cause stale reports.

Linux Python 3.12 passed locked Nox including 116 tests. Generated video,
WAV and practice GPX ran through the desktop CLI with the pinned detector,
depth and sound models. Typed commands worked. The replay reported a depth
stall and unavailable audio output. Standalone GPX reached the destination
cue. No physical microphone, location receiver or acoustic timing was tested.

## Linux microphone follow-up

The user's device still reports a capture failure. The exact failure on the
latest build is unknown. PortAudio now tries the advertised rate before
alternatives on the same device. Stereo cancellation is checked before mono
conversion. The explicit pw-record path reads raw PCM, checks for stalled
or ended pipes and reaps the child on close. It does not switch recording
devices automatically. The voice check accepts only the status intent,
executes no command and prints no transcript.

Review tests use simulated devices, short pipe reads, EOF, generated stereo
and a stub recognizer. Verify the live PipeWire session, source permissions,
overruns and acoustic output on the laptop. No claim of hardware recovery.

## Phase 2.2 review

Both pinned detectors ran on the same three generated images. Confirmed
matching is one-to-one, malformed boxes are rejected, and repeated timing
samples do not inflate the number of labeled examples. Keep the faster Nano
as the provisional live detector. The comparison script runs offline with
preinstalled models. Removed branch-only provisioning after measurement.

## Phase 2.3 review from 8fef822

Confirmed the model bundle requires an explicit pull and command. The child
checks pinned sizes and hashes and returns only a permitted noun. A result
keeps its frame timestamp, carries information priority and cannot modify
hazards. A request ID invalidates earlier answers queued behind other speech.
The run stops the child on cancel, loss of usable vision or overload.

[Ubuntu replay](https://github.com/Vedant-Sood/floodlights/actions/runs/50651815581)
cancelled a request, retried, answered status while working and continued
reporting the generated chair. One result reached terminal dispatch.
Audio output was unavailable. The [Windows SAPI probe](https://github.com/Vedant-Sood/floodlights/actions/runs/50652218801)
matched all 13 synthetic commands including three snapshot requests.
This measures generated speech recognition only. See MODEL_SELECTION.md
for raw model mistakes. Branch-only provisioning was removed.

On the Linux desktop workspace the expanded Flite test matched 12 of 13
for slt and 8 of 13 for awb. “Check snapshot” worked with both.
“Look closer” and “analyze snapshot” were unrecognized for awb. Keyboard
control remains available. No microphone or speaker was used.

## M12 review

Checked fresh result counts, provider and hash provenance, capture age,
bounded playback, and separation between detected objects and dispatched
hazards. The silent evaluation adapter is used only for evaluation.
No live microphone is opened for missing WAV input. Supplied inputs stay
local. Errors leave previous reports intact. A replay with incomplete
capture failed during development. The revised check names the failure
and allows bounded drain time. Generated CLI replay passed locally and on
both Python 3.12 CI runners. The cloud host still reported stalls and
stale outputs. See PERFORMANCE.md for misses and duplicate warnings.
No signed or unsigned conversion was substituted into a live model slot.

## M13 packaging review

From main 5466aca, tested the installed wheel in a separate Linux pipx
environment on Python 3.12.14. The dependency check passed for 44 packages.
The console resolved all three core model digests. PyInstaller built a
141,883,976-byte local Linux executable. Both installs passed help, manifest
and configuration checks from a temporary directory. The frozen binary
rejected malformed snapshot data and an unknown worker role. Test inputs
did not use a camera, microphone or private enrollment data.

Both Linux programs ran examples/check_replay.py with the real three ONNX
models, generated video, generated WAV, practice GPX and null speech. Both
announced the camera limitation and matched the single drawn chair. Pipx
produced one duplicate and the one-file program produced two. Both reported
two degraded scenarios. Audio output was unavailable. This is integration
evidence only. Review [open checks](BLOCKERS.md) before any physical trial.

## Android synthetic decision replay review

- The new Kotlin simulator accepts fixture indices and timestamps, not camera
  frames. Its only activity integration runs two bundled generated CSV files
  through a replay button and compares a desktop-generated expected trace.
  It has no connection to `AudioProbe`, `ToneProbe`, camera analysis, a model
  runtime, or the desktop hazard or dispatch paths.
- Freshness is checked at input and simulated selection; old generations,
  backwards clocks, future/expired inputs and stale queued notices are not
  delivered. At revision `74cd659`, queue and cooldown history had fixed
  capacities, and full capacities rejected or blocked any new key. The later
  bounded priority policy below supersedes that simulation behavior.
- The synthetic oracle exercises a subset of desktop `Freshness` and
  `AlertArbiter`, including priority, interrupt choice, cooldown and
  escalation. It does not establish complete arbiter, geometry, sensor,
  hazard, model, output or field parity. No model or desktop guard was changed.
- The initial Android-only offline Gradle build passed 21 JVM tests on JDK 17,
  and both desktop fixture scripts passed against generated data. On an Android
  15 x86_64 software emulator, the installed replay activity test passed both
  replay buttons (1 targeted instrumentation test, 77.329 s). The installed
  APK and test APK SHA-256 values were respectively
  `4e9777a07cbace4d1be76ffbc01d9a2d7185fdd3fb5b6a2fce92b7ef680076ca` and
  `a2e89c52605652e5ec68907bcc77b8ed145aad5068de7d122eb13db35d49c569`.
  The known permission-dialog test was not repeated. Physical phone and
  delivered-alert validation remain open, as does exact-head remote CI under
  the separately documented telemetry-related restriction.

- Follow-up failure containment reports a throwing synthetic detector as
  unavailable and rejects a detector result if a restart occurs during the
  call. The subsequent Android-only offline build passed 23 JVM tests on JDK
  17. The installed Android 15 software-emulator replay-button test again
  passed (1 targeted test, 25.624 s) using app APK SHA-256
  `01c23769f8179a4e9556be7e090b0a396c249db6463d2fd6622787f1fbac543b`
  and test APK SHA-256
  `a2e89c52605652e5ec68907bcc77b8ed145aad5068de7d122eb13db35d49c569`;
  both installed file hashes matched. The prior permission-dialog failure was
  not retried, and its device/accessibility gate remains open.

## Android synthetic capacity follow-up

- Expired or stale queued notices are removed before admission. A full queue
  admits a higher severity by evicting the newest lowest-severity notice; equal
  or lower severity is rejected. A rejected observation advances capture order
  and marks the observation uncertain. A full critical queue can still reject
  another critical notice.
- Full cooldown history admits a higher severity by discarding the oldest
  lowest-severity record. This can allow a future duplicate; equal/lower
  severity is blocked. Every eviction or rejection records the action and
  affected keys, increments a saturating decision counter, and latches degradation.
  The record holds only the latest decision, and repeated blocked pops count
  repeatedly. Restart clears the record and counter. Clock failure clears queued notices
  while preserving the degradation record until restart.
- These are bounded simulation choices, not a production safety design. The
  desktop arbiter has no corresponding queue/history capacity, so parity is
  asserted only for the existing non-overflow fixture. Detector failures,
  critical saturation, equal-priority rejection and expiry are separately
  covered by Kotlin tests. The simulator is not connected to real warnings.
- The targeted Android-only `SyntheticPipelineTest` run passed 19 tests on JDK
  17 with Gradle offline. Both generated desktop fixture scripts passed. This
  follow-up did not run Android instrumentation, the previously flaky
  permission dialog, a full desktop check, remote CI, models or physical devices.

## Android offline artifact and fixture-session review

- The Android metadata CSV mirrors the three desktop core IDs, hashes and
  sizes; the FP32 detector identity remains unchanged. The metadata checker
  reads only repository text. No model bytes, URLs, downloads, native model runtime
  sessions or live hazard wiring were used.
- The verifier rejects unknown, missing, size/hash-mismatched, oversized and
  unreadable inputs, and copies verified bytes into a bounded private snapshot
  before exposing a read-only stream. A fake adapter checks the complete
  identity before opening and exercises deterministic immutable fixture data.
  Session close, evaluation/open failures, unavailable/unsupported states,
  reentry, close failure and concurrent call/close ordering are tested. An
  initial test exposed recursive reentry; the wrapper now returns `Busy` and
  avoids returning success after a reentrant close.
- The offline Android-only Gradle JVM suite passed 41 tests on JDK 17,
  including 13 new artifact/session tests. The metadata comparison, both
  generated desktop fixture scripts, and Ruff checks passed locally. No
  Android instrumentation, full desktop check, or remote CI ran for this change.
- Registry authenticity, app-private path race protection, aggregate memory,
  hard timeouts/cancellation and native runtime resource release remain open.
  Neither the snapshot cap nor fake-session tests validate an execution provider,
  model input/output semantics, physical performance or any hazard behavior.

## Android vision and source-clock fixture review

- A portable fixture contract validates normalized image coordinates and
  clockwise rotation, with approximate camera-relative bearing positive right.
  Missing calibration and unsupported/mirrored inputs remain explicit. The
  shared generated fixture is compared to the desktop pure geometry rule.
- A single-caller, one-pending-input fixture clock tracks capture/result order,
  generation, missing, invalid and stale evidence. It assumes one nonnegative
  monotonic time domain and needs caller polling, actual camera clock mapping
  and integration review. Empty output is fresh evidence, not proof of absence.
- The offline Android JVM suite passed 51 tests, including 10 vision tests.
  The desktop geometry fixture and Ruff checks passed locally. No instrumentation,
  full desktop check or remote CI ran for this change.
- These checks do not exercise camera pixels, native inference, hazard
  classification, audio output, device accessibility or physical performance.

## Android terrain adapter fixture review

- Bounded relative inverse-depth snapshots, single-caller source-clock replay,
  missing/unavailable/stale/invalid evidence and synthetic candidates are
  explicitly nonmetric and uncertain. The central-box overlap rule matches
  the desktop geometry for the generated boundary fixture; it is not a physical
  obstacle finding. Candidates cannot produce alerts or a safe/clear state.
- Desktop terrain normalization, persistence and classification and its Kalman
  tracker were not ported. Fixture adapter timeout, source clock mapping,
  actual models and device evidence remain open.
- The offline Android JVM suite passed 59 tests, including eight terrain
  fixture tests. The desktop occupancy fixture and Ruff checks passed locally.
  No instrumentation, full desktop check or remote CI ran for this change.

## Android tracking fixture review

- Single-caller replay implements bounded class-aware greedy last-box IoU
  association, 700 ms expiry and deterministic tie order, with missing/empty
  frames, capacity and restart states. Every ID is uncertain. The shared desktop
  fixture covers stationary single-detection cases and expiry only; desktop
  Kalman prediction, history and full output semantics are not implemented.
- The first synthetic crossing fixture incorrectly assumed a decimal floating
  point tie; it was corrected to exactly representable coordinates before the
  final run. Crossing and duplicate tests prove deterministic fixture handling,
  not real identity continuity. No model, live alerts or device tests are used.
- The offline Android JVM suite passed 67 tests, including eight tracking
  tests. The stationary desktop fixture and Ruff checks passed. No
  instrumentation, full desktop check or remote CI ran for this change.

## Android audio evidence fixture review

- One-pending-window mono replay distinguishes missing, unavailable, stale,
  invalid and observed scores without treating a low score as silence. Windows
  can overlap but must have increasing boundaries and sequences; direction is
  unknown and a restart is required on source discontinuity.
- Independent fixture records retain visual severity without claiming a shared
  source from timing. Desktop directional fusion and AudioSet filtering were not
  ported. The generated zero-sample fixture checks the desktop window timestamp
  rule using a stub for its unavailable, unused soundfile import; no audio input
  file, native model runtime, microphone or warning output was exercised.
- The offline Android JVM suite passed 77 tests, including ten audio tests.
  The desktop window fixture and Ruff checks passed. No instrumentation, full
  desktop check or remote CI ran for this change.

## Android integrated replay fixture review

- The pure JVM harness connects fixture vision freshness to terrain and tracker,
  keeps audio evidence independent, and permits only explicitly injected notices
  to enter the simulated priority queue. Fake session packets are lifecycle-only
  and are never decoded as detector or alert output.
- Missing/stale data, bounded queue and tracker capacity, cancellation,
  restart, old generations and clock failure are exercised by generated
  fixtures. The caller must provide one clock domain; no device source clock or
  in-flight cancellation of a blocking adapter is implemented. No native model,
  physical sensor, actual warning output or application-launcher test is implied.
- The final offline Android JVM suite passed 85 tests, including eight integrated
  tests. An initial build had test-source Kotlin compilation errors that were
  corrected before the passing run. No instrumentation, full desktop check or
  remote CI ran for this change.

## Android simulated output fixture review

- A fake sink is linked only to explicitly injected synthetic notices through
  the existing priority arbiter. Higher-priority preemption, route recovery,
  expiry, timeout, completion, cancellation, failure and old-generation
  callbacks are explicit. Polling is required; blocking delegates have no hard
  timeout. At revision `f5bd0e3`, selection/cooldown was recorded before sink
  outcome; the later reservation policy below supersedes that output behavior.
- An uncertain cancellation or dispatch blocks further fake dispatch until a
  successful fake reset. No actual route, audio focus, TTS, audio, vibration or
  audible-delivery measurement is performed.
- The final offline Android JVM suite passed 95 tests, including ten simulated
  output tests. The desktop decision fixture passed for its existing arbiter
  subset. An initial test-source nullable-token compile error was corrected.
  No instrumentation, full desktop check or remote CI ran for this change.

## Android simulated reservation follow-up

- The fake-output replay path reserves before dispatch. Fake acceptance commits
  cooldown; definite rejection allows one explicit recovery retry, then the
  entry is quarantined. Ambiguous, absent or throwing acknowledgments are
  quarantined immediately and block output; late callbacks do not resolve them.
  A preemption cancellation failure releases the undispatched reservation.
- Quarantine is bounded by queue capacity and freshness/expiry; duplicate keys
  are rejected while retained. A rejected non-quarantined lower priority entry
  can be evicted by a higher priority entry, and later reinjection is a new
  budget. A queue full of quarantined entries can reject urgent events. This is
  a replay policy, not a real-world delivery or safety guarantee. The standalone
  desktop-parity immediate-pop path is unchanged.
- The final offline Android JVM suite passed 103 tests, including eight new
  reservation-policy tests. The existing desktop decision fixture passed for
  its documented subset. No instrumentation, full desktop check or remote CI ran.

## Android synthetic clock-map fixture review

- Fixture boot and monotonic domains are distinct; paired sample brackets and
  tolerance yield intervals rather than assumed exact offsets. Backwards and
  excessive discontinuity latch until restart, with stale/missing mappings and
  overflow handled explicitly. Only a zero-width fixture mapping can feed the
  existing exact-millisecond replay harness without a separate adapter.
- Same-rate behavior is a test assumption, not measured CameraX, AudioRecord,
  suspend, device clock drift or scheduling precision. No physical sensors or
  device timestamps are used.
- The focused Android-only offline JVM run passed eight clock-map tests on JDK
  17. The full JVM suite, instrumentation, full desktop check and remote CI were
  not run for this change.

## Integrated launcher diagnostic checkpoint

- At the preceding `4ed34f3` head, the aggregate Android-only offline JVM suite
  passed 111 tests. The added fixed synthetic launcher scenario passed in the
  offline JVM suite, which then passed 112 tests; debug app and Android test
  APKs assembled from cached dependencies. Any exact-head launcher result is
  recorded in the accompanying handoff evidence, not inferred from this build.
- The scenario uses generated fixture data and a fake sink. It does not start
  camera or microphone, run a model or make an audible output. No physical
  phone or field behavior is validated.

## Android YOLOX Nano fixture checkpoint

- The fixture-only Kotlin adapter uses the pinned 416×416 BGR/NCHW padding and
  supplied 3,549×85 tensor shape, stride-grid decode, score thresholds and
  per-class fixture NMS. The launcher synthetic diagnostic runs generated
  pixels/tensor through it; no frame or model output is read from a device.
- Android-only offline Gradle JVM tests passed 119 tests, including seven new
  adapter tests. The independent generated geometry reference and Ruff checks
  passed. OpenCV was not installed, so resize rounding and NMS parity were not
  independently checked against OpenCV. There is no ONNX runtime or model
  execution; any Android emulator launcher result is preserved separately in
  the handoff evidence for the exact revision.

## Android Depth Anything V2 fixture checkpoint

- Generated already-resized BGR fixtures exercise desktop target-size and RGB
  normalization formulas. Supplied single-plane fixtures exercise 96×54 linear
  arithmetic and per-frame percentile normalization; flat and invalid planes
  are withheld from fake terrain replay. Stale and old-generation outputs do
  not reach the terrain adapter. At `d1e3b63`, bicubic input resize was unsupported.
- The Android-only offline JVM suite passed 127 tests, including eight depth
  tests. The independent generated formula fixtures and final Ruff checks
  passed. An initial Ruff line-length issue was corrected. OpenCV was absent;
  no ONNX runtime, model, camera, device or remote CI was used.

## Android YAMNet fixture checkpoint

- Generated, contiguous 16 kHz mono samples exercise 15,360-sample windows,
  7,680-sample overlap, exact synthetic sample-index timing and restart on loss.
  Supplied `[rows,521]` fixture scores are mapped by local pinned labels using
  per-class maxima; selected rows/classes and values have stricter fixture bounds
  than the desktop adapter. Missing input is unavailable, not a zero score.
- The Android-only offline JVM suite passed 136 tests, including nine YAMNet
  tests. The initial run failed because the test expected 22 local labels; the
  pinned map has 23 and the assertion was corrected. Generated references,
  desktop window timestamp fixture and final Ruff checks passed. No microphone,
  resampler, ONNX runtime, weights, device, full desktop check or remote CI ran.

## Android typed model-I/O fixture integration

- Bounded one-shot fake sessions bind model kind, fixture generation, sequence,
  timestamps and input shape to supplied tensors. YOLOX fixture boxes feed the
  existing tracker, normalized non-flat relative-depth goes to fake terrain,
  and YAMNet scores feed independent audio evidence. No sensor evidence creates
  a notice; only separately injected synthetic notices reach arbitration.
- Invalid, missing, stale, old-generation, unsupported and capacity states are
  explicit. Depth is gated to the registry's 126×224 shape and already-resized
  pixels; eight issued PCM windows and 64 decoded boxes are the fixture caps.
  These fake-session checks neither execute models nor establish real runtime or
  OpenCV compatibility. Their separate generated images are not proof of a
  common physical frame.
- The final Android-only offline JVM suite passed 147 tests, including 11 typed
  integration tests; the debug APK assembled from cached dependencies. An
  initial build had two test-source Kotlin smart-cast errors, corrected before
  the passing run. At `a516b65` the new harness was not invoked by the launcher; no launcher,
  emulator, native model, real sensor, full desktop check or remote CI ran.

## Generated model-I/O launcher checkpoint

- The launcher exposes a separate generated-input/fake-session scenario on a
  background executor with an accessibility live-region status. It explicitly
  reports the real model runtime unavailable and live detection/audible output
  unverified. No sensor, model, speech or audio output is activated by it.
- The offline Android JVM suite passed 148 tests and both debug APKs assembled.
  An initial build had two nullable Kotlin calls corrected before the passing
  run. Exact-head launcher instrumentation is recorded separately in the handoff
  evidence; a build alone is not a launcher result.

## Android M7 typed command fixture checkpoint

- A bounded text-only fixture recognizes status, help, more help, repeat and
  cancel without executing commands. It exposes explicit keyboard-control
  values and unknown, ambiguous and malformed results. OCR, speech, sensors,
  navigation and live output are not connected. Typed/generated provenance is
  a caller assertion, not a security boundary.
- The Android-only offline JVM suite passed 155 tests, including seven command
  fixture tests. A generated safe-phrase subset matched the pure desktop parser;
  fuzzy matching, full Unicode casefold and ambiguous/malformed behavior are not
  parity claims. Final Ruff checks passed. No emulator, microphone, model,
  full desktop check or remote CI ran.

## Supplied OpenCV toy comparison

- User-supplied reference JSON SHA-256
  `0f737b381ae6d98e153d7a0b45674fb90bddabbe377b82d68fd0eb7e71bd4f69`
  reports OpenCV 5.1.0/NumPy 2.5.5 and isolated generation; its generator was
  not executed here. The preserved reference contains only generated toy data.
- Four focused Android-only offline JVM tests passed. Kotlin's toy detector
  resize differs at 19 of 192 channel values by at most one level; NMS class/tie
  order matched the supplied five-box example. Depth dimension rounding, RGB
  normalization and 6×4/96×54 linear output samples matched within 2e-6;
  at `7cada22` bicubic input resizing was unsupported. These are not full tensor or
  pinned desktop-version parity claims. No OpenCV, ONNX, model, sensor, emulator,
  full desktop check or remote CI was run locally for this comparison.

## Android depth bicubic fixture approximation

- An explicit generated-input-only preparation path uses 4×4 cubic convolution
  with `a=-0.75`, pixel-center mapping, replicated edges, double accumulation,
  half-up integer rounding and unsigned 8-bit saturation. The prior
  `prepareUnresized` unsupported gate remains; no production runtime or camera
  path is enabled.
- The supplied OpenCV 5.1.0 toy vector differs in 31 of 1,176 BGR channel
  values, each by one level. Normalized values match that vector within 0.018;
  identity, constant, saturation, invalid-input and fake terrain replay tests
  also passed. This is not bit-exact or general OpenCV/pinned-version parity.
- The focused Android-only JVM run passed three tests and the aggregate offline
  suite passed 162 tests. No local OpenCV import, model runtime, weights, sensor,
  emulator, full desktop check or remote CI ran.
