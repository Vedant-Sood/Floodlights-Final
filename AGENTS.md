# Current permissions

On 2026-12-25 the repository owner lifted the earlier holds on model downloads and
runs, the full Nox check, CI and pushing this branch (D-029). B-006 stays open as a
record. Still not permitted: road or unsupervised tests, releases, purchases,
committing model weights, APKs, logs or recordings, and any claim that a route is
safe. Set `ORT_DISABLE_TELEMETRY=1` before anything imports ONNX Runtime.

# Floodlight repository work

Read SPEC.md, work.md and docs/{PROGRESS,DECISIONS,BLOCKERS,HANDOFF,CAPABILITIES}.md
before continuing. SPEC.md resolves conflicts in the original brief. Preserve
unrelated user changes. Run `uv run --locked nox -s check` before marking a
checkpoint green. Use docs/REVIEWS.md for production-path and safety review.
Record whether verification used generated data, real inputs, or target hardware.
Wave 3 is active. Preserve the Wave 1 hazard path and Wave 2 command safety.
