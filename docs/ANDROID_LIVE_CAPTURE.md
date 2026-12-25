# Foreground capture integration boundary

This is experimental diagnostic software. Floodlight supplements a cane or
guide dog; it is not a crossing or route-safety authority. This revision does
not perform object recognition, depth estimation, sound classification, spoken
obstacle warnings or live hazard inference. The live inference gate is hard
held and no UI control can enable it. No TTS or live alert adapter is connected.

## What the actual entry point does

The launcher retains its existing separately initiated CameraX and AudioRecord
checks. A distinct **Enable memory-only capture checks** button is off by
default; enabling it does not start either source or request a permission. Once a
source check is separately started, the activity borrows actual input only while
foregrounded. CameraX retains only its latest image; at most one diagnostic copy
per source is in flight per activity, camera copies are sampled at most once per
200 ms, and there is no queued model work. A callback already running when the
activity stops can finish clearing its temporary buffers; there is no hard
cancellation deadline for that callback. Source stop, backgrounding or activity destruction
invalidates generations and stops checks; microphone release remains asynchronous.
A source may report a driver/release failure and require force-stop before retry.

Camera images are accepted only as bounded YUV_420_888 (up to 1920×1080 and
2,073,600 pixels) with valid plane strides, crop and rotation metadata. The
three planes are copied to temporary tightly packed Y/U/V arrays on the camera
worker, then overwritten and discarded before the ImageProxy is closed. The
activity's microphone reads mono PCM16 at 16 kHz in blocks of at most 1,600
samples. A bounded temporary copy is overwritten after each callback; the
AudioRecord read buffer is reused and overwritten on thread exit. No pixels,
samples, model results or recordings are written to files, logs, network or Git.
Java overwrites are best effort; platform/native buffers, garbage collection and
OS privacy behavior have not been independently audited. Permission, release,
background and memory-pressure behavior require platform/device verification.

The displayed FPS is a camera **receipt** rate over the current at-most-five-second
interval, forced to zero after one second without a receipt. Receipt age is not
capture age. The UI reports managed/native heap allocation, not process PSS,
peak RAM, physical RAM or free-system-memory measurements. CameraX source
nanoseconds are retained only as the previous numeric value to report whether
the last pair increased; the timestamp domain and offset are not established.
AudioRecord's optional TIMEBASE_MONOTONIC timestamp is only an anchor, not a
verified timestamp for the bytes just read. The read frame counter counts
successfully returned samples; it cannot detect unknown hardware loss or prove
alignment with the timestamp frame position. Real capture age is unavailable.
The 500 ms existing receipt watchdog is not inference health or safety evidence.

## Proposed perception-lane handoff — not wired or approved

The following is an interface proposal for review, not a claim that live data can
already reach a model. The current capture check has no perception callback,
queue or switch that can enable inference.

- **Camera input:** one generation-tagged, bounded YUV_420_888 snapshot. Supply
  width/height, full-frame planar Y/U/V bytes, row and pixel strides (or explicit
  packed-plane convention), crop rectangle, sensor-to-upright rotation, source
  nanoseconds and its *verified* clock domain, and separately monotonic receipt
  time. Chroma dimensions round up. Plane buffers are borrowed until return;
  an adapter that needs longer ownership must use a separately bounded copy,
  cancellation and deterministic release. Resolve crop/rotation/color range and
  front-camera mirroring before claiming detector coordinates. Current diagnostic
  copies are discarded; they are not exposed to a model.
- **Audio input:** generation, source ID, mono PCM16 samples, sample rate,
  successful-read frame index, optional AudioTimestamp frame position/time and
  domain, and receipt time. Only complete calibrated windows with a verified
  mapping to the common clock may be admitted. A timestamp anchor alone does not
  locate the first returned sample. Unknown loss, discontinuity, stale data,
  format changes and stop/restart must invalidate filter and overlap history.
  The existing resampler/window overshoot incompatibility remains fail-closed.
- **Model result:** generation and original capture identity, bounded monotonic
  completion time, declared tensor shapes, model identity/hash and status;
  detector outputs must preserve verified class mapping, confidence, crop and
  normalized coordinate convention. Relative depth has no metric distance and
  sound scores have no mono bearing. Missing, invalid, late, old-generation and
  unsupported outputs must be explicit and never interpreted as a clear scene.
- **Ownership and gate:** future work must independently review privacy,
  retention, native runtime provenance/offline behavior, clock mapping,
  backpressure, cancellation and model resources before receiving actual buffers.
  Only a separately reviewed output scheduler may consider fresh independently
  validated results. On unavailable inference or unknown clock mapping, there
  are no spoken hazard warnings. No source may infer crossing permission or
  replace the mobility aid.

The user reported prior successful diagnostics on a Motorola an Android 15 handset with
Android 15, 12 GB physical RAM and 4 GB RAM Boost. That report is not an
independent result for this revision: test counts, exact build, thermals and
measurement details have not been confirmed. No device/participant or road test
was performed for this change.
