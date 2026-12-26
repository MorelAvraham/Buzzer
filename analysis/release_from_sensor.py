"""Find the shots and their release times from the hand sensor alone, and check them against the video (U2).

This is the simple method that a trained model has to beat.

1. The turning speed of the hand is smoothed a little, over 15 ms.
2. A shot is a peak that is high enough, with no higher peak within 1.5 s.
3. The release is a fixed time before or after that peak. The fixed time is the middle value on
   other shots, never on the shot that is checked.

The check leaves out one session at a time, or one player at a time when there are two or more players.
With only one session it leaves out one block of shots at a time, and says so.

Run:
    python release_from_sensor.py --sensor P01_S01_hand.csv P01_S02_hand.csv \\
        --shots out/P01_S01_shots.csv out/P01_S02_shots.csv --out out/u2.json
"""

import argparse
import json
from pathlib import Path

import numpy as np
import pandas as pd

MATCH_MS = 400  # a peak and a video release that are closer than this are the same shot
APART_MS = 1500


def turning_speed(sensor, smooth_ms=15):
    """Length of the gyroscope vector on an even time grid of 2 ms, with a short running mean."""
    t = sensor["t_ms"].to_numpy(float)
    size = np.sqrt((sensor[["gx", "gy", "gz"]].to_numpy(float) ** 2).sum(1))
    grid = np.arange(t[0], t[-1], 2.0)
    value = np.interp(grid, t, size)
    n = max(1, int(round(smooth_ms / 2)))
    return grid, np.convolve(value, np.ones(n) / n, mode="same")


def find_peaks(sensor, min_dps):
    t, w = turning_speed(sensor)
    peaks = []
    for i in np.argsort(-w):
        if w[i] < min_dps:
            break
        if all(abs(t[i] - p) >= APART_MS for p, _ in peaks):
            peaks.append((float(t[i]), float(w[i])))
    return sorted(peaks)


def match(peaks, releases):
    """Pairs of (peak time, release time), each used once, the closest first."""
    pairs = sorted((abs(p - r), i, j) for i, p in enumerate(peaks) for j, r in enumerate(releases))
    used_p, used_r, out = set(), set(), []
    for d, i, j in pairs:
        if d <= MATCH_MS and i not in used_p and j not in used_r:
            used_p.add(i)
            used_r.add(j)
            out.append((peaks[i], releases[j]))
    return sorted(out)


def learn(sessions):
    """The limit for a peak and the usual time from the release to the peak, from sessions with video."""
    heights, delays = [], []
    for sensor, releases in sessions:
        peaks = find_peaks(sensor, 0)
        height = dict(peaks)
        for p, r in match([p for p, _ in peaks], releases):
            heights.append(height[p])
            delays.append(p - r)
    if not delays:
        raise ValueError("no shot in the sensor data is close to a shot in the video. Check the clocks")
    return {"min_dps": 0.6 * float(np.percentile(heights, 10)), "delay_ms": float(np.median(delays))}


def releases_from_sensor(sensor, model):
    return [p - model["delay_ms"] for p, _ in find_peaks(sensor, model["min_dps"])]


def evaluate(folds):
    """folds is a list of (training sessions, sessions to check)."""
    errors, found, missed, extra = [], 0, 0, 0
    for train, test in folds:
        model = learn(train)
        for sensor, releases in test:
            mine = releases_from_sensor(sensor, model)
            pairs = match(mine, releases)
            errors += [m - r for m, r in pairs]
            found += len(pairs)
            missed += len(releases) - len(pairs)
            extra += len(mine) - len(pairs)
    e = np.abs(errors) if errors else np.array([np.nan])
    return {
        "shots": found + missed, "found": found, "missed": missed, "extra": extra,
        "error_ms_middle": float(np.median(e)), "error_ms_90_percent": float(np.percentile(e, 90)),
        "within_33_ms": float(np.mean(e <= 33)),
    }


def make_folds(sessions, players):
    if len(set(players)) >= 2:
        groups, how = players, "one player left out at a time"
    elif len(sessions) >= 2:
        groups, how = list(range(len(sessions))), "one session left out at a time"
    else:
        sensor, releases = sessions[0]
        blocks = [b for b in np.array_split(np.asarray(releases, float), min(5, len(releases) // 2)) if len(b)]
        if len(blocks) < 2:
            raise ValueError("one session with fewer than 4 shots cannot be checked")
        parts = []
        for b in blocks:
            part = sensor[(sensor["t_ms"] >= b[0] - 1000) & (sensor["t_ms"] <= b[-1] + 1000)]
            parts.append((part, list(b)))
        sessions, groups = parts, list(range(len(parts)))
        how = "one block of shots left out at a time, all from one session"
    folds = []
    for g in dict.fromkeys(groups):
        folds.append(([s for s, k in zip(sessions, groups) if k != g], [s for s, k in zip(sessions, groups) if k == g]))
    return folds, how


def main():
    p = argparse.ArgumentParser(description="Release time from the hand sensor, checked against the video.")
    p.add_argument("--sensor", nargs="+", required=True, help="hand sensor CSV files")
    p.add_argument("--shots", nargs="+", required=True, help="shots CSV files, in the same order")
    p.add_argument("--players", nargs="+", help="player code of each session, for example P01 P01 P02")
    p.add_argument("--out", required=True, help="output JSON")
    args = p.parse_args()
    if len(args.sensor) != len(args.shots) or (args.players and len(args.players) != len(args.sensor)):
        p.error("give one shots file, and one player if you give players, for each sensor file")
    sessions = [(pd.read_csv(a).sort_values("t_ms"), pd.read_csv(b)["release_t_ms"].astype(float).tolist())
                for a, b in zip(args.sensor, args.shots)]
    folds, how = make_folds(sessions, args.players or ["one"] * len(sessions))
    result = evaluate(folds)
    result["checked_with"] = how
    result["model"] = learn(sessions)
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out).write_text(json.dumps(result, indent=2))
    print(json.dumps(result, indent=2))
    print("The video itself knows the release only to one frame.")


if __name__ == "__main__":
    main()
