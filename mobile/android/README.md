# Android replay and supervised sensor diagnostics

This is an experimental developer proof, not an assistive product release.
Floodlight supplements a cane or guide dog; keep using the established mobility
aid. It is not a crossing aid. Neither a message nor silence indicates that a
route is safe.
Only use this proof in a controlled, supervised setting; do not test on roads.

The synthetic replay compares timestamp merge and freshness decisions against
two narrow desktop goldens, including signed-64-bit boundary and overflow cases.
**Run synthetic decision replay** also exercises a separate pure Kotlin fixture
pipeline and compares its decisions against a desktop-generated subset. It
uses invented detector events; its synthetic notices never reach audio, camera,
microphone, a native model, or any live hazard-alert path. The **Check camera** and **Check microphone** controls
are separate, foreground-only diagnostics. They explicitly request the
respective permission; after granting it, select the control again to start.
CameraX keeps only the newest image and closes every image; AudioRecord reads
16 kHz mono PCM. Both discard their samples and do not save recordings. The
checks themselves run no model; **Start** on the Assist page is separate and described below. **Play test tone** requests transient audio focus and plays a short diagnostic tone; it stops on focus loss or backgrounding and reports failure or muted media volume in text. It cannot establish audible delivery or speech preemption.
Receiving data is not proof of useful imagery, a working microphone, accurate
capture timestamps or safety. Crossing judgment, biometric identification
and snapshot/VLM are excluded. Optional descriptions must never gate or
suppress future hazard alerts.

The diagnostic watchdog uses elapsed monotonic **receipt time**, not camera or
microphone capture time. After more than 500 ms without a callback or completed
read it reports a degraded diagnostic, and it reports recovery on a later
receipt. A stalled UI can delay the displayed update. Samples and callbacks
from a stopped session are rejected; stopping or backgrounding requires a new
explicit start. Microphone stop is reported as pending until AudioRecord has
released; a stuck or failed release is not reported as successful. A shared
in-process lease prevents another microphone check during cleanup, including
after activity recreation. Check the OS privacy indicator as well. A failed or still-stopping microphone cannot be
assumed ready. If release remains pending or fails, force stop Floodlight in
Android app settings and check that the privacy indicator turns off.
These checks do not supervise inference or establish the eventual alert
freshness budget.

## Live AI (experimental)

**Start** on the Assist page asks for camera and microphone access, then runs three models on
the phone: YOLOX Nano for objects, Depth Anything V2 for relative depth and YAMNet
for sounds. It shows results, their age and speed. It can miss hazards and raise
false ones. An empty list does not mean the way is clear. Use it only while
stationary and supervised.

- Pictures and sound stay in memory and are discarded. The app has no network
  permission.
- **Speak alerts** is off until you turn it on, and the choice is remembered. Speech uses the phone's
  own speech engine with an installed on-device voice. That engine is a separate app, so the
  app asks once before it sends any words, including answers and route cues. Until you allow
  it, results are only on the screen. Turning on **Speak alerts** asks again after a refusal.
  **Play example alert** lets you hear one.
- Named objects include people, chairs, tables, sofas, beds, bags and plants. A stool has
  no name in the detector, so it may be called a chair. A separate check looks for
  anything rising from the floor and says only "Obstacle". It missed about half of the
  rendered test objects, mostly low ones and those beyond about two meters.
- The app cannot listen for warning sounds while it speaks. With the microphone on, long
  answers are split into short parts with 2.5 seconds of quiet between them. A sound that
  happens only during a part is still missed. Camera warnings can interrupt an answer.
  Messages about limited sensing also stop listening. The first is said in full; the
  reminder each minute is only a few words.
- Warning sounds are missed too often to rely on. In a test on clear recordings the present
  rules caught 34 of 40 car horns, and 28 of 40 when quieter. See MODELS.md.
- **Camera only, no sounds** runs Assist without the microphone, for example to compare it
  with camera and sound together. Spoken commands still use the microphone when pressed.
