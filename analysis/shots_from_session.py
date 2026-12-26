"""Load one recorded session and write one row per shot.

Inputs (formats in data/README.md):
  - a hand sensor CSV: t_ms, ax, ay, az, gx, gy, gz
  - a per-frame video CSV: frame, t_ms, ball_x_px, ball_y_px, ball_in_hand,
    ball_in_rim, rim_x_px, rim_y_px, floor_y_px

Both files use the phone clock in milliseconds, so the script can match
them by time stamp.

For each shot the script finds, from the video:
  - the release frame: the first frame in which the ball is out of the hand
  - release height, speed and angle, the highest point, and where and how
    steeply the ball comes down at the rim, from a path fitted through all
    frames of the flight (ball_path.py)
  - made or missed: did the ball pass through the rim
  - the knees and the back at the release, if there is a pose file
and, from the hand sensor, in a window around the video release:
  - the peak turning speed of the hand (a first estimate of the wrist snap)
  - the time of that peak, and how far it is from the video release

Run:
    python shots_from_session.py --sensor sample/synthetic_hand.csv \\
        --frames sample/synthetic_frames.csv --out out/synthetic_shots.csv
"""

import argparse
from pathlib import Path

import numpy as np
import pandas as pd

import ball_path
from court import BALL_RADIUS_M, RIM_RADIUS_M, RimScale, load_court

SENSOR_COLUMNS = ["t_ms", "ax", "ay", "az", "gx", "gy", "gz"]
FRAME_COLUMNS = [
    "frame",
    "t_ms",
    "ball_x_px",
    "ball_y_px",
    "ball_in_hand",
    "ball_in_rim",
    "rim_x_px",
    "rim_y_px",
    "floor_y_px",
]


def load_csv(path, columns):
    df = pd.read_csv(path)
    missing = [c for c in columns if c not in df.columns]
    if missing:
        raise SystemExit(f"{path}: missing columns {missing}")
    return df.sort_values("t_ms").reset_index(drop=True)


def find_releases(frames, min_hold_frames, min_free_frames):
    """Return the index of each release frame.

    A release is a frame where the ball is out of the hand, after at least
    min_hold_frames in the hand, and the ball stays out of the hand for at
    least min_free_frames.
    """
    in_hand = frames["ball_in_hand"].fillna(0).astype(int).to_numpy()
    releases = []
    run = 0
    for i, v in enumerate(in_hand):
        if v == 1:
            run += 1
            continue
        if run >= min_hold_frames and in_hand[i : i + min_free_frames].sum() == 0:
            releases.append(i)
        run = 0
    return releases


def video_measures(frames, start, end, court=None):
    """Measures from the video for one shot. start is the release frame index."""
    shot = frames.iloc[start:end]
    rel = frames.iloc[start]
    out = {
        "release_frame": int(rel["frame"]),
        "release_t_ms": int(round(rel["t_ms"])),
        "made": int(shot["ball_in_rim"].fillna(0).max() > 0),
    }
    if court is None:
        rim_x, rim_y, floor_y = (shot[c].median() for c in ("rim_x_px", "rim_y_px", "floor_y_px"))
        if not floor_y > rim_y:
            return out
        court = RimScale(rim_x, rim_y, floor_y)
    out["scale"] = court.name
    x, h = court.to_metres(shot["ball_x_px"], shot["ball_y_px"])
    t = (shot["t_ms"].to_numpy(float) - float(rel["t_ms"])) / 1000

    # Only the free flight: up to the frame where the ball could touch the rim or the board.
    near = np.flatnonzero(x < RIM_RADIUS_M + 2 * BALL_RADIUS_M)
    stop = near[0] if len(near) else len(x)
    flight = ball_path.fit(t[:stop], x[:stop], h[:stop])
    if flight is None:
        return out  # too few frames for a path, so no angle and no height
    rim = ball_path.at_rim(flight)
    values = ball_path.at_release(flight, 0.0)
    values["apex_height_m"] = ball_path.apex_height(flight)
    values["entry_angle_deg"] = rim["entry_angle_deg"] if rim else np.nan
    values["past_rim_centre_m"] = rim["past_rim_centre_m"] if rim else np.nan
    values["path_error_m"] = flight["error_m"]
    values["gravity_check"] = flight["gravity_check"]
    out.update({k: round(v, 1 if k.endswith("deg") else 3) for k, v in values.items()})
    out["path_frames"] = flight["frames"]
    return out


