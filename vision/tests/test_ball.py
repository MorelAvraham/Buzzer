"""The video in these tests is drawn (drawn_video.py). It shows that the steps fit together, not how well they work on court."""

import json
import sys
from pathlib import Path

import numpy as np
import pytest

HERE = Path(__file__).parent
sys.path[:0] = [str(HERE), str(HERE.parent), str(HERE.parents[1] / "analysis")]

import drawn_video as drawn  # noqa: E402
from ball_finder import Court  # noqa: E402
from ball_to_csv import COLUMNS, analyse, to_rows  # noqa: E402
from mark_court import court as court_file  # noqa: E402

COURT = Court(drawn.RIM[0], drawn.RIM[1], drawn.FLOOR)
SHOTS = [
    {"h0": 2.30, "end": 0.02, "T": 1.00, "made": True},
    {"h0": 2.25, "end": 0.32, "T": 0.95, "made": False},  # short
    {"h0": 2.35, "end": -0.03, "T": 1.05, "made": True},
    {"h0": 2.30, "end": -0.30, "T": 1.00, "made": False},  # long
    {"h0": 2.20, "end": 0.05, "T": 0.92, "made": True},
]


@pytest.fixture(scope="module", params=[30, 60])
def found(request, tmp_path_factory):
    file = tmp_path_factory.mktemp("v") / "drawn.mp4"
    releases = drawn.write(file, SHOTS, fps=request.param)
    return analyse(file, COURT), releases, request.param


def test_every_shot_is_found_once(found):
    result, releases, _ = found
    assert len(result["shots"]) == len(SHOTS)
    for s, r in zip(result["shots"], releases):
        assert abs(result["t_ms"][s["release"]] / 1000 - r) < 0.1


def test_made_and_missed(found):
    assert [s["made"] for s in found[0]["shots"]] == [s["made"] for s in SHOTS]


def test_the_rows_give_the_right_measures(found, tmp_path):
    import pandas as pd
    from shots_from_session import FRAME_COLUMNS, load_csv, parser, shots_from_session
    result, _, _ = found
    file = tmp_path / "frames.csv"
    pd.DataFrame(to_rows(result, COURT), columns=COLUMNS).to_csv(file, index=False)
    shots = shots_from_session(None, load_csv(file, FRAME_COLUMNS), parser().parse_args(["--frames", "f", "--out", "o"]))
    assert shots["made"].tolist() == [int(s["made"]) for s in SHOTS]
    for row, s in zip(shots.itertuples(), SHOTS):
        angle = np.degrees(np.arctan2((3.05 - s["h0"]) / s["T"] + 4.905 * s["T"], (4.2 - s["end"]) / s["T"]))
        # The release can be a frame or two late, and the ball goes on rising. So compare the path, not the release.
        assert row.past_rim_centre_m == pytest.approx(-s["end"], abs=0.05)
        assert row.gravity_check == pytest.approx(1, abs=0.05)
        assert row.release_angle_deg == pytest.approx(angle, abs=6)


def test_the_release_from_the_wrists(tmp_path):
    file = tmp_path / "drawn.mp4"
    releases = drawn.write(file, SHOTS[:2])
    lines = ["frame,pose_found,left_wrist_x_px,left_wrist_y_px,right_wrist_x_px,right_wrist_y_px,torso_px"]
    for k in range(270):
        i = min(int(k / 30 // 4), 1)
        s = k / 30 - releases[i]
        x, h = drawn.ball_at(s, SHOTS[i]) if s < 0.02 else (4.23, SHOTS[i]["h0"] + 0.08)
        wx, wy = drawn.to_px(x + 0.12, h - 0.18)
        lines.append(f"{k},1,{wx},{wy},{wx + 20},{wy + 60},{0.5 / drawn.M_PER_PX}")
    pose = tmp_path / "pose.csv"
    pose.write_text("\n".join(lines))
    result = analyse(file, COURT, pose=pose)
    for s, r in zip(result["shots"], releases):
        assert 0 <= result["t_ms"][s["release"]] / 1000 - r < 0.07


def test_the_phone_times_are_used(tmp_path):
    file = tmp_path / "drawn.mp4"
    drawn.write(file, SHOTS[:1])
    times = tmp_path / "t.csv"
    times.write_text("frame,t_ms,sensor_ts_ns,matched\n" + "\n".join(f"{i},{5000 + i * 33.4},0,1" for i in range(150)))
    result = analyse(file, COURT, frametimes=times)
    assert result["t_ms"][0] == 5000 and len(result["shots"]) == 1
    times.write_text("frame,t_ms\n0,1\n")
    with pytest.raises(SystemExit):
        analyse(file, COURT, frametimes=times)


def test_the_court_file(tmp_path):
    from court import load_court
    file = tmp_path / "c.json"
    file.write_text(json.dumps(court_file([(200, 160), (200, 460), (613, 460), (613, 263)], 2.0, 4.2)))
    scale = load_court(file)
    assert scale.name == "plane"
    x, h = scale.to_metres(406.5, 361.5)
    assert x == pytest.approx(2.1, abs=0.01) and h == pytest.approx(1.0, abs=0.02)
    with pytest.raises(ValueError):
        court_file([(200, 460), (200, 160)], 2.0, 4.2)


def test_a_large_video_gives_places_in_its_own_pixels(tmp_path):
    file = tmp_path / "large.mp4"
    drawn.write(file, SHOTS[:2], size=2)
    result = analyse(file, Court(2 * drawn.RIM[0], 2 * drawn.RIM[1], 2 * drawn.FLOOR))
    assert [s["made"] for s in result["shots"]] == [True, False]
    s = result["shots"][0]
    k = s["release"] + 10
    x, h = drawn.ball_at(result["t_ms"][k] / 1000 - 1.5, SHOTS[0])
    px = drawn.to_px(x, h)
    assert np.hypot(s["seen"][k][0] - 2 * px[0], s["seen"][k][1] - 2 * px[1]) < 8
