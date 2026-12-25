"""Floor-object rule on generated depth planes; no model or camera."""

import numpy as np

from floodlight.core.hazards.ground import GroundHazards, GroundRules, standing_objects


def scene(obstacle: bool, shift: int = 0) -> np.ndarray:
    depth = np.zeros((54, 96), np.float32)
    depth[20:] = np.linspace(0, 1, 34, dtype=np.float32)[:, None]
    if obstacle:
        depth[28:46, 38 + shift : 58 + shift] = 0.95
    return depth


def test_object_on_floor_must_persist_and_empty_floor_stays_quiet():
    rule = GroundHazards()
    assert [rule.evaluate(scene(True), (), t) for t in (0, 300)] == [None, None]
    left, right = rule.evaluate(scene(True), (), 600)
    assert left < 0.5 < right
    assert rule.evaluate(scene(False), (), 900) is None
    assert rule.evaluate(scene(True), (), 1200) is None


def test_gap_or_jump_restarts_and_named_objects_are_left_to_the_detector():
    rule = GroundHazards()
    for t in (0, 300):
        rule.evaluate(scene(True), (), t)
    assert rule.evaluate(scene(True), (), 2000) is None
    assert rule.evaluate(scene(True, 25), (), 2300) is None
    assert standing_objects(scene(True), [(0.35, 0.3, 0.65, 0.9)], GroundRules()) == []


def test_no_floor_is_unknown_rather_than_empty():
    flat = np.tile(np.linspace(0, 1, 96, dtype=np.float32), (54, 1))
    assert standing_objects(flat, (), GroundRules()) is None
