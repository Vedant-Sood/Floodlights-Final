# Model-neutral evidence trace scaffold

`python -m floodlight.evidence_trace TRACE.json` validates and summarizes a
bounded JSON trace. It imports no model runtime and does not run the desktop
pipeline. This is an isolated scaffold: no production adapter currently feeds
it, and it is not a replacement for the existing one-to-one event scorer.

```json
{
  "duration_ms": 1000,
  "evidence": "synthetic",
  "events": [
    {"stage": "detector_output", "t_ms": 100, "source": "synthetic"},
    {"stage": "accepted_hazard", "t_ms": 150, "source": "synthetic"},
    {"stage": "audio_dispatch", "t_ms": 170, "source": "synthetic"},
    {"stage": "delivered_signal", "t_ms": 190, "source": "synthetic"}
  ],
  "windows": [
    {"stream": "vision", "state": "usable", "start_ms": 0, "end_ms": 400},
    {"stream": "vision", "state": "unavailable", "start_ms": 400, "end_ms": 600}
  ]
}
```

For `measured` traces, the first three stage types require `software` source;
`delivered_signal` requires `external_instrument`. These are assertions in
the input, not proof of the source. A physical signal measurement is not proof
that a person heard or perceived it. Synthetic delivered signals are simulated.
Counts do not establish which stages correspond to one another, timing
latency, detection accuracy, or source association. No matching is performed.

Intervals are half-open on the shared timeline. They must not overlap within a
stream; gaps and explicit unknown intervals count as unknown. An empty stream
is entirely unknown. Marking a window usable or unavailable requires a future
reviewed observation protocol; input quality stimuli, health messages and zero
accepted results do not automatically determine these windows. Validate clock
alignment and instrument provenance before using this interface for measured
data. Do not put private traces into Git. The schema deliberately accepts no
free-text annotations, paths, identifiers, images or recordings.

Before model-backed integration, resolve the telemetry execution hold in
`NATIVE_EGRESS_ACCEPTANCE.md`, review the mapping of real pipeline boundaries
to these events, and validate actual hardware and acoustic measurements. No
safety threshold or production alert path is changed by this scaffold.
