# Synthetic fixture trace adapter

`python -m floodlight.fixture_trace_adapter FIXTURE.json` accepts **synthetic**
supplied observations only. It imports no ONNX Runtime and is not connected
to a live or model-backed pipeline. `tests/test_offline_fixture_trace_adapter.py`
contains a complete input example. The top-level fields are `trace` (the
`EVIDENCE_TRACE.md` schema), `labels` (the existing `event_eval.Label`
schema), `dispatches`, `delivery_links`, and `required_streams`.

Each `dispatches` entry supplies `event_index`, `kind`, `severity`, and
`capture_ms`; the index must refer to a distinct `audio_dispatch` trace event.
Every dispatch event must have exactly one metadata entry. A `delivery_links`
entry supplies `dispatch_index` and `signal_index`, referring to distinct
`audio_dispatch` and `delivered_signal` events in that same list. Links are
one-to-one and signals cannot precede their dispatches. Unlinked signals and
matched dispatches without a linked signal are counted explicitly; lack of a
link is not evidence of failed delivery. No association is inferred from time.

The adapter calls the existing one-to-one scorer for dispatches. It then uses
the same matched dispatches, not a separately rematched set, to count linked
synthetic signals before or at the label deadline, after the deadline, or not
observed. These counts are neither a separate recall score nor evidence of
audibility. Events and links are caller-supplied and may be wrong.

For required streams, the adapter intersects half-open windows: all required
streams must say usable for a usable interval; any unavailable stream makes an
interval unavailable; otherwise it is unknown. Gaps are unknown. These are
supplied classifications, not independently established health. Whole-clip
dispatch scores retain missed events even during degraded periods, using the
existing one-to-one matcher unchanged. The adapter always passes
`degraded=True` to that scorer, so its whole-clip negative rate stays null.

For a fixture whose supplied label list is empty, the separate
`synthetic_negative_dispatch_metric` treats the **entire clip** as a labelled
negative. It counts WARNING and CRITICAL software dispatches by the combined
required-stream state at their dispatch timestamp, including repeated alerts,
and divides usable-window dispatch count by usable milliseconds. Windows are
half-open: an event on a boundary belongs to the following window. Events in
unavailable and unknown intervals are counted separately and excluded from
the usable numerator and denominator. If usable time is zero the rate is null;
if labels are present the entire negative metric is null, rather than assuming
unlabelled time is negative. INFO and delivered-signal entries are excluded.

This is a dispatch-time measure: a result captured during degraded time but
dispatched during a usable interval counts at dispatch. The supplied windows
and labels must be trustworthy for even a synthetic interpretation; no
freshness or continuous device health is inferred. The result is not a field
false-warning rate, physical output measurement or a basis for tuning.

Only generated test data is appropriate here. Measured trace input is rejected.
Integration with actual recording, accurate clock alignment, source identity,
and controlled hardware measurements requires the separately reviewed
telemetry-free execution path. The adapter changes no production alert guards.
