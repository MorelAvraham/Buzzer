"""Made up shots and made up sensor data."""

import numpy as np
import pandas as pd
import pytest

from consistency import compare_shot, summary
from release_from_sensor import evaluate, find_peaks, learn, make_folds


def shots(n=60, shift=0.0, seed=3):
    rng = np.random.default_rng(seed)
    made = np.arange(n) % 2
    return pd.DataFrame({
        "shot": np.arange(n) + 1, "made": made,
        "release_angle_deg": rng.normal(52, 1.5, n) - shift * (1 - made),
        "release_height_m": rng.normal(2.3, 0.03, n),
    })


def measure(result, key):
    return next(m for m in result["measures"] if m["key"] == key)


def test_a_difference_that_is_there_is_found():
    r = summary(shots(shift=4))
    assert measure(r, "release_angle_deg")["differs"]
    assert measure(r, "release_angle_deg")["difference_high"] < 0
    assert not measure(r, "release_height_m")["differs"]


def test_no_difference_is_claimed_too_often():
    # With a 95 % range about 1 in 20 is wrong by chance.
    wrong = sum(measure(summary(shots(seed=s)), "release_angle_deg")["differs"] for s in range(60))
    assert wrong <= 7


def test_few_misses_are_not_compared():
    d = shots()
    d["made"] = 1
    d.loc[:4, "made"] = 0
    assert "differs" not in measure(summary(d), "release_angle_deg")


def test_one_shot_against_the_usual_range():
    r = summary(shots())
    found = compare_shot({"release_angle_deg": 45.0, "release_height_m": 2.3}, r)
    assert [f["key"] for f in found] == ["release_angle_deg"] and found[0]["side"] == "below"


def sensor(releases, delay=20, seed=0, false_peak=None):
    rng = np.random.default_rng(seed)
    t = np.arange(0, releases[-1] + 3000, 1000 / 240)
    g = rng.normal(0, 15, (len(t), 3))
    for r in releases:
        g[:, 2] += rng.normal(900, 80) * np.exp(-0.5 * ((t - r - delay - rng.normal(0, 6)) / 40) ** 2)
        g[:, 0] += 250 * np.exp(-0.5 * ((t - r + 700) / 90) ** 2)  # lifting the ball
    if false_peak:
        g[:, 1] += 300 * np.exp(-0.5 * ((t - false_peak) / 60) ** 2)  # a dribble
    return pd.DataFrame({"t_ms": t, "gx": g[:, 0], "gy": g[:, 1], "gz": g[:, 2]})


def test_release_from_the_hand():
    a, b = [3000 + 5000 * i for i in range(12)], [2500 + 6000 * i for i in range(12)]
    sessions = [(sensor(a, seed=1, false_peak=5500), a), (sensor(b, seed=2, false_peak=6000), b)]
    folds, how = make_folds(sessions, ["P01", "P02"])
    assert how.startswith("one player")
    r = evaluate(folds)
    assert (r["found"], r["missed"], r["extra"]) == (24, 0, 0)
    assert r["error_ms_middle"] < 15
    assert learn(sessions)["delay_ms"] == pytest.approx(20, abs=8)


def test_one_session_is_split_and_no_shot_is_lost():
    a = [3000 + 5000 * i for i in range(11)]
    folds, how = make_folds([(sensor(a), a)], ["P01"])
    assert "all from one session" in how
    assert evaluate(folds)["shots"] == 11
    for train, test in folds:
        assert not {r for _, rs in train for r in rs} & {r for _, rs in test for r in rs}


def test_no_shot_in_a_quiet_sensor():
    quiet = pd.DataFrame({"t_ms": np.arange(0, 9000, 4.0), "gx": 1.0, "gy": 0.0, "gz": 0.0})
    assert find_peaks(quiet, 100) == []
