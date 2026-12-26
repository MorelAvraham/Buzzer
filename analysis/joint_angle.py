"""Angle of the elbow or the wrist from the two motion sensors next to it (stage 2).

The joint is treated as a hinge. That is close to the truth for the elbow. The wrist can also move sideways, so
there the number is the bend of the wrist only.

Steps, after Seel, Raisch and Schauer (2014), "IMU-based joint angle measurement for gait analysis":
1. Find the direction of the hinge in each sensor. Both sensors turn together except around the hinge, so what is
   left of the two turning speeds across the hinge has the same length. No careful mounting is needed.
2. Add up the difference of the turning speeds around the hinge. This is exact over a short time and drifts.
3. When the arm moves slowly the accelerometers see only gravity, and gravity gives the angle without drift.
   The two are joined, so that gravity corrects the drift and the gyroscopes give the fast movement.

The player starts with the calibration: arm hanging straight down and still for 3 s, then five slow bends of the
joint, then still again. The straight arm is the zero.

Angles are written like a coach says them: 180 degrees is a straight joint.
"""

import numpy as np
import pandas as pd

G = 9.81


def together(a, b):
    """Both sensors on the times of the one with more samples in the time that they share."""
    if len(b) > len(a):
        t = b["t_ms"].to_numpy(float)
    else:
        t = a["t_ms"].to_numpy(float)
    low, high = max(a["t_ms"].min(), b["t_ms"].min()), min(a["t_ms"].max(), b["t_ms"].max())
    t = t[(t >= low) & (t <= high)]
    if len(t) < 100:
        raise ValueError("the two sensors do not share enough time")

    def on(df, names):
        return np.column_stack([np.interp(t, df["t_ms"], df[n]) for n in names])

    gyro, accel = ["gx", "gy", "gz"], ["ax", "ay", "az"]
    return t, np.radians(on(a, gyro)), on(a, accel), np.radians(on(b, gyro)), on(b, accel)


def still_part(t, w1, w2, a1, a2, from_ms, to_ms):
    """Rows of the first quiet second or more between two times. The gyroscopes show their zero error there."""
    quiet = (np.linalg.norm(w1 - np.median(w1, 0), axis=1) < 0.35) & (np.linalg.norm(w2 - np.median(w2, 0), axis=1) < 0.35)
    quiet &= (t >= from_ms) & (t <= to_ms)
    start = None
    best = (0, 0)
    for i, q in enumerate(np.append(quiet, False)):
        if q and start is None:
            start = i
        elif not q and start is not None:
            if t[i - 1] - t[start] > t[best[1]] - t[best[0]]:
                best = (start, i - 1)
            start = None
    if t[best[1]] - t[best[0]] < 1000:
        raise ValueError("the arm was not still for a second at the start. Do the calibration again")
    cut = max(1, int((best[1] - best[0]) * 0.1))
    return slice(best[0] + cut, best[1] - cut)


def _unit(v):
    return np.array([np.cos(v[0]) * np.cos(v[1]), np.cos(v[0]) * np.sin(v[1]), np.sin(v[0])])


def hinge(w1, w2):
    """Direction of the hinge in each sensor, up to the sign. Also how well a hinge explains the movement, 0 is best."""
    speed = np.linalg.norm(w1, axis=1) + np.linalg.norm(w2, axis=1)
    use = np.flatnonzero(speed > 0.5)
    if len(use) < 50:
        raise ValueError("there is too little movement to find the hinge. Bend the joint five times")
    use = use[np.linspace(0, len(use) - 1, min(3000, len(use))).astype(int)]
    a, b = w1[use], w2[use]

    def error(p):
        return np.linalg.norm(np.cross(a, _unit(p[:2])), axis=1) - np.linalg.norm(np.cross(b, _unit(p[2:])), axis=1)

    best = None
    rng = np.random.default_rng(0)
    # The strongest turning direction is a good guess. A few more starts guard against a wrong valley.
    main = [np.linalg.svd(m - m.mean(0), full_matrices=False)[2][0] for m in (a, b)]
    starts = [np.array([np.arcsin(m[2]), np.arctan2(m[1], m[0])]) for m in main]
    starts = [np.concatenate(starts)] + [rng.uniform(-1.5, 1.5, 4) for _ in range(12)]
    for p in starts:
        e, damp = error(p), 1e-2
        for _ in range(60):
            J = np.column_stack([(error(p + d) - e) / 1e-5 for d in np.eye(4) * 1e-5])
            A = J.T @ J
            step = np.linalg.solve(A + damp * np.diag(np.diag(A) + 1e-9), -J.T @ e)
            new = error(p + step)
            if new @ new < e @ e:
                done = e @ e - new @ new < 1e-9 * (e @ e)
                p, e, damp = p + step, new, damp / 3
                if done:
                    break
            else:
                damp *= 5
                if damp > 1e8:
                    break
        if best is None or e @ e < best[0]:
            best = (e @ e, p)
    rest = np.sqrt(best[0] / len(use)) / np.sqrt(np.mean(speed[use] ** 2) / 4)
    return _unit(best[1][:2]), _unit(best[1][2:]), float(rest)


def _around(v, axis, zero):
    """Signed angle of v around axis, from the direction zero. Also the length across the axis."""
    x = zero - (zero @ axis) * axis
    x = x / np.linalg.norm(x)
    y = np.cross(axis, x)
    return np.arctan2(v @ y, v @ x), np.hypot(v @ x, v @ y)


