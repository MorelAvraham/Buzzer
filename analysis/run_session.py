"""The whole way from one recorded session to the result page.

The folder is the one that the app wrote: <base>_video.mp4, _frametimes.csv, _hand.csv, _meta.json, and in stage 2
also _forearm.csv and _upper.csv. Before the first run, mark the court once:

    python ../vision/mark_court.py SESSION/<base>_video.mp4 --out SESSION/<base>_court.json

Then:
    python run_session.py SESSION

It writes _pose.csv, _frames.csv, _check.mp4, _shots.csv, _consistency.json and _report.html next to the recording.
Steps that are done are not done again. --again does them all.
Shots that were marked in the app (<base>_marks.csv) win over the video. A <base>_labels.csv written by hand, with the
columns shot and made, wins over both.
"""

import argparse
import json
import subprocess
import sys
from pathlib import Path

import pandas as pd

from consistency import summary
from court import load_court
from joint_angle import at_release, joint_angle
from marks import use_marks
from report import page
from shots_from_session import FRAME_COLUMNS, SENSOR_COLUMNS, load_csv, parser, shots_from_session, use_labels

VISION = Path(__file__).resolve().parents[1] / "vision"


def base_of(folder):
    names = [f.name[: -len("_video.mp4")] for f in folder.glob("*_video.mp4")] or \
            [f.name[: -len("_frames.csv")] for f in folder.glob("*_frames.csv")]
    if len(names) != 1:
        raise SystemExit(f"{folder} should hold exactly one session, but there are {len(names)} videos")
    return names[0]


def tool(name, *args):
    print(f"{name} ...", flush=True)
    done = subprocess.run([sys.executable, str(VISION / name), *map(str, args)])
    if done.returncode:
        raise SystemExit(f"{name} stopped with an error, see above")


def video_steps(at, again, model):
    video, court = at("video", "mp4"), at("court", "json")
    if at("frames", "csv").exists() and not (again and video.exists()):
        return
    if not court.exists():
        raise SystemExit(f"Mark the court first:\n  python {VISION / 'mark_court.py'} {video} --out {court}")
    times = ["--frametimes", at("frametimes", "csv")] if at("frametimes", "csv").exists() else []
    pose = []
    if Path(model).exists():
        tool("pose_to_csv.py", video, "--out", at("pose", "csv"), "--model", model, *times)
        pose = ["--pose", at("pose", "csv")]
    else:
        print(f"{model} is not there, so there are no knees and the release is less exact. See vision/README.md")
    tool("ball_to_csv.py", video, "--court", court, "--out", at("frames", "csv"), "--draw", at("check", "mp4"), *times, *pose)


def joints(at, shots, lines):
    """Elbow and wrist, if the session has the other sensors."""
    pairs = [("elbow", "upper", "forearm"), ("wrist", "forearm", "hand")]
    for name, a, b in pairs:
        if not (at(a, "csv").exists() and at(b, "csv").exists()):
            continue
        try:
            angle, details = joint_angle(load_csv(at(a, "csv"), SENSOR_COLUMNS), load_csv(at(b, "csv"), SENSOR_COLUMNS))
        except ValueError as e:
            lines[name.capitalize()] = f"no angle, {e}"
            continue
        angle.round(2).to_csv(at(name, "csv"), index=False)
        more = pd.DataFrame([at_release(angle, t, name) for t in shots["release_t_ms"]], index=shots.index)
        shots = pd.concat([shots, more], axis=1)
        lines[name.capitalize()] = f"from the sensors on the {a} and the {b}, hinge misfit {details['hinge_misfit']}"
    return shots


def run(folder, again=False, model=VISION / "pose_landmarker_lite.task", note=""):
    folder = Path(folder)
    base = base_of(folder)

    def at(kind, ext):
        return folder / f"{base}_{kind}.{ext}"

    video_steps(at, again, model)
    meta = json.loads(at("meta", "json").read_text()) if at("meta", "json").exists() else {}
    hand = load_csv(at("hand", "csv"), SENSOR_COLUMNS) if at("hand", "csv").exists() else None
    pose = pd.read_csv(at("pose", "csv")) if at("pose", "csv").exists() else None
    court = load_court(at("court", "json")) if at("court", "json").exists() else None
    shots = shots_from_session(hand, load_csv(at("frames", "csv"), FRAME_COLUMNS),
                               parser().parse_args(["--frames", "-", "--out", "-"]), court, pose)
    lines = {"Session": base}
    if meta:
        lines["Phone"] = meta.get("phone_model")
        if meta.get("measured_fps"):
            lines["Video"] = f"{meta['measured_fps']:.1f} frames per second"
        if meta.get("first_frame_sure") is False:
            lines["Times"] = "can be off by one frame"
        if meta.get("packets_received"):
            lost = meta.get("packets_lost") or 0
            lines["Sleeve"] = f"{lost} of {lost + meta['packets_received']} packets lost"
    lines["Scale"] = "four marked points" if court is not None and court.name == "plane" else "height of the rim only"
    if len(shots):
        if at("labels", "csv").exists():
            shots = use_labels(shots, pd.read_csv(at("labels", "csv")))
            lines["Made or missed"] = "marked by hand"
        elif at("marks", "csv").exists():
            marks = pd.read_csv(at("marks", "csv"))
            shots, given = use_marks(shots, marks)
            lines["Made or missed"] = f"marked in the app, {given} of {len(marks)} marks belong to a shot in the video"
        else:
            lines["Made or missed"] = "from the video, not checked by hand"
        shots = joints(at, shots, lines)
        at("consistency", "json").write_text(json.dumps(summary(shots), indent=2, ensure_ascii=False))
    shots.to_csv(at("shots", "csv"), index=False)
    player = meta.get("player")
    title = f"{player}, {base[:4]}-{base[4:6]}-{base[6:8]}" if player and base[:8].isdigit() else base
    at("report", "html").write_text(page(shots, title, note, lines), encoding="utf-8")
    return at("report", "html"), shots


def main():
    p = argparse.ArgumentParser(description="From one recorded session to the result page.")
    p.add_argument("folder", help="folder of one session")
    p.add_argument("--again", action="store_true", help="also do the video steps again")
    p.add_argument("--model", default=str(VISION / "pose_landmarker_lite.task"), help="MediaPipe pose model")
    p.add_argument("--note", default="", help="a line at the top of the page")
    args = p.parse_args()
    out, shots = run(args.folder, args.again, args.model, args.note)
    made = int(shots["made"].sum()) if len(shots) else 0
    print(f"{len(shots)} shots, {made} made. Open {out}")


if __name__ == "__main__":
    main()
