"""Find the shots in a video from the side and write the per-frame CSV that analysis/ reads.

Before the first run, mark the rim and the floor once with mark_court.py. The method is in ball_finder.py.

Run:
    python ball_to_csv.py VIDEO --court out/court.json --out out/frames.csv --draw out/check.mp4

Always look at the --draw video. It shows every shot that was found, the path, the release and made or missed.
"""

import argparse
import csv
import json
from pathlib import Path

import cv2
import numpy as np

from ball_finder import BallSpotter, Court, find_flights, find_release, is_shot, rim_crossing, went_in

COLUMNS = ["frame", "t_ms", "ball_x_px", "ball_y_px", "ball_in_hand", "ball_in_rim",
           "rim_x_px", "rim_y_px", "floor_y_px"]
SAME_SHOT_S = 0.8
HOLD_S = 0.4  # this long before the release the ball is marked as in the hand


class RimWatcher:
    """Looks for the rim again now and then, so that a bump of the tripod does not go unseen."""

    def __init__(self, first, court, every):
        self.court, self.every = court, every
        r = int(round(0.6 / court.m_per_px))
        x, y = int(court.rim_x), int(court.rim_y)
        self.left, self.top = max(0, x - r), max(0, y - r)
        self.patch = cv2.cvtColor(first[self.top:y + r, self.left:x + r], cv2.COLOR_BGR2GRAY)
        self.reach = 2 * r
        self.now = (0.0, 0.0)

    def look(self, frame, number):
        if number % self.every == 0:
            x0, y0 = max(0, self.left - self.reach), max(0, self.top - self.reach)
            h, w = self.patch.shape
            area = cv2.cvtColor(frame[y0:self.top + h + self.reach, x0:self.left + w + self.reach], cv2.COLOR_BGR2GRAY)
            result = cv2.matchTemplate(area, self.patch, cv2.TM_CCOEFF_NORMED)
            _, score, _, place = cv2.minMaxLoc(result)
            if score > 0.6:  # below that something is in front of the rim
                self.now = (float(x0 + place[0] - self.left), float(y0 + place[1] - self.top))
        return self.now


def read_times(path, count, fps, t0_ms):
    """Times from the frame times file of the app, or from the frame rate."""
    if path is None:
        return t0_ms + np.arange(count) * 1000 / fps
    with open(path, newline="") as f:
        rows = {int(r["frame"]): float(r["t_ms"]) for r in csv.DictReader(f)}
    if any(i not in rows for i in range(count)):
        raise SystemExit(f"{path} has times for {len(rows)} frames and the video has {count}. "
                         "Use the frame times file of this video")
    return np.array([rows[i] for i in range(count)])


def read_pose(path, moves, small=1.0):
    """frame -> the two wrists and the length of the torso, in the picture of the first frame."""
    pose = {}
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            k = int(r["frame"])
            if r["pose_found"] == "1" and k < len(moves):
                mx, my = moves[k]
                lx, ly, rx, ry, torso = (small * float(r[c]) for c in (
                    "left_wrist_x_px", "left_wrist_y_px", "right_wrist_x_px", "right_wrist_y_px", "torso_px"))
                pose[k] = (lx - mx, ly - my, rx - mx, ry - my, torso)
    return pose


def analyse(video, court, frametimes=None, t0_ms=0, pose=None):
    """Returns the times, the place of the rim in each frame, and the shots."""
    cap = cv2.VideoCapture(str(video))
    if not cap.isOpened():
        raise SystemExit(f"cannot open {video}")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30
    # Two frames that are compared are at least 1/30 s apart, so a 60 fps video sees enough movement too.
    apart = max(1, int(round(fps / 30)))
    # A large picture is made smaller for the search. The ball still has 15 pixels or more.
    small = min(1.0, max(15 / court.ball_px, 1280 / cap.get(cv2.CAP_PROP_FRAME_WIDTH)))
    court = Court(court.rim_x * small, court.rim_y * small, court.floor_y * small)
    spotter = BallSpotter(court.ball_px)
    watcher, buffer, spots, moves = None, [], [], []
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        if small < 1:
            frame = cv2.resize(frame, None, fx=small, fy=small, interpolation=cv2.INTER_AREA)
        if watcher is None:
            watcher = RimWatcher(frame, court, max(1, int(round(fps / 3))))
        moves.append(watcher.look(frame, len(moves)))
        if len(moves) > 1 and np.hypot(moves[-1][0] - moves[-2][0], moves[-1][1] - moves[-2][1]) > 1.5:
            spotter.camera_moved()
        buffer.append(frame)
        if len(buffer) == 2 * apart + 1:
            spots.append(spotter.candidates(buffer[0], buffer[apart], buffer[-1]))
            buffer.pop(0)
        else:
            spots.append(np.zeros((0, 3)))
    cap.release()
    count = len(moves)
    # candidates() was about the frame `apart` earlier
    spots = spots[apart:] + [np.zeros((0, 3))] * apart
    if count < 10:
        raise SystemExit(f"{video} has only {count} frames that can be read")
    t_ms = read_times(frametimes, count, fps, t0_ms)
    t = t_ms / 1000
    moves = np.array(moves)
    # All spots in the picture of the first frame, so a moved camera does not break a path.
    still = [s - np.array([m[0], m[1], 0]) if len(s) else s for s, m in zip(spots, moves)]
    shots = []
    for f in find_flights(still, t, court):
        if not is_shot(f, t, court):
            continue
        if shots and t[f.first] < shots[-1]["cross"] + SAME_SHOT_S:
            last = shots[-1]["flight"]
            if t[f.first] < shots[-1]["cross"] and t[last.last] < shots[-1]["cross"] - 0.5:
                shots.pop()  # that one was lost long before the rim, so it was a movement of the hands
            else:
                continue  # the ball that comes off the rim or out of the net
        shots.append({"flight": f, "cross": rim_crossing(f, court)})
    wrists = read_pose(pose, moves, small) if pose else None
    for s in shots:
        s["release"], s["seen"] = find_release(s["flight"], still, t, court, wrists)
        s["made"] = went_in(s["flight"], still, t, court)
        # Back to the pixels of the video.
        s["seen"] = {k: (x / small, y / small) for k, (x, y) in s["seen"].items()}
        s["flight"].x, s["flight"].y = s["flight"].x / small, s["flight"].y / small
    return {"t_ms": t_ms, "moves": moves / small, "shots": shots, "fps": fps, "count": count}


