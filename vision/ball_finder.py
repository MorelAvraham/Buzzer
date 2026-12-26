"""Finds the flights of a basketball in a video from a camera on a tripod. No training is needed.

How it works:
1. The camera stands still, so what differs from the still picture moves. Moving spots with about the size, the
   shape and the colour of the ball are kept as candidates. There are many wrong ones: hands, shoes, the net.
2. A ball in the air has to follow one parabola, and the scale of the picture says how fast it must curve.
   So the script looks for parabolas that go through many candidates. Hands and shoes do not make one.
3. A shot is a flight that goes above the rim and towards it. A dribble or a pass does not.

This module works on arrays and has no window, so it can be tested. ball_to_csv.py is the program.
"""

from dataclasses import dataclass, field

import cv2
import numpy as np

G = 9.81
RIM_HEIGHT_M = 3.05
BALL_DIAMETER_M = 0.24
RIM_RADIUS_M = 0.225


@dataclass
class Court:
    rim_x: float
    rim_y: float
    floor_y: float

    @property
    def m_per_px(self):
        return RIM_HEIGHT_M / (self.floor_y - self.rim_y)

    @property
    def ball_px(self):
        return BALL_DIAMETER_M / self.m_per_px


@dataclass
class Flight:
    x: np.ndarray  # x = x[0] * s + x[1], s in seconds from t0
    y: np.ndarray  # y = y[0] * s^2 + y[1] * s + y[2]
    t0: float
    seen: dict = field(default_factory=dict)  # frame -> (x, y)

    def at(self, t):
        s = t - self.t0
        return np.polyval(self.x, s), np.polyval(self.y, s)

    @property
    def first(self):
        return min(self.seen)

    @property
    def last(self):
        return max(self.seen)


