"""A simulated arm with a sensor on the upper arm, the forearm and the hand. The true angles are known.

Made up: the movement, the noise and the zero errors. The sizes of the errors follow the LSM6DSV16X datasheet only
roughly, and skin that moves under the sleeve is not in here. So real errors will be larger.
"""

import numpy as np
import pandas as pd

G = np.array([0, 0, 9.81])


def rot(axis, angle):
    axis = np.asarray(axis, float) / np.linalg.norm(axis)
    K = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
    a = np.asarray(angle, float).reshape(-1, 1, 1)
    return np.eye(3) + np.sin(a) * K + (1 - np.cos(a)) * (K @ K)


def bump(t, centre, width):
    return np.exp(-0.5 * ((t - centre) / width) ** 2)


def step(t, centre, width):
    return 0.5 * (1 + np.tanh((t - centre) / width))


def movement(t, shots):
    """Shoulder, elbow bend and wrist bend in radians. Zero is an arm that hangs straight down."""
    shoulder, elbow, wrist = np.zeros_like(t), np.zeros_like(t), np.zeros_like(t)
    for c in (5, 7, 9, 11, 13):
        elbow += np.radians(95) * bump(t, c, 0.35)
        wrist += np.radians(45) * bump(t, c + 0.9, 0.2)
    for r in shots:
        shoulder += np.radians(125) * (step(t, r - 0.35, 0.13) - step(t, r + 1.3, 0.25))
        elbow += np.radians(100) * (step(t, r - 0.9, 0.14) - step(t, r - 0.045, 0.045))
        wrist += np.radians(60) * (step(t, r - 0.7, 0.1) - step(t, r + 0.01, 0.022))
    return shoulder, elbow, wrist


def sensors(shots, seconds=None, rate=240, seed=0, sway=0.1, noise=1.0):
    rng = np.random.default_rng(seed)
    seconds = seconds or shots[-1] + 4
    fine = 4  # the movement is worked out on a finer grid than the samples
    t = np.arange(0, seconds, 1 / (rate * fine))
    shoulder, elbow, wrist = movement(t, shots)
    lean = sway * np.sin(0.9 * t) * step(t, 14.5, 0.3)
    twist = 0.5 * sway * np.sin(1.7 * t) * step(t, 14.5, 0.3)
    # x points along the hinge, z up. The arm hangs along -z.
    upper = rot([0, 0, 1], twist) @ rot([0, 1, 0], lean) @ rot([1, 0, 0], shoulder)
    fore = upper @ rot([1, 0, 0], elbow)
    hand = fore @ rot([1, 0, 0], wrist)
    down = np.array([0, 0, -1.0])
    at_upper = upper @ (0.15 * down)
    at_fore = upper @ (0.30 * down) + fore @ (0.18 * down)
    at_hand = upper @ (0.30 * down) + fore @ (0.26 * down) + hand @ (0.08 * down)
    out = {}
    dt = t[1] - t[0]
    for name, R, p in (("upper", upper, at_upper), ("forearm", fore, at_fore), ("hand", hand, at_hand)):
        mount = rot(rng.normal(size=3), rng.uniform(0.3, 2.5))[0]  # put on in any direction
        Rs = R @ mount
        acc = np.gradient(np.gradient(p, dt, axis=0), dt, axis=0) + G
        a = np.einsum("nji,nj->ni", Rs, acc)
        dR = np.gradient(Rs, dt, axis=0)
        W = np.einsum("nji,njk->nik", Rs, dR)
        w = np.degrees(np.column_stack([W[:, 2, 1], W[:, 0, 2], W[:, 1, 0]]))
        a, w, ts = a[::fine], w[::fine], t[::fine]
        a = a + noise * (rng.normal(0, 0.03, a.shape) + rng.normal(0, 0.1, 3))
        w = w + noise * (rng.normal(0, 0.15, w.shape) + rng.normal(0, 0.7, 3) + 0.2 * np.sin(ts / 40)[:, None])
        out[name] = pd.DataFrame(np.column_stack([ts * 1000, a, w]), columns=["t_ms", "ax", "ay", "az", "gx", "gy", "gz"])
    truth = pd.DataFrame({"t_ms": t[::fine] * 1000, "elbow": 180 - np.degrees(elbow[::fine]),
                          "wrist": 180 - np.degrees(wrist[::fine])})
    return out, truth
