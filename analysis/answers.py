"""Turns the counts of docs/test-protocols.md into the tables that answer U1 to U6 and the tap test.

Every command prints a table to paste into the issue of the question. It counts what is in the files and nothing
else, and has no goals. A row with too few samples says so. U2 is answered by release_from_sensor.py.

    python answers.py tap SESSION --frames 120 185 240
    python answers.py u1 SESSION [SESSION ...]
    python answers.py u3 HOLDS.csv [--elbow SESSION/<base>_elbow.csv]
    python answers.py u4 SESSION [SESSION ...]
    python answers.py u5 DELAYS.csv [--fps 240]
    python answers.py u6 BLOCKS.csv
"""

import argparse
import json
from pathlib import Path

import numpy as np
import pandas as pd

from court import load_court
from marks import match_marks
from run_session import base_of


class Table:
    """Rows of: what was counted, how many, the result, and the range that the true value is probably in.

    There are no goals here. We decide before a test what we count and how, and then report what came out.
    """

    def __init__(self, title, note=""):
        self.title, self.note, self.rows = title, note, []

    def add(self, what, n, value, unit="", digits=1, least=1, spread=None):
        """spread: the range as (low, high). least: how many the protocol plans."""
        measured = n > 0 and value is not None and np.isfinite(value)
        shown = f"{value:.{digits}f}{unit}" if measured else "not measured"
        between = f"{spread[0]:.{digits}f} to {spread[1]:.{digits}f}{unit}" if measured and spread else ""
        self.rows.append([what, str(n), shown, between, f"too few, {least} are planned" if n < least else ""])

    def text(self):
        head = ["Count", "Number", "Measured", "Range (95 %)", "Remark"]
        lines = [f"### {self.title}", "", "| " + " | ".join(head) + " |", "|" + "---|" * len(head)]
        lines += ["| " + " | ".join(r) + " |" for r in self.rows]
        return "\n".join(lines + (["", self.note] if self.note else []))


def share(good, n):
    return 100 * good / n if n else None


def middle(values):
    return float(np.median(values)) if len(values) else None


def share_range(good, n, z=1.96):
    """The Wilson range of a share. It also works when all or none are right."""
    if not n:
        return None
    p, d = good / n, 1 + z * z / n
    middle_, half = (p + z * z / (2 * n)) / d, z * np.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return 100 * max(0.0, middle_ - half), 100 * min(1.0, middle_ + half)


def middle_range(values, rounds=2000):
    """The range of the middle value, by drawing the same number of values again and again."""
    v = np.asarray(values, float)
    if len(v) < 5:
        return None
    again = np.median(np.random.default_rng(1).choice(v, (rounds, len(v))), axis=1)
    return tuple(np.percentile(again, [2.5, 97.5]))


def files(folder):
    folder = Path(folder)
    base = base_of(folder)
    return lambda kind, ext="csv": folder / f"{base}_{kind}.{ext}"


def tap(folder, touch_frames, window_ms=300):
    """The clock test: the frame in which the sensor touches the ball, against the spike of the acceleration."""
    at = files(folder)
    times = pd.read_csv(at("frametimes")).set_index("frame")["t_ms"]
    hand = pd.read_csv(at("hand"))
    t, force = hand["t_ms"].to_numpy(float), np.linalg.norm(hand[["ax", "ay", "az"]].to_numpy(float), axis=1)
    frame_ms = float(np.median(np.diff(times)))
    differences = []
    for f in touch_frames:
        near = np.abs(t - times[f]) <= window_ms
        if near.any():
            differences.append(float(t[near][np.argmax(np.abs(force[near] - np.median(force)))] - times[f]))
    d = np.array(differences)
    out = Table("Tap test", f"One frame is {frame_ms:.1f} ms. Differences, sensor minus video, in ms: "
                            f"{', '.join(f'{x:.0f}' for x in d)}.")
    out.add("Middle difference, without the sign", len(d), middle(np.abs(d)), " ms", least=10, spread=middle_range(np.abs(d)))
    out.add("Largest difference", len(d), float(np.abs(d).max()) if len(d) else None, unit=" ms")
    out.add("Middle difference, with the sign", len(d), middle(d), unit=" ms")
    return out


