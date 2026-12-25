# Android perception worker boundary — disabled engineering scaffold

This is a separate source proposal based on Android `163e8d8`. It is not wired
to the launcher, camera, microphone, speech, alerting or Android UI. The public
constructor installs **no backend** and reports `UNAVAILABLE`; the package-only
backend constructor exists for fake contract tests. This is not an OS egress
boundary, an authorization mechanism, or a verified native integration. A
developer could change code or inject an implementation, so this is not a
security boundary. Do not bind or run real models until the separately reviewed
telemetry-free platform execution path and its authorization exist.

## Narrow handoff

`PerceptionWorker` accepts a caller-supplied monotonic `Clock`, camera/audio
freshness budgets, packed BGR frames (`camera(workerGeneration,captureMs,width,height,bgr)`)
and mono 100 ms blocks (`audio(workerGeneration,endMs,rate,startSample,mono)`) at 16, 44.1 or
48 kHz. Input dimensions/array lengths, PCM finiteness and [-1,1] range,
monotonic ordering, source sequence, bounded in-flight calls and age are
checked. Data is copied before the fake backend receives it; the caller must
not mutate a buffer while it is being copied. The owner must
map actual camera and audio timestamps to the same clock, handle rotation,
crop and lifecycle, and never supply raw camera row-stride buffers as packed
BGR. The 100 ms block index is generation-relative; no real clock mapping or
capture adapter is included. No location, raw data persistence or identifiers
are introduced.

`Result` reports status, worker generation, capture/window-end time, monotonic
inference completion time for READY/PENDING and for stale or duplicate results
rejected after a valid completion-clock read; otherwise it is -1. It carries typed
evidence. Empty detector output is distinct from detector `UNAVAILABLE`;
depth availability is independent and nullable. Boxes are normalized and
relative to the supplied frame. Depth is a finite 96×54 per-frame relative
inverse-depth array, **not metres** and not comparable across frames without
validation. Audio evidence has a 960 ms window, 521 finite raw scores,
unknown direction and explicit uncertainty. `PENDING` means a source block
was accepted but no complete model window was supplied. No sound/visual
association, hazard severity, alert, delivered signal or crossing decision is
created. Caller-selected freshness budgets do not alter production thresholds.

`sourceLost` invalidates only that modality. A dropped, stale, invalid or
discontinuous audio block latches audio unavailable until restart; camera can
continue. `cancel` discards in-flight results from both modalities. `restart`
is refused while either backend call remains active, requires the injected
backend's synchronous `reset` to succeed, and resets both streams. The backend
contract requires clearing partial windows, but this has only been checked with
a fake. It cannot forcibly interrupt a blocking delegate or dispose a future
native session. Backpressure, native cancellation/cleanup, per-modality recovery,
output delivery and OS lifecycle handling remain design work.

## Capture owner contract at 1170e79

The owner remains responsible for capture lifecycle and independent camera and
audio generations. Its current diagnostics discard raw data and expose no
inference callback. A future reviewed coordinator must carry both the owner's
source generation and `PerceptionWorker.generation()` token captured when
work is scheduled. Check the source token at receipt and immediately before
submission, and the worker token on submission, loss, cancel and restart. Old
tokens are rejected without mutating the new worker generation. Owner and
worker generation numbers are different domains; never assume they are equal.

The camera handoff consists of YUV_420_888 full-frame Y/U/V planes; chroma
dimensions are `(width+1)/2` by `(height+1)/2`. The owner may provide borrowed
strided `ByteBuffer` planes with row/pixel strides or explicitly labelled
tightly packed plane copies. Respect buffer position/limit and shared chroma
backing, crop rectangle, sensor-to-upright rotation and camera mirroring. The
worker accepts only a tightly packed, oriented BGR byte array, not YUV, row
padding, RGB or a borrowed ImageProxy. Color matrix/range and crop/chroma
alignment must be specified and validated against the actual device before
conversion; this patch does not guess a YUV-to-BGR formula. Bounds and copies
must remain controlled and short-lived, with cleanup on rejection, stop and
late callback. Neither a receipt nor an ordered sensor timestamp establishes
capture age. The owner reports camera timestamp source UNKNOWN; until a
verified common-clock mapping exists, the coordinator must return unavailable
and must not submit a fabricated `captureMs` to the worker.

