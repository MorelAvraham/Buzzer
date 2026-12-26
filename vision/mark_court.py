"""Mark the hoop and the floor on the first frame of a video. Once per session, because the tripod stands still.

A window opens. Click the points in the order that the title says:
  1. the middle of the rim
  2. the floor right under the middle of the rim
  3. the floor at the free throw line, where it is closest to the plane of the shot (between the player's feet)
  4. a mark at a known height straight above point 3, for example the end of a 2 m tape held upright

Points 1 and 2 are enough to find the shots. With all four the heights are also right when the player is not as far
from the camera as the hoop. Film the tape for a few seconds before the session starts.

Keys: u takes back the last point, Enter saves, Esc leaves without saving.

Run:
    python mark_court.py VIDEO --out out/court.json
    python mark_court.py VIDEO --out out/court.json --mark-height 2.0 --line-distance 4.225

Without a screen, give the points in pixels:
    python mark_court.py VIDEO --out out/court.json --points 377,166 377,392
"""

import argparse
import json
from pathlib import Path

import cv2

LINE_M = 4.225  # FIBA: 5.80 m from the end line to the far edge of the line, less 1.575 m to the centre of the rim
NAMES = ["the middle of the rim", "the floor under the rim", "the floor at the free throw line",
         "the mark above the free throw line"]


def court(points, mark_height, line_distance):
    """The content of the court file from two or four points in pixels."""
    if len(points) not in (2, 4):
        raise ValueError("mark two points or four")
    rim, floor = points[0], points[1]
    if floor[1] - rim[1] < 50:
        raise ValueError("the floor has to be well below the rim. Mark the rim first")
    out = {"rim_x_px": rim[0], "rim_y_px": rim[1], "floor_y_px": floor[1]}
    if len(points) == 4:
        places = [(0, 3.05), (0, 0), (line_distance, 0), (line_distance, mark_height)]
        out["points"] = [{"px": list(p), "m": list(m)} for p, m in zip(points, places)]
    return out


def click(frame):
    points, scale = [], min(1.0, 1400 / frame.shape[1])
    window = "Mark the court"
    cv2.namedWindow(window)

    def on_mouse(event, x, y, *_):
        if event == cv2.EVENT_LBUTTONDOWN and len(points) < 4:
            points.append((round(x / scale, 1), round(y / scale, 1)))

    cv2.setMouseCallback(window, on_mouse)
    while True:
        view = cv2.resize(frame, None, fx=scale, fy=scale)
        for i, (x, y) in enumerate(points):
            p = int(x * scale), int(y * scale)
            cv2.drawMarker(view, p, (0, 255, 255), cv2.MARKER_CROSS, 22, 2)
            cv2.putText(view, str(i + 1), (p[0] + 8, p[1] - 8), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (0, 255, 255), 2)
        cv2.setWindowTitle(window, f"Click {NAMES[len(points)]}" if len(points) < 4 else "Press Enter to save")
        cv2.imshow(window, view)
        key = cv2.waitKey(30) & 0xFF
        if key == ord("u") and points:
            points.pop()
        elif key in (10, 13) and len(points) in (2, 4):
            cv2.destroyAllWindows()
            return points
        elif key == 27:
            raise SystemExit("nothing was saved")


def main():
    p = argparse.ArgumentParser(description="Mark the hoop and the floor on the first frame of a video.")
    p.add_argument("video")
    p.add_argument("--out", required=True, help="output JSON")
    p.add_argument("--points", nargs="+", help="x,y in pixels, two points or four, in place of clicking")
    p.add_argument("--mark-height", type=float, default=2.0, help="height of the mark above the line, in metres")
    p.add_argument("--line-distance", type=float, default=LINE_M,
                   help="metres along the floor from under the rim to point 3")
    args = p.parse_args()
    ok, frame = cv2.VideoCapture(args.video).read()
    if not ok:
        raise SystemExit(f"cannot read {args.video}")
    points = [tuple(float(v) for v in q.split(",")) for q in args.points] if args.points else click(frame)
    try:
        result = court(points, args.mark_height, args.line_distance)
    except ValueError as e:
        raise SystemExit(str(e))
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out).write_text(json.dumps(result, indent=2))
    print(f"wrote {args.out}")


if __name__ == "__main__":
    main()
