"""How repeatable are the shots of one player, and what is different when he misses.

Reads the shots CSV files of one player, one or more sessions, and writes one JSON file.

For each measure:
  - spread: the standard deviation over the shots. A small spread means that the player repeats himself.
  - made and missed: the middle value of each group and the difference between them, with a 95 % range from
    drawing the shots again many times (bootstrap). If the range holds zero, the data does not show a
    difference, and the page says so.
  - usual range: the middle 80 % of the player's own made shots. A later shot can be compared with it.

The player is compared only with himself. There is no ideal shot in here.

Run:
    python consistency.py out/P01_S01_shots.csv out/P01_S02_shots.csv --out out/P01_consistency.json
"""

import argparse
import json
from pathlib import Path

import numpy as np
import pandas as pd

MIN_GROUP = 10  # made or missed shots that are needed before the two are compared
MIN_SHOTS = 5  # shots that are needed for a spread

MEASURES = {
    "release_height_m": ("Release height", "m", 2),
    "release_speed_ms": ("Release speed", "m/s", 2),
    "release_angle_deg": ("Release angle", "°", 1),
    "apex_height_m": ("Highest point", "m", 2),
    "entry_angle_deg": ("Angle at the rim", "°", 1),
    "past_rim_centre_m": ("Long or short at the rim", "m", 2),
    "gyro_peak_dps": ("Peak turning speed of the hand", "°/s", 0),
    "gyro_peak_minus_release_ms": ("Hand peak after the release", "ms", 0),
    "elbow_release_deg": ("Elbow at the release", "°", 1),
    "wrist_release_deg": ("Wrist at the release", "°", 1),
    "knee_dip_deg": ("Deepest knee bend", "°", 1),
    "knee_release_deg": ("Knees at the release", "°", 1),
    "back_release_deg": ("Back at the release", "°", 1),
}


def bootstrap_difference(made, missed, rounds=4000, seed=1):
    rng = np.random.default_rng(seed)
    a = np.median(rng.choice(made, (rounds, len(made))), axis=1)
    b = np.median(rng.choice(missed, (rounds, len(missed))), axis=1)
    low, high = np.percentile(b - a, [2.5, 97.5])
    return float(low), float(high)


def summary(shots):
    """One row per measure that is in the data."""
    made_all = shots["made"] == 1
    out = {"shots": len(shots), "made": int(made_all.sum()), "measures": []}
    for key, (name, unit, digits) in MEASURES.items():
        if key not in shots:
            continue
        values = shots[key].astype(float)
        ok = values.notna()
        made, missed = values[ok & made_all].to_numpy(), values[ok & ~made_all].to_numpy()
        if ok.sum() < MIN_SHOTS:
            continue
        row = {
            "key": key, "name": name, "unit": unit, "digits": digits, "shots": int(ok.sum()),
            "middle": float(values.median()), "spread": float(values.std(ddof=1)),
        }
        if len(made) >= MIN_GROUP:
            row["usual_low"], row["usual_high"] = (float(v) for v in np.percentile(made, [10, 90]))
            row["made_middle"], row["made_shots"] = float(np.median(made)), len(made)
        if len(made) >= MIN_GROUP and len(missed) >= MIN_GROUP:
            low, high = bootstrap_difference(made, missed)
            row.update(missed_middle=float(np.median(missed)), missed_shots=len(missed), difference_low=low,
                       difference_high=high, differs=bool(low > 0 or high < 0))
        out["measures"].append(row)
    return out


def compare_shot(shot, result):
    """The measures of one shot that are outside the player's usual range, the most unusual first."""
    found = []
    for m in result["measures"]:
        value = shot.get(m["key"])
        if "usual_low" not in m or value is None or pd.isna(value):
            continue
        width = max(m["usual_high"] - m["usual_low"], 1e-9)
        over = max(value - m["usual_high"], m["usual_low"] - value)
        if over > 0:
            found.append({"key": m["key"], "name": m["name"], "value": float(value),
                          "side": "above" if value > m["usual_high"] else "below", "how_far": float(over / width)})
    return sorted(found, key=lambda f: -f["how_far"])


def main():
    p = argparse.ArgumentParser(description="Repeatability of one player, and made against missed.")
    p.add_argument("shots", nargs="+", help="shots CSV files of one player")
    p.add_argument("--out", required=True, help="output JSON")
    args = p.parse_args()
    shots = pd.concat([pd.read_csv(f) for f in args.shots], ignore_index=True)
    result = summary(shots)
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out).write_text(json.dumps(result, indent=2, ensure_ascii=False))
    print(f"{result['shots']} shots, {result['made']} made")
    for m in result["measures"]:
        print(f"  {m['name']}: {m['middle']:.{m['digits']}f} {m['unit']}, spread {m['spread']:.{m['digits'] + 1}f}")
    if result["made"] < MIN_GROUP or result["shots"] - result["made"] < MIN_GROUP:
        print(f"  Made and missed are not compared yet. That needs {MIN_GROUP} of each.")


if __name__ == "__main__":
    main()
