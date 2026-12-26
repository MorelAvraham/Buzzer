"""Draws a simple video of shots from the side. It is made up: a round ball, a hoop, and an arm that moves."""

import cv2
import numpy as np

W, H = 960, 540
M_PER_PX = 3.05 / 300
RIM = (200.0, 160.0)
FLOOR = 460.0
LINE_X = RIM[0] + 4.2 / M_PER_PX
BALL_R = 0.12 / M_PER_PX


def to_px(x_m, h_m):
    return RIM[0] + x_m / M_PER_PX, FLOOR - h_m / M_PER_PX


def ball_at(s, shot):
    """Place of the ball s seconds after the release, in metres. shot: h0, end (where it meets the rim), T, made."""
    T, h0, end = shot["T"], shot["h0"], shot["end"]
    vx, vh = (end - 4.2) / T, (3.05 - h0 + 4.905 * T * T) / T
    if s < 0:  # in the hand, faster and faster up to the speed of the release
        back = min(-s, 0.35)
        return 4.2 - vx * back * 0.4 + 0.1, h0 - vh * back * (1 - back / 0.7)
    if s <= T:
        return 4.2 + vx * s, h0 + vh * s - 4.905 * s * s
    u = s - T
    if shot["made"]:
        return end * max(0, 1 - 4 * u), 3.05 - 2.0 * u - 4.905 * u * u
    side = 1 if end > 0 else -1
    return end + side * 1.8 * u, 3.05 + 2.2 * u - 4.905 * u * u  # off the rim, up and away


def write(path, shots, fps=30, seconds=4.0, size=1):
    """Shots start every `seconds`. Returns the release times in seconds."""
    rng = np.random.default_rng(5)
    wall = np.clip(rng.normal(150, 6, (H // 4, W // 4, 3)), 0, 255).astype(np.uint8)
    still = cv2.GaussianBlur(cv2.resize(wall, (W, H), interpolation=cv2.INTER_NEAREST), (0, 0), 2)
    still[int(FLOOR):] = (120, 160, 190)
    cv2.line(still, (int(RIM[0] - 0.6 / M_PER_PX * 0.6), 60), (int(RIM[0] - 0.6 / M_PER_PX * 0.6), 180), (240, 240, 240), 5)
    r = 0.225 / M_PER_PX
    out = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), fps, (W * size, H * size))
    releases = [1.5 + i * seconds for i in range(len(shots))]
    for k in range(int(fps * seconds * len(shots) + fps)):
        t = k / fps
        frame = still.copy()
        i = min(int(t // seconds), len(shots) - 1)
        s = t - releases[i]
        x, h = ball_at(s, shots[i])
        if s < 0.02:
            wrist = to_px(x + 0.12, h - 0.18)
        else:
            wrist = to_px(4.35, shots[i]["h0"] - 0.1 + 0.05 * np.sin(6 * t))
        shoulder = to_px(4.55, 1.55 + 0.03 * np.sin(5 * t))
        cv2.ellipse(frame, tuple(int(v) for v in to_px(4.6, 1.0)), (16, 55), 0, 0, 360, (90, 40, 40), -1, cv2.LINE_AA)
        cv2.line(frame, tuple(int(v) for v in shoulder), tuple(int(v) for v in wrist), (150, 180, 220), 9, cv2.LINE_AA)
        if h > 0.12:
            for part in range(3):  # the ball smears over the time that the picture is open
                xb, hb = ball_at(s - part * 0.004, shots[i])
                p = to_px(xb, hb)
                cv2.circle(frame, (int(p[0] * 16), int(p[1] * 16)), int(BALL_R * 16), (40, 95, 200), -1, cv2.LINE_AA, 4)
        cv2.ellipse(frame, (int(RIM[0]), int(RIM[1])), (int(r), 3), 0, 0, 360, (30, 60, 230), 2, cv2.LINE_AA)
        for n in np.linspace(-1, 1, 6):
            a, b = (int(RIM[0] + n * r), int(RIM[1])), (int(RIM[0] + n * r * 0.6), int(RIM[1] + 0.4 / M_PER_PX))
            cv2.line(frame, a, b, (235, 235, 235), 1, cv2.LINE_AA)
        noise = rng.integers(0, 6, (H // 2, W // 2, 3), np.uint8)
        frame = cv2.add(frame, cv2.resize(noise, (W, H), interpolation=cv2.INTER_NEAREST))
        out.write(frame if size == 1 else cv2.resize(frame, None, fx=size, fy=size))
    out.release()
    return releases