The owner's current AudioRecord reads are mono PCM16 at 16 kHz with 1–1600
samples per read; they need not be a full 100 ms. `Pcm16Ingress` assembles
consecutive partial reads into exactly 1600 normalized floats (`short/32768f`)
and returns an owned, closeable block with owner generation, starting sample,
capture end and separately supplied receipt timestamp. It requires an exact,
caller-asserted independently verified monotonic mapping from sample zero,
monotonic mapped receipt time and continuous sample indices. The output carries
the exact nanosecond block end without a millisecond-alignment requirement;
unknown mappings fail closed and partial buffers are wiped on loss.
It is a pure scaffold, not a clock verifier: a caller assertion is not proof.
API 23 has no AudioTimestamp API; on later versions an absent timestamp or a
TIMEBASE_MONOTONIC anchor alone does not establish sample-zero alignment or
undetected loss. In each case without reviewed mapping the owner must mark the
source unavailable, not substitute `elapsedRealtime` receipt. Strict fixed-rate
exact mapping deliberately excludes unverified device drift and rounding;
extend it only after a real uncertainty-aware clock protocol is reviewed.
The output block is copied again by `PerceptionWorker`; callers must close the
block and clear their copy after use. Java clearing is best effort, not proof
of secure deletion.

`Pcm16Ingress.reset` now requires separate caller assertions for origin and
projection. Either unverified state returns `CLOCK_UNAVAILABLE`; assertions are
not verification. At 16 kHz each sample spans exactly 62,500 ns in this fixed
rate fixture; arbitrary nanosecond sample-zero offsets are retained. The pure
`ExactNsFreshness` check compares exact nanosecond differences and treats the
budget as inclusive; it never rounds a stale instant into the budget. Missing
mapping, a future capture, overflow or a prior generation cannot be fresh.
Neither class estimates a real clock, drift, uncertainty or sample alignment.

This is an intentional API change: blocks expose `captureEndNs`, not
`captureEndMs`, and `reset` requires mapping states. The current
`PerceptionWorker.audio` and `Clock` still take milliseconds. **Do not pass a
rounded or truncated nanosecond value to that worker.** A reviewed nanosecond
worker/bridge and clock-domain protocol are required before connecting them;
the current integrated bridge makes no PCM submission. Receipt, input capture,
worker completion and physical output remain separate evidence.

Camera receipt, accepted capture, model inference completion and output
dispatch are separate events. `completionMs` is a software worker completion,
not output or proof of acoustic delivery. A future backend must retain model
ID/hash, shape, dtype, capture/source identity, generation, clock provenance,
completion and per-modality availability; the present `Result` does not yet
carry verified model provenance or a separate owner source ID. A late completion
after cancellation/restart is rejected; capture owner must also reject callbacks
from old source generations. No temporal coincidence alone can associate audio
and visual objects. Detector boxes are evidence, not an accepted hazard or a
delivered warning.

## Exact binding work after the gate

Use the existing pinned registry and no silent precision change:

- Detector: `registry.yaml` YOLOX Nano FP32, SHA-256
  `c789161ed43c8269fcd4e67c67eeeb4e80c622da2eb296a20bc6007bd18a0b7d`,
  float32 `[1,3,416,416]`, BGR 0–255, top-left letterbox padding 114;
  output `[1,3549,85]`, class/objectness multiplication, desktop thresholds,
  class-wise NMS and normalized box restoration. The fixture adapter is a
  comparison reference, not validated live preprocessing.
