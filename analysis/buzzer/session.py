"""Find, read and check the files of one recorded session.

The app writes names as in data/README.md, for example 20261201_P01_S01_hand.csv.
A folder that uses the short names hand.csv and meta.json is also accepted.
A crash can leave a last CSV row half written. That row is dropped, and the rest is kept.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import pandas as pd

SENSOR_COLUMNS = ["t_ms", "ax", "ay", "az", "gx", "gy", "gz"]
SENSOR_POINTS = ("hand", "forearm", "upper")
FILE_KINDS = {
    "video": "mp4",
    "frametimes": "csv",
    "hand": "csv",
    "forearm": "csv",
    "upper": "csv",
    "meta": "json",
    "marks": "csv",
    "frames": "csv",
    "court": "json",
    "pose": "csv",
    "labels": "csv",
    "feedback": "csv",
}


class SessionError(Exception):
    """The folder cannot be used as a session. The message is for the person who ran the command."""


@dataclass
class LoadedSession:
    folder: Path
    base: str
    files: dict
    meta: dict
    sensors: dict
    marks: pd.DataFrame | None
    frames: pd.DataFrame | None
    frametimes: pd.DataFrame | None
    labels: pd.DataFrame | None
    warnings: list = field(default_factory=list)
    sample_data: bool = False

    def path(self, kind):
        return self.files.get(kind)


def _is_sample(folder, meta):
    if (folder / "SAMPLE.txt").exists():
        return True
    notes = str(meta.get("notes") or "")
    player = str(meta.get("player") or "")
    blob = f"{folder.name} {notes} {player} {meta.get('session') or ''}".lower()
    return bool(meta.get("sample_data")) or "sample" in blob or "made up" in blob or "synthetic" in blob


def discover(folder):
    """Map of kind → path. Raises SessionError if the folder is missing or holds two sessions."""
    folder = Path(folder)
    if not folder.exists():
        raise SessionError(f"{folder} does not exist")
    if not folder.is_dir():
        raise SessionError(f"{folder} is not a folder")

    files = {}
    bases = set()
    for kind, ext in FILE_KINDS.items():
        short = folder / f"{kind}.{ext}"
        prefixed = sorted(p for p in folder.glob(f"*_{kind}.{ext}") if p.is_file())
        if short.is_file() and prefixed:
            raise SessionError(
                f"{folder} has both {short.name} and {prefixed[0].name}. Keep one naming, not both."
            )
        if short.is_file():
            files[kind] = short
        elif len(prefixed) == 1:
            files[kind] = prefixed[0]
            bases.add(prefixed[0].name[: -len(f"_{kind}.{ext}")])
        elif len(prefixed) > 1:
            names = ", ".join(p.name for p in prefixed)
            raise SessionError(f"{folder} holds more than one {kind} file: {names}")

    if len(bases) > 1:
        raise SessionError(
            f"{folder} mixes files from more than one session: {', '.join(sorted(bases))}"
        )
    if not files:
        raise SessionError(
            f"{folder} has no session files. Expected names such as "
            f"<date>_<player>_<session>_hand.csv and _meta.json, or hand.csv and meta.json."
        )
    base = next(iter(bases), folder.name)
    return base, files


def _drop_truncated_csv(path, text):
    """Return CSV text without a last row that was cut off while it was being written."""
    if not text:
        return text, False
    lines = text.splitlines()
    if len(lines) < 2:
        return text if text.endswith("\n") or not text else text + "\n", False
    header_cols = lines[0].count(",") + 1
    last = lines[-1]
    truncated = False
    if last.strip() == "":
        lines = lines[:-1]
    elif last.count(",") + 1 < header_cols or not text.endswith(("\n", "\r")):
        # A finished file ends with a newline. A crash often leaves a short last line.
        if last.count(",") + 1 < header_cols:
            truncated = True
            lines = lines[:-1]
        elif not text.endswith(("\n", "\r")):
            # The last line has every comma but no newline: keep it if every field is a number.
            parts = last.split(",")
            try:
                for p in parts:
                    if p.strip() != "":
                        float(p)
            except ValueError:
                truncated = True
                lines = lines[:-1]
    body = "\n".join(lines) + "\n"
    return body, truncated


def read_csv(path, required, warnings):
    """Read a CSV. Drop a truncated last row. Raise SessionError if the file cannot be used."""
    path = Path(path)
    try:
        raw = path.read_text(encoding="utf-8-sig")
    except OSError as e:
        raise SessionError(f"cannot read {path.name}: {e}") from e
    if not raw.strip():
        raise SessionError(f"{path.name} is empty")
    text, truncated = _drop_truncated_csv(path, raw)
    if truncated:
        warnings.append(f"{path.name}: the last row was incomplete and was dropped (the recording may have stopped in a crash)")
    try:
        df = pd.read_csv(pd.io.common.StringIO(text))
    except Exception as e:
        raise SessionError(f"{path.name} is not a readable CSV: {e}") from e
    missing = [c for c in required if c not in df.columns]
    if missing:
        raise SessionError(f"{path.name} is missing columns {missing}")
    if "t_ms" in df.columns:
        before = len(df)
        df = df[pd.to_numeric(df["t_ms"], errors="coerce").notna()].copy()
        df["t_ms"] = df["t_ms"].astype(float)
        dropped = before - len(df)
        if dropped:
            warnings.append(f"{path.name}: dropped {dropped} row(s) with no time stamp")
        df = df.sort_values("t_ms").reset_index(drop=True)
    if df.empty:
        raise SessionError(f"{path.name} has a header but no usable rows")
    return df


def read_meta(path, warnings):
    path = Path(path)
    try:
        raw = path.read_text(encoding="utf-8-sig")
    except OSError as e:
        raise SessionError(f"cannot read {path.name}: {e}") from e
    if not raw.strip():
        warnings.append(f"{path.name} is empty")
        return {}
    try:
        meta = json.loads(raw)
    except json.JSONDecodeError as e:
        warnings.append(f"{path.name} is not complete JSON ({e.msg}). Session details from the file were skipped.")
        return {}
    if not isinstance(meta, dict):
        warnings.append(f"{path.name} is not a JSON object. Session details from the file were skipped.")
        return {}
    return meta


def load_session(folder):
    """Load every file that is there. Need at least a hand sensor, a frames table, or a video."""
    folder = Path(folder)
    base, files = discover(folder)
    warnings = []
    meta = read_meta(files["meta"], warnings) if "meta" in files else {}
    if "meta" not in files:
        warnings.append("meta.json is missing. The report continues without the session details.")

    sensors = {}
    for point in SENSOR_POINTS:
        if point not in files:
            continue
        try:
            sensors[point] = read_csv(files[point], SENSOR_COLUMNS, warnings)
        except SessionError:
            if point == "hand":
                raise
            warnings.append(f"{files[point].name} could not be read and was skipped")

    frames = None
    if "frames" in files:
        from shots_from_session import FRAME_COLUMNS

        frames = read_csv(files["frames"], FRAME_COLUMNS, warnings)

    frametimes = None
    if "frametimes" in files:
        frametimes = read_csv(files["frametimes"], ["frame", "t_ms"], warnings)

    marks = None
    if "marks" in files:
        marks = read_csv(files["marks"], ["t_ms", "made"], warnings)

    labels = None
    if "labels" in files:
        labels = read_csv(files["labels"], ["shot", "made"], warnings)

    has_video = "video" in files
    if "hand" not in sensors and frames is None and not has_video:
        missing = []
        if "hand" not in files:
            missing.append("hand sensor CSV")
        if "frames" not in files:
            missing.append("frames CSV")
        if not has_video:
            missing.append("video")
        raise SessionError(
            f"{folder} is missing the files needed for a report: {', '.join(missing)}. "
            "A session needs a hand sensor recording, a frames table, or a video."
        )

    if "hand" not in files:
        warnings.append("hand sensor CSV is missing. Shots can only come from the video or the frames table.")
    if not has_video and frames is None:
        warnings.append("no video and no frames table. Vision is skipped; shots come from the hand sensor.")

    return LoadedSession(
        folder=folder,
        base=base,
        files=files,
        meta=meta,
        sensors=sensors,
        marks=marks,
        frames=frames,
        frametimes=frametimes,
        labels=labels,
        warnings=warnings,
        sample_data=_is_sample(folder, meta),
    )


def clock_sync_quality(session):
    """How well the phone clock, the board clock and the video fit together."""
    out = {
        "hand_samples": 0,
        "sample_hz": None,
        "holes_over_100_ms": None,
        "median_accel": None,
        "board_fit_rms_ms": None,
        "board_fit_max_ms": None,
        "board_rate": None,
        "clock_pings": session.meta.get("clock_pings"),
        "clock_offset_ms": session.meta.get("clock_offset_ms"),
        "clock_rate": session.meta.get("clock_rate"),
        "clock_worst_round_trip_ms": session.meta.get("clock_worst_round_trip_ms"),
        "packets_received": session.meta.get("packets_received"),
        "packets_lost": session.meta.get("packets_lost"),
        "packet_loss_share": None,
        "frames": None,
        "frames_matched_share": None,
        "first_frame_sure": session.meta.get("first_frame_sure"),
        "notes": [],
    }
    hand = session.sensors.get("hand")
    if hand is not None and len(hand) > 1:
        t = hand["t_ms"].to_numpy(float)
        out["hand_samples"] = int(len(hand))
        span = t[-1] - t[0]
        out["sample_hz"] = float(len(t) / span * 1000) if span > 0 else None
        dt = np.diff(t)
        out["holes_over_100_ms"] = int((dt > 100).sum())
        force = np.linalg.norm(hand[["ax", "ay", "az"]].to_numpy(float), axis=1)
        out["median_accel"] = float(np.median(force))
        if out["holes_over_100_ms"]:
            out["notes"].append(f"{out['holes_over_100_ms']} gap(s) longer than 100 ms in the hand sensor")
        if not (8.8 < out["median_accel"] < 10.8):
            out["notes"].append(
                f"middle acceleration is {out['median_accel']:.2f} m/s²; gravity is 9.81, so the sensor may be off"
            )
        if "board_us" in hand.columns and hand["board_us"].notna().sum() > 2:
            board_ms = hand["board_us"].to_numpy(float) / 1000.0
            phone = hand["t_ms"].to_numpy(float)
            ok = np.isfinite(board_ms) & np.isfinite(phone)
            if ok.sum() > 2:
                b, p = board_ms[ok], phone[ok]
                rate, offset = np.polyfit(b, p, 1)
                residual = p - (offset + rate * b)
                out["board_fit_rms_ms"] = float(np.sqrt(np.mean(residual ** 2)))
                out["board_fit_max_ms"] = float(np.max(np.abs(residual)))
                out["board_rate"] = float(rate)
                if out["board_fit_rms_ms"] > 5:
                    out["notes"].append(
                        f"phone time and board time disagree by {out['board_fit_rms_ms']:.1f} ms RMS"
                    )
    got = out["packets_received"] or 0
    lost = out["packets_lost"] or 0
    if got or lost:
        out["packet_loss_share"] = float(lost / (got + lost))
        if out["packet_loss_share"] > 0.01:
            out["notes"].append(f"{lost} of {got + lost} packets lost")
    if session.frametimes is not None and len(session.frametimes):
        out["frames"] = int(len(session.frametimes))
        if "matched" in session.frametimes.columns:
            out["frames_matched_share"] = float(session.frametimes["matched"].mean())
        times = session.frametimes["t_ms"].to_numpy(float)
        if len(times) > 1 and not np.all(np.diff(times) > 0):
            out["notes"].append("frame times do not always go up")
    if session.meta.get("first_frame_sure") is False:
        out["notes"].append("the time of the first video frame is not certain; times can be off by one frame")
    if session.meta.get("sleeve_disconnects"):
        out["notes"].append(f"the sleeve disconnected {session.meta['sleeve_disconnects']} times")
    worst = out["clock_worst_round_trip_ms"]
    if worst is not None and worst > 20:
        out["notes"].append(f"worst clock ping round trip is {worst:.1f} ms")
    return out
