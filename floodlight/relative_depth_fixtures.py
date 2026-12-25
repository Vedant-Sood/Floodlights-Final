"""Schematic relative inverse-depth arrays for deterministic terrain checks.

Values encode ordering within each array only; they are not metres, actual
camera scenes, or an assessment of a depth model. No model is initialized.
"""

import numpy as np
from numpy.typing import NDArray


def cases() -> dict[str, NDArray[np.float32]]:
    """Return fresh arrays with flat, upper, central and lower-band patterns."""
    shape = (72, 120)
    flat = np.full(shape, 0.4, dtype=np.float32)
    upper = np.full(shape, 0.2, dtype=np.float32)
    upper[8:24, 48:72] = 0.9
    center = np.full(shape, 0.2, dtype=np.float32)
    center[36:54, 48:72] = 0.9
    lower_edge = np.full(shape, 0.8, dtype=np.float32)
    lower_edge[55:] = 0.2
    return {"flat": flat, "upper": upper, "center": center, "lower_edge": lower_edge}
