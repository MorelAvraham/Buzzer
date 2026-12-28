"""Write a small sample session folder for the laptop demo report.

Every number is made up. Nothing here is a measurement. See SAMPLE.txt in the folder.

    python sample/make_demo_session.py
"""

from pathlib import Path
import json
import sys

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import make_sample  # noqa: E402

BASE = "20270110_P00_S01"
CLOCK_OFFSET_MS = 250.0
OUT = HERE / "demo_session"


def with_board(df):
    out = df.copy()
    out["board_us"] = np.round((out["t_ms"] - CLOCK_OFFSET_MS) * 1000).astype(int)
    return out


def other_point(hand, scale, delay_ms, rng):
    df = hand.copy()
    df["t_ms"] = df["t_ms"] + delay_ms
    for c in ("gx", "gy", "gz"):
        df[c] = df[c] * scale + rng.normal(0, 3, len(df))
    for c in ("ax", "ay"):
        df[c] = df[c] * scale + rng.normal(0, 0.15, len(df))
    df["az"] = 9.81 + (df["az"] - 9.81) * scale
    return with_board(df)


def main():
    rng = np.random.default_rng(make_sample.SEED)
    frames = make_sample.make_frames(rng)
    hand = with_board(make_sample.make_sensor(rng))
    OUT.mkdir(parents=True, exist_ok=True)
    hand.to_csv(OUT / f"{BASE}_hand.csv", index=False)
    other_point(hand, 0.7, 4, rng).to_csv(OUT / f"{BASE}_forearm.csv", index=False)
    other_point(hand, 0.45, 8, rng).to_csv(OUT / f"{BASE}_upper.csv", index=False)
    frames.to_csv(OUT / f"{BASE}_frames.csv", index=False)
    frametimes = pd.DataFrame({
        "frame": frames["frame"],
        "t_ms": frames["t_ms"],
        "sensor_ts_ns": (frames["t_ms"] * 1_000_000).astype(int),
        "matched": 1,
    })
    frametimes.to_csv(OUT / f"{BASE}_frametimes.csv", index=False)
    # Marks come after each release. Shot 1 and 3 go in, shot 2 is short.
    marks = pd.DataFrame({
        "t_ms": [s["release_ms"] + 1800 for s in make_sample.SHOTS],
        "made": [1, 0, 1],
    })
    marks.to_csv(OUT / f"{BASE}_marks.csv", index=False)
    meta = {
        "session": BASE,
        "player": "P00",
        "sample_data": True,
        "notes": "SAMPLE DATA. Made up session for the laptop demo report. Not a recording.",
        "phone_model": "sample",
        "measured_fps": 30.0,
        "sensor_rate_hz": 120,
        "sensor_points": ["hand", "forearm", "upper"],
        "marked_made": 2,
        "marked_missed": 1,
        "packets_received": 1200,
        "packets_lost": 2,
        "clock_pings": 8,
        "clock_offset_ms": CLOCK_OFFSET_MS,
        "clock_rate": 1.0,
        "clock_worst_round_trip_ms": 6.0,
        "first_frame_sure": True,
        "sleeve_disconnects": 0,
    }
    (OUT / f"{BASE}_meta.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    (OUT / "SAMPLE.txt").write_text(
        "SAMPLE DATA\n"
        "This folder is a made up session for the laptop demo report.\n"
        "It is not a recording of a player. No number in it is a measured result.\n",
        encoding="utf-8",
    )
    print(f"wrote sample session to {OUT}")


if __name__ == "__main__":
    main()
