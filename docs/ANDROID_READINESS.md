# Android milestone and evidence checklist

This is an experimental diagnostic app, not an assistive release. Floodlight
supplements a cane or guide dog and is never a route-safety or crossing
authority. Test only in a supervised, stationary setting away from traffic.
Silence and synthetic replay success are not evidence of a clear path.

## Current state, December 2026

The app now runs real object, depth, sound, reading, room and speech models on a phone.
See the [Android README](../mobile/android/README.md) for what it does and
[PERFORMANCE](PERFORMANCE.md) for phone timings. No milestone below is complete. In particular:

- Phone checks were run on one phone by the developers. Test logs now name the app file and
  model files by SHA-256; older results are tied to a commit only by the written notes.
- The emulator tests on GitHub have no model files, so tests that need models end early there.
- The one microphone trial of spoken commands understood 0 of 3, with an earlier model. The
  present pair of recognizers has not been tried that way. Spoken commands are not reliable.
- The room rule was tuned on the same photos used to check it. No separate test exists.
- Object speed was below the goal of 10 results per second.
- Distances in paces use the tilt at the moment of the picture and assume a level floor. They have not
  been compared with a tape measure.
- B-006 is open. The phone's speech engine and Windows have no network evidence.

The sections below are older and describe the revisions they name.

## Status and source of evidence

