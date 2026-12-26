"""The path of one shot in the air: release angle, speed, highest point and where it meets the rim.

A ball in the air moves at a steady speed sideways and falls with gravity. So the script fits a straight
line to x over time and a parabola to the height over time. All frames of the flight help, so one bad
frame does not matter much. Frames that are far from the fit are left out, and the fit is done again.
"""

import math

import numpy as np

from court import BALL_RADIUS_M, RIM_HEIGHT_M, RIM_RADIUS_M

G = 9.81
MIN_FRAMES = 6


def fit(t_s, x_m, h_m, tolerance_m=0.06):
    """Fit one flight. Returns None if there are too few frames."""
    t, x, h = (np.asarray(v, float) for v in (t_s, x_m, h_m))
    ok = np.isfinite(t) & np.isfinite(x) & np.isfinite(h)
    t, x, h = t[ok], x[ok], h[ok]
    keep = np.ones(len(t), bool)
    for _ in range(4):
        if keep.sum() < MIN_FRAMES:
            return None
        px = np.polyfit(t[keep], x[keep], 1)
        ph = np.polyfit(t[keep], h[keep], 2)
        off = np.hypot(np.polyval(px, t) - x, np.polyval(ph, t) - h)
        new = off <= max(tolerance_m, 2.5 * np.median(off[keep]))
        if (new == keep).all():
            break
        keep = new
    if ph[0] >= 0:
        return None  # it does not fall
    return {
        "px": px,
        "ph": ph,
        "frames": int(keep.sum()),
        "left_out": int((~keep).sum()),
        "error_m": float(np.sqrt(np.mean(off[keep] ** 2))),
        # 1 when the ball falls as fast as it should. 1.1 means that the scale makes things 10 % too big.
        "gravity_check": float(-2 * ph[0] / G),
    }


def at_release(f, t0_s):
    """Height, speed and angle at the release."""
    vx, vh = f["px"][0], 2 * f["ph"][0] * t0_s + f["ph"][1]
    return {
        "release_height_m": float(np.polyval(f["ph"], t0_s)),
        "release_speed_ms": float(math.hypot(vx, vh)),
        "release_angle_deg": float(math.degrees(math.atan2(vh, abs(vx)))),
        "release_distance_m": float(abs(np.polyval(f["px"], t0_s))),
    }


def apex_height(f):
    a, b, c = f["ph"]
    return float(c - b * b / (4 * a))


def at_rim(f):
    """Where and how steeply the ball comes down through the height of the rim, or None if it stays below."""
    a, b, c = f["ph"]
    d = b * b - 4 * a * (c - RIM_HEIGHT_M)
    if d <= 0:
        return None
    t = (-b - math.sqrt(d)) / (2 * a)  # the later one, because a is below zero
    vx, vh = f["px"][0], 2 * a * t + b
    return {
        "t_s": t,
        # Below zero is short of the centre of the rim, above zero is long. In metres.
        "past_rim_centre_m": float(-np.polyval(f["px"], t)),
        "entry_angle_deg": float(math.degrees(math.atan2(-vh, abs(vx)))),
    }


def goes_in(rim, side_error_m=0.0):
    """True if the whole ball fits between the edges of the rim. A shot off the rim can still go in."""
    if rim is None:
        return False
    # Seen along the path, the rim looks narrower when the ball comes in flat.
    room = RIM_RADIUS_M * math.sin(math.radians(max(rim["entry_angle_deg"], 0))) - BALL_RADIUS_M
    miss = abs(rim["past_rim_centre_m"]) * math.sin(math.radians(max(rim["entry_angle_deg"], 0)))
    return miss <= room + side_error_m
