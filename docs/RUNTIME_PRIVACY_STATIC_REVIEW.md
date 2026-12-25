# Runtime privacy: static review and held gates

Status: **not cleared for model-backed testing**. Except for the import check recorded
below, this review used source, lockfiles and official documentation only. That part did not import a native runtime,
execute a model, recreate the rejected check, contact a telemetry endpoint, or
inspect or disclose payloads. A prior automatic approval review blocked the
snapshot/full-check path after an unexpected Microsoft telemetry connection;
the initiating process, payload, and whether any data transferred are unknown.
The findings below establish a plausible exposure path, not attribution.

## Desktop and pinned artifact

The combined source at ba04335 pins `onnxruntime==1.32.0` in `uv.lock`, with
platform-specific wheel digests. For example, CPython 3.12 Linux x86-64 is
`99e1074c4b2197accd5073052a465361be17b89c093b8ffb6e6bd8f986c52df8`;
CPython 3.12 Windows amd64 is
`efe7456952c243a05a53d5b8732953625144642c2f3989094277f6217f0c0c40`.
These lockfile entries identify expected artifacts; this review did not verify
an installed wheel, native binary, build options, or the process responsible
for the earlier connection. Other Python versions, GPUs and DirectML have
separate artifacts and require their own review.

The [upstream v1.32.0 privacy document](https://github.com/microsoft/onnxruntime/blob/v1.32.0/docs/Privacy.md)
says telemetry is enabled in official builds, documents `--no_telemetry` at
build time, and describes `ORT_DISABLE_TELEMETRY=1` before initialization for
1DS. Its API opt-out may follow an initialization event. The document also
distinguishes the Windows TraceLogging backend, for which that environment
variable is not the control. Build flags and source identity must be checked on
the exact source revision and actual artifact; a stated flag or environment
variable alone is not proof of native egress isolation.
The tagged [argument parser](https://github.com/microsoft/onnxruntime/blob/v1.32.0/tools/ci_build/build_args.py)
defines `--no_telemetry`, and the tagged [build driver](https://github.com/microsoft/onnxruntime/blob/v1.32.0/tools/ci_build/build.py)
maps the setting to `onnxruntime_USE_TELEMETRY`. This is a source-level path,
not evidence that any available wheel or Android AAR was built with it.

`floodlight/app.py`, several adapters and `models/runtime.py` import ORT at
module scope. `models/runtime.py` calls `disable_telemetry_events()` only inside
`open_session`, after its own import. `floodlight/__init__.py` now sets
`ORT_DISABLE_TELEMETRY=1` for every `floodlight` entry path and its child
processes, and the `run`, `inspect-view` and `doctor` commands install the
Python offline hook before importing ORT (`tests/test_import_order.py`). `run`
with an explicitly selected online map provider still has no hook. The Python
audit hook does not constrain native network calls and the variable does not
control Windows TraceLogging. Neither change was tested against a real runtime,
so native egress remains unresolved and this gate stays closed.
Do not treat `open_session`'s API call as a process-start privacy guarantee.

## Likely cause (static source review, 2026-12-25)

Source read at tag v1.32.0, ref `fab30a46491a40f5e4c968b80e8a59acbbb91b53`. No runtime
was installed, imported or executed for this part.

- `import onnxruntime` creates the runtime environment (`onnxruntime_pybind_module.cc`),
  which starts the 1DS provider and logs a `ProcessInfo` event. A later
  `disable_telemetry_events()` call cannot prevent that event.
- `core/platform/telemetry_1ds.cc` hard-codes the collector
  `https://mobile.events.data.microsoft.com/OneCollector/1.0`.
- `ProcessInfo` holds runtime version, OS, architecture, CPU model, memory, processor
  count, container or VM type and a hashed persistent device ID. If events stay enabled,
  sampled session events can add model file and graph names, hashes and providers. The
  event code reviewed has no fields for model inputs or outputs, so no camera or audio.
- Setting `ORT_DISABLE_TELEMETRY=1` before import makes `Initialize()` return before it
  creates an uploader, event or device ID. A truthy `CI` or `GITHUB_ACTIONS` does too.
- Upstream documents the uploader for Linux from 1.29.0; 1.28.0 documents Windows only.
  For 1.32.0 it says official Windows releases also use 1DS, so the variable should apply
  to those wheels. `onnxruntime-directml` 1.24.4 predates this and uses Windows
  TraceLogging, which the variable does not control.

The original snapshot (`baaade9`) pinned 1.32.0 and did not set the variable. That
matches the recorded Microsoft connection, but is an inference: the original process,
destination and payload were not retained.

`floodlight/__init__.py` sets the variable. Three scripts in `examples/` imported the
runtime before `floodlight` and so bypassed it; they no longer do, and
`tests/test_import_order.py` rejects a module-level runtime import in `examples/`,
`scripts/` or `tests/`.

The upstream Android telemetry manifest adds INTERNET, ACCESS_NETWORK_STATE and a
`TelemetryInitializer` startup provider. An official AAR could therefore add network
access to the app. Use a `--no_telemetry` build, or remove all three during manifest
merging, and verify the final APK.

## Import check (executed 2026-12-25, target: Linux x86-64 under WSL2)

The repository owner approved this check in the session. No independent reviewer
took part. It used no model, inference, sensors or user data.

- Artifact: the locked CPython 3.12 manylinux wheel; digest matched `uv.lock`. Its native
  libraries contain the collector address and the `ORT_DISABLE_TELEMETRY` name.
- Boundary: new user, network and mount namespaces with loopback down, no routes, and
  `/run` hidden so local resolver services were unreachable. CI variables were absent.
- Observer: a ptrace logger for socket, connect, bind, send and io_uring setup calls in
  all threads and children. Control IPv4, IPv6, DNS, thread and child attempts were all
  blocked and all logged.
- Each run imported the runtime once and stayed alive for 45 seconds.

| Run | Network calls | Files created in the empty home folder |
| --- | --- | --- |
| `import floodlight`, then the runtime | none | none |
| Runtime alone, no opt-out | 16 DNS connection attempts, all blocked | telemetry database and device ID |

So importing this wheel starts the uploader, and the package's opt-out stops it. The
looked-up name was not captured, because the blocked lookups never sent a query. This
makes the runtime the probable source of the earlier event, but does not prove it.

A second owner-approved run used the same wheel, boundary and observer, after the
controls passed again. `open_session` fell back from an injected CUDA failure to the
CPU provider, and a generated 72-byte identity graph (SHA-256
`64b5ad0495540956ba0f46995112ffa1f08332855f962de72405aa9e21c93190`) returned 7 for 7.
With the opt-out set by the package there were no network calls and no telemetry files
from import through 45 seconds after inference and a normal exit. This repeats the
logic of the held `test_cpu_provider_fallback_executes_tiny_model` as a script, not
under pytest. There was no matching session run without the opt-out.

Not covered: real models, sustained load, crashes, other Python versions,
Windows, GPU, DirectML, Android, other native libraries and full Nox or CI.

## Runtime without the uploader (2026-12-25)

The import check above covers 1.32.0, which this branch no longer locks. `pyproject.toml`
now requires ONNX Runtime below 1.29 and `uv.lock` holds 1.28.0 (DirectML stays 1.24.4).
The tagged 1.28.0 source has no 1DS provider, and its privacy document says telemetry
exists only for Windows builds. A test rejects a locked runtime of 1.29 or later, and the
environment opt-out remains as a second layer.

The exact locked Linux CPython 3.12 wheel was then inspected and run in a new network
namespace with system calls traced. A control program's five connection attempts were
logged and all blocked. The wheel's three native libraries contain none of the telemetry
endpoint strings searched for. The three real core models each ran on generated input with
no network calls and no new files, both with the opt-out and with it off. The full Nox
check also ran this way: its only connections were to the local machine, from its own tests.

The Windows wheels have not been inspected or observed. Official Windows wheels can still emit TraceLogging events, which Windows may send subject to user
consent; the variable does not control those. Results measured on 1.32.0 need repeating.

For Android, the 1.28.0 source manifest declares no permissions or startup provider, unlike
1.32.0. The published AAR (SHA-256
`f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9`) matches: no permissions,
no provider, and no telemetry endpoint strings in its native libraries or classes. The build
rejects any other digest, and the built app has neither network permission. On one
Android 15 phone, a command run under the app's identity could not open a socket
("Operation not permitted"), and Android's network statistics listed no traffic for the app
after live AI runs. This does not cover the separate system speech engine.

## Android scope

The held Android source manifest requests camera and microphone and does not
explicitly request INTERNET or ACCESS_NETWORK_STATE. The current fixture app
build file declares CameraX and Activity dependencies, not an ORT dependency.
This is a source observation, not an assertion about a future packaged APK.
Android [merges library and variant manifests](https://developer.android.com/build/manage-manifests)
into the packaged manifest. INTERNET is a normal install-time permission for
network operations ([Android documentation](https://developer.android.com/develop/connectivity/network-ops/connecting)).
Inspect the final merged manifest **and** the exact packaged artifact for every
variant, permissions, providers and startup initializers. No permission is a
useful defense-in-depth control; it does not establish a complete OS-level
privacy proof, rule out IPC to other processes, nor identify the previous event.
Network security configuration alone is not an offline boundary.

No Android ORT distribution or telemetry-disabled binary has been selected,
reviewed, built, or verified in this work. An upstream documented candidate is
a source build with telemetry omitted; see [Android build guidance](https://onnxruntime.ai/docs/build/android.html).
A candidate is not approved by its build command. Review source revision, full
dependency and toolchain provenance, license/redistribution, flags, ABI, model
operator compatibility and hashes of the final AAR/native libraries. In
particular verify whether initialization providers or transitive manifests are
present in the resulting package. Do not silently substitute a prebuilt binary,
assume the desktop wheel's hash applies to Android, or perform downloads here.
The user reports that the previous diagnostic APK worked on an Android 15 handset;
this report was not independently verified here and does not clear a new
runtime, live sensor inference or native network behavior.

## Fail-closed acceptance checklist

- [ ] Attribute the prior event from existing records only where possible;
  separate attempt, successful connection and transferred content. Do not
  repeat denied commands or seek disclosure approval as a workaround.
- [ ] An independent reviewer approves exact source, dependencies and build
  configuration for a telemetry-omitted runtime. Record source and artifact
  digests and provenance. Establish pre-initialization handling for every
  desktop and Android entry/worker, and reject missing or conflicting settings.
- [ ] Before any separately authorized affected verification, establish and
  independently validate an OS-level deny boundary from before process start
  through all native children and shutdown; define permitted local IPC and
  fail closed on setup/observation failure. Review Linux, Windows and Android
  independently. The earlier seccomp prototype was incomplete; this review does
  not re-run it or establish an approved launcher.
- [ ] For Android, tie the merged manifest inspection to the final APK and
  variant, check provider initialization and permissions, and inventory all
  native libraries and model hashes. `tools/privacy_review/check_manifest.py`
  checks a supplied *text* manifest for two named network permissions and
  unresolved declarations; a pass is only a static candidate check. It does
  not prove that the text is merged or matches a package, identify native code,
  verify IPC, or authorize model execution.
- [ ] Only after the reviewed boundary and authorization exist, use inert
  generated input and an independent observer whose own coverage is verified.
  Account for process initialization, errors, child processes and shutdown;
  record uncertainty and avoid collecting payloads. Results apply only to the
  tested hashes, configuration, device and covered paths.
- [ ] Separately complete model and preprocessing validation, source-clock,
  target-device, accessible output, acoustic latency, safety and human gates.
  Real-time warnings are not ready. Do not make accuracy or route-safety claims.