- Floor and obstacle warnings need an object result from about the same moment. If object
  detection stalls, they stop instead of using old boxes.
- When the camera is dark, blocked or gives no results, when floor checks stop, or when the
  microphone is blocked, the app says so after about four seconds, with its own tone and
  one long pulse. It reminds you every minute and says when it works again. It also says when
  Assist could not start or stopped because the phone was too hot. These checks can miss
  problems: a smeared lens or a covered microphone may still look usable. Android 7 to 9
  cannot tell the app that the microphone is blocked, so there it takes a minute of silence.
- During Assist, a camera, floor check or microphone that stops giving results is restarted
  up to three times. If that does not help, the app says so and asks you to stop Assist and
  start it again. The other checks go on, except that floor warnings need object detection.
- If spoken warnings cannot be heard because the media volume is off, another app or a call
  is using the sound, or no voice works, the phone gives five quick vibrations and shows why.
  It never changes the volume. A very low volume is not noticed.
- Leaving the app stops everything. Assist does not start again by itself.
- **Measurements** on the Assist page lists times and counts for the present run. They are
  software times, not times to a sound you can hear.
- **Run AI model check** compares the phone with stored desktop results for one
  generated picture and tone. It is not an accuracy test.

Model files are not in Git. Copy the three core files listed in MODELS.md
to `live-models/models/detector.onnx`, `depth.onnx` and `audio.onnx` before building.
Without them the app builds and reports Assist as not available.

For speed tests use the `preview` build, which has the same code without debugging:
`./gradlew -PtestBuildType=preview assemblePreview assemblePreviewAndroidTest`. For a
longer run, set `adb shell setprop debug.floodlight.minutes 6` before running
`MainActivityTest#testLiveEnduranceWhenRequested`.

## Tools, paces and other cameras (experimental)

- **Your pace** opens on the first start and from Settings. Walk ten steps while the phone
  counts, measure the distance and enter it. Alerts then say, for example, "Chair, 12
  o'clock, about 4 paces." This assumes a flat floor and a known phone height, and can be
  wrong by several paces. Nothing is said about paces until this is done.
- **Spoken commands** are an early version on every page. They often mishear and
  may not understand Indian accents. Hold the volume-up button, press a headset button
  or select **Speak a command**. The phone ticks, listens until you stop talking, and ticks
  again. Say "help" for the list. Examples: "read text", "find my cup", "find the bathroom",
  "what room is this", "take me to the library", "start ten paces", "7 meters", "stop".
  Recognition happens inside the app and takes about a second and a half.
  Two recognizers listen to each command. Starting or stopping Assist, guidance or spoken
  alerts needs both to agree. Otherwise the app asks "Did you say: stop guidance?" and waits
  up to 30 seconds for a spoken yes or no. It also asks when only the second recognizer heard
  a command, or when the name of a thing only sounded like one it knows. "Stop" always works at once.
- **Tools** reads printed English, describes recognized things, helps find a thing or a kind
  of room, and names a color or the light level. It knows bathrooms, bedrooms, kitchens,
  living and dining rooms, hallways, stairs, elevators, offices, classrooms, lobbies,
  restaurants and shops when they are in view. It cannot find doors. Answers can be wrong. Do not use them for medicine, money or
  road signs. Reading, spoken commands and rooms need more model files; see MODELS.md. In the dark a picture can
  take several seconds because of the flash.
- Alerts also vibrate: two short pulses for a warning, three long ones for stop and one long
  one when sensing is limited, and five quick ones when spoken warnings cannot be heard.
- **Open-source notices** in Settings lists the libraries and models in the app.
- Another camera can be added by implementing `capture/VideoSource.kt` and setting
  `DiagnosticApplication.videoSource`. The source supplies JPEG pictures and how old each
  one is. `JpegStream` splits pictures out of a Bluetooth, USB or network stream. No such
  connection is included, and a new one may need its own permission.

## Route guidance (experimental)