def u1(folders):
    """The camera. Uses _shots.csv of the program and what people wrote down:

    _marks.csv     from the app: t_ms, made. One mark after every shot
    _releases.csv  by hand, frame by frame: release_frame
    _heights.csv   by hand: ball_x_px, ball_y_px, height_m, for a ball that was held at a known height
    """
    n = found = twice = right_made = n_made = right_missed = n_missed = 0
    release, height = [], []
    for folder in folders:
        at = files(folder)
        shots = pd.read_csv(at("shots"))
        if at("marks").exists():
            marks = pd.read_csv(at("marks")).sort_values("t_ms")
            given = match_marks(shots["release_t_ms"].tolist(), marks)
            n += len(marks)
            found += sum(i is not None for i in given)
            twice += len(shots) - sum(i is not None for i in given)
            said = shots["made_video"] if "made_video" in shots else shots["made"]
            for i, made in zip(given, marks["made"]):
                if i is None:
                    continue
                ok = int(said.iloc[i]) == int(made)
                if made:
                    n_made, right_made = n_made + 1, right_made + ok
                else:
                    n_missed, right_missed = n_missed + 1, right_missed + ok
        if at("releases").exists():
            for f in pd.read_csv(at("releases"))["release_frame"]:
                d = (shots["release_frame"] - f).abs()
                if len(d) and d.min() <= 15:
                    release.append(int(d.min()))
        if at("heights").exists():
            held = pd.read_csv(at("heights"))
            _, h = load_court(at("court", "json")).to_metres(held["ball_x_px"], held["ball_y_px"])
            height += list(np.abs(np.asarray(h, float) - held["height_m"]) * 100)
    r = np.array(release)
    out = Table("U1, the camera", "Made and missed are counted apart. A program that always says made looks good when the player is good.")
    out.add("Shots found", n, share(found, n), " %", least=100, spread=share_range(found, n))
    out.add("Shots of the program that nobody marked", n, twice, digits=0, least=100)
    out.add("Made shots that the video calls made", n_made, share(right_made, n_made), " %", least=10, spread=share_range(right_made, n_made))
    out.add("Missed shots that the video calls missed", n_missed, share(right_missed, n_missed), " %",
            least=10, spread=share_range(right_missed, n_missed))
    for k, name in ((2, "Release within 2 frames"), (1, "Release within 1 frame")):
        out.add(name, len(r), share((r <= k).sum(), len(r)), " %", least=20, spread=share_range((r <= k).sum(), len(r)))
    out.add("Height of the held ball, middle error", len(height), middle(height), " cm", least=6, spread=middle_range(height))
    out.add("Height of the held ball, largest error", len(height), max(height, default=None), unit=" cm")
    return out


def u3(holds, elbow=None):
    """The elbow. holds: true_deg from the goniometer, and measured_deg, or from_ms and to_ms with an elbow file."""
    holds = holds.copy()
    if elbow is not None:
        holds["measured_deg"] = [
            elbow.loc[elbow["t_ms"].between(a, b), "angle_deg"].median() for a, b in zip(holds["from_ms"], holds["to_ms"])
        ]
    holds = holds.dropna(subset=["measured_deg"])
    error = holds["measured_deg"] - holds["true_deg"]
    out = Table("U3, the elbow angle")
    out.add("Middle error", len(error), middle(error.abs()), " deg", least=12, spread=middle_range(error.abs()))
    out.add("Largest error", len(error), float(error.abs().max()) if len(error) else None, unit=" deg")
    out.add("Middle error with the sign", len(error), middle(error), unit=" deg")
    if "after_shooting" in holds:
        late, early = (error[holds["after_shooting"] == k] for k in (1, 0))
        if len(late) and len(early):
            out.add("Drift after shooting", len(late), float(late.median() - early.median()), unit=" deg")
    return out


