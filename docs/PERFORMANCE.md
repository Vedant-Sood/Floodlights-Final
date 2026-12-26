> Publication note: historical local report JSON files were omitted from this source snapshot. References to those files describe prior evidence and do not link to available reports.

# M12 development measurements

The three checked-in reports come from a clean checkout of
[877630b](https://github.com/Vedant-Sood/floodlights/commit/877630b502d82d796a4e4d8c306f63d431b8a801ed95da7b491d8c1d5c1f04c6)
on Linux x86-64, Python 3.12.14, ONNX Runtime 1.32.0 CPU, a two-CPU quota
and three logical CPUs reported to Python. The host was shared. The runs
used generated inputs. No device or field performance is established.
See [instructions and scoring](EVALUATION.md) for the input and timing rules.

## Workload and limitations

- Benchmark (`reports/bench.json`, omitted from this snapshot). The 30-second budget included media
  preparation. Active replay lasted 13.868 seconds at 640 × 360. The app
  captured 200 frames and accepted 12 fresh vision results. Vision p95
  was 742 ms over 31 calls. Depth p95 was 3,336 ms over just four calls.
  Audio inference p95 was 244 ms over 21 calls. Alerts were unavailable
  through the physical output path. No dispatch latency can stand in for
  verified acoustic onset.
- Labelled evaluation (`reports/eval.json`, omitted). One generated warning-level
  obstacle produced a first dispatch at 922 ms and one duplicate. Both clips
  were degraded. There were no usable negative seconds and no critical
  labels. The nominal per-kind recall on a single drawing has no predictive
  value for mobility. A development run under heavier load missed the
  event. A separate CLI run matched it with two duplicates. These differences
  make throughput and false-alert measurements on representative devices
  important.
- [Branch run](https://github.com/Vedant-Sood/floodlights/actions/runs/50770727360).
  Ubuntu and Windows Python 3.12 each executed generated CLI replay with
  verified models, GPX and null speech. Both printed the camera limitation,
  matched the drawing with two duplicates and reported zero degraded
  evaluation clips. These runners, test durations and inputs cannot
  establish delivered output, accuracy or sustainable speed.
- Conversion experiment (`reports/quantization.json`, omitted). Fifteen timed calls
  per export on generated inputs, one CPU thread. Both QInt8 and QUInt8
  detector variants shrank to about 1.05 MB but missed both development
  drawings. The FP32 version detected both. Audio QInt8 and QUInt8 exports
  were about 4.98 MB each and slower than FP32. The quantizer emitted
  preprocessing guidance and a warning about an unsupported integer pad
  tensor. These are mixed graphs with integer kernels. The original weights
  remain selected. The pinned relative depth export already uses dynamic
  integer operators. No static calibration was attempted.

## Targets and next measurements

| Reference goal | Evidence or gap | Next step |
| --- | --- | --- |
| At least 10 fresh vision results/s | 0.87/s in the constrained run. Goal missed here. | Profile loading, scheduling, video decoding and inference separately. Compare one and two vision threads on the actual device. Preserve age limits. |
| Critical frame to audio p95 at most 300 ms | No labelled critical events or working physical output | Align independent visual onset and acoustic recording. Include buffering and interrupted speech. |
| Sound to audio p95 at most 1.2 s | No labelled sound events. A 960 ms window plus a 480 ms confirmation hop can already exceed the budget. | Measure class-specific onset and short transients under load before changing confirmation rules. |
| Peak RAM up to 1.5 GB with all ordinary features | Parent-only peak 305,598,464 bytes in bench. Interactive workers and speech children excluded. | Profile the whole process tree including speech, maps and vision on target devices. |
| At most 300 MB model files excluding stretch features | 127,525,620 bytes for core, voice, YuNet and SFace. Optional snapshot and Tiny comparison are separate. | See [inventory](../MODELS.md). Count native runtime and system voices separately before packaging. |
| Critical recall at least 0.95 | NOT EVALUATED | Freeze held-out labels and measure timely critical recall with confidence intervals. |
| At most two false warnings per minute walking | NOT EVALUATED | Record representative labelled negative clips with usable input. Investigate repeated alerts per hazard. |
| Parser accuracy at least 0.95 | Fixed command regression corpus passed. No representative held-out voice trial. | Score intent routing separately from transcription across speakers, noise and devices. |
| Ready within 10 s with cached models | Replay deliberately never announces live readiness. | Time device opening, first valid results and audible readiness on live hardware. |

An exploratory 18-second budget with one vision thread produced 5.10 fresh
results/s, and a separate two-thread run produced 2.12/s. Neither met the
goal. Both used null speech on the same shared host. These isolated runs do
not justify changing the default or reducing the freshness requirements.

## Reproduction

Run from a clean checkout after model installation. Use local report names
to preserve the historical measurements.

```sh
uv run --offline --locked floodlight eval --generated --max-seconds 60 --report reports/local-eval.json
uv run --offline --locked floodlight bench --max-seconds 30 --report reports/local-bench.json
uv run --offline --locked python examples/quantize_models.py --repeat 5 --report reports/local-quantization.json
```

## Android phone (2026-12-25)

One phone with a Snapdragon 695 and Android 15, plugged in, lying still in a dark
view. These numbers describe speed only. They say nothing about detecting hazards.

| Setting on generated noise, detector and depth together | Detector per second | Depth per second |
| --- | ---: | ---: |
| Debug build, 1 thread each | 8.0 | 3.2 |
| Debug build, 2 threads each | 8.3 | 3.3 |
| Preview build, 1 thread each | 9.8 | 3.1 |
| Preview build, 2 threads each | 7.5 | 3.0 |
| Preview build, 2 threads each, spinning | 10.4 | 3.0 |

Each row is one five-second run, so small differences are noise. The app uses one
thread per model without spinning, which was close to the fastest with less load.

A six-minute live run used the debug build with camera, microphone and all three
models. It sampled every 15 seconds:

| Measure | Range |
| --- | --- |
| Object results per second | 5.3 to 6.2 |
| Object model work | 125 to 171 ms |
| Age of the shown object result | 321 to 519 ms |
| Depth model work | 325 to 393 ms |
| Age of the shown depth result | 556 to 1,052 ms |
| Sound model work | 11 to 87 ms |
| Memory (PSS) | 251 to 301 MiB, no clear upward trend |
| Microphone restarts, Android thermal status | 0, 0 |

Object speed misses the goal of 10 per second. The shown age includes the wait for
the next result; alerts use a result only within its age limit when it arrives.
Battery temperature was 36.5 °C before and 36.1 °C after. Battery use was not
measured because the phone was charging. Time from a real event to an audible
warning was not measured.

### After the speed changes, same day

Generated noise on the preview build, one five-second run per row:

| Detector provider | Pause between depth pictures | Detector per second | Depth per second |
| --- | ---: | ---: | ---: |
| Default, 1 thread | 0 ms | 11.6 | 3.7 |
| Default, 1 thread | 250 ms | 11.6 | 1.9 |
| XNNPACK, 1 thread | 250 ms | 13.3 | 1.9 |
| XNNPACK, 2 threads | 250 ms | 13.5 | 1.9 |

The app now uses XNNPACK with one thread. In short live runs on the preview build it
gave 8.5 to 9.6 object results per second in 81 to 104 ms each. Depth took about
280 to 320 ms. The goal of 10 per second is close but not met. The last depth result
shown was up to about a second old. Ten starts and stops, the camera app taking the
camera, and turning the screen off all released the camera, with no crash and no
memory growth.

Two ten-minute live runs on the preview build, plugged in, sampled every 15 seconds. The
second had the tools, paces and routes added. Values are lowest, middle and highest:

| Measure | Before | With the new features |
| --- | --- | --- |
| Object results per second | 6.1, 7.8, 9.1 | 5.4, 6.4, 8.2 |
| Object model work, ms | 85, 90, 106 | 85, 100, 127 |
| Depth model work, ms | 302, 312, 331 | 298, 320, 339 |
| Microphone restarts, thermal status | 0, 0 | 0, 0 |

Memory in the second run was 227 to 291 MiB without an upward trend. Battery temperature was 36.5 °C at the end.
Part of the slowdown was a search for small objects on every picture. It now runs only
while Describe or Find is used. In one-minute runs taken in turn, the fixed build averaged
7.4 results per second and a build without the new work 7.1, which is within the noise. Lower light also slows the camera, so runs vary.

A ten-minute run of the build with both speech recognizers, 26 December 2026, plugged in and
sampled every 15 seconds: object results 6.6, 8.2 and 9.6 per second (lowest, middle,
highest), object work 73, 82 and 116 ms, depth work 267, 289 and 441 ms. Memory was 231 to
286 MiB. Battery temperature rose from 31.5 to 33.3 °C. Thermal status and microphone restarts
stayed 0. No spoken command was given during the run. The goal of 10 per second is still
missed, and battery use was not measured.

### Measured by the app itself, 26 December 2026

The app now counts every result and keeps the p50, p95 and maximum of each stage in memory
until it is started again. These are software times, not times to an audible sound. A ten-minute run on the
preview build with spoken warnings on, plugged in, lying still in a dark room:

| Stage, ms | p50 | p95 | Maximum | Count |
| --- | ---: | ---: | ---: | ---: |
| Object model work | 92 | 130 | 193 | 3,978 |
| Object result age | 256 | 299 | 375 | 3,978 |
| Depth model work | 333 | 348 | 380 | 923 |
| Depth result age | 502 | 518 | 584 | 923 |
| Sound model work | 28 | 87 | 108 | 1,250 |
| Sound result age | 79 | 149 | 185 | 1,250 |
| Capture to warning chosen | 101 | 163 | 163 | 6 |
| Capture to tone requested | 161 | 229 | 229 | 6 |
| Capture to speech requested | 660 | 724 | 724 | 6 |

Models loaded in 0.8 s and the first object result came 1.5 s after Start. 6.6 object
results per second against the goal of 10; 2,029 of 6,007 pictures were skipped while the
model was busy, and none of the results was too old to use. Memory was 230 to 284 MiB,
processor use 1.44 cores, battery temperature 35.0 °C before and 35.6 °C after, thermal
status 0. Six warnings are far too few for a p95, and which sound or picture caused each was
not recorded. Battery use was not measured.

For a sound, "capture" is the end of the listening window that completed the warning, so the
table leaves out the time needed to recognize it. A generated horn was played by a laptop
near the phone in two three-minute runs, five times each:

| Horn | During the app's own speech | Otherwise | Warned |
| --- | ---: | ---: | ---: |
| Quieter | 3 | 2 | 0 |
| Laptop at full volume | 3 | 2 | 2 |

The two warnings came roughly 2 and 4 seconds after the horn began, read from two clocks, so
the goal of 1.2 s was missed. In the dark room the app spoke its reminder about limited sensing every minute
and ignored sounds for about four to five seconds each time; the horns happened to fall into step with
it. A warning sound during the app's own speech is missed. One generated horn says nothing
about real vehicles.

The rules for warning sounds were then changed (see MODELS.md) and the repeated reminder was
shortened to a few words. In a two-minute run the full-volume horn was played four times: one fell into the
app's own speech and was missed, and the other three gave a warning after roughly 1, 1 and 3.5 s. One
"Glass breaking" warning had no known cause. Sound model work was 20 ms at p50 and 82 ms at p95, now
twice as often, with 6.9 object results per second.

Tools on the same phone: reading a generated sign took 1.1 to 1.3 s; a spoken command 1.3
to 1.5 s after the last word was heard; one room picture 0.14 s; planning across a made-up map of 40,000
corners 0.2 s. A picture taken in the dark needs about 4 s for the flash, or longer with
Assist on.