def pose_measures(pose, release_t_ms, dip_ms=1200):
    """Knee and back angles from vision/pose_to_csv.py: at the release, and the deepest knee bend before it."""
    ok = pose[pose["pose_found"] == 1]
    before = ok[(ok["t_ms"] >= release_t_ms - dip_ms) & (ok["t_ms"] <= release_t_ms)]
    if before.empty or release_t_ms - before["t_ms"].iloc[-1] > 100:
        return {}
    # The knee on the side of the camera is the one that is seen well. The two are averaged when both are there.
    knee = before[["left_knee_deg", "right_knee_deg"]].mean(axis=1)
    return {
        "knee_release_deg": round(float(knee.iloc[-1]), 1),
        "knee_dip_deg": round(float(knee.min()), 1),
        "back_release_deg": round(float(before["back_deg"].iloc[-1]), 1),
    }


def sensor_measures(sensor, release_t_ms, before_ms, after_ms):
    """Measures from the hand sensor in a window around the video release."""
    lo = release_t_ms - before_ms
    hi = release_t_ms + after_ms
    win = sensor[(sensor["t_ms"] >= lo) & (sensor["t_ms"] <= hi)]
    if win.empty:
        return {
            "sensor_samples": 0,
            "gyro_peak_dps": np.nan,
            "gyro_peak_t_ms": np.nan,
            "gyro_peak_minus_release_ms": np.nan,
        }
    gyro = np.sqrt(win["gx"] ** 2 + win["gy"] ** 2 + win["gz"] ** 2)
    i = int(gyro.to_numpy().argmax())
    peak_t = int(win["t_ms"].iloc[i])
    return {
        "sensor_samples": len(win),
        "gyro_peak_dps": round(float(gyro.iloc[i]), 1),
        "gyro_peak_t_ms": peak_t,
        "gyro_peak_minus_release_ms": peak_t - release_t_ms,
    }


def shots_from_session(sensor, frames, args, court=None, pose=None):
    """sensor can be None, for a session that has only video."""
    if sensor is not None:
        sensor = sensor.copy()
        sensor["t_ms"] = sensor["t_ms"] + args.sensor_offset_ms
    releases = find_releases(frames, args.min_hold_frames, args.min_free_frames)
    rows = []
    for n, start in enumerate(releases):
        nxt = releases[n + 1] if n + 1 < len(releases) else len(frames)
        t0 = frames["t_ms"].iloc[start]
        end = start
        while end < nxt and frames["t_ms"].iloc[end] - t0 <= args.max_flight_ms:
            end += 1
        row = {"shot": n + 1}
        row.update(video_measures(frames, start, end, court))
        if pose is not None:
            row.update(pose_measures(pose, row["release_t_ms"]))
        if sensor is not None:
            row.update(sensor_measures(sensor, row["release_t_ms"], args.before_ms, args.after_ms))
        rows.append(row)
    return pd.DataFrame(rows)


def use_labels(shots, labels):
    """Made or missed as marked by hand wins over what the video says. Columns: shot, made."""
    by_shot = labels.dropna(subset=["made"]).set_index("shot")["made"].astype(int)
    shots["made_video"] = shots["made"]
    shots["made"] = shots["shot"].map(by_shot).fillna(shots["made"]).astype(int)
    return shots


def parser():
    p = argparse.ArgumentParser(description="Write one row per shot for one recorded session.")
    p.add_argument("--sensor", help="hand sensor CSV. Leave it out for a session with only video")
    p.add_argument("--frames", required=True, help="per-frame video CSV")
    p.add_argument("--out", required=True, help="output CSV, one row per shot")
    p.add_argument("--court", help="court JSON from vision/mark_court.py. Without it the rim height is the scale")
    p.add_argument("--pose", help="pose CSV from vision/pose_to_csv.py")
    p.add_argument("--labels", help="CSV with the columns shot and made, marked by hand")
    p.add_argument("--sensor-offset-ms", type=int, default=0,
                   help="added to the sensor time stamps if the two clocks are not aligned")
    p.add_argument("--before-ms", type=int, default=300, help="sensor window before the video release")
    p.add_argument("--after-ms", type=int, default=200, help="sensor window after the video release")
    p.add_argument("--min-hold-frames", type=int, default=5, help="frames in the hand before a release")
    p.add_argument("--min-free-frames", type=int, default=3, help="frames out of the hand after a release")
    p.add_argument("--max-flight-ms", type=int, default=2000, help="how long to follow the ball after release")
    return p


def main():
    args = parser().parse_args()
    sensor = load_csv(args.sensor, SENSOR_COLUMNS) if args.sensor else None
    frames = load_csv(args.frames, FRAME_COLUMNS)
    court = load_court(args.court) if args.court else None
    pose = pd.read_csv(args.pose) if args.pose else None
    shots = shots_from_session(sensor, frames, args, court, pose)
    if args.labels and len(shots):
        shots = use_labels(shots, pd.read_csv(args.labels))
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    shots.to_csv(out, index=False)
    print(f"found {len(shots)} shots, wrote {out}")


if __name__ == "__main__":
    main()
