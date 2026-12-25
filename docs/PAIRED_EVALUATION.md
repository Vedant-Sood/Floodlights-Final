# Paired perception evaluation

This is a software regression exercise, not mobility validation. Floodlight
supplements a cane or guide dog, is not a crossing aid, and a missing alert is
not evidence that a route is safe. Use generated media or expressly authorized
recordings. Keep real recordings, identifying metadata and reports private.

## Reproduce

The model-backed comparison below is held pending a reviewed telemetry-free
execution path. Once the hold is resolved, install the pinned core models as
described in EVALUATION.md, then generate thirteen synthetic stress cases in a
new local directory and compare them:

```sh
uv run --offline --locked python -m floodlight.heldout_fixtures /private/new-paired-input
uv run --offline --locked python examples/evaluation_comparison.py /private/new-paired-input/camera_audio --report /private/paired-report.json --max-seconds 60
```

The generator creates byte-identical paired video and labels under
`camera_only` and `camera_audio`. The comparison runner takes a dataset with
synchronized audio for each case, verifies copies and source identity, and
runs the actual `floodlight eval` entry point separately with audio omitted and
present. It writes the final report only after every replay succeeds. Reports
use hashes rather than input paths or case names; cases are ordered by the
sorted scenario directories. Keep the hash-to-case mapping private for real
inputs. A comparison uses the same labels, settings and fixed preprocessing;
it does not change thresholds or select a different detector.

The generated cases include a schematic central chair and seated person,
occluded and dark versions, changing darkness, a temporary black interval,
an off-corridor chair, an illustrated overhead bar, striped and textured
negatives, and black frames with silence. Positive labels describe constructed
objects, including when obscured; the overhead label describes a drawn cue,
not measured three-dimensional geometry. Tones, pulses, chirps and seeded
noise are ambiguous synthetic inputs, not annotated horns or sirens. The
drawings are held apart from the earlier development images, but are correlated
schematics, not independent real-world held-out data.

`input_conditions.json` maps generated case names to hashes and constructed
black, dark and silent input intervals. Camera intervals apply to both modes;
audio intervals apply only when the audio file is present. These are
source-stimulus annotations, not observed periods of sensor or inference
availability. Silence does not establish microphone failure; black frames do
not establish a disconnect.
The comparison's case hash combines its video and label hashes, so the
generated manifest can be matched without placing real case names in reports.
For actual unavailable periods, timestamped health/freshness coverage remains
unmeasured. Do not label an unobserved interval as healthy or unavailable.

`floodlight.relative_depth_fixtures` provides separate handcrafted inverse-depth
arrays to test terrain rules without a model. Their ordering is relative within
each array, never metres. They are not depth-model inputs or field labels. The
paired replay still runs the configured depth model on generated RGB frames
when a reviewed telemetry-free execution path becomes available.

Each mode retains the evaluator's per-case timely and late matches, missed and
false alerts, duplicates, health notices, missing accepted results, timings
and runtime metadata. Camera-only runs first; startup and shared-host load
confound small timing differences. Evaluator degradation indicates a health
warning or zero accepted results in a required modality, not continuous
freshness coverage. Absence of a degradation flag does not prove usable input
throughout a negative clip. Scores use software dispatch without physical
playback; they do not measure acoustic onset, optical certainty, or field recall.

The independent `test_offline_fixture_cli.py`, `test_offline_depth_fixtures.py`
and `test_offline_event_evidence.py` checks exercise the generator's module
entry point, fixed constructed inputs, non-metric terrain output, one-to-one
miss and duplicate counts, degraded-negative handling, optional queue
cancellation and expiry, and no mono fusion by temporal coincidence. They do
not load ONNX Runtime or produce paired model scores. Video hashes are checked
within the same encoder build; different codec versions may encode equivalent
pixels differently.

## Contention and remaining gates

`tests/test_snapshot_contention.py` exercises critical-alert ordering with
blocked simulated snapshot and voice workers, typed status, cancellation,
retry, expiry and recovery. This verifies software ordering with injected
adapters, not CPU-contention latency or physical sound. The existing
`examples/check_snapshot.py` exercises a generated real-CLI snapshot with
typed input; replay disables voice commands. Retain the six-second timeout,
eight-second expiry, CPU suspension and urgent-alert priority until controlled
measurements support a regression-tested change.

The initial attempt to run the real snapshot CLI probe in this workspace was
stopped by automatic review after an unexpected connection attempt to a
Microsoft telemetry endpoint. Its payload and the probe's completion are
unknown. Model-backed paired replay has not been run here pending a resolved
telemetry review; no result or latency claim is made from these fixtures yet.

For Tier C, obtain consented and licensed session-, subject- and location-disjoint
recordings and independently freeze onset, deadline, severity and appropriate
negative labels before selection. Review near-duplicates, bad lighting,
occlusion and sensor faults. Measure coverage, false and missed alerts and
warning lead time on reference hardware, and separately measure acoustic onset
and device recovery under supervised stationary conditions. No road testing.
