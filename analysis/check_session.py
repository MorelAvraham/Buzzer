"""Checks that a session folder from the app is complete and that its files fit together.

    python check_session.py SESSION

Run it on the court after the first recording, before you film a hundred shots. It answers the questions of issues
#20 to #22: is there one time for every video frame, is the hand on the same clock, are all files there.
"""

import argparse
import json
from pathlib import Path

import numpy as np
import pandas as pd

from shots_from_session import SENSOR_COLUMNS


def video_frames(path):
    """Counts the frames by reading them. The number in the header of a video is not always right."""
    import cv2

    video, n = cv2.VideoCapture(str(path)), 0
    while video.grab():
        n += 1
    return n


def check(folder, count=video_frames):
    """A list of (ok, text). ok is None for something that is only worth knowing."""
    folder, out = Path(folder), []
    names = [f.name[: -len("_video.mp4")] for f in folder.glob("*_video.mp4")]
    if len(names) != 1:
        return [(False, f"the folder has {len(names)} videos, not one")]
    base = names[0]

    def at(kind, ext="csv"):
        return folder / f"{base}_{kind}.{ext}"

    if base != folder.name:
        out.append((None, f"the folder is called {folder.name} and the files {base}"))
    for kind, ext in (("frametimes", "csv"), ("hand", "csv"), ("meta", "json")):
        out.append((at(kind, ext).exists(), f"{base}_{kind}.{ext} is {'there' if at(kind, ext).exists() else 'missing'}"))

    span = None
    if at("frametimes").exists():
        times = pd.read_csv(at("frametimes"))
        n = count(at("video", "mp4"))
        out.append((n == len(times), f"{n} frames in the video, {len(times)} rows in frametimes.csv"))
        if len(times) > 1:
            step = np.diff(times["t_ms"])
            out.append((bool((step > 0).all()), f"frame times go up, the middle step is {np.median(step):.1f} ms"))
            share = times["matched"].mean() * 100
            out.append((share >= 99, f"{share:.1f} % of the frames got their time from the camera"))
            span = times["t_ms"].iloc[0], times["t_ms"].iloc[-1]
    if at("hand").exists():
        hand = pd.read_csv(at("hand"))
        missing = [c for c in SENSOR_COLUMNS if c not in hand.columns]
        out.append((not missing, "hand.csv has all columns" if not missing else f"hand.csv has no {', '.join(missing)}"))
        if not missing and len(hand) > 1:
            t = hand["t_ms"].to_numpy(float)
            holes = int((np.diff(t) > 100).sum())
            out.append((holes == 0, f"{len(t) / (t[-1] - t[0]) * 1000:.0f} hand samples per second, {holes} holes longer than 100 ms"))
            if span:
                late, early = max(0, t[0] - span[0]), max(0, span[1] - t[-1])
                out.append((late < 1000 and early < 1000,
                            f"the hand starts {late:.0f} ms after the video and ends {early:.0f} ms before it"))
            force = np.linalg.norm(hand[["ax", "ay", "az"]].to_numpy(float), axis=1)
            out.append((8.8 < np.median(force) < 10.8, f"the middle acceleration is {np.median(force):.2f}, gravity is 9.81"))
    if at("meta", "json").exists():
        meta = json.loads(at("meta", "json").read_text())
        got, lost = meta.get("packets_received") or 0, meta.get("packets_lost") or 0
        if got:
            out.append((lost / (got + lost) <= 0.01, f"{lost} of {got + lost} packets lost"))
        if meta.get("first_frame_sure") is False:
            out.append((False, "all frame times can be off by one frame"))
        if meta.get("sleeve_disconnects"):
            out.append((False, f"the sleeve disconnected {meta['sleeve_disconnects']} times"))
    if at("marks").exists():
        marks = pd.read_csv(at("marks"))
        out.append((None, f"{int(marks['made'].sum())} made and {int((1 - marks['made']).sum())} missed shots were marked"))
    return out


def main():
    p = argparse.ArgumentParser(description="Is this recording complete?")
    p.add_argument("folder")
    results = check(p.parse_args().folder)
    for ok, text in results:
        print({True: "ok     ", False: "PROBLEM", None: "note   "}[ok], text)
    bad = sum(ok is False for ok, _ in results)
    print("The session is complete." if not bad else f"{bad} problems.")
    raise SystemExit(1 if bad else 0)


if __name__ == "__main__":
    main()
