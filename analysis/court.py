"""From pixels to metres, for a camera on a tripod to the side of the shot.

There are three ways to get the scale. They need more work the more exact they are.

1. Rim: the rim is 3.05 m above the floor. This is right for things that are as far from the camera
   as the rim. If the player stands closer to the camera than the hoop, he looks too tall.
2. Plane: four or more points with a known place in the plane of the shot, for example the rim, the
   floor under it, the free throw line, and a tape at 2 m held above the line. This is right for
   everything in that plane, also when the camera does not look at it exactly from the side.
3. Gravity: a ball in the air falls with 9.81 m/s2, so its path has its own scale. We use this only as
   a check of the other two, because air slows the ball down a little. See ball_path.py.

The plane has its zero on the floor under the centre of the rim. x grows towards the shooter, h grows up.
"""

import json
from pathlib import Path

import numpy as np

RIM_HEIGHT_M = 3.05
RIM_RADIUS_M = 0.225  # half of the 0.45 m inside of the rim
BALL_RADIUS_M = 0.12  # a size 7 ball
# FIBA: the far edge of the free throw line is 5.80 m from the end line, the centre of the rim 1.575 m.
FREE_THROW_LINE_M = 5.80 - 1.575


class RimScale:
    """One scale for the whole picture, from the rim and the floor under it."""

    name = "rim"

    def __init__(self, rim_x_px, rim_y_px, floor_y_px):
        """The side of the shooter is not known here. to_metres takes the first ball that it sees as the shooter's side."""
        if not floor_y_px > rim_y_px:
            raise ValueError("the floor has to be lower in the picture than the rim")
        self.m_per_px = RIM_HEIGHT_M / (floor_y_px - rim_y_px)
        self.rim_x_px, self.floor_y_px = rim_x_px, floor_y_px

    def to_metres(self, x_px, y_px):
        x = (np.asarray(x_px, float) - self.rim_x_px) * self.m_per_px
        seen = np.atleast_1d(x)[np.isfinite(np.atleast_1d(x))]
        if len(seen) and seen[0] < 0:
            x = -x
        h = (self.floor_y_px - np.asarray(y_px, float)) * self.m_per_px
        return x, h


class PlaneScale:
    """A full map from the picture to the plane of the shot, from four or more known points."""

    name = "plane"

    def __init__(self, points_px, points_m):
        px, m = np.asarray(points_px, float), np.asarray(points_m, float)
        if len(px) < 4 or len(px) != len(m):
            raise ValueError("the plane needs at least four points, each with its place in metres")
        self._mean, self._size = px.mean(0), max(px.std(), 1e-9)
        u = (px - self._mean) / self._size
        rows = []
        for (x, y), (a, b) in zip(u, m):
            rows.append([x, y, 1, 0, 0, 0, -a * x, -a * y, -a])
            rows.append([0, 0, 0, x, y, 1, -b * x, -b * y, -b])
        _, s, vt = np.linalg.svd(np.asarray(rows))
        if s[7] < 1e-6 * s[0]:
            raise ValueError("three of the points are on one line. Choose points that are spread out")
        self._h = vt[8].reshape(3, 3)
        a, b = self.to_metres(px[:, 0], px[:, 1])
        self.error_m = float(np.sqrt(np.mean((a - m[:, 0]) ** 2 + (b - m[:, 1]) ** 2)))

    def to_metres(self, x_px, y_px):
        x = (np.asarray(x_px, float) - self._mean[0]) / self._size
        y = (np.asarray(y_px, float) - self._mean[1]) / self._size
        h = self._h
        w = h[2, 0] * x + h[2, 1] * y + h[2, 2]
        return (h[0, 0] * x + h[0, 1] * y + h[0, 2]) / w, (h[1, 0] * x + h[1, 1] * y + h[1, 2]) / w


def load_court(path):
    """Read a court file from vision/mark_court.py."""
    court = json.loads(Path(path).read_text())
    points = court.get("points", [])
    if len(points) >= 4:
        return PlaneScale([p["px"] for p in points], [p["m"] for p in points])
    return RimScale(court["rim_x_px"], court["rim_y_px"], court["floor_y_px"])
