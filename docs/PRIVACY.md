# Privacy

The hazard runtime processes camera frames and microphone windows in memory.
It does not record raw camera or microphone data. Debug recording and biometric
enrollment are outside Wave 1. Offline commands block Python DNS and outbound
socket operations. ONNX Runtime telemetry is disabled before model sessions
open. Native dependency traffic has not been audited at the OS level.

Model downloads require `floodlight models pull`, use pinned HTTPS URLs and
approved hosts, and verify size and SHA-256 before atomic installation. No
downloaded code is executed. Generated video and audio for the demonstration
are contained in a temporary directory. The application stores local diagnostic
logs and explicit timing reports. Logs omit sensor data, identity, credentials,
location and route records. Future routing must independently verify provider
terms before storing responses.

## Phase 2

Recognition defaults off. In an enabled session the assistant keeps a recent
frame, optional push-to-talk windows, candidate probes and responses in memory.
It stores only consented names and normalized vectors in the versioned Fernet
file people.enc under the per-user application data directory. A random salt
and scrypt derive the key from an OS keyring secret or explicit passphrase.
Loss of that key prevents recovery. Unknown probes are never enrolled
automatically. Forget replaces the encrypted store. Existing sessions can
retain old data until closed. Filesystem history, SSD wear leveling and backups
prevent a guarantee of forensic erasure.

The local speech subprocess receives text through a pipe. Tesseract receives
image bytes through a pipe. Displayed names, OCR and route responses are
sensitive. Terminal scrollback, command arguments, shell history, audio output,
OS services and external binaries are outside the application log controls.
Offline Python socket checks allow local Unix domain connections for keyrings.
Native traffic remains unaudited. Online mode allows the chosen map provider
to receive queries, location and route endpoints, including reroute requests.
No map credentials, coordinates, transcript, identity or text recognition
results belong in diagnostic logs. Keep private GPX and route files outside Git.

## Optional snapshot requests

With `--multimodal` enabled only an explicit request sends a resized frame
to a local model process through a pipe. It receives a fixed question and
no transcript or location. The child uses the Python offline guard and
disables ONNX Runtime telemetry before inference. No camera image is
written to disk by this feature. It returns a permitted object word or an
empty answer on success. Results can be visible in the terminal or heard
nearby. The development probe prints raw responses only for generated
images. Keep private inputs out of that probe.

## Builds and offline measurements

The wheel and Windows test artifact contain application code, configuration
and manifests. Model files are installed separately in the per-user cache.
One-file execution extracts libraries to temporary storage. The CI workflow
uses generated examples and lists the files retained for project testing.
It does not upload a developer's checkout, caches, sensor streams or reports.

Keep private datasets outside Git. The offline evaluator reads local files
and writes aggregate scores, hashes, timing and system metadata. A dataset
hash can link two runs to the same inputs. Treat reports as sensitive and
inspect them before sharing. Use `reports/local-*.json` for local checks in
a checkout. Git ignores these filenames, which does not encrypt them.
Deleting an executable or uninstalling pipx leaves separate model caches,
logs and user data in place. See [enrollment and deletion](WAVE_2.md).

## Android diagnostic proof

The Android replay and supervised sensor checks are separate from the desktop
hazard runtime. The app declares camera and microphone permissions and requests
each only after its corresponding control is selected. A permission grant does
not itself start capture. The foreground camera and microphone checks discard
frames and sample buffers and do not write raw recordings or biometric data.
The app manifest requests no network permission and app backup is disabled.
Settings, files and databases are also left out of transfers to a new phone.
Location is requested only when **Start guidance** is selected on the Route page or a
long walk is started on the pace page. It is used only while that runs with the app
open. Map files, route files, destinations and positions stay in memory and are not
stored, logged or sent. GPS may use the phone's own assistance
services, which Floodlight does not control. OS indicators, device drivers, and failures to release a source must
still be checked on target phones. The app has no face recognition, enrollment or
cloud service.

**Start** on the Assist page runs object, depth and sound models on the phone. Frames and sound
stay in memory and are discarded. The tools take one picture when asked, also only in memory.
Text that is read is shown and spoken, then forgotten; it is never logged.

The microphone listens for a command only after a press, for at most nine seconds, unless Assist
is already using it. The words are recognized on the phone by two models inside the app.
One of them is unpacked once into the app's private storage. The last
command is shown on screen; neither sound nor words are stored, logged or sent.

The app saves these settings on the phone and nothing else: speech and vibration choices, pace
length, phone height, camera-only mode, whether speech was allowed, whether pace setup was skipped, and whether a spoken command has worked. Step counting uses the motion sensor
only during pace setup, and the tilt sensor runs only with Assist.

Spoken alerts are off by default. Answers from tools and route cues are spoken when requested.
The app asks once before sending any words to be spoken. Before that, only the fixed question itself is spoken.
For all speech,
the alert text goes to the phone's own speech engine, a separate app whose network
behavior Floodlight does not control. Only voices marked as installed and offline are used.
That mark comes from the engine itself and was not verified. The text can include pages that were read and what the app heard you say.