class BallSpotter:
    """Gives the candidates of the middle one of three frames. Feed it all frames in order."""

    def __init__(self, ball_px, hues=((0, 22), (165, 180)), min_change=14):
        self.ball_px, self.hues, self.min_change = ball_px, hues, min_change
        # What is there most of the time. It learns again in a few seconds if the tripod is bumped.
        self.still = cv2.createBackgroundSubtractorMOG2(history=150, varThreshold=30, detectShadows=False)
        self.kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))

    def camera_moved(self):
        self.still = cv2.createBackgroundSubtractorMOG2(history=150, varThreshold=30, detectShadows=False)

    def candidates(self, before, now, after):
        """Rows of x, y, score. The score goes from 0 to 1 and joins the size, the shape and the colour."""
        # A ball of one colour that moves slowly changes only at its edges, so the still picture is needed too.
        front = cv2.threshold(self.still.apply(now), 200, 255, cv2.THRESH_BINARY)[1]
        change = cv2.min(cv2.absdiff(now, before).max(2), cv2.absdiff(now, after).max(2))
        mask = cv2.threshold(change, self.min_change, 255, cv2.THRESH_BINARY)[1]
        # Colour splits the ball from an arm or a shirt that it touches.
        hsv = cv2.cvtColor(now, cv2.COLOR_BGR2HSV)
        colour = np.zeros(mask.shape, np.uint8)
        for low, high in self.hues:
            colour |= cv2.inRange(hsv, (low, 60, 25), (high, 255, 255))
        rows = []
        for m, weight in ((cv2.bitwise_and(front, colour), 1.0), (cv2.bitwise_and(mask, colour), 0.9),
                          (front, 0.7), (mask, 0.6)):
            m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, self.kernel, iterations=2)
            m = cv2.morphologyEx(m, cv2.MORPH_OPEN, self.kernel)
            contours, _ = cv2.findContours(m, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
            for c in contours:
                _, (a, b), _ = cv2.minAreaRect(c) if len(c) >= 5 else ((0, 0), (0, 0), 0)
                if min(a, b) < 1:
                    continue
                short, long = min(a, b) / self.ball_px, max(a, b) / self.ball_px
                # A fast ball is drawn long, so the length may be larger than the width.
                if not (0.45 < short < 1.8 and 0.5 < long < 2.6 and long / short < 2.4):
                    continue
                fill = cv2.contourArea(c) / (a * b)
                if fill < 0.55:
                    continue
                m0 = cv2.moments(cv2.convexHull(c))
                cx, cy = m0["m10"] / m0["m00"], m0["m01"] / m0["m00"]
                size = np.exp(-(np.log(short) ** 2) / 0.18)
                rows.append((cx, cy, weight * size * min(1, fill / 0.78)))
        return thin_out(rows, self.ball_px * 0.5)


def thin_out(rows, apart):
    """Of candidates that are almost at the same place, keeps the best."""
    kept = []
    for r in sorted(rows, key=lambda r: -r[2]):
        if all((r[0] - k[0]) ** 2 + (r[1] - k[1]) ** 2 > apart ** 2 for k in kept):
            kept.append(r)
    return np.array(kept[:15], float).reshape(-1, 3)


def find_flights(spots, t, court, scale_error=0.35, min_seconds=0.45, min_seen=0.55):
    """All parabolas in the candidates. spots[i] are the candidates of frame i, t[i] its time in seconds."""
    spots = [np.array(s, float).reshape(-1, 3) for s in spots]
    t = np.asarray(t, float)
    fps = 1 / np.median(np.diff(t))
    gravity = G / court.m_per_px
    near = 0.45 * court.ball_px
    window = int(round(1.5 * fps))
    step = max(3, int(round(0.2 * fps)))
    flights = []
    start = 0
    while start < len(t) - step:
        best = None
        for i in range(start, min(start + step, len(t))):
            for a in spots[i][spots[i][:, 2] > 0.1]:
                for gap in (step, int(1.5 * step), 2 * step):
                    j = i + gap
                    if j >= len(t):
                        continue
                    for b in spots[j][spots[j][:, 2] > 0.1]:
                        f = grow(spots, t, i, a, j, b, gravity, near, window, court)
                        if f and (best is None or len(f.seen) > len(best.seen)):
                            best = f
        good = best and t[best.last] - t[best.first] >= min_seconds
        if good:
            g = 2 * best.y[0] / gravity
            share = len(best.seen) / (best.last - best.first + 1)
            good = 1 - scale_error <= g <= 1 + scale_error and share >= min_seen
        if good:
            flights.append(best)
            start = max(best.last - 2, start + step)
            for k, (x, y) in best.seen.items():  # a spot is used once
                s = spots[k]
                spots[k] = s[(s[:, 0] - x) ** 2 + (s[:, 1] - y) ** 2 > 1]
        else:
            start += step
    return flights


def grow(spots, t, i, a, j, b, gravity, near, window, court):
    """A parabola through two spots with the gravity of the picture, then fitted to all spots close to it."""
    s = t[j] - t[i]
    vx, vy = (b[0] - a[0]) / s, (b[1] - a[1]) / s - 0.5 * gravity * s
    if np.hypot(vx, vy) * court.m_per_px > 14:
        return None  # faster than anyone shoots
    f = Flight(np.array([vx, a[0]]), np.array([0.5 * gravity, vy, a[1]]), t[i])
    # Look close by first, and only go on if there is something.
    for reach, wide in ((2 * (j - i), 2.2), (window, 1.5), (window, 1.0), (window, 1.0)):
        seen = {}
        misses = 0
        for k in range(max(0, i - (2 if reach < window else window // 3)), min(len(t), i + reach + 1)):
            if len(spots[k]):
                x, y = f.at(t[k])
                d = np.hypot(spots[k][:, 0] - x, spots[k][:, 1] - y)
                n = int(d.argmin())
                if d[n] <= near * wide:
                    seen[k] = (spots[k][n, 0], spots[k][n, 1])
                    misses = 0
                    continue
            misses += 1
            if misses > 6 and k > j:
                break
        seen = longest_run(seen, 6)
        if len(seen) < 6 or len(seen) < 0.5 * (max(seen) - min(seen) + 1):
            return None
        s = np.array([t[k] for k in seen]) - f.t0
        x, y = np.array(list(seen.values())).T
        # With few points the curve is not free yet.
        if s.max() - s.min() > 0.4:
            ys = np.polyfit(s, y, 2)
        else:
            v = np.polyfit(s, y - 0.5 * gravity * s * s, 1)
            ys = np.array([0.5 * gravity, v[0], v[1]])
        f = Flight(np.polyfit(s, x, 1), ys, f.t0, seen)
    return f


def longest_run(seen, hole):
    """The longest part without a hole of more than `hole` frames."""
    runs, last = [], None
    for k in sorted(seen):
        if last is None or k - last > hole:
            runs.append([])
        runs[-1].append(k)
        last = k
    best = max(runs, key=len, default=[])
    return {k: seen[k] for k in best}


def is_shot(f, t, court):
    """Goes above the rim, comes down, and comes close to the hoop."""
    s_top = -f.y[1] / (2 * f.y[0])
    top = np.polyval(f.y, s_top)
    if top > court.rim_y - court.ball_px * 0.5:
        return False
    first_x = f.at(t[f.first])[0]
    cross = rim_crossing(f, court)
    if cross is None:
        return False
    x = f.at(cross)[0]
    # A miss can be short or long, but not by more than 1.5 m, and the ball has to fly towards the hoop.
    return abs(x - court.rim_x) * court.m_per_px < 1.5 and (
        abs(first_x - court.rim_x) > abs(x - court.rim_x) or abs(first_x - court.rim_x) * court.m_per_px < 1.0)


def rim_crossing(f, court):
    """The time in seconds at which the ball comes down through the height of the rim."""
    a, b, c = f.y[0], f.y[1], f.y[2] - court.rim_y
    d = b * b - 4 * a * c
    return None if d <= 0 else f.t0 + (-b + np.sqrt(d)) / (2 * a)


def went_in(f, spots, t, court):
    """True if the ball falls out of the bottom of the net after it came down to the rim.

    From the side a ball that falls in front of the rim or behind it can look the same. So this is a
    first answer, to be checked by hand.
    """
    cross = rim_crossing(f, court)
    r = RIM_RADIUS_M / court.m_per_px
    aim = abs(f.at(cross)[0] - court.rim_x)
    # A ball that came down over the rim may leave the net to the side. Any other ball has to be right below it.
    wide = 3.2 * r if aim < 1.2 * r else 1.6 * r
    low, high = court.rim_y + 1.2 * r, court.rim_y + 6.0 * r
    path = []
    for k in np.flatnonzero((t > cross + 0.03) & (t < cross + 1.1)):
        for x, y, score in spots[k]:
            if abs(x - court.rim_x) < wide and low < y < high:
                path.append((t[k], x, y))
    # It has to fall: two spots that belong together, the second clearly lower than the first.
    return any(0.02 < q[0] - p[0] < 0.2 and (q[2] - p[2]) * court.m_per_px / (q[0] - p[0]) > 0.8
               and abs(q[1] - p[1]) < 1.2 * r for p in path for q in path)


def find_release(f, spots, t, court, pose=None):
    """The frame of the release, and the places of the ball from there on.

    With the body points of pose_to_csv.py the release is where the ball leaves the wrists. That is the
    better way. Without them the speed has to do: in the hand the ball speeds up. In the air it only slows down on the way up. So the release is where the
    ball goes up fastest. First the path is followed back in time to the hand, one frame after the other.
    """
    track = dict(f.seen)
    fps = 1 / np.median(np.diff(t))
    k, misses = f.first, 0
    while k > 0 and misses <= 3 and f.first - k < 0.5 * fps:
        k -= 1
        near = sorted(track)[:5]
        s = t[near] - t[near[0]]
        xy = np.array([track[n] for n in near])
        xy[:, 1] -= f.y[0] * s * s  # without gravity both are straight lines
        back = t[k] - t[near[0]]
        guess = [np.polyval(np.polyfit(s, xy[:, i], 1), back) for i in (0, 1)]
        guess[1] += f.y[0] * back * back
        d = np.hypot(spots[k][:, 0] - guess[0], spots[k][:, 1] - guess[1]) if len(spots[k]) else np.array([1e9])
        n = int(d.argmin())
        if d[n] < court.ball_px * (1 + 0.3 * misses):
            track[k] = (spots[k][n, 0], spots[k][n, 1])
            misses = 0
        else:
            misses += 1
    if pose is not None:
        release = release_from_wrists(track, f, t, pose)
        if release is not None:
            return release, {n: p for n, p in track.items() if n >= release}
    top = f.t0 - f.y[1] / (2 * f.y[0])
    up = [n for n in sorted(track) if t[n] < top - 0.1]
    if len(up) < 6:
        return f.first, track
    # Speed over two frames or so. A jump to another spot looks like a very high speed, so that is left out.
    speed = np.array([(track[p][1] - track[q][1]) / (t[q] - t[p]) for p, q in zip(up, up[2:])])
    usual = np.array([np.median(speed[i + 1:i + 4]) if i + 2 < len(speed) else speed[i] for i in range(len(speed))])
    speed[speed > 1.45 * np.abs(usual)] = 0
    # The push ends at the highest speed, and the ball is seen apart from the hand one frame later. If the path
    # starts at full speed, the frames before it were hidden by the hand.
    fastest = int(speed.argmax())
    release = up[fastest + (1 if fastest > 0 else 0)]
    return release, {n: p for n, p in track.items() if n >= release}


AWAY = 0.7  # of the length of the torso, about 0.35 m from the wrist to the centre of the ball


def release_from_wrists(track, f, t, pose):
    """The first frame in which the ball is away from both wrists. pose: frame -> (left x, y, right x, y, torso)."""
    def away(k):
        if k not in pose:
            return None
        lx, ly, rx, ry, torso = pose[k]
        first = min(track)
        x, y = track[k] if k in track else at_start(k, first)
        return min(np.hypot(x - lx, y - ly), np.hypot(x - rx, y - ry)) > AWAY * torso

    def at_start(k, first):
        # Before the first spot: carry the path on, straight sideways and with gravity.
        near = sorted(track)[:5]
        s = t[near] - t[first]
        xy = np.array([track[n] for n in near])
        back = t[k] - t[first]
        x = np.polyval(np.polyfit(s, xy[:, 0], 1), back)
        y = np.polyval(np.polyfit(s, xy[:, 1] - f.y[0] * s * s, 1), back) + f.y[0] * back * back
        return x, y

    # From well inside the flight back to the hand. Two frames in a row have to be close to the wrist.
    known = [k for k in range(max(0, f.first - 20), f.first + 8) if away(k) is not None]
    if not known or not away(known[-1]):
        return None
    release = known[-1]
    for k in reversed(known):
        if away(k):
            release = k
        elif k - 1 not in known or not away(k - 1):
            return release
    return None