- **Implemented and exercised:** the `0ff3a9a` Android branch implements only
  timestamp merge and freshness replay. Its [Android CI run](https://github.com/Vedant-Sood/floodlights/actions/runs/50878309995)
  built and exercised the installed launcher activity on an Android 15 emulator.
  The input was generated. This did not test live sensing or warnings.
- **Implemented, locally exercised:** this follow-up adds foreground camera and
  microphone receipt diagnostics, a receipt-health state machine and a
  process-wide microphone cleanup lease. JVM checks and a debug build exercise
  software logic, not a physical sensor. A
  user-initiated tone probe requests transient focus and stops on focus loss
  or backgrounding; it is not integrated hazard output or speech preemption.
  See the revision-specific handoff for installed-app results and exact tests.
- **Ready for review:** none of the Android *milestones* below is complete.
  A separate Kotlin synthetic decision fixture now exercises a narrow desktop
  freshness/arbitration subset through the replay button; it has no live sensor,
  model or alert-output connections. A second launcher diagnostic runs the
  generated three-model I/O fixture with fake sessions. It does not complete
  M3.5 or M4, and its exact-current-head launcher execution is unverified.
  The diagnostic slice is a review candidate only after its actual app entry
  point and failure cases are exercised on the exact revision and a reviewer
  accepts the documented limitations. A successful synthetic test does not
  close a device or model gate.
- **Human/device gates:** no physical phone, delivered output, screen-reader
  session, representative labels, phone battery/thermal/RAM data, or supervised
  device trial has been verified. See [HUMAN_TODO](HUMAN_TODO.md).

`work.md` names the desktop milestones, `SPEC.md` amends their order and safety
boundaries, and [PROGRESS](PROGRESS.md), [CAPABILITIES](CAPABILITIES.md) and
[BLOCKERS](BLOCKERS.md) describe desktop status. The checklist below maps the
same identifiers to independent Android acceptance; desktop completion does
not close an Android gate. Existing historical progress entries describe their
own revisions and test environments.

The current foreground capture integration and proposed perception handoff are
specified in [ANDROID_LIVE_CAPTURE](ANDROID_LIVE_CAPTURE.md). It remains held
without real inference or spoken warnings; receipt metrics do not establish
capture-time freshness or model performance.

## Core dependency order

M1 input + M2 output + M3 model runtime → M3.5 actual-app integration → M4
vision, M5 terrain and M6 sound/fusion → M11 robustness and M11.5 integrated
review → M12 measurements → M13 packaging. M7 voice and the later M8/M10
extensions depend on the core loop and its interruption budgets; they are not
prerequisites for the first core build. Each arrow requires its evidence and
failure paths, not just an API call.

## Milestone acceptance

- [ ] **M1 — inputs and replay.** Implement explicit camera/mic permissions,
  source selection, lifecycle, bounded latest-only queues and error/recovery
  states. Convert or validate camera and audio *capture* timestamps against one
  monotonic clock; reject old generations and stale or future samples at both
  inference and dispatch. Cover rotation, crop/mirror, negotiated formats,
  zero reads, overruns, disconnect, suspend, permission revocation and source
  switch using deterministic tests and installed Android 15 tests. Compare
  portable replay decisions with desktop fixtures, including ties, restarts and
  stale/late input. Then verify the same failures on supervised target phones.
  Current receipt-time diagnostics discard samples and cannot establish capture
  freshness or a functional hazard input.
- [ ] **M2 — output.** Implement an independent bounded earcon path, speech
  cancellation/preemption, audio-focus loss and recovery, headset/Bluetooth/call
  route changes, mute/failure reporting, haptic capability and accessible
  fallback states. Test priority, expiry, interruption and unavailable output
  with fakes and Android instrumentation; independently measure actual audible
  delivery, missed warnings and tactile perception on each target route. API
  success alone is not evidence of delivery. A diagnostic tone and the seven
  desktop earcons, as user-started practice sounds, are present with focus, mute
  and backgrounding handling. While Assist runs, the app now tells the user when
  spoken warnings cannot be heard (media volume off, another app or a call using
  the sound, or no working voice) by five quick vibrations, on the screen and
  through a screen reader. It never changes the volume. A warning cut off by
  another app is offered again only while fresh. This does not show that a
  warning was heard. Headsets, Bluetooth, calls and the feel of the vibration
  are untested, and a very low volume is not reported.
- [ ] **M3 — model runtime.** Before adding a native runtime, resolve the
  unattributed telemetry concern without repeating denied operations. Verify
  offline behavior at the OS boundary, runtime build/provenance/licenses,
  app-private storage, integrity and deletion. Pin the desktop FP32 YOLOX Nano
  detector and existing sound/depth artifacts and input/output contracts;
  compare preprocessing, postprocessing, class maps and operators against
  desktop on generated/licensed fixtures using the real runtime. Record hashes,
  provider placement, memory and failures. Do not use the existing INT8
  candidate as a replacement without representative calibration and held-out
  evidence. ONNX Runtime and the models run on one phone; the runtime questions
  in BLOCKERS.md remain open.
- [ ] **M3.5 — integrated entry point.** From the installed launcher, run
  generated replay through the *same* capture normalization, actual model,
  health, arbitration and output paths used by live mode. Assert expected
  outputs, timestamps, degradation, clean shutdown and offline behavior; use
  fakes separately to inject failures. The present timestamp and typed-model
  diagnostics use generated inputs and fake sessions, not real models or the
  live path. Record APK hash, revision, input hashes and Android/ABI.
- [ ] **M4 — vision.** Port detector, tracker, corridor, bearing, guarded
  distance/TTC and stale-result rejection. Preserve clipped/unknown geometry
  guards and keep signal color diagnostic-only. Compare intermediate tensors
  and final alerts against desktop fixtures; independently evaluate per-class
  recall, false, duplicate and late alerts on held-out representative labeled
  material before any accuracy claim. Calibrate each lens, crop and mount.
  The uncalibrated vision hazard rules and their wording are ported and match
  the desktop on 900 generated tracks. Tracker and alert-choice rules match the
  desktop on random generated cases. This is not evidence of accuracy.
- [ ] **M5 — terrain.** Port relative depth and persistence/overlap rules;
  compare generated positive and negative fixtures to desktop. Characterize
  curbs, stairs, overhangs and failures on separately authorized labeled data.
  Relative depth is not metric distance and unknown terrain is not clear ground.
  Terrain and floor-object rules match the desktop on random generated planes,
  using its 32-bit medians and its 1,000 ms limit between results.
- [ ] **M6 — audio/fusion.** Port YAMNet preprocessing and window/timestamp
  logic and verify real-model fixtures, 2-of-3 event history, overflow resets,
  mono direction unknown, sound loss and association guards. Compare fusion
  and dispatch to desktop; missing audio must never de-escalate vision. Measure
  independent event-to-delivered-output latency and missed/false alerts.
  The desktop fusion rule is ported and matches on 2,000 generated cases. One
  microphone gives no direction, so camera warnings are never raised, lowered or
  removed by sound. Losing the microphone keeps waiting camera warnings.
  A generated horn played near one phone was missed when quiet or during the app's
  own speech, and took about 2 to 4 seconds otherwise; see PERFORMANCE.md. The rules
  now differ from the desktop on purpose, after a test on real recordings; see MODELS.md.
- [ ] **M11 — robustness.** Independently supervise capture and inference,
  report unavailable/degraded/stale states, bound restart attempts and queues,
  discard pre-restart results, preserve critical work under load, and recover
  only after fresh data. Inject blocked, dark, stalled, revoked, disconnected,
  crashing, slow and overloaded sources, audio-focus loss and process restart.
  Test repeated stop/start and lifecycle transitions through the installed app.
  The 500 ms receipt watchdog of the sensor checks reports diagnostics only.
  During Assist, a camera, floor check or microphone that stops giving results is
  restarted up to three times with growing delays, without stopping the others.
  If that does not help it stays off and the app says so. A model that never
  returns cannot be stopped safely; the app says so and the other checks go on,
  except that floor warnings need object detection. A slow model or a covered lens
  is reported, not restarted. Injected with fakes; see PROGRESS.md for the phone.
- [ ] **M11.5 — integrated review.** Review all production paths, safety and
  privacy assumptions and independent failure injection. Confirm snapshots,
  location, signal colors and optional work cannot gate or suppress hazard
  output. Review usable degradation with screen-reader users only in an
  authorized supervised session. Record unresolved gaps and evidence limits.
- [ ] **M12 — performance/evaluation.** With exact APK, model/provider and
  dataset hashes, collect startup, per-stage p50/p95, delivered-alert latency,
  frame rate, stale-result rate, memory, CPU, thermal and battery measurements
  under concurrent load. Report missed, false, duplicate and late alerts with
  denominators and frozen labels; compare the original `work.md` targets and
  document gaps. Run supervised stationary budget-phone protocols and separately
  authorized held-out evaluation; generated fixtures do not establish accuracy.
- [ ] **M13 — package/document.** Verify clean installation and launch on
  supported Android versions; offline permissions/privacy, backups, licensing,
  accessible instructions, model provenance, signing and exact-head CI. Record
  all device and human gates, and perform no release without separate review.
  Unit tests check the merged manifest, the backup and transfer exclusions,
  palette contrast and that the packaged notices list every release library.
  Phone tests check labels, target size and large-text layout. Emulator checks run on
  Android 8, 10, 11 and 15 without the models. Android 9 is untested because its
  emulator crashes when the camera opens. TalkBack review
  with users, gaps in the library licenses, signing and installs on other Android
  versions remain open.

## Later extensions

- [ ] **M7 voice:** after core M1–M6/M11 and M2 preemption, add explicit
  push-to-talk, local ASR and deterministic command grammar, bounded/cancellable
  execution and accessible alternatives. Test noisy input, speech interruption,
  permissions, failure and supervised accessibility. It cannot delay or control
  core hazard decisions.
- [ ] **M8 location/navigation:** after the core loop and accessibility review,
  add age/accuracy-qualified location and saved routes, then separately review
  provider terms, cost, consent and offline behavior before any online mode.
  No crossing judgment or route-safety assertion.
- [ ] **M10 OCR and optional description/VLM:** only after bounded scheduling,
  cancellation and core performance are demonstrated. Use generated/licensed
  text and explicit on-device tests; optional descriptions cannot affect core
  alerts. Any VLM requires separate runtime/privacy and resource review.
- **M9 biometrics is excluded from the initial build.** Any future work requires
  separate authorization, consent, storage/deletion design and evaluation;
  no biometric inputs belong in Git.

## Synthetic decision skeleton limits

The Kotlin `SyntheticDetector` receives only fixture indices and timestamps.
The replay pipeline models bounded freshness, expiry, priority, interrupt
choices, cooldown, restart generations, capacity and unavailable/uncertain
states. A synthetic detector exception reports unavailable without erasing a
previously queued fresh notice. At queue capacity a higher severity replaces
the newest lowest-severity entry; equal or lower severity is rejected. At
history capacity a higher severity replaces the oldest lowest-severity record;
equal or lower severity blocks selection. A critical event can still be rejected
or blocked by existing critical entries, and evicting cooldown history can
permit duplicates. The most recent overflow action and affected keys plus a saturating decision
count are recorded, and degradation remains latched until restart. Repeated
blocked selections count repeatedly; this is not a unique-event counter or an
overflow audit log. Expired and stale
queued entries are pruned before admission. Previously queued fresh notices are
not erased solely by a later unavailable state. These policies require separate
safety design before production use. It is not an implementation of the desktop
vision, geometry, tracking, fusion, audio, or complete alert arbiter. In
particular, distance-based cooldown bypass and production output are absent.
`decision_desktop_fixture.py` regenerates the expected trace using the actual
desktop `Freshness` and `AlertArbiter` for the documented fixture subset.
A successful synthetic comparison cannot validate recall, a camera, a phone,
warning delivery or a safe route.

## Offline artifact and fixture-session contract

The Android metadata inventory mirrors the three desktop core IDs, SHA-256
values and sizes; it contains no model bytes or download locations. A bounded
local verifier resolves a registered identity, reads an already-provisioned
app-private file or supplied offline stream into a private snapshot, and checks
exact length and digest before returning it. Unknown, missing, corrupt, too
large and read-failure states are distinct. The 48 MiB per-snapshot cap is not
an aggregate memory budget; snapshot memory is garbage-collected and is not
explicitly wiped. No real model was read in these checks.

The metadata must itself come from a trusted build: a digest is not a signature
or proof of provenance. Canonical path checking is not an adversarial filesystem
confinement primitive, and concurrent path changes remain a platform-review
concern. Local app-private storage, manifest authenticity, race resistance and
OS-level offline behavior remain open. The supplied stream and fake-session
interfaces do not enforce a wall-clock deadline or cancel a blocked delegate.
An adapter owns and cleans partial resources until it returns a fresh, uniquely
owned session; the wrapper serializes calls, rejects reentry and records close
failures, but cannot forcibly release a blocked or faulty runtime. No real
model adapter, execution provider or preprocessing contract is supplied.

The independently tested registry and session skeleton closes only this narrow
contract gap. The larger Android skeleton is not complete: portable vision,
terrain, audio/fusion, production output/preemption, source-clock integration,
and end-to-end replay still need implementation and review. Native runtime
selection and model execution remain blocked on the separately documented
telemetry investigation and independent validation.

## Vision fixture coordinates and source clock

The pure Kotlin vision contract carries normalized finite boxes and capture/result
identities, without images, detector labels or hazard output. Clockwise rotation
maps source coordinates to upright coordinates (x right, y down); bearing takes
an already upright, unmirrored x and is camera-relative, positive right. A
horizontal-field-of-view calculation is explicitly approximate. Missing
calibration is unavailable; mirrored inputs and other calibration models are
unsupported. This is not a camera calibration, mount pose, world direction,
distortion correction or distance estimate. `vision_desktop_fixture.py` checks
the bearing fixture against the existing pure desktop geometry function.

The single-caller fixture clock requires one shared nonnegative monotonic
millisecond domain. It tracks one pending capture; a newer capture supersedes
it. A result must match the current generation, sequence and capture time, and
its timestamp must be between capture and observation time and increase across
results. Empty results are fresh evidence, distinct from missing results. Age
is measured from capture and expires inclusively after the configured boundary;
a backwards observation clock latches invalid until restart. Restart increments
the generation and invalidates old work. The caller must poll to detect expiry,
and must map actual source clocks and handle suspend, clock resets, duplicate
frames and concurrency before any integration. Freshness is not evidence of
correct inference or safety.

This is a fixture contract, not a camera pipeline, tracking, terrain, audio,
fusion or production warning implementation. End-to-end replay, model adapters,
real source clock mapping and physical verification remain open.

## Relative-depth terrain fixture adapter

The terrain replay contract stores a bounded, immutable finite plane of
uncalibrated relative inverse-depth values: higher means nearer within that
plane only. It assumes upright, unmirrored normalized coordinates. Values have
no metric units or validated cross-frame scale. The one-pending-capture vision
fixture clock governs missing, stale, invalid and restarted streams. The
adapter is skipped when depth is absent or a supplied box overlaps the desktop
central region at y=0.62; this geometric overlap is not proof of a physical
obstruction. The exact central-occupancy rule is compared with desktop logic by
`terrain_desktop_fixture.py` on generated boxes.

An adapter can return unavailable, uncertain or a named synthetic candidate;
all candidates remain uncertain and there is no clear/safe result. The wrapper
is single-caller and does not impose a timeout on a blocking adapter. These
fixtures do not implement desktop depth normalization, persistence, terrain
classification, tracking or model inference, and they cannot drive alerts.
No thresholds were tuned from fixtures. Real source clock mapping, calibration,
model integration, physical validation and separate safety review remain open.

## Detection-to-track fixture

The single-caller replay tracker uses normalized finite boxes and a bounded
64-detection/64-track state. As in the desktop, it matches equal categories by
IoU >= 0.25, greedily sorted by descending overlap, track ID and detection
index, and expires a track after more than 700 ms since its last observation.
New tracks have increasing IDs within a generation. A missing frame differs
from an observed empty frame, but neither refreshes tracks. Time is a single
nonnegative strictly increasing capture clock; a duplicate or backwards time
invalidates and clears tracking until restart. Restart increments generation,
clears state and prevents old-frame results from changing it. Capacity drops
unmatched new detections and explicitly reports how many were rejected.
The tracker cannot measure delivery latency from capture timestamps alone;
the caller must independently reject stale frames before submission.

All IDs are uncertain temporary associations, particularly under crossing,
occlusion and duplicates. This fixture now uses the maximum of last-observed
and predicted-box IoU. Four independent two-state position/velocity filters
mirror the algebra of the desktop's block-diagonal 8-state Kalman configuration:
initial covariance 0.02, process noise 0.001 per observed frame prediction and
measurement noise 0.003. Velocities are normalized image coordinates per second,
not metric velocity or time-to-collision. At most eight actual observations are
retained; an empty observed frame predicts but adds no history. A missing frame
is not a desktop tracker update and does not add a prediction step. The tracker
expires from the last actual observation and never returns an unobserved track as
an event. The desktop returns matched tracks only; the fixture reports new and
matched detections. Failure, bounds and time/generation handling are stricter.

A separately generated 12-step exact-rational fixture checks the documented
filter equations and history, including an empty frame, to 1e-12 in Kotlin. The
stationary desktop association fixture and synthetic crossing, occlusion,
expiry and prediction-based matching tests cover only selected cases. The
reference was derived from desktop equations, not a desktop-runtime run; it is
not full numerical, assignment, performance or production parity. Predicted
boxes may be outside the normalized image and are used solely for fixture IoU.
No live camera, detector, tracking accuracy, hazard output or reliability is
validated. Real source-clock mapping, production review, full desktop comparisons,
memory/performance assessment and physical review remain open.

## Audio evidence and independent fixture records

The replay-only audio contract accepts at most one pending mono window and one
score result. Windows use start-inclusive/end-exclusive nonnegative milliseconds
in one monotonic clock domain. Starts, ends and sequences must strictly increase,
while windows may overlap; result timestamps must be monotonic and between the
window end and observation time. Expiry is measured from the window end.
Missing, unavailable, stale, invalid and observed evidence are distinct. An
empty score set or a zero score is observed evidence, not proof of silence or
safety. Scores are finite, bounded to [0,1], uniquely named and copied; no
thresholds, labels or classifier accuracy are assumed. Mono direction is always
unknown. A source change or discontinuity requires an explicit restart, which
clears evidence and advances the generation; actual capture gap detection and
clock mapping are not implemented. Results retain their window generation,
sequence and timestamps; old-generation result and source-state callbacks are
rejected without changing current evidence.

A separate immutable fixture record keeps bounded visual and audio evidence
independent: temporal co-occurrence never asserts a common source or changes
visual severity. It does not implement desktop directional fusion or output
alerts. These are snapshots, not a live freshness subscription; a caller must
recheck freshness before use. The synthetic zero-window fixture checks timestamp overlap against the
desktop windowing function; because soundfile is absent in this environment,
its unused import is stubbed. No file or microphone is opened. Native capture,
model execution, actual audio classification, directional association, audio
output and physical validation remain open. The single-caller fixture code has
no scheduling or hard timeouts.

## Integrated replay fixture harness

`IntegratedReplay` is a single-caller pure JVM harness sharing a monotonic
observation clock and generation across terrain/vision freshness, fixture
tracking, audio evidence and the synthetic priority arbiter. Fixture detections
are passed to tracking and to terrain occupancy; stale or invalid vision is not
passed to tracking. Missing vision does not invent a tracker capture timestamp:
old tracks expire when the next valid capture arrives. Audio and terrain states
remain separate; neither creates a notice. Only an explicitly injected synthetic
notice can reach simulated selection, which performs no output.

A managed fake session can be evaluated for lifecycle diagnostics. There is no
mapping from its opaque packet bytes to detections, depth, audio scores or
notices. A source clock adapter, real preprocessing/tensor schemas, model
adapters, classifier decisions and a reviewed real output pipeline are still
needed. Cancellation is synchronous and rejects subsequent calls; restart
closes the old session, clears component state and advances the generation.
A regressed observation clock closes the session and requires restart. External
delegates can block; the harness does not impose hard timeouts or interrupt
in-flight calls. Old-generation events cannot advance the current clock.
Cancellation and restart return the prior session's close state, including
close failure; a failed delegate may still retain resources. A replacement
session must be active and exclusively owned by the caller.

The harness is not the Android launcher or a sensor, model, output or physical
phone test. Still-independent software gaps include source-clock adapter tests,
full desktop Kalman/association parity, terrain normalization/persistence,
AudioSet filtering, reviewed output/preemption state machines, and fuller replay
scenario coverage. Whether any are suitable for real use remains a separate
review and device/evidence gate.

## Simulated output lifecycle and preemption

The integrated replay harness can optionally own a synchronous fake sink and a
single in-flight simulated notice. Only explicitly injected synthetic notices
reach it. Dispatch, completion/failure, cancellation, route state, expiry and
timeout are fixture events, not evidence of audible delivery. The existing
synthetic arbiter selects strictly higher severity over a playing notice and
honors its noninterrupt rule. The output path reserves a bounded queue item;
only fake acceptance commits selection and cooldown. A definite rejection keeps
the item for at most one explicit route-recovery retry; a second rejection
quarantines it. Ambiguous or absent acknowledgments quarantine immediately and
block dispatch, with no implicit retry. A failed preemption cancellation
releases the undispatched reservation and blocks the route. Quarantined keys
occupy bounded capacity and reject duplicates until freshness/expiry or restart.
`REJECTED` is valid only when the fake adapter can assert the request was not
accepted; exceptions or unprovable outcomes must be treated as uncertain.
The retry limit is per retained entry: a higher-priority notice may evict a
lower-priority rejected entry, and a later newly injected event starts a new
budget. Quarantined entries are not evicted for priority. These choices can
reject an urgent entry when capacity is full; they are not a safety policy.
This is replay-only and is not a delivery-confirmed production queue. The
standalone desktop-parity `pop` retains its original immediate-commit behavior.

Route unavailability pauses selection; recovery allows still-fresh queued
notices to compete. Ambiguous fake dispatch or cancellation blocks new dispatch
until a fake sink reset succeeds on restart. Completion failure marks
the route unavailable. Tokens contain generation and sequence; old-generation or
late completion cannot complete a new output. On restart queued notices and
active state are cleared. Expiry and timeout are checked when the caller polls;
no timer thread is provided, and synchronous callbacks can block indefinitely.
Sink reset is a fake acknowledgement, not proof that a physical output stopped.
No actual audio focus, speech, audio, vibration, route handling or audible
latency is implemented or validated by these tests.

## Core and optional milestone checklist

- [x] **Independent core fixtures, exercised on JVM:** bounded generated replay,
  artifact and fake-session contracts, vision geometry, bounded IoU tracking,
  relative-depth/terrain evidence, audio-window evidence, synthetic clock mapping,
  fixture model preprocessing/postprocessing, and simulated arbitration/output
  lifecycle. Integrated fake-session diagnostics exist at the launcher. These are
  fixture contracts and have no real model or hazard-output connection.
- [x] **Independent optional fixtures, exercised on JVM:** M7 typed closed-subset
  parser; M8 synthetic location and ordered saved-route state; M9 fake
  consent/deletion boundary **in unit-test sources only**; M10 generated OCR
  text and restricted snapshot-noun state. None implements its mobile milestone.
- [ ] **Substantial remaining pure/algorithmic gaps:** tracker now has a
  bounded desktop-equation prediction/history subset, but full numerical and
  association parity remains unverified; terrain now has synthetic desktop-rule
  candidate and persistence fixtures, but full numerical and model/runtime parity
  remains unverified; audio has bounded mono resampling and score-persistence fixtures
  but no verified live conversion or full desktop event/fusion policy. The OpenCV production-size
  synthetic references have differing full-array hashes for all six detector
  and five of six depth-input cases; output array errors cannot be bounded from
  supplied hashes and samples alone. See the six-case test `RESULTS.md`.
  These gaps require reviewed parity and representative evidence, not threshold
  tuning from synthetic inputs. They are not closed by the fixture checklist.
- [ ] **Core implementation and review:** platform capture-clock mapping, real
  model runtime and verified operator/preprocessing parity, live health and
  failure supervision, guarded perception/fusion and delivery-aware output,
  audio focus and accessible fallbacks. No synthetic dispatch proves delivery.
- [ ] **Runtime/device/human gates:** telemetry attribution and runtime review,
  actual camera/microphone and model integration, exact-head installed-entry and
  instrumentation verification, accessibility, latency, battery/thermal/RAM,
  and supervised stationary physical-device protocol remain open. No road or
  unsupervised tests are authorized. No APK is a release or user-trial approval.
- [ ] **Optional work remains gated:** live voice, location, OCR and VLM depend
  on core reliability, bounded resources and separate review; VLM cannot affect
  core alerts. M9 remains excluded from the initial app, with separate consent,
  privacy, storage and device-review requirements before any real implementation.

The parent revision `4d8c899` was exercised by 186 offline Android JVM tests,
including the optional fixtures. Those tests do not establish exact-head installed
launcher behavior or physical performance. Exact revision and build/test evidence
for a later checkpoint are recorded in its handoff, not inferred from this list.

## Synthetic source-clock mapping fixture

`FixtureClockMap` models separate boot and monotonic source domains using
synthetic paired readings: a source timestamp and a target-monotonic before/after
bracket. It returns an interval widened by a configured fixture tolerance,
never a rounded midpoint. It rejects unknown/missing, stale, future, invalid,
backwards, mismatched-domain and excessive-gap/discontinuous samples; clock
discontinuity latches until restart. A bounded mapping age, capture age, bracket,
gap and tolerance prevent timestamp wrap and unbounded estimates. The test-only
harness accepts an exact fixture point only for a zero-width mapping; nonzero
intervals have no conversion into an exact capture timestamp.
Missing mappings and invalid samples require restart before a new anchor is
accepted, so an unobserved gap cannot silently join two source generations.

This is a synthetic same-rate assumption, not a proven bound on device drift or
capture latency. No CameraX or AudioRecord timestamp domain, device suspend,
sample scheduling precision, real reboot epoch or physical clock relation has
been established. A real adapter needs platform-specific source identity,
uncertainty bounds, discontinuity detection, scheduling and device evidence.

## Integrated synthetic diagnostic entry

The launcher has an explicitly labeled integrated synthetic diagnostic button.
It runs fixed generated bytes and fixture values through the clock mapper,
fake artifact/session, vision/tracker/terrain, audio evidence and fake output
reservation. The only selected notice is injected by the fixture. It does not
start sensors, run models or produce sound, and passing does not establish live
hazard or audible performance. The JVM scenario and Android launcher test are
separate checks; see REVIEWS.md for the exact revision and actual results.

## YOLOX Nano fixture arithmetic

The pure Kotlin fixture adapter accepts generated unsigned interleaved BGR bytes,
produces a 416-square FP32 NCHW buffer with top-left resize and 114 padding,
and decodes supplied 3,549×85 fixture tensors using the pinned strides,
objectness/class products, configured thresholds, clipped exponent and per-class
fixture NMS. It restores normalized box coordinates using the resized dimensions.
There is no ONNX runtime, model file, sensor frame, live output or production
adapter. The runtime remains unavailable pending the separate telemetry and
runtime review.

`yolox_fixture_reference.py` regenerates geometry cases independently from
arithmetic in the desktop detector and does not import detector runtime code.
It verifies formulas rather than executing the desktop adapter. The Kotlin
resize uses pixel-center bilinear interpolation and uint8 rounding; OpenCV is
absent in this environment, so exact OpenCV interpolation and NMS tie behavior
are not established. Class labels and thresholds in tests are generated fixture
configuration, not tuning. Native runtime interoperability, complete numerical
parity, performance, physical sensing and detection accuracy remain open.

## Depth Anything V2 fixture arithmetic

The pinned registry lists a depth input shape `[1,3,126,224]`; the desktop
adapter derives aspect-dependent dimensions using a 224-pixel long side,
round-to-even multiples of 14, then applies OpenCV bicubic resize, BGR-to-RGB
conversion and ImageNet normalization. The fixture adapter implements the
dimension and normalization arithmetic for generated BGR pixels that are
already at the target size. It explicitly reports unsupported resize for an
unresized input when bicubic resizing would be required. A separate explicit
fixture-only bicubic approximation is available; neither path claims that a
working runtime accepts arbitrary dimensions.

Supplied finite `[1,height,width]` fixture planes are linearly resized to
96×54 and normalized per frame using the desktop terrain 2nd/98th percentile
formula. The fixture bridge passes only non-flat normalized relative planes to
the fake terrain adapter. Flat, malformed, stale or missing evidence is
unavailable; unlike desktop's flat-zero normalization, it is not passed onward
as a depth observation. Higher values are relative inverse depth within one
frame, never metric distance or a cross-frame scale. Generation and freshness
are checked by the existing replay clock.

The independent generated reference checks dimensions, channel normalization,
linear-resize arithmetic and percentile examples without importing ONNX, model
weights or the desktop runtime. OpenCV is absent, so bicubic and linear numeric
parity, runtime shape support, physical precision, performance and inference
remain unverified. No camera, actual terrain classification or live alert is
connected.

## YAMNet waveform and score fixtures

The pinned YAMNet registry specifies a 16 kHz mono float32 waveform of 15,360
samples in [-1,1]. The desktop source yields 15,360-sample windows with a
7,680-sample hop and end timestamps. The fixture stream models this overlap
from generated, contiguous sample-indexed chunks only. It has bounded chunk and
window storage, checks finite/range values, rejects unsupported sample rates
and channel counts, and latches missing samples or discontinuities until
restart. Its base and sample-index timestamps are synthetic; they do not map
AudioRecord or hardware clocks. Mono direction remains unknown.

The score fixture accepts a supplied finite `[rows,521]` tensor and selects the
maximum per configured class across rows, preserving the supplied class order,
like the desktop adapter. It additionally requires scores in [0,1] and caps
rows and selected classes for bounded fixtures; these checks are stricter than
the desktop adapter's finite/shape checks. A generated label fixture is checked
against local pinned AudioSet metadata. A test passes valid generated results
to the existing replay evidence contract; missing source is explicitly marked
unavailable and cannot become a zero-score observation. Actual resampling,
stereo downmix, YAMNet model operators, classification, microphone input,
production output and real-time audio behavior remain unsupported and untested.

## Typed model-I/O replay fixtures

`FixtureModelReplay` joins generated BGR, already-resized depth BGR, generated
mono PCM and supplied YOLOX/depth/YAMNet tensors using one-shot bounded fake
sessions. Sessions check model kind, generation, sequence, fixture timestamps
and input shape, own copied supplied output and close after submission; they
never execute a model. The detector fixture result is reduced to model-neutral
boxes for the replay tracker, the non-flat relative-depth fixture goes to fake
terrain, and score fixtures go to independent audio evidence. Scores and
relative depth cannot create notices. Only explicitly injected synthetic
notices reach the existing simulated arbiter.

The harness rejects stale or old-generation events, nonfinite/malformed tensors,
missing sessions, unsupported shapes, invalid PCM and clock regressions. It
bounds unconsumed generated PCM windows to eight, ties results to the actual
issued window object, and requires restart after overflow or a future window.
More than 64 decoded boxes is an explicit capacity failure before tracking;
the fixture is not silently truncated.
Depth fixture inputs must already be resized, and this harness deliberately
gates depth to the registry's `[1,3,126,224]`; it does not prove runtime shape
support or that the separate generated images represent the same real frame.
Fake session input shape checks are not inference or a runtime compatibility
check. YOLOX OpenCV rounding/NMS and depth OpenCV resize parity remain open.
No native model, sensors, real alert output, physical phone or field claims are
involved. The launcher exposes a separate generated-input/fake-session scenario;
the actual launcher result must be established separately for each revision.

## Generated model-I/O launcher fixture

A separate launcher button runs a fixed generated three-model fixture using
fake sessions on a background executor. Its accessible status identifies the
fixture and reports that the real model runtime is unavailable and live
sensing/output remain unverified. It does not request permissions, open
sensors, load models, speak or play audio. The button runs bounded fixture
arithmetic; background shutdown is cooperative, not a hard computation timeout.
JVM results, app build and any instrumented launcher result are distinct evidence.

## Optional M7 typed command fixture

A bounded, text-only Kotlin parser recognizes a closed desktop-derived subset:
status, help, more help, repeat and cancel. It returns fixture intent values,
normalized text, or explicit unknown, ambiguous and malformed states; it never
executes an action. Multiple recognized commands joined by a fixture separator
are ambiguous instead of selecting one. Malformed controls, formatting marks,
unpaired surrogates and excessive length are rejected. Explicit keyboard
control values return fixture intents without starting a microphone.

The input source enum accepts only caller-asserted typed or generated text; it
is not a provenance/security boundary. No OCR, voice transcript or other source
is connected. This subset intentionally omits fuzzy matching, navigation,
biometrics, emergency and destructive commands. Its normalization is a bounded
Kotlin approximation, not full Python Unicode casefold parity. A generated
fixture checks only listed safe phrases against the pure desktop grammar;
ambiguity and stricter malformed handling intentionally differ. The launcher's
typed-command field uses it through `TypedCommandSession`, which can only read
the displayed state, repeat its last reply and stop a practice sound. It keeps no
typed text and cannot start a sensor. No speech recognition is implemented. M7 live work remains gated by core reliability, privacy and
resource review, accessibility and supervised device evidence.

## Supplied OpenCV toy reference comparison

A supplied synthetic reference generated separately with OpenCV 5.1.0 and
NumPy 2.5.5 is preserved under `app/src/test/resources/opencv-reference` with
its source digest and provenance. The local comparison does not import OpenCV,
ONNX or a model. Four focused JVM tests compare actual Kotlin fixture routines:

- On the supplied 3×2 to 8×5 BGR resize with 8×8 padding, 19 of 192 channel
  values differ by one intensity level. This mismatch remains unresolved; no
  speculative correction was made. The smaller-canvas entry is test-only and
  cannot be decoded as a 416 model tensor.
- The supplied five-box per-class NMS/tie fixture matched selected class order
  and coordinates within 1e-6. This is one toy case, not general NMS parity.
- Supplied already-bicubic-resized RGB pixels normalized within 2e-6, and the
  shared linear output primitive matched the 6×4 and 96×54 supplied float
  planes within 2e-6. Target dimension and ties-to-even fixtures matched.
  Those comparisons did not test bicubic resize; the later fixture-only
  bicubic comparison is documented below.

The reference reports two identical isolated generator runs and blocked socket
syscalls; those claims were not rerun here. This is a toy comparison against the
supplied OpenCV version, not proof of exact pinned desktop-version, full model,
performance or physical parity. The focused test is not an app/device test.

## Explicit bicubic depth fixture approximation

`prepareBicubicFixture` is a separate opt-in generated-input path. It uses
4×4 pixel-center cubic convolution with coefficient `a=-0.75`, replicated
edges, double-precision accumulation, half-up integer rounding and saturation
to unsigned 8-bit BGR before the existing RGB/NCHW normalization. Input is
bounded to 4,194,304 pixels and output dimensions to 224. The existing
`prepareUnresized` gate still reports unsupported when resizing is needed;
no real runtime or camera path is enabled.

Against the supplied OpenCV 5.1.0 3×2-to-28×14 bicubic toy reference, 31 of
1,176 channel values differ, each by one 8-bit level; the derived RGB
normalization comparison uses a 0.018 absolute tolerance. Identity, constant
values, edge saturation, invalid inputs and a fake terrain replay were also
exercised. This is an approximation supported by one generated reference,
not a bit-exact OpenCV implementation or a claim about the pinned production
version, arbitrary images, model outputs, timing or field performance. The
separate detector resize mismatch was not changed.

## M8 generated location and saved-route state fixture

The separate `replay.location` package is an in-memory, generated-input-only
contract. It validates finite coordinates and accuracy, freshness, monotonic
replay time and restart generations. Unknown accuracy, weak accuracy, stale,
and unavailable are distinct. Its default 5-second age and 30-meter weak-fix
boundaries mirror the desktop `Guidance.update` subset; the mobile clock and
fail-closed invalidation are intentionally stricter and are not Android capture
clock validation. The desktop coordinate guard is exercised through a generated
pure-function fixture. Imported points are bounded to 2–10,000 and must carry
contiguous zero-based sequence numbers; this explicit ordering requirement is
stricter than the desktop's positional list. Import failure clears the route;
cancellation clears the in-memory snapshot. It creates no route cues, distances,
crossing decisions, persistent storage or hazard pipeline inputs. It provides no
map, safe-navigation or physical-location evidence. Real OS permissions,
accuracy/clock behavior, consent and privacy, accessibility, route semantics,
and supervised device evaluation remain open prerequisites for M8.

## M9 test-only consent and storage-boundary fixture

M9 remains excluded from the initial Android app. The fixture in
`app/src/test/kotlin/org/floodlight/replay/person/` is not packaged in the app.
It has four fixed synthetic tokens, a three-token in-memory capacity and one
pending operation. There are no names, images, templates, embeddings, scores,
sensors, recognition or persistent storage. Observation always reports unknown,
disabled or unavailable; it cannot infer an identity or affect hazard alerts.

The fixture models explicit enrollment/deletion confirmation and consent,
cancellation, disabled-by-default and restart states. A fake secure-boundary
capability must be present before writes. Failure or ambiguous acknowledgment
latches unavailable until fake restart; disabling and re-enabling does not clear
the fault. An ambiguous deletion is never acknowledged even if the fake store
simulates the mutation. There is no fallback path to another store. This is a
state-machine test, not encryption, consent collection, secure deletion or an
Android Keystore implementation. Its requirement for consent on deletion is a
stricter synthetic rule than desktop, and it does not implement the desktop
20-second confirmation expiration. Fake restart wipes fake memory; that does
not demonstrate persistent deletion or forensic erasure.

Before any real M9 implementation, independently review meaningful informed
consent and withdrawal, confirmation expiration, user-facing accessibility,
Android Keystore availability and invalidation, encryption and authenticated
storage, backups and data migration, concurrent sessions, deletion limits and
recovery, privacy and biometric risks, and separately authorized evaluation on
target devices. No real person or biometric material was used for these tests.

## M10 generated optional-text replay fixture

`replay.optionaltext` is an opt-in, model-neutral state contract for generated
strings only. It permits one pending request, validates replay time and bounds,
rejects stale and late results, and invalidates results on cancellation,
supersession, disable or restart. It uses an eight-second exclusive capture-age
limit as in desktop snapshots; for OCR this is a synthetic policy, not desktop
parity. Its superseding request cancels prior work even if the new request is
rejected, whereas the desktop snapshot worker reports busy for concurrent work.
No actual worker is cancelled or timed here, and there is no model, image,
sensor, speech, output dispatch, command parser or hazard pipeline integration.

OCR returns a marked untrusted string with whitespace normalization and rejects
malformed or over-400-UTF-16-unit inputs. Desktop instead filters nonprintable
characters and truncates at 400 Python characters; these choices are deliberately
not full OCR parity. Callers must not execute or interpret captured text as a
command. Snapshot outputs are limited to the desktop noun allowlist with an
explicit uncertainty marker, including when a supplied synthetic detector label
agrees. The 42-case fixture checks the desktop pure noun policy without loading
models or desktop runtime. Neither model agreement nor an empty or rejected
result establishes the state of a real scene or path.

The independent optional fixture contracts for typed M7 commands, M8 location,
test-only M9 consent states and M10 optional text now exist as narrow reviewable
skeletons; they do not complete those milestones. Actual opt-in UI, execution
budgets, cancellation of native work, Android lifecycle and accessibility,
model provenance/runtime and device behavior remain open. M9 remains excluded
from the initial Android app. M10 needs separate privacy and performance review
and must never affect core alerts or provide crossing/route-safety authority.


## Synthetic localized relative-depth predicate

`SyntheticLocalizedTerrain` is a separate generated-plane fixture, not wired to
the launcher, inference or any simulated or live alert. It reuses the depth
adapter's per-plane 2nd/98th percentile linear interpolation and clipping as
`normalizeRelativeFixture`; a near-flat plane is explicitly unusable rather
than a zero plane interpreted as evidence. Relative depth remains uncalibrated,
non-metric and incomparable between frames. Shapes are bounded to 12–128 rows
and 10–128 columns, with at most 256 boxes. Nonfinite, malformed, too-small,
flat, missing, stale and invalid-clock inputs do not retain a candidate.

The fixture ports only the desktop localized middle-band predicate: center vs
floor and side medians, near-value share and central-box overlap, using the
existing desktop defaults (`near=0.82`, `span=0.3`, `edge=0.2`, persistence of
three and max gap 750 ms). Defaults were not tuned from generated planes. An
occupied band suppresses this intermediate candidate. Consecutive candidates
persist only with increasing timestamps and a gap at most 750 ms; missing,
stale, unusable or indeterminate evidence resets them, and restart changes the
generation. Empty/nonmatching evidence is indeterminate, never a clear-path
conclusion. Every reported candidate remains explicitly uncertain.

This is not the desktop's final obstacle classification: the stairs, drop-off,
head-height and competing-candidate rules are not implemented here. Synthetic
strict chronology, stale/unavailable resetting, flat-state handling and bounds
are intentionally stronger than the desktop method. Eight separately generated
exact-rational fixtures check the formula subset, including odd dimensions and
occlusion; normalization and overlap boundaries receive independent JVM tests.
Those fixtures are derived from the desktop equations without running the
NumPy desktop implementation; float32 threshold-edge and complete production
parity were not covered by that fixture; the later random comparison covers the medians and thresholds. No phone, camera, model, physical terrain, route or
real hazard evidence was used.


## Synthetic mono resampling fixture

`FixtureMonoResampler` accepts exactly one generated mono 100 ms block per call
at 16, 44.1 or 48 kHz. Other rates, stereo, malformed or nonfinite samples,
missing blocks, sample-index gaps and rate changes are explicit failure states
latched until restart. Source and output indices are bounded and timestamps are
nominal synthetic half-open 100 ms intervals; no Android clock mapping or
capture timestamp is established. Mono direction remains unknown. Reset clears
filter history and changes generation, invalidating old input.

For 44.1/48 kHz the fixture follows the desktop's documented Hamming-windowed
sinc kernel (cutoff term 14,400/rate, half-length rate/500), zero initial
history, retained filter state and 1,600 interpolated output samples per block.
At 16 kHz it copies input. The nominal FIR group delay is 2 ms; timestamps are
not corrected for it and do not represent physical timing. Tests check generated
impulses, 1 kHz and 12 kHz tones, continuity, loss/restart and synthetic timing;
an 88-point independent Python standard-library formula fixture exercises both
rates without importing the desktop runtime. Existing YAMNet fixture windows
retain their 15,360-sample length and 7,680-sample overlap.

This implementation accumulates convolution in double precision before casting
and uses JVM math functions. Desktop NumPy convolution is float32, so exact
numerical parity and behavior on real input remain unverified pending independent
desktop vectors. The fixture is mono-only, accepts normalized input in [-1,1],
and does not implement desktop stereo downmix or broader supported rates. It
does not clip filter overshoot: the existing YAMNet window fixture explicitly
rejects samples outside [-1,1], so this interface mismatch must be resolved by
a reviewed policy before any live integration. No microphone, model, speech,
delivered audio or physical performance was tested. Audio event history and
fusion, capture clocks and real format handling remain separate gates.

## Supplied desktop mono conversion reference comparison

The `resample-desktop` test resources preserve the supplied synthetic source,
reference JSON and provenance. The reference reports NumPy 2.5.5 and an isolated
desktop `_mono16` run with network syscalls denied; those generation conditions
were supplied, not independently repeated here. Its desktop `audio_source.py`
SHA-256 matches this checkout. The standard-library extractor verifies the JSON
and all 24 expected output hashes before writing the compact JVM fixture.

For 12 generated cases (two consecutive 100 ms blocks each at 16, 44.1 and
48 kHz), all 24 output lengths were 1,600 and timestamp/index checks passed.
All 38,400 actual Kotlin output samples were compared to the supplied float32
arrays: 28,398 matched bit-for-bit, and 16 of 24 full-array hashes matched.
All eight 16 kHz pass-through blocks and all eight converted impulse/boundary
impulse blocks matched. The eight converted sine blocks had unequal hashes; the
largest full-array absolute difference observed was 1.1920928955078125e-7.
Relative differences reached approximately 1.0000414 for nonzero references near
zero; the report includes zero-reference absolute errors and boundary samples.
These measurements are observations on supplied cases, not an acceptance
threshold or full production/model parity. The evidence archive records each
hash, block, error and boundary value.

The supplied desktop reference observes 16 kHz short blocks of 0, 1 and 1,599
samples passed through, while tested short 44.1/48 kHz blocks raised ValueError.
The Kotlin fixture rejects all such short blocks and latches failure; it also
explicitly rejects 32 kHz, whose behavior was not measured by the supplied cases.
These are deliberate stricter fixture boundaries, not desktop equivalence.
The supplied desktop output itself exceeded [-1,1] in one 44.1 kHz 1 kHz-tone
sample and 394 48 kHz 1 kHz-tone samples; the Kotlin counts matched. The desktop
YAMNet adapter checks shape and finiteness, while the current Kotlin window
fixture rejects out-of-range samples. This incompatibility remains explicit:
no clipping, relaxed validation or claim of safe model input follows from these
generated values. No device, model, acoustics or real-world behavior was tested.


## Synthetic audio event persistence and independent evidence

`SyntheticAudioPersistence` consumes supplied fixture labels or categories,
scores, optional dBFS summaries and generated window timestamps. It retains at
most eight observations, using the most recent three for the desktop threshold
rule, and requires a positive qualifying
score in the current window, implements the desktop >=0.8 strong-horn exception,
and clears history after an observed-window gap greater than 1,000 ms. It does
not infer labels or categories from real audio. Input scores are constrained to
finite [0,1], duplicate categories and malformed clocks are rejected, and
missing, unavailable, stale, invalid and old-generation states are distinct.
Lost or stale input clears history; strict clock/sequence checks and freshness
are stronger than the desktop method. Restart advances generation and clears
all retained events. The 13-step independent standard-library fixture checks the
documented score-only desktop rule, not a desktop runtime or acoustic model.

The fixture groups bounded printable ASCII labels with the desktop's ordered
substring patterns and per-category maximum; unsupported non-ASCII text is
explicitly rejected instead of approximating Python Unicode casefold. A supplied
finite synthetic dBFS summary supports the desktop engine predicate. A bounded
generated-PCM RMS fixture and explicitly simulated indoor-alarm severity are
also present; no event drives a physical warning. Each event is uncertain and
mono direction is unknown. The
independent combination uses the existing `VisionClock` lifecycle for generated
visual evidence and the audio fixture's own clock and expiry. Neither source's
loss invents or clears the other's evidence; it never asserts a common source
or escalates visual severity due to overlap. This intentionally implements only
the mono, no-association branch of desktop fusion, not its direction-qualified
association/escalation path. No result feeds live alerts, commands, sensors or
output. Mapping to real model labels, non-mono directional evidence, loudness,
reviewed resampling/window-range handling, source clock integration, desktop
runtime parity, actual model/device performance and safety evaluation remain
open; these fixtures are not evidence of real event detection or safe travel.


## Synthetic label grouping and engine loudness-summary fixture

The M6 fixture mirrors the desktop's six ordered AudioSet substring groups for
printable ASCII, including first-group precedence and maximum score per group.
The independent standard-library fixture extracts those desktop pattern literals
through AST and checks 25 generated examples. It rejects missing, malformed,
nonfinite, out-of-range, oversized and non-ASCII inputs explicitly; these
constraints are stricter than the desktop method and do not establish Unicode
casefold or model-label coverage. Grouping failures clear evidence and cannot
bypass source-generation, freshness or clock checks.

An optional supplied synthetic dBFS summary supports engine history: the current
engine score must pass the existing two-of-three rule, and the most recent
available summary at least 1,900 ms earlier must be more than 6 dB lower.
Eight windows are retained as on desktop. Missing summaries are explicitly marked
and cannot be bridged to an older baseline; stale, unavailable, gap and restart
handling clears evidence. The bounded [-120,120] dBFS summary range, strict
clocks and missing-summary behavior are stronger fixture contracts. A separate
45-step standard-library formula fixture exercises the desktop summary predicate,
including boundary, gap and eight-window cases, without desktop runtime, PCM or
model execution. No thresholds were tuned from generated cases.

The fixture does not evaluate actual model labels, provide mono direction,
associate sources or escalate visual severity. Its generated-PCM RMS calculation
is described below; it is not a physical microphone measurement. The
resampler/window overshoot mismatch remains fail-closed: desktop checks finite
PCM while the fixture window rejects values outside [-1,1]; no clipping or
relaxed validation has been justified. Synthetic terrain candidates now include
stairs, drop-off, head-height and competing-candidate ordering as documented
below; complete numerical and separately authorized device evaluation remain open.


## Synthetic complete terrain candidate fixture

`SyntheticTerrainClassification` evaluates generated, bounded relative-depth
planes and supplied normalized boxes only. It reuses percentile normalization and
band/overlap calculations shared with the prior localized fixture. The synthetic
candidate rules now mirror the desktop's corridor edge detection, three regular
stairs edges, stairs-up/down selection, lower-frame drop-off condition,
head-height and localized-band predicates, competing-candidate suppression and
stable candidate ordering. Per-candidate persistence requires three consecutive
observations and clears on gaps greater than 750 ms by default; Assist uses 1,000 ms like the
desktop app. No thresholds were tuned on
these fixtures. Results have no severity, alert dispatch or route connection and
are always explicitly uncertain; no candidate means indeterminate, not clear.

A standalone standard-library exact-rational fixture covers 15 generated planes,
including flat, stairs, drop, head, localized, competing and occupied cases.
An independently executed script extracts only the desktop terrain and corridor
AST definitions, supplies minimal synthetic types, denies network syscalls before
importing preinstalled NumPy 2.3.5, and checks the same 15 three-frame cases.
The Kotlin fixture matched those cases. This is not a pinned-runtime, exhaustive
numeric or model-output comparison, and did not cover
threshold edges; the later random comparison does. The generator runs no Floodlight package, model, sensor or ONNX.

The bounded fixture intentionally differs from desktop: it rejects flat and
malformed planes as unusable, latches invalid chronology, resets on stale or
missing inputs, caps streaks at three and requires a caller-supplied freshness
clock. Desktop emits hazard objects; this fixture does not. Real capture time,
calibration, depth-model output, recognition accuracy, delivered alerts and
physical terrain remain untested. Existing runtime telemetry attribution and
review must be resolved before any native model integration. A meaningful next
step is to review the generated-input source-clock, resampler/window, fake
session and independent-evidence chain described below, then connect reviewed
real adapters only after their separate gates. Real phones,
accessibility and supervised stationary measurements remain separate human and
device gates; no road or unsupervised tests are authorized.


## Generated end-to-end audio and independent vision chain

`SyntheticAudioChain` is a pure, single-caller replay harness. It joins supplied
synthetic boot-clock anchors, the 100 ms mono resampler, overlapping 16 kHz
window formation, one-shot fake tensor sessions, score grouping/persistence and
the existing vision source clock for separately injected synthetic visual
metadata. It accepts only exact point clock mappings that equal the resampler's
nominal fixed-epoch block end; uncertainty intervals are not rounded into
capture times. These anchors and nominal times are generated values, not proof
of a physical source clock, device drift or acoustic timing. Output-window
issuance is bounded by the existing eight-window fixture limit.

Loss, input or clock failure and out-of-range resampler output invalidate
outstanding fixture windows, mark audio unavailable and latch until restart.
The existing YAMNet fixture's [-1,1] rejection is preserved; no clipping or
new validation policy is introduced. Fake sessions are closed after use or
when rejected, and stale, mismatched, absent, old-generation and cancelled
results cannot become current evidence. An audio failure does not erase the
separate visual fixture, and visual loss does not erase audio. Mono direction
is unknown; co-occurrence never associates sources or escalates visual severity.
The harness has no actual sensor, model runtime, command, alert or physical
output path. Its caller supplies synthetic visual labels/severity and fake model
outputs; provenance is a test convention, not a security boundary.

A separate, user-initiated launcher button invokes a fixed generated scenario
on the diagnostic executor and labels its output synthetic. The scenario uses no
sensor, real model or audible output; it checks loss, restart and range rejection.
Its pure JVM test exercises the same scenario, but an installed launcher has not
been verified at this revision. Calls are synchronous and cancellation cannot
interrupt an already blocking delegate. Real microphone/camera clock mappings, source lifecycle,
model runtime and provenance, the resampler/window range policy, continuous
error recovery and delivery-aware output remain open. Telemetry attribution and
runtime review precede native model integration; accessibility, latency,
thermal/battery/RAM and separately authorized supervised stationary device
validation remain human/device gates. No field accuracy, safe route, crossing
or real acoustic conclusion follows from generated replay.


## Final independent fixture checkpoint

The bounded generated-PCM loudness fixture computes `20*log10(max(1e-6, RMS))`
with the desktop -120 dBFS floor. Empty generated input produces -120; missing,
nonfinite or oversized input is explicit. Double accumulation is a deliberate
fixture arithmetic choice and is not bit-exact NumPy float32 parity. The integrated
chain computes its level from its already admitted generated window; this does
not relax the existing [-1,1] window gate. The optional indoor flag marks a
synthetic alarm's fixture severity critical as in the desktop rule; other events
remain synthetic warnings. No simulated severity changes visual evidence or
reaches speech, audio, vibration or a real warning.

- **Implemented and JVM-exercised:** generated source clocks, PCM resampling and
  windows, fake tensor sessions, RMS and score persistence, independently fresh
  visual metadata, loss/restart, stale results and fail-closed range rejection.
  The launcher has a separately labeled button for the generated chain. The
  corresponding instrumentation test is present; installed execution requires
  separate evidence and is not implied by a successful build or JVM test.
- **Review/runtime gates:** telemetry attribution, native runtime and model
  provenance, actual platform clock and capture integration, numerical parity,
  the audio overshoot/window policy, output/focus/preemption and failure behavior.
  Synthetic events do not establish real recognition, delivery or accuracy.
- **Human/device gates:** accessibility, actual output and latency, memory,
  thermals and battery, and separately authorized supervised stationary tests.
  No road or unsupervised tests, crossing authority or release is authorized.
  Optional M7–M10 work remains gated; M9 stays out of the initial app build.

## Vision hazard rules and wording

`VisionHazards.kt` ports the desktop rules for approaching and nearby vehicles,
person collision course, animals, obstacles and sustained obstruction, plus the
clock-direction phrase, dedupe key and expiry. `hazard_rules_desktop_fixture.py`
writes 900 generated tracks from the actual desktop functions, and the JVM test
compares kind, severity, bearing, range, time to contact, detail and wording.
Together they reach every rule outcome.

Limits: the camera is always treated as uncalibrated, so ground-plane distance,
calibration profiles, spoken distances and left/right wording are not ported.
Size-derived ranges stay internal. Traffic lights never produce a hazard. An
unknown camera motion state must be passed as not stable, which disables time to
contact and sustained-obstruction rules. Nothing in the capture path calls these
rules. The launcher check uses invented boxes and shows text only. An empty
result means no rule matched, not that a path is clear.

## Practice earcons

`Earcon` synthesizes the seven desktop tones on the device; sampled values match
the desktop synthesizer. **Play practice sound** needs an explicit press, takes
transient focus, stops on focus loss, on leaving the app or on a typed `cancel`,
and reports muted media volume. It is not hazard output, has no speech, and the
status never claims that a sound was heard.