Choose an OpenStreetMap export (`.osm`) of your area, search for a place and start. The
app plans a walk on the phone, draws it and speaks each step with street names. It says
when you leave the route and which way it is, plans again if needed, and says when you
are back or walking the wrong way. A GPX route or track works too, unless it has a gap of over 10 meters
between recorded pieces, because nothing is known about the ground there. No internet is used
while planning or walking.

Maps can be old and list only some crossings. GPS can be many meters wrong, so cues are
approximate and never say that a path or crossing is safe. **Practice with a made-up
route** needs no location. Hazard alerts take priority over route cues.

## Build and install on an ordinary Android phone

Prerequisites: Android 7.0 (API 24) or newer on the phone; JDK 17, Android
SDK platform 35, the Android build tools and
platform tools (`adb`); use the Gradle wrapper in this directory. Initial
build setup needs network access to fetch Gradle and Android dependencies;
the application replay itself is offline. From a checkout of the intended
commit, run:

```sh
cd mobile/android
./gradlew testDebugUnitTest assembleDebug
sha256sum app/build/outputs/apk/debug/app-debug.apk app/src/main/assets/replay.csv
```

The debug APK is signed with a debug key, not a production signing key. Its
build and device behavior must be verified for the exact commit. Enable Developer
Options and USB debugging on the phone, connect it by USB, and accept the
phone's debugging authorization prompt. Confirm the intended device appears
as `device` in `adb devices`, then install:

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open **Floodlight** from the launcher, then **Settings** and **Open checks for testers**, and select **Run offline replay**.
The status should say “Replay passed: matches desktop fixture.” The detail
area shows source, capture and processing timestamps, and decisions. A failure
status or exception indicates the comparison did not pass. For an automated
launcher and button check on a connected device, run
the `am instrument` command in `.github/workflows/android.yml`. The permission
instrumentation requires a fresh installation on a disposable emulator, with
camera permission initially denied; revoking a granted permission inside the
instrumented process would kill it. Preserve any existing app data before
uninstalling anything. To compare the fixture using the actual desktop functions, run
`python mobile/android/desktop_fixture.py` from the repository root. These
checks cover merge order and freshness on this fixture; they do not establish
parity for the complete hazard pipeline.

The manifest declares camera and microphone permissions, requested only by the corresponding buttons, and location permission, requested only by **Start guidance**. It requests no network permission. Denial leaves that check unavailable. To retry after a persistent denial, enable the permission in Android app settings, then select the check again. Stop both checks with **Stop sensor checks**, or leave the activity; returning does not restart capture.

If installation is blocked,
check SDK compatibility, available storage, USB authorization, and whether an
existing app has a conflicting signing key; preserve existing data before
removing any app. A build or installation failure is a failed validation, not a
passed replay. Disable USB debugging after the session if no longer needed.

## Model inventory

The replay needs no model weights. Live AI needs the three files below, and the
app refuses a file whose size or digest differs. Source revisions, preprocessing, licenses, and the
full optional inventory are in [MODELS.md](../../MODELS.md) and
[registry.yaml](../../floodlight/models/registry.yaml).

| Desktop core artifact | Bytes | Expected SHA-256 |
| --- | ---: | --- |
| YOLOX Nano FP32 detector | 3,659,407 | `c789161ed43c8269fcd4e67c67eeeb4e80c622da2eb296a20bc6007bd18a0b7d` |
| Depth Anything V2 Small UINT8 | 27,258,801 | `fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d` |
| YAMNet FP32 audio | 16,093,603 | `1510041dce24a2e9e84ec546807ac408ae496da6d1ed41bc3ccba649623f8e19` |

These three total 47,011,811 bytes. The standard desktop selection including
Whisper, YuNet and SFace totals 127,525,620 bytes; including the optional
snapshot bundle totals 309,807,588 bytes. These are file sizes, not installed
APK size, phone RAM or performance measurements. The first Android proof does
not need the extra desktop bundles. Review source licenses and redistribution
terms before distributing any weights.

