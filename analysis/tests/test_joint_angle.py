"""The arm is simulated (simulated_arm.py). U3 has to show how exact the angle is on a real arm."""

import numpy as np
import pytest

from joint_angle import at_release, joint_angle
from simulated_arm import sensors

SHOTS = [20 + 8 * i for i in range(6)]


@pytest.mark.parametrize("seed", range(8))
def test_the_angle_on_a_simulated_arm(seed):
    s, truth = sensors(SHOTS, seed=seed)
    for name, a, b in (("elbow", "upper", "forearm"), ("wrist", "forearm", "hand")):
        out, details = joint_angle(s[a], s[b])
        error = np.interp(truth["t_ms"], out["t_ms"], out["angle_deg"]) - truth[name]
        assert np.sqrt(np.mean(error ** 2)) < 5, (name, details)


def test_without_errors_in_the_sensors_it_is_exact():
    s, truth = sensors(SHOTS, noise=0, sway=0.1)
    out, _ = joint_angle(s["upper"], s["forearm"])
    error = np.interp(truth["t_ms"], out["t_ms"], out["angle_deg"]) - truth["elbow"]
    assert np.abs(error).max() < 2


def test_the_measures_of_one_shot():
    s, truth = sensors(SHOTS, seed=1)
    out, _ = joint_angle(s["upper"], s["forearm"])
    r = SHOTS[2] * 1000
    m = at_release(out, r, "elbow")
    assert m["elbow_release_deg"] == pytest.approx(np.interp(r, truth["t_ms"], truth["elbow"]), abs=5)
    assert m["elbow_smallest_deg"] == pytest.approx(80, abs=6)
    assert m["elbow_fastest_minus_release_ms"] == pytest.approx(-45, abs=12)
    assert at_release(out, -5, "elbow") == {}


def test_no_calibration_is_refused():
    s, _ = sensors(SHOTS)
    late = {k: v[v["t_ms"] > 19300] for k, v in s.items()}
    with pytest.raises(ValueError):
        joint_angle(late["upper"], late["forearm"], calibration_end_ms=900)
