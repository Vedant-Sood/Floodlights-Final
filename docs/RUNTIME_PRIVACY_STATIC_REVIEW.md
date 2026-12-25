# Runtime privacy: static review and held gates

Status: **not cleared for model-backed testing**. This review used source,
lockfiles and official documentation only. It did not import a native runtime,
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