## Supervised phone validation record

An ordinary Android phone can run this replay to check installation and UI;
that does not validate live sensing, physical warning delivery, field
accuracy, or mobility assistance. Use generated or properly licensed and
consented inputs only. Do not commit raw personal audio or biometric data.
Keep testing stationary, away from traffic and other hazards, with a supervisor
and established mobility aids. Stop if the device overheats or operation is
unreliable. Never infer a safe path from an absent warning.

For each session record the commit, APK SHA-256, build variant, phone model,
Android version, fixture and its hash, ambient conditions, screen reader and
output route, battery percentage, power mode, start/end times and all errors.
Record actual observations rather than treating an API success as a perceived
warning. Do not publish personal identifiers or private recordings.

1. On the phone check install, first launch, replay, readable status, failure
   messages and TalkBack focus/order. Check behavior offline (airplane mode),
   with a low battery, after backgrounding/resuming, and after process restart.
   Record failures and whether the diagnostic remains visible and accessible.
2. For each check, deny and then grant permission; verify the app reports the
   outcome and requires a second explicit selection to start. Revoke permission
   in system settings, return, and verify that capture remains stopped and a
   new attempt reports the missing permission. Start each source separately and
   together; cover the lens, switch or disconnect available camera/microphone
   devices, and interrupt capture using system privacy controls. Record exactly
   what the app reports and how it recovers. The current app chooses the default
   rear camera and microphone: it does not expose source selection, classify
   darkness, or prove that silence/covered frames are detected. Background,
   resume, rotate and kill/relaunch the app; check permission indicators and
   ensure capture does not restart without another explicit selection. Record
   any failure or unsupported case; do not treat a data callback as verified
   sensor quality or a hazard detection.
3. For the diagnostic tone, test muted media volume, competing audio focus,
   interruptions and the speaker, wired and Bluetooth routes. Record whether
   the tone was actually heard, not just the displayed status. The current test
   tone is not a hazard alert and has no speech-preemption or route-change
   guarantee. For a future alert-output implementation, synchronize independently labelled
   event onset with an independent recording or observer of actual audible or
   tactile delivery. Record the method and clocks, individual delivered-alert
   latencies, p50/p95 and maximum, and missed deliveries. For example, in a
   stationary setup record both a visible or audible stimulus marking each
   known onset and the phone speaker output on a separate recording device;
   measure the time between each marker and delivered alert in that recording.
   Do not rely on synchronized device clocks unless their offset and drift are
   measured. Software dispatch or vibration API return alone is not proof of
   perception. The current replay cannot measure real-world event-to-delivered-
   alert latency.
4. For a future sensor pipeline, use independently labelled, authorized data
   with known event onset and count missed, false, duplicate and late warnings,
   plus the threshold defining late. Report each class and denominator, and
   compare against desktop outputs. Synthetic replay parity is not recall or
   real-world accuracy.
5. Record start and end battery percentage and elapsed time, charging state,
   screen brightness, workload and idle baseline; repeat sufficiently for a
   meaningful comparison. Record peak process memory using Android Studio
   Profiler or `adb shell dumpsys meminfo org.floodlight.replay` at regular intervals;
   specify metric, interval and peak rather than equating file size with RAM.
   Record thermal status and any throttling or shutdown during a sustained
   run. For example, sample `adb shell dumpsys battery`, `adb shell dumpsys
   thermalservice`, and `adb shell dumpsys meminfo org.floodlight.replay` before, during,
   and after the same timed workload, keeping timestamps and raw units. Phone
   support for these outputs varies. The replay workload does not measure full
   model inference power or RAM.

Actual physical-phone behavior, screen-reader experience, physical alert
latency, accuracy, battery, thermal behavior and phone memory remain unverified
until separately measured and recorded. See [hardware gates](../../docs/HUMAN_TODO.md),
[safety](../../docs/SAFETY.md), and [mobile port assessment](../../docs/MOBILE_PORT.md).

## Synthetic decision replay boundary

