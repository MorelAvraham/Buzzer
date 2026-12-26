"""All data in these tests is made up. They show that the code finds what was put in, not how good it is on court."""

import json
import math

import numpy as np
import pandas as pd
import pytest

import ball_path
import make_sample
from court import FREE_THROW_LINE_M, PlaneScale, RimScale, load_court
from shots_from_session import parser, shots_from_session, use_labels

ARGS = parser().parse_args(["--frames", "f", "--out", "o"])


def sample():
    rng = np.random.default_rng(0)
    return make_sample.make_sensor(rng), make_sample.make_frames(rng)


def true_angle(shot):
    T = shot["flight_s"]
    return math.degrees(math.atan2((3.05 - shot["h0_m"] + 0.5 * 9.81 * T * T) / T, shot["target_m"] / T))


def flight(h0=2.3, short=0.0, T=1.0, fps=30, noise=0.0, seed=0):
    rng = np.random.default_rng(seed)
    t = np.arange(0, T, 1 / fps)
    x = 4.2 + (short - 4.2) * t / T
    h = h0 + (3.05 - h0 + 0.5 * 9.81 * T * T) / T * t - 0.5 * 9.81 * t * t
    return t, x + rng.normal(0, noise, len(t)), h + rng.normal(0, noise, len(t))


def test_the_sample_gives_what_was_put_in():
    sensor, frames = sample()
    shots = shots_from_session(sensor, frames, ARGS)
    assert shots["made"].tolist() == [1, 0, 1]
    for row, truth in zip(shots.itertuples(), make_sample.SHOTS):
        assert row.release_angle_deg == pytest.approx(true_angle(truth), abs=1)
        assert row.release_height_m == pytest.approx(truth["h0_m"], abs=0.03)
        assert row.past_rim_centre_m == pytest.approx(truth["target_m"] - 4.2, abs=0.05)
        assert row.gravity_check == pytest.approx(1, abs=0.03)


def test_a_session_with_only_video():
    _, frames = sample()
    shots = shots_from_session(None, frames, ARGS)
    assert len(shots) == 3 and "gyro_peak_dps" not in shots


def test_a_few_wrong_balls_do_not_move_the_path():
    t, x, h = flight(noise=0.01)
    h[7], x[15], h[20] = h[7] + 0.8, x[15] - 1.5, h[20] - 0.5
    f = ball_path.fit(t, x, h)
    assert f["left_out"] >= 3
    assert ball_path.at_release(f, 0)["release_height_m"] == pytest.approx(2.3, abs=0.03)


def test_short_is_below_zero_and_long_is_above():
    assert ball_path.at_rim(ball_path.fit(*flight(short=0.3)))["past_rim_centre_m"] == pytest.approx(-0.3)
    assert ball_path.at_rim(ball_path.fit(*flight(short=-0.3)))["past_rim_centre_m"] == pytest.approx(0.3)


def test_a_ball_that_stays_below_the_rim_has_no_place_at_the_rim():
    t = np.arange(0, 0.6, 1 / 30)
    f = ball_path.fit(t, 4.2 - 3 * t, 1.5 + 3 * t - 4.905 * t * t)
    assert ball_path.at_rim(f) is None


def test_too_few_frames_give_no_numbers():
    assert ball_path.fit([0, 0.03, 0.06], [4, 3.9, 3.8], [2, 2.1, 2.2]) is None


def camera(x_m, h_m, turn_deg=12, away_m=6.0, f_px=1500):
    """A pinhole camera at 1.2 m, off to the side and turned, that looks at the plane of the shot."""
    turn = math.radians(turn_deg)
    # The camera stands in front of the middle between the line and the rim.
    dx, dz = np.asarray(x_m) - 2.1, away_m
    right = dx * math.cos(turn) - dz * math.sin(turn)
    depth = dx * math.sin(turn) + dz * math.cos(turn)
    return 960 + f_px * right / depth, 700 - f_px * (np.asarray(h_m) - 1.2) / depth


def test_the_plane_is_right_when_the_camera_is_turned_and_the_rim_alone_is_not():
    known = [(0, 3.05), (0, 0), (FREE_THROW_LINE_M, 0), (FREE_THROW_LINE_M, 2.0)]
    plane = PlaneScale([camera(*p) for p in known], known)
    assert plane.error_m < 1e-6
    t, x, h = flight()
    px, py = camera(x, h)
    a, b = plane.to_metres(px, py)
    assert np.allclose(a, x, atol=1e-6) and np.allclose(b, h, atol=1e-6)
    by_plane = ball_path.at_release(ball_path.fit(t, a, b), 0)["release_height_m"]
    rx, ry = camera(0, 3.05)
    a, b = RimScale(rx, ry, camera(0, 0)[1]).to_metres(px, py)
    by_rim = ball_path.at_release(ball_path.fit(t, a, b), 0)["release_height_m"]
    assert by_plane == pytest.approx(2.3, abs=0.001)
    assert abs(by_rim - 2.3) > 0.1  # this is the mistake that the plane corrects


def test_points_on_one_line_are_refused():
    with pytest.raises(ValueError):
        PlaneScale([(0, 0), (1, 0), (2, 0), (3, 0)], [(0, 0), (1, 0), (2, 0), (3, 0)])


def test_court_file(tmp_path):
    known = [(0, 3.05), (0, 0), (4.2, 0), (4.2, 2.0)]
    file = tmp_path / "court.json"
    file.write_text(json.dumps({"points": [{"px": [float(v) for v in camera(*p)], "m": p} for p in known]}))
    assert load_court(file).name == "plane"
    file.write_text(json.dumps({"rim_x_px": 1, "rim_y_px": 300, "floor_y_px": 1000}))
    assert load_court(file).name == "rim"


def test_hand_marks_win():
    shots = pd.DataFrame({"shot": [1, 2, 3], "made": [1, 1, 0]})
    out = use_labels(shots, pd.DataFrame({"shot": [2, 3], "made": [0, np.nan]}))
    assert out["made"].tolist() == [1, 0, 0] and out["made_video"].tolist() == [1, 1, 0]


def test_the_app_can_still_read_the_shots():
    sensor, frames = sample()
    shots = shots_from_session(sensor, frames, ARGS)
    # The columns that the app reads, see app ShotResults.kt
    assert {"shot", "release_t_ms", "release_height_m", "apex_height_m", "release_angle_deg", "made", "gyro_peak_dps"} <= set(shots)


def test_a_court_file_with_only_the_rim_works_from_both_sides(tmp_path):
    _, frames = sample()
    file = tmp_path / "court.json"
    for mirror in (False, True):
        f = frames.copy()
        if mirror:
            f["ball_x_px"], f["rim_x_px"] = 2000 - f["ball_x_px"], 2000 - f["rim_x_px"]
        file.write_text(json.dumps({"rim_x_px": f["rim_x_px"].median(), "rim_y_px": 300.0, "floor_y_px": 1000.0}))
        shots = shots_from_session(None, f, ARGS, load_court(file))
        assert shots["release_angle_deg"].tolist() == pytest.approx([true_angle(s) for s in make_sample.SHOTS], abs=1)
