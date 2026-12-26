"""A whole made up session, from the files that the app would write to the page."""

import json

import numpy as np
import pandas as pd

import run_session
from court import RIM_HEIGHT_M
from report import page
from simulated_arm import sensors

RIM, FLOOR, M_PER_PX = (300.0, 200.0), 700.0, RIM_HEIGHT_M / 500


def frames(shots, seconds, seed=0):
    """Per-frame video data with a known path. Misses are short and have a lower angle."""
    rng = np.random.default_rng(seed)
    n = int(seconds * 30)
    df = pd.DataFrame({"frame": range(n), "t_ms": np.arange(n) * 1000 / 30, "ball_x_px": np.nan, "ball_y_px": np.nan,
                       "ball_in_hand": 0, "ball_in_rim": 0, "rim_x_px": RIM[0], "rim_y_px": RIM[1], "floor_y_px": FLOOR})
    made = [i % 2 == 0 for i in range(len(shots))]
    for r, good in zip(shots, made):
        T = rng.normal(1.0 if good else 0.9, 0.015)
        end, h0 = rng.normal(0, 0.03) if good else rng.normal(0.35, 0.05), rng.normal(2.3, 0.02)
        s = df["t_ms"] / 1000 - r
        fly = (s >= 0) & (s <= T)
        x = 4.2 + (end - 4.2) * s / T
        h = h0 + ((3.05 - h0) / T + 4.905 * T) * s - 4.905 * s * s
        df.loc[fly, "ball_x_px"] = RIM[0] + x / M_PER_PX + rng.normal(0, 1.5, n)
        df.loc[fly, "ball_y_px"] = FLOOR - h / M_PER_PX + rng.normal(0, 1.5, n)
        df.loc[(s < 0) & (s > -0.4), "ball_in_hand"] = 1
        if good:
            df.loc[(s - T).abs().idxmin(), "ball_in_rim"] = 1
    return df, made


def write_session(folder, count=24):
    shots = [20 + 8 * i for i in range(count)]
    base = "20270110_P01_S01"
    arm, truth = sensors(shots, seed=2)
    for name, df in arm.items():
        df.to_csv(folder / f"{base}_{name}.csv", index=False)
    df, made = frames(shots, shots[-1] + 3)
    df.to_csv(folder / f"{base}_frames.csv", index=False)
    (folder / f"{base}_meta.json").write_text(json.dumps({"player": "P01", "phone_model": "made up", "measured_fps": 30.0,
                                                          "packets_received": 4000, "packets_lost": 3}))
    return base, shots, made, truth


def test_a_whole_session(tmp_path):
    base, times, made, truth = write_session(tmp_path)
    out, shots = run_session.run(tmp_path, note="Made up data")
    assert shots["made"].tolist() == [int(m) for m in made]
    assert (shots["release_t_ms"] - np.array(times) * 1000).abs().max() < 34
    elbow = np.interp(shots["release_t_ms"], truth["t_ms"], truth["elbow"])
    assert (shots["elbow_release_deg"] - elbow).abs().max() < 5
    result = json.loads((tmp_path / f"{base}_consistency.json").read_text())
    angle = next(m for m in result["measures"] if m["key"] == "release_angle_deg")
    assert angle["differs"] and angle["missed_middle"] < angle["made_middle"]
    text = out.read_text()
    assert "Made up data" in text and "Release angle was" in text and "12 of 24" in text
    assert "3 of 4003 packets lost" in text


def test_hand_marks_and_only_video(tmp_path):
    base, _, _, _ = write_session(tmp_path, 4)
    for name in ("hand", "forearm", "upper"):
        (tmp_path / f"{base}_{name}.csv").unlink()
    (tmp_path / f"{base}_labels.csv").write_text("shot,made\n1,0\n2,0\n")
    out, shots = run_session.run(tmp_path)
    assert shots["made"].tolist() == [0, 0, 1, 0]
    assert "marked by hand" in out.read_text() and "not compared yet" in out.read_text()


def test_a_page_without_shots():
    assert "No shots were found" in page(pd.DataFrame(), "Empty")