The fixture pipeline has one synthetic stream, a 200 ms freshness window, a
bounded pending queue and cooldown history, explicit unavailable and uncertain
states, restart generations, a fail-closed backward-clock state, and simulated
severity ordering/preemption. A stale queued event is discarded at simulated
dispatch. Capacity exhaustion is latched as a degraded state until restart.
Before admission, the simulator discards expired or stale queued entries. At
capacity, a higher-severity incoming synthetic notice displaces the newest of
the lowest severity; an equal- or lower-severity notice is rejected. A queue
of critical notices can therefore still reject a new critical notice. Full
cooldown history similarly admits a higher severity by evicting the oldest
lowest-severity history; equal or lower severity is blocked. Evicted history
can allow a later duplicate. `lastOverflow` and a saturating `overflowCount`
record the most recent decision and a decision count; repeated blocked pops
count repeatedly, and earlier details are not retained. Degradation stays
latched until restart. These are diagnostic limitations, not a production alert policy. Unavailable state does not erase an already queued, still-fresh fixture
notice. The fixture compares only its named subset to desktop `Freshness` and
`AlertArbiter`; it is not complete desktop parity and does not implement
distance-based cooldown bypass, hazard detection, calibrated geometry, output
preemption, or production dispatch. The standalone Kotlin interfaces must not
be connected to live alerts without a separate integration and safety review.

From the repository root, `python mobile/android/decision_desktop_fixture.py`
compares the golden with the actual desktop logic on generated values only.
Android JVM tests cover the Kotlin replay and edge cases. Android instrumentation
includes a replay-button check, but test results must be reported for the exact
revision and environment; a JVM pass is not an installed-app or phone result.

## Offline artifact contract (fixture-only)

`core-artifacts.csv` is metadata only. `check_core_artifacts.py` compares its
IDs, hashes and sizes to the local desktop inventory without reading model files.
The Kotlin registry, bounded local verifier and fake-session interfaces are not
wired into sensor checks, replay alerts, or a native runtime. JVM tests use
small generated byte arrays and temporary files only. Successful verification
means a captured snapshot matched the supplied identity; it does not authenticate
the registry, prove a model's provenance, or establish runtime compatibility.

The verifier stores up to 48 MiB per snapshot in memory and does not erase it
on demand. Input streams and session delegates have no hard timeout. Local
file checks assume app-private storage and do not provide race-proof filesystem
confinement. Adapter implementations must clean partial opens and transfer a
fresh session; the fixture wrapper closes a returned session at most once and
reports failures, but cannot forcibly stop a stuck delegate. No real model
weights, telemetry runtime, downloads, or phone measurements are involved.

## Vision coordinate and clock fixture

The offline vision contract validates normalized boxes, transforms unmirrored
coordinates by explicit clockwise quarter turns, and provides an approximate
camera-relative horizontal bearing (positive right). Mirrored and unsupported
calibrations do not produce bearings. `vision_desktop_fixture.py` checks its
fixture against the desktop pure geometry rule. The one-pending-capture clock
models generation, order, stale and missing evidence in a single monotonic
millisecond domain. It is not wired to CameraX, models or warnings and does not
map real source clocks. See `docs/ANDROID_READINESS.md` for its limits.

## Terrain fixture adapter

The model-neutral terrain replay accepts bounded uncalibrated relative-depth
fixtures and desktop-compatible central-box overlap. It reports unavailable,
missing, stale, invalid, central obstruction or uncertain synthetic candidates;
it does not classify real terrain, establish distance or issue alerts. See
`docs/ANDROID_READINESS.md` for coordinate, time and lifecycle constraints.

## Tracking fixture

The replay-only tracker associates fixture categories and finite normalized
boxes with bounded last-box IoU matching. Missing and empty frames are distinct;
expiry, capacity and restarted streams are explicit. All temporary identities
remain uncertain. It has no Kalman prediction or live warning integration; see
`docs/ANDROID_READINESS.md` for the exact desktop parity subset and limits.

