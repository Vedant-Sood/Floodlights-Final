> Publication note: historical local report JSON files were omitted from this source snapshot. References to those files describe prior evidence and do not link to available reports.

# Milestone and integration checklist

This is an evidence map, not authorization for trials or release. Floodlight
is an experimental supplement to a cane or guide dog; it is never an authority
on a safe route or crossing. No unsupervised or road tests, participant
outreach, purchases, releases, real biometric enrollment, private recordings
in Git, or unsupported accuracy claims are authorized by this work.

**Ready for review** means a named revision and evidence are available for a
reviewer, not that the change is approved for main. **Implemented and
exercised** means only the stated generated or simulated path ran. **Human or
device gate** remains open until the relevant evidence is obtained under
separate authorization. A checked implementation task is not a checked
milestone gate. SPEC.md supersedes conflicting original work.md requirements;
in particular, neutral crossing caution and no false assurance take precedence.

## Revisions and evidence

- `main` was rechecked at `558cabcc1717ab56c2f2be41d47152a6b5b4dc4f4150081e506095843493ab2e`.
  The repository records the four-job [main run](https://github.com/Vedant-Sood/floodlights/actions/runs/50774697819).
- [Draft PR #5](https://github.com/Vedant-Sood/floodlights/pull/5) was reviewed
  at `23ee83036152d37e6c02c5f11444dbd62111268b837f826cfbb673ed65b90791`,
  three commits ahead of that main. Its [push run](https://github.com/Vedant-Sood/floodlights/actions/runs/50878871165)
  and [PR run](https://github.com/Vedant-Sood/floodlights/actions/runs/50878881346)
  each passed the Linux/Windows Python 3.11/3.12 matrix. The push run additionally
  exercised installed Linux and frozen Windows replay and soak on Python 3.12.
  The installed soaks both reported five unhealthy cycles and `degraded`; they
  are not healthy-device or audible-delivery evidence. PR #5 is available for
  review with the remaining findings below, not approved for main.
- The local desktop follow-up is based on PR #5. Its exact commit and the
  selected local checks must be reported with the handoff. On Linux Python
  3.12, 100 selected tests passed and two Windows-only process-tree tests were
  skipped. The selection covered pipeline, keyboard/voice fallback, generated
  replay/setup, supervisor, Windows API simulation, CLI entry, consent/deletion,
  OCR data, audio arbitration, route freshness, health and bootstrap. Ruff
  lint/format and mypy passed for the source tree. Later focused reruns passed
  12 CLI/reporting cases and two Windows API simulations after additional
  audio-replay and shutdown-error cases were added; these reruns overlap the
  earlier selection. The tests used generated
  or simulated inputs, and a Python audit hook denied outbound Python sockets;
  no real model session or physical device was exercised. A network namespace
  could not be created here, so this is not an OS-level native egress audit.
  The full locked Nox check was not run. This follow-up has no final-head CI,
  and its Windows Job Object implementation has not run on Windows.
- The separate [Android branch](https://github.com/Vedant-Sood/floodlights/tree/terra/android-mvp)
  was rechecked at `0ff3a9a6203b6ac1156ffdd6949f74417c2872700d66d73c830ed6d4fd3909e1`.
  Its [Android run](https://github.com/Vedant-Sood/floodlights/actions/runs/50878309995)
  passed the build, desktop fixture comparison, Android 15 emulator install,
  launcher and replay. It contains no live sensing or hazard inference.
- The perception handoff identifies patch `ce83944` in Library file
  `[private handoff reference omitted]` and six focused tests. That is
  handoff evidence, not independently reverified here. Full verification and
  push were blocked after an unattributed telemetry connection; do not rerun
  the rejected commands or indirectly trigger equivalent checks. Attribution
  must be read-only and no disclosure is authorized.

## Dependency and acceptance checklist

| Milestone | Depends on | Implemented and exercised evidence | Open acceptance evidence |
|---|---|---|---|
| M0 bootstrap | None | Validated config, CLI, logging, lint/types/tests and historical Linux/Windows matrix; `tests/test_bootstrap.py`, `noxfile.py`, main run above. | Exact follow-up head needs the permitted full local check and four-job CI; native setup and `doctor` with verified models on target remain open. |
| M1 sources and replay | M0 | Generated frame/audio queues and replay timeline in `tests/test_sources.py`; monotonic timestamps and bounded queues. | Live device formats, clock drift, unplug/reconnect and durable shutdown on both target OSes. |
| M2 output and arbitration | M1 | Priority, expiry, preemption and fake output faults in `tests/test_alerts.py`; speech uses cancellable children. | Real Piper/eSpeak/SAPI and headset delivery, physical critical preemption within 50 ms, output loss/recovery and accessible feedback. |
| M3 model runtime | M0 | Pinned registry, digest verification and provider-fallback tests in `tests/test_model_runtime.py`; historical real-model generated replay. | Accelerator providers, native offline egress and target load are unverified; model downloads require explicit opt-in. |
| M3.5 integrated CLI | M1–M3 | Historical installed generated replay on Linux and Windows; this follow-up exercises `python -m floodlight run` using generated camera and silent-output fixtures. | Exact follow-up installed/frozen builds and actual acoustic output on target devices; a generated run is not device validation. |
| M4 vision | M3.5 | Detector, tracking, geometry and generated hazard tests in `tests/test_hazard_scenarios.py`; retained FP32 detector and existing alert guards. | Independently labelled representative clips, false/late/missed alerts, thresholds and calibration (B-004); perception patch review and safe full CI. No field accuracy claim. |
| M5 terrain | M3.5 and M4 | Relative-depth heuristics and generated positive/negative tests. | Representative stairs, edges, poles and overhangs; calibration, missing-depth recovery and target load. Relative depth is not metric distance. |
| M6 audio/fusion | M3.5 and M4 | Generated sound windows, mono direction unknown, independently guarded fusion tests. | Live capture/reconnect, independently measured event-to-delivered-audio latency and representative false/missed events. |
| M7 commands | M2 and M3.5 | Typed commands, simulated voice routing, confirmation boundary and keyboard fallback in `tests/test_commands.py` and `tests/test_interactive_input.py`. | Natural speech across speakers, noise and accents; microphone failure/recovery, screen readers and acoustic contention on target systems. |
| M8 navigation | M7 | Generated GPX/manual fixtures, stale/weak location and dispatch freshness tests in `tests/test_navigation.py` and `tests/test_pipeline.py`; online calls use mocks. | No road testing is authorized. GPS drift, route correctness, provider terms/costs and supervised use need separate authorization and evidence; crossing guidance remains neutral. |
| M9 opt-in local data | M7 | Consent/confirmation and encryption/deletion tests use synthetic vectors and a temporary store; recognition defaults off. | No real person was enrolled. Keyring behavior, recovery, security review, authorized identification accuracy, false matches and deletion limits remain open. |
| M10 reading/description | M7 | Generated OCR image and untrusted-text dispatch tests; stale scene and optional snapshot tests. | Real signs, lighting, framing, speech delivery and snapshot load on target. OCR is content to read, never a command or route authority. |
| M11 robustness | M1–M6 | PR #5 aggregates all soak cycles, flags missing fresh results and reports incomplete runs. Follow-up adds live EOF reporting, no-fresh-result failure, bounded cleanup and Windows containment; see local tests. | Run the Windows-only child/grandchild tests and packaged soak on the final head; native startup can still block outside the exercise supervisor. Check physical loss, recovery and long-run operation. |
| M11.5 integrated review | M0–M11 | `docs/REVIEWS.md`, `docs/SAFETY.md` and this independent diff/parity review record current boundaries. | Human review, exact-head permitted checks, device/accessibility evidence, independently labelled performance and resolution of open blockers. No merge approval is implied. |
| M12 performance | M4–M6, M11 | `reports/bench.json`, `reports/eval.json`, `docs/PERFORMANCE.md`; generated real-model replay and separate INT8 comparison on earlier revisions. | Reference-device FPS/startup/RAM/latency, labelled held-out recall and false/late/duplicate alerts. Keep the FP32 detector until representative evidence supports a change. |
| M13 packaging | M0–M12 implementation | `docs/PACKAGING.md`, wheel and unsigned Windows test artifact; historical installed replay checks. Provenance details are in THIRD_PARTY.md. | Final-head Linux/Windows packaging, OS/native licenses and model redistribution, unresolved pypiwin32 license, signing/release review, accessibility and physical-device gates. No release or signing purchase is authorized. |

Original work.md §10.2 also requires tagged milestone gates, the full locked
local check, exact-head four-job CI, target `doctor`, the specified generated
60-second video/audio/GPX CLI run on both OSes, coverage and safety-text
checks, documented performance gaps, complete model/dependency licenses and
digests, blocker-linked TODOs, and the required guides. Earlier synthetic
checks do not establish that this entire definition of done is complete.

## Cross-lane order and parity

1. Review PR #5 and the isolated desktop follow-up separately. Confirm its
   no-fresh-result and shutdown semantics through the entry point; run the
   Windows process-tree and frozen-build checks only after the blocked-check
   and telemetry question is resolved. Do not merge or force-push.
2. Attribute the perception telemetry event using existing records only. Keep
   the local perception patch separate and the production detector/guards
   unchanged until the blocked operation can safely and explicitly proceed.
3. Android `Replay.java` and `desktop_fixture.py` compare one generated fixture
   for merge order and a 200 ms freshness limit. This does not compare camera,
   audio, models, alert arbitration or acoustic delivery. Static review found
   that Java `long` subtraction can overflow: `now=-9223372036854775808`,
   `capture=9223372036854775807` wraps age to 1 and can be accepted, while
   desktop Python rejects the negative actual age. A local Python signed-64-bit
   arithmetic simulation confirmed that contrast; Java/Android execution of
   this new boundary case remains pending. Add an Android-side boundary regression
   and reject overflow before claiming general timestamp parity. The later Android
   source includes an overflow guard; this paragraph records the earlier review.
   See FINAL_INTEGRATION_REVIEW.md for the combined checkpoint and remaining gates.
   Java also rejects empty source names and out-of-range integers that Python's
   fixture helper does not reject; define a shared input contract.
4. After each lane has a reviewed, permitted exact head and appropriate CI,
   reconcile shared docs and fixtures in a fresh integration branch; resolve
   conflicts without changing detector precision, thresholds or alert guards.
   A human decides if and when main is approved. Review does not waive device,
   acoustic, accessibility, privacy, license or release gates.

## Remaining shutdown and provenance limits

- The Windows follow-up creates a kill-on-close job and assigns the suspended
  worker before resuming it, including frozen bootloader descendants. It fails
  closed if assignment fails. Windows CI and a real installed/frozen process
  tree test are still required. If the supervisor itself dies between creating
  the suspended process and assigning it to the job, that process may remain
  suspended; creation-time job assignment is an unresolved hard-crash gap.
- On POSIX the existing supervisor kills the process group after a failure or
  timeout; it does not prove that a successful leader cannot leave a descendant.
  Stuck native code and an uncancellable keyboard read are tracked locally but
  cannot be forcibly stopped as Python threads.
- Package hashes identify artifacts; they do not grant redistribution rights.
  The pypiwin32 223 wheel has only metadata and declares `License: UNKNOWN`.
  B-003 remains open despite the provenance check. Signing policy, bundled
  native dependencies, third-party notices and model terms require review.
