"""Run the existing analysis on a loaded session and collect the numbers for the report."""

from __future__ import annotations

from pathlib import Path

import numpy as np
import pandas as pd

from consistency import summary
from court import load_court
from joint_angle import at_release, joint_angle
from marks import use_marks
from release_from_sensor import find_peaks
from shots_from_session import parser, sensor_measures, shots_from_session, use_labels

VISION = Path(__file__).resolve().parents[2] / "vision"
# Peak turning speed of a made-up or real free throw is hundreds of deg/s. Noise is a few deg/s.
SENSOR_PEAK_DPS = 250.0
# In the sample data the gyro peak comes about 15 ms after the release. Used only when there is no video.
SENSOR_RELEASE_BEFORE_PEAK_MS = 15.0


def _args():
    return parser().parse_args(["--frames", "-", "--out", "-"])


def run_vision_into(session, work, warnings):
    """Run pose and ball tracking, writing into work, not into the session folder."""
    video = session.path("video")
    court = session.path("court")
    frames_out = work / "frames.csv"
    times = []
    if session.path("frametimes"):
        times = ["--frametimes", session.path("frametimes")]
    pose = []
    model = VISION / "pose_landmarker_lite.task"
    if model.exists():
        try:
            from run_session import tool

            tool("pose_to_csv.py", video, "--out", work / "pose.csv", "--model", model, *times)
            pose = ["--pose", work / "pose.csv"]
        except SystemExit as e:
            warnings.append(f"pose tracking stopped: {e}")
        except Exception as e:
            warnings.append(f"pose tracking failed: {e}")
    else:
        warnings.append("pose model is not there, so there are no knees. See vision/README.md")
    try:
        from run_session import tool

        draw = work / "check.mp4"
        tool("ball_to_csv.py", video, "--court", court, "--out", frames_out, "--draw", draw, *times, *pose)
    except SystemExit as e:
        warnings.append(f"ball tracking stopped: {e}")
        return None, None
    except Exception as e:
        warnings.append(f"ball tracking failed: {e}")
        return None, None
    from shots_from_session import FRAME_COLUMNS
    from buzzer.session import read_csv

    frames = read_csv(frames_out, FRAME_COLUMNS, warnings)
    pose_df = pd.read_csv(work / "pose.csv") if (work / "pose.csv").exists() else None
    return frames, pose_df


def shots_from_sensor(hand, marks):
    """One row per gyro peak. Made or missed comes from the marks, or stays empty."""
    peaks = find_peaks(hand, SENSOR_PEAK_DPS)
    rows = []
    for n, (peak_t, peak_dps) in enumerate(peaks, start=1):
        release = peak_t - SENSOR_RELEASE_BEFORE_PEAK_MS
        row = {
            "shot": n,
            "release_t_ms": int(round(release)),
            "made": np.nan,
            "gyro_peak_dps": round(float(peak_dps), 1),
            "gyro_peak_t_ms": int(round(peak_t)),
            "gyro_peak_minus_release_ms": int(round(peak_t - release)),
        }
        row.update(sensor_measures(hand, release, 300, 200))
        rows.append(row)
    shots = pd.DataFrame(rows)
    given = 0
    if marks is not None and len(shots):
        shots, given = use_marks(shots, marks)
        # use_marks copies video made into made_video; sensor shots had no video answer.
        if "made_video" in shots.columns:
            shots = shots.drop(columns=["made_video"])
    return shots, given


def add_joints(session, shots, notes):
    if shots is None or not len(shots) or "release_t_ms" not in shots:
        return shots
    pairs = [("elbow", "upper", "forearm"), ("wrist", "forearm", "hand")]
    for name, a, b in pairs:
        if a not in session.sensors or b not in session.sensors:
            continue
        try:
            angle, details = joint_angle(session.sensors[a], session.sensors[b])
        except ValueError as e:
            notes[name.capitalize()] = f"no angle, {e}"
            continue
        more = pd.DataFrame([at_release(angle, t, name) for t in shots["release_t_ms"]], index=shots.index)
        shots = pd.concat([shots, more], axis=1)
        notes[name.capitalize()] = (
            f"from the sensors on the {a} and the {b}, hinge misfit {details['hinge_misfit']}"
        )
        session._angles = getattr(session, "_angles", {})
        session._angles[name] = angle
    return shots


def analyse(session, no_video=False, work=None):
    """Return shots, consistency summary, how the shots were found, and notes."""
    warnings = list(session.warnings)
    notes = {}
    frames = session.frames
    pose = None
    vision = "not used"

    if no_video:
        vision = "skipped (--no-video)"
        if frames is not None:
            vision = "skipped video processing; used the frames table already in the folder"
    elif frames is not None:
        vision = "used the frames table already in the folder"
        if session.path("pose"):
            pose = pd.read_csv(session.path("pose"))
    elif session.path("video") is not None:
        if session.path("court") is None:
            warnings.append(
                "video is in the folder, but the court is not marked, so vision was skipped. "
                "Shots come from the hand sensor if it is there."
            )
            vision = "video present, court not marked"
        elif work is None:
            warnings.append("no work folder for vision output")
            vision = "skipped"
        else:
            frames, pose = run_vision_into(session, work, warnings)
            vision = "ran ball tracking on the video" if frames is not None else "video tracking failed"
    else:
        vision = "no video"

    hand = session.sensors.get("hand")
    court = None
    if session.path("court"):
        try:
            court = load_court(session.path("court"))
        except Exception as e:
            warnings.append(f"court file could not be read: {e}")

    source = None
    marks_used = 0
    if frames is not None:
        shots = shots_from_session(hand, frames, _args(), court, pose)
        source = "video frames"
        if len(shots):
            if session.labels is not None:
                shots = use_labels(shots, session.labels)
                notes["Made or missed"] = "marked by hand"
            elif session.marks is not None:
                shots, marks_used = use_marks(shots, session.marks)
                notes["Made or missed"] = (
                    f"marked in the app, {marks_used} of {len(session.marks)} marks belong to a shot"
                )
            else:
                notes["Made or missed"] = "from the video, not checked by hand"
    elif hand is not None:
        shots, marks_used = shots_from_sensor(hand, session.marks)
        source = "hand sensor"
        notes["Made or missed"] = (
            f"from the marks in the app, {marks_used} of {len(session.marks)} marks belong to a shot"
            if session.marks is not None
            else "not marked; the sensor alone does not say made or missed"
        )
        if session.labels is not None and len(shots):
            shots = use_labels(shots, session.labels)
            notes["Made or missed"] = "marked by hand"
    else:
        shots = pd.DataFrame()
        source = "none"
        warnings.append("no shots could be found")

    if shots is None:
        shots = pd.DataFrame()
    shots = add_joints(session, shots, notes)

    known = shots[shots["made"].isin([0, 1])] if len(shots) and "made" in shots.columns else shots
    result = summary(known) if len(known) else {"shots": 0, "made": 0, "measures": []}
    # summary counts only rows it was given; keep the true shot count for the page.
    result["shots_found"] = int(len(shots))
    result["made_known"] = int((shots["made"] == 1).sum()) if len(shots) and "made" in shots.columns else 0
    result["missed_known"] = int((shots["made"] == 0).sum()) if len(shots) and "made" in shots.columns else 0
    result["unmarked"] = int(shots["made"].isna().sum()) if len(shots) and "made" in shots.columns else 0

    notes["Shots from"] = source
    notes["Vision"] = vision
    return {
        "shots": shots,
        "summary": result,
        "source": source,
        "vision": vision,
        "notes": notes,
        "warnings": warnings,
        "frames": frames,
    }