- Depth: Depth Anything V2 Small quantized export, SHA-256
  `fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d`;
  desktop bicubic resize to multiple-of-14 dimensions, BGR→RGB, ImageNet
  normalization, NCHW, actual shape-dependent output and 96×54 resize. The
  fixture `prepareResized` expects already-resized pixels and cannot substitute
  for verified Android bicubic conversion or general device dimensions.
- Audio: YAMNet FP32, SHA-256
  `1510041dce24a2e9e84ec546807ac408ae496da6d1ed41bc3ccba649623f8e19`;
  exactly 15,360 mono float samples at 16 kHz, 960 ms with 480 ms hop and
  `[rows,521]` finite output reduced per class as on desktop. The interface
  checks minimum sample count and 960 ms metadata, not the actual resampling,
  overlap/hop sequence or timestamp mapping. Resampler overshoot must be
  resolved by an independently reviewed policy: do not clip or feed invalid
  window samples. A fake or incomplete window must never become real evidence.

Before binding, verify artifact hashes, graph input/output names, dtypes,
operator support, provider placement and deterministic desktop parity on the
actual platform. Add native-session ownership, timeout/close behavior, memory
bounds and explicit unknown/unavailable reporting. Implement alert rules and
output separately with hazard preemption; never equate dispatch with audible
delivery or temporal co-occurrence with common source. Real microphone/camera
clocks, freshness, FPS, process-tree RAM, acoustic onset, accessibility,
thermal behavior and supervised stationary device evaluation remain open.
The user's Moto G84 report has not been independently inspected in this work.

## Local validation

`PerceptionWorkerContractCheck` is a fake-only Java check, now also run by
`testDebugUnitTest` through `StandaloneChecksTest`, for the
disabled default, synthetic timestamp expiry, cancellation, array ownership,
source loss and independent vision, pending/early/duplicate audio windows and
explicit detector/depth unavailability. It opens no model or device. This is
not a full Android build or instrumented test, and `javac -source/-target 17`
on the local JDK is not proof of Android API 23 compatibility. Full project
checks, actual runtime inference, physical output and device evidence remain
held. No road or unsupervised use is authorized.

### Separate nanosecond PCM worker contract

`NsAudioWorker` is an independent, audio-only path alongside the existing millisecond `PerceptionWorker` fixture API; it does not change that API or the held decision adapter. Its public constructor is disabled and its backend is package-private for fake-only tests. A future reviewed adapter can submit a `Pcm16Ingress.Block` plus explicit caller assertions for origin and projection. The block remains caller-owned. Each generation starts at sample zero, uses exact 16 kHz sample positions, rejects gaps and mismatched time projections, and latches failures until restart. The worker checks exact nanoseconds on admission and completion, and checks the model window's actual end separately; no sub-millisecond value is rounded into freshness. The input block carries receipt time; a typed result separately carries the window capture end, completion and uncertain model evidence. It is not a delivered signal. `PENDING` does not assert an observation.

A backend window is exactly 15,360 samples with 521 finite raw scores. It must lie within consumed input and have a strictly increasing end. Direction remains unknown. This contract intentionally does not invent an Android timestamp mapping, infer sound/vision association, or support rates other than 16 kHz. A caller assertion is not proof: API 23 or missing audio timestamp, uncertain sample position, rate conversion, source-clock drift, reset or unverified physical origin/projection must remain unavailable. Generation ownership and reset must be coordinated with capture; the worker and assembler counters do not synchronize themselves. A separately reviewed nanosecond camera/evidence boundary is still required before any shared live decision path can use either modality. The original millisecond worker is only suitable for its explicitly scoped supplied fixtures, not a conversion target for live nanosecond PCM.

Cancellation suppresses a late result but does not interrupt a blocking backend call; restart waits for the call to return. The code does not approve or contain a native runtime, verify hardware clocks, perform output, or authorize model execution. Device clock provenance, native privacy controls, backend contract verification, Android/API tests, and supervised stationary evaluation remain gates.