def u4(folders):
    """The full sleeve, from _meta.json. Broken cables and holders that moved are written by hand."""
    got = lost = drops = shots = 0
    for folder in folders:
        at = files(folder)
        meta = json.loads(at("meta", "json").read_text())
        got += meta.get("packets_received") or 0
        lost += meta.get("packets_lost") or 0
        drops += meta.get("sleeve_disconnects") or 0
        shots += (meta.get("marked_made") or 0) + (meta.get("marked_missed") or 0)
    out = Table("U4, the full sleeve", "Write the broken joints, the cables and how far each holder moved under this table by hand.")
    out.add("Shots that were marked", shots, shots, digits=0, least=500)
    out.add("Lost packets", got + lost, share(lost, got + lost), unit=" %", digits=2)
    out.add("Times the sleeve disconnected", len(folders), drops, digits=0)
    return out


def u5(delays, fps=240, feedback=()):
    """The delay. delays: release_frame and vibration_frame, counted in the slow motion video.

    feedback: _feedback.csv files of the app. They show only the part from the fastest turn of the hand to the
    decision on the phone, without the way back to the sleeve and the start of the motor.
    """
    ms = ((delays["vibration_frame"] - delays["release_frame"]) / fps * 1000).to_numpy(float) if delays is not None else np.array([])
    out = Table("U5, from the release to the vibration", f"Slow motion at {fps} frames per second." if len(ms) else "")
    p90 = float(np.percentile(ms, 90)) if len(ms) else None
    out.add("Delay of 9 shots out of 10, at most", len(ms), p90, " ms", digits=0, least=30)
    out.add("Middle delay", len(ms), middle(ms), unit=" ms", digits=0, spread=middle_range(ms))
    inside = [d for f in feedback for d in f["decided_t_ms"] - f["peak_t_ms"]]
    if inside:
        out.add("Of this, until the app decided (middle)", len(inside), middle(inside), unit=" ms", digits=0)
    return out


def u6(blocks):
    """With and without vibration. blocks: player, vibration (0 or 1), shots, made. One row for each block."""
    both = blocks.groupby(["player", "vibration"])[["shots", "made"]].sum()
    out = Table("U6, does the vibration help", "Too few players to prove anything. This shows how the test works and how large the effect may be.")
    change = []
    for player in blocks["player"].unique():
        rate = {}
        for v, name in ((0, "off"), (1, "on")):
            if (player, v) in both.index:
                s = both.loc[(player, v)]
                rate[v] = 100 * s["made"] / s["shots"]
                out.add(f"{player}, vibration {name}, made", int(s["shots"]), rate[v], " %",
                        spread=share_range(s["made"], s["shots"]))
        if len(rate) == 2:
            change.append(rate[1] - rate[0])
    out.add("Change with vibration, middle of the players, in points", len(change), middle(change))
    return out


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="question", required=True)
    a = sub.add_parser("tap", help="issue #23")
    a.add_argument("folder")
    a.add_argument("--frames", type=int, nargs="+", required=True, help="video frames in which the sensor touches the ball")
    for name in ("u1", "u4"):
        sub.add_parser(name).add_argument("folders", nargs="+")
    a = sub.add_parser("u3")
    a.add_argument("holds")
    a.add_argument("--elbow")
    a = sub.add_parser("u5")
    a.add_argument("delays")
    a.add_argument("--fps", type=float, default=240)
    a.add_argument("--feedback", nargs="*", default=[])
    sub.add_parser("u6").add_argument("blocks")
    args = p.parse_args(argv)
    if args.question == "tap":
        out = tap(args.folder, args.frames)
    elif args.question in ("u1", "u4"):
        out = {"u1": u1, "u4": u4}[args.question](args.folders)
    elif args.question == "u3":
        out = u3(pd.read_csv(args.holds), pd.read_csv(args.elbow) if args.elbow else None)
    elif args.question == "u5":
        out = u5(pd.read_csv(args.delays), args.fps, [pd.read_csv(f) for f in args.feedback])
    else:
        out = u6(pd.read_csv(args.blocks))
    print(out.text())


if __name__ == "__main__":
    main()
