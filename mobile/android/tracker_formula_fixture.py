#!/usr/bin/env python3
"""Generate rational-arithmetic fixtures from the desktop tracker filter equations.

This uses Python Fraction, not NumPy or the desktop runtime. The formulas are the
independent 2x2 blocks of core/tracker.py's F P F^T + Q and measurement update.
"""

import sys
from fractions import Fraction as F
from pathlib import Path

cases = [
    (0, ("0.10", "0.20", "0.40", "0.60")),
    (100, ("0.12", "0.19", "0.42", "0.59")),
    (200, None),
    (300, ("0.17", "0.18", "0.47", "0.58")),
    (400, ("0.20", "0.17", "0.50", "0.57")),
    (500, ("0.22", "0.16", "0.52", "0.56")),
    (600, ("0.24", "0.15", "0.54", "0.55")),
    (700, ("0.26", "0.14", "0.56", "0.54")),
    (800, ("0.28", "0.13", "0.58", "0.53")),
    (900, ("0.30", "0.12", "0.60", "0.52")),
    (1000, ("0.32", "0.11", "0.62", "0.51")),
    (1100, ("0.34", "0.10", "0.64", "0.50")),
]
pos = [F(x) for x in cases[0][1]]
vel = [F(0) for _ in pos]
pp = [F("0.02") for _ in pos]
pv = [F(0) for _ in pos]
vp = [F(0) for _ in pos]
vv = [F("0.02") for _ in pos]
last = 0
history = [0]
lines = ["# time_ms,input_box_or_dash,position_0..3,velocity_0..3,history_timestamps"]
for index, (now, measurement) in enumerate(cases):
    if index:
        dt = F(now - last, 1000)
        for i in range(4):
            pos[i] += dt * vel[i]
            a, b, c, d = pp[i], pv[i], vp[i], vv[i]
            pp[i] = a + dt * b + dt * c + dt * dt * d + F("0.001")
            pv[i] = b + dt * d
            vp[i] = c + dt * d
            vv[i] = d + F("0.001")
        if measurement:
            for i in range(4):
                kp = pp[i] / (pp[i] + F("0.003"))
                kv = vp[i] / (pp[i] + F("0.003"))
                residual = F(measurement[i]) - pos[i]
                pos[i] += kp * residual
                vel[i] += kv * residual
                a, b, c, d = pp[i], pv[i], vp[i], vv[i]
                pp[i] = a - kp * a
                pv[i] = b - kp * b
                vp[i] = c - kv * a
                vv[i] = d - kv * b
            history = [*history, now][-8:]
    last = now
    value = "-" if measurement is None else ":".join(measurement)
    lines.append(
        ",".join(
            [str(now), value, *[repr(float(x)) for x in pos + vel], ":".join(map(str, history))]
        )
    )
result = "\n".join(lines) + "\n"
fixture = Path(__file__).parent / "app/src/test/resources/tracking/kalman-formula.csv"
if "--write" in sys.argv:
    fixture.parent.mkdir(parents=True, exist_ok=True)
    fixture.write_text(result)
else:
    assert fixture.read_text() == result, "rational reference fixture differs"
print(f"{len(cases)} generated rational filter steps verified")