def to_rows(result, court):
    t_ms, moves, n = result["t_ms"], result["moves"], result["count"]
    rows = [{"frame": i, "t_ms": round(float(t_ms[i]), 3), "ball_x_px": "", "ball_y_px": "", "ball_in_hand": 0,
             "ball_in_rim": 0, "rim_x_px": round(court.rim_x, 1), "rim_y_px": round(court.rim_y, 1),
             "floor_y_px": round(court.floor_y, 1)} for i in range(n)]
    hold = max(5, int(round(HOLD_S * result["fps"])))
    for s in result["shots"]:
        for k, (x, y) in s["seen"].items():
            rows[k]["ball_x_px"], rows[k]["ball_y_px"] = round(float(x), 1), round(float(y), 1)
        for k in range(max(0, s["release"] - hold), s["release"]):
            if rows[k]["ball_x_px"] == "":
                rows[k]["ball_in_hand"] = 1
        if s["made"]:
            k = int(np.argmin(np.abs(t_ms / 1000 - s["cross"])))
            rows[k]["ball_in_rim"] = 1
    return rows


def draw(video, out, court, result):
    cap = cv2.VideoCapture(str(video))
    size = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    writer = cv2.VideoWriter(str(out), cv2.VideoWriter_fourcc(*"mp4v"), result["fps"], size)
    t, shots, k = result["t_ms"] / 1000, result["shots"], 0
    while True:
        ok, frame = cap.read()
        if not ok or k >= result["count"]:
            break
        mx, my = result["moves"][k]
        cv2.circle(frame, (int(court.rim_x + mx), int(court.rim_y + my)), 4, (0, 255, 255), -1)
        done = [s for s in shots if s["release"] <= k]
        if done:
            s, f = done[-1], done[-1]["flight"]
            if k <= f.last + result["fps"]:
                for i in range(s["release"], min(k, f.last) + 1):
                    x, y = f.at(t[i])
                    cv2.circle(frame, (int(x + mx), int(y + my)), 2, (255, 255, 255), -1)
                if k in s["seen"]:
                    x, y = s["seen"][k]
                    cv2.circle(frame, (int(x + mx), int(y + my)), int(court.ball_px * 0.7), (0, 255, 0), 2)
                text = f"shot {len(done)}"
                if k == s["release"]:
                    text += "  release"
                if t[k] > s["cross"] + 0.5:
                    text += "  made" if s["made"] else "  missed"
                cv2.putText(frame, text, (20, 40), cv2.FONT_HERSHEY_SIMPLEX, 1, (0, 0, 0), 5, cv2.LINE_AA)
                cv2.putText(frame, text, (20, 40), cv2.FONT_HERSHEY_SIMPLEX, 1, (255, 255, 255), 2, cv2.LINE_AA)
        writer.write(frame)
        k += 1
    cap.release()
    writer.release()


def court_from_file(path):
    c = json.loads(Path(path).read_text())
    return Court(c["rim_x_px"], c["rim_y_px"], c["floor_y_px"])


def main():
    p = argparse.ArgumentParser(description="Find the shots in a video and write one row per frame.")
    p.add_argument("video")
    p.add_argument("--court", required=True, help="court JSON from mark_court.py")
    p.add_argument("--out", required=True, help="output CSV")
    p.add_argument("--frametimes", help="frame times CSV that the app wrote next to the video")
    p.add_argument("--t0-ms", type=float, default=0, help="phone time of the first frame, without --frametimes")
    p.add_argument("--pose", help="CSV from pose_to_csv.py. The release is much more exact with it")
    p.add_argument("--draw", help="write a copy of the video with the shots drawn on it")
    args = p.parse_args()
    court = court_from_file(args.court)
    result = analyse(args.video, court, args.frametimes, args.t0_ms, args.pose)
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "w", newline="") as f:
        w = csv.DictWriter(f, COLUMNS)
        w.writeheader()
        w.writerows(to_rows(result, court))
    if args.draw:
        draw(args.video, args.draw, court, result)
    made = sum(s["made"] for s in result["shots"])
    print(f"{result['count']} frames, {len(result['shots'])} shots, {made} look made, wrote {args.out}")
    moved = np.abs(result["moves"]).max()
    if moved > 3:
        print(f"The camera moved by up to {moved:.0f} pixels. The heights in metres are less exact after that.")


if __name__ == "__main__":
    main()