## Audio and independent evidence fixtures

The audio replay contract tracks bounded finite score sets for overlapping
mono windows and explicitly separates missing, unavailable, stale, invalid and
observed evidence. Zero or absent scores do not establish silence, and direction
is unknown. Independent fixture records cannot fuse sources or raise visual
severity. This is disconnected from audio capture, inference and output; see
`docs/ANDROID_READINESS.md` for clock, restart and parity limits.

## Integrated replay fixtures

The pure JVM `IntegratedReplay` harness joins fixture vision, tracker, terrain,
audio, synthetic arbitration and fake-session lifecycle checks. Sensor evidence
cannot create a notice; only explicitly injected synthetic notices can be
selected, and no output is delivered. The synthetic launcher diagnostic does
not access sensors or models. See `docs/ANDROID_READINESS.md` for limitations.

## Simulated output fixture

An optional fake sink in the JVM replay harness models a single in-flight
synthetic notice, preemption, route state, cancellation, expiry and polled
timeout. Dispatch is not delivery; no real audio or vibration is connected.
See `docs/ANDROID_READINESS.md` for the selection and failure semantics.

The fake-output queue reserves before dispatch and commits cooldown only on
fake acceptance. Definite rejection has a bounded explicit retry; unknown or
missing acknowledgment is quarantined and is never implicitly retried. This
policy is separate from the standalone desktop-parity immediate-pop fixture.

## Synthetic clock mapping fixture

The fixture clock mapper keeps boot and monotonic source domains distinct and
maps synthetic paired samples into conservative intervals; it does not read a
platform clock. Uncertain intervals are not rounded into exact harness times.
See `docs/ANDROID_READINESS.md` for assumptions and device gates.

The launcher’s integrated synthetic diagnostic uses only generated fixture
values and a fake sink. It does not start sensors, execute models or make sound.

The YOLOX Nano fixture adapter operates on generated BGR bytes and supplied
fixture tensors only. It does not load a model or process camera frames; its
OpenCV bit-exact parity and runtime integration are not established.

The Depth Anything fixture adapter accepts generated, already-resized BGR
pixels and supplied relative-depth tensors. A separate approximate bicubic
fixture path exists; real inference remains unavailable; flat or invalid outputs are not passed as terrain evidence.
See `docs/ANDROID_READINESS.md` for the shape and numerical parity limits.

The YAMNet fixture contract accepts generated contiguous 16 kHz mono PCM and
supplied score tensors only. It models overlap and class maxima without
resampling, microphone input or model execution; mono direction is unknown.
See `docs/ANDROID_READINESS.md` for its stricter bounds and runtime gates.

`FixtureModelReplay` connects generated model-I/O fixtures to the existing JVM
replay interfaces. Its bounded one-shot sessions do not execute a model, and
only separately injected synthetic notices reach simulated arbitration. The
launcher exposes a separate generated-input/fake-session scenario with an
accessible status; a passing fixture does not validate live detection or output.

The optional M7 command fixture recognizes only a bounded, text-only safe subset
and returns intent descriptions without executing them. The **Typed command** field
uses it to report displayed status, give help, repeat the last reply or stop a
practice sound. It is not connected to OCR, speech, sensors, navigation or live
alerts; screen-reader use still needs a supervised check.

**Play practice sound** plays one of the seven desktop alert tones after an
explicit press, for learning them. **Run generated hazard rule check** applies the
ported desktop vision rules to invented boxes and shows example wording as text.
Neither uses a sensor or model, and neither is a live alert. See
`docs/ANDROID_READINESS.md` for limits.

Supplied OpenCV toy references are preserved in test resources. They expose
known one-level detector resize differences; passing NMS and depth comparisons
are limited to the listed fixtures and do not establish production parity.

The optional generated-input depth bicubic fixture uses `a=-0.75` with
replicated edges and saturating half-up rounding. The supplied OpenCV toy vector
shows one-level differences, so it is not a bit-exact or production adapter.