def _jerk(t, w, over_ms=50):
    """Angular acceleration in rad/s2, from the turning speed over 50 ms."""
    n = max(1, int(round(over_ms / np.median(np.diff(t)) / 2)))
    d = np.zeros(len(t))
    d[n:-n] = np.linalg.norm(w[2 * n:] - w[:-2 * n], axis=1) / (t[2 * n:] - t[:-2 * n]) * 1000
    return d


def _lasting(flags, n):
    """Keeps only runs of at least n."""
    edges = np.flatnonzero(np.diff(np.concatenate([[0], flags.astype(int), [0]])))
    out = np.zeros(len(flags), bool)
    for a, b in zip(edges[::2], edges[1::2]):
        out[a:b] = b - a >= n
    return out


def joint_angle(upper, lower, calibration_end_ms=6000):
    """The angle over time.

    upper, lower: sensor tables with t_ms, ax, ay, az, gx, gy, gz. For the elbow: upper arm and forearm. For the
    wrist: forearm and hand. calibration_end_ms: the first quiet pose is looked for before this time.
    Returns a table with t_ms, angle_deg, speed_dps (above zero when the joint gets straight), and details.
    """
    t, w1, a1, w2, a2 = together(upper, lower)
    pose = still_part(t, w1, w2, a1, a2, t[0], t[0] + calibration_end_ms)
    w1, w2 = w1 - w1[pose].mean(0), w2 - w2[pose].mean(0)
    zero1, zero2 = a1[pose].mean(0), a2[pose].mean(0)
    size1, size2 = np.linalg.norm(zero1), np.linalg.norm(zero2)
    if not (0.93 < size1 / G < 1.07 and 0.93 < size2 / G < 1.07):
        raise ValueError("gravity is not 1 g in the calibration. Was the arm still?")
    j1, j2, rest = hinge(w1, w2)
    for j, zero in ((j1, zero1 / size1), (j2, zero2 / size2)):
        if abs(j @ zero) > 0.8:
            raise ValueError("the hinge points down in the calibration pose, so gravity cannot show the angle")

    dt = np.diff(t, prepend=t[0]) / 1000
    calm = (np.abs(np.linalg.norm(a1, axis=1) / size1 - 1) < 0.04) & (np.abs(np.linalg.norm(a2, axis=1) / size2 - 1) < 0.04)
    calm &= (np.linalg.norm(w1, axis=1) < 1) & (np.linalg.norm(w2, axis=1) < 1)

    # An arm that turns faster and faster pushes the sensor sideways, and that looks like tilted gravity.
    for w in (w1, w2):
        calm &= _jerk(t, w) < 2
    calm = _lasting(calm, int(0.15 / np.median(dt)))

    best = None
    for sign in (1, -1):  # j2 can still point the other way
        k2 = sign * j2
        speed = w2 @ k2 - w1 @ j1
        turned = np.cumsum((speed + np.roll(speed, 1)) / 2 * dt)
        turned -= turned[pose].mean()
        p1, r1 = _around(a1, j1, zero1)
        p2, r2 = _around(a2, k2, zero2)
        # Gravity turns the other way when seen from the sensor.
        by_gravity = p1 - p2
        ok = calm & (r1 > 0.4 * size1) & (r2 > 0.4 * size2)
        off = by_gravity[ok] - turned[ok]
        off = (off + np.pi) % (2 * np.pi) - np.pi
        # With the wrong sign the movement of the whole arm is added to the joint and not taken away, and the
        # joint seems to turn much further than a joint can.
        size = float(np.mean(turned ** 2))
        if best is None or size < best[0]:
            best = (size, speed, turned, t[ok], off)
    _, speed, turned, t_ok, off = best
    if len(t_ok) < 50:
        raise ValueError("there are too few calm moments to correct the drift")

    # The drift changes slowly, so it is the middle value of each second with calm samples, joined by lines.
    second = ((t_ok - t_ok[0]) // 1000).astype(int)
    when = np.array([t_ok[second == s].mean() for s in np.unique(second)])
    drift = np.array([np.median(off[second == s]) for s in np.unique(second)])
    if len(drift) >= 3:
        padded = np.pad(drift, 1, mode="edge")
        drift = np.median(np.column_stack([padded[:-2], padded[1:-1], padded[2:]]), axis=1)
    bend = turned + np.interp(t, when, drift)
    # The joint bends far to one side of straight and hardly to the other.
    if np.mean(bend ** 3) < 0:
        bend, speed = -bend, -speed
    out = pd.DataFrame({"t_ms": t, "angle_deg": 180 - np.degrees(bend), "speed_dps": -np.degrees(speed)})
    details = {"hinge_misfit": round(rest, 3), "calm_share": round(float(calm.mean()), 2),
               "largest_drift_deg": round(float(np.degrees(np.abs(drift).max())), 1)}
    return out, details


def at_release(angle, release_t_ms, name, before_ms=600, after_ms=200):
    """The measures of one shot: the angle at the release, the smallest before it, and the fastest straightening."""
    t = angle["t_ms"].to_numpy()
    if not t[0] <= release_t_ms <= t[-1]:
        return {}
    before = (t >= release_t_ms - before_ms) & (t <= release_t_ms)
    near = (t >= release_t_ms - before_ms / 2) & (t <= release_t_ms + after_ms)
    fast = angle.loc[near, "speed_dps"].to_numpy()
    k = int(fast.argmax())
    return {
        f"{name}_release_deg": round(float(np.interp(release_t_ms, t, angle["angle_deg"])), 1),
        f"{name}_smallest_deg": round(float(angle.loc[before, "angle_deg"].min()), 1),
        f"{name}_speed_dps": round(float(fast[k]), 0),
        f"{name}_fastest_minus_release_ms": round(float(t[near][k] - release_t_ms), 0),
    }
