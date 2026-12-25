# Publication checkpoint restrictions

This public snapshot is held for review. Do not run the prior denied full locked Nox/model snapshot checks or equivalent CI until the privacy issue and appropriate approval are resolved. Archived workflow files are inactive. The historical instructions below do not override those restrictions.

# Floodlight repository work

Read SPEC.md, work.md and docs/{PROGRESS,DECISIONS,BLOCKERS,HANDOFF,CAPABILITIES}.md
before continuing. SPEC.md resolves conflicts in the original brief. Preserve
unrelated user changes. Run `uv run --locked nox -s check` before marking a
checkpoint green. Use docs/REVIEWS.md for production-path and safety review.
Record whether verification used generated data, real inputs, or target hardware.
Wave 3 is active. Preserve the Wave 1 hazard path and Wave 2 command safety.
