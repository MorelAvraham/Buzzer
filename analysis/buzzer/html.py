"""Self-contained HTML for the laptop demo report. Plots are SVG inside the file."""

from __future__ import annotations

import html
import math

import numpy as np
import pandas as pd

from report import CSS, checks, misses_text, shot_table, strip, arcs
from consistency import MIN_GROUP

EXTRA_CSS = """
.banner{background:#7a2e0e;color:#fff;padding:12px 16px;border-radius:6px;margin:0 0 20px;font-weight:650}
.warn{background:#fff4e5;color:#5c3b00;padding:10px 14px;border-radius:6px;margin:8px 0}
@media (prefers-color-scheme:dark){.warn{background:#3a2a12;color:#ffd9a0}}
.stats{display:grid;grid-template-columns:repeat(auto-fit,minmax(140px,1fr));gap:12px;margin:20px 0}
.stats div{background:var(--band);padding:12px 14px;border-radius:6px}
.stats b{display:block;font-size:26px;font-weight:650}
.mark{stroke:var(--ink);stroke-width:1;stroke-dasharray:3 3;opacity:.7}
"""


def _downsample(t, y, limit=900):
    n = len(t)
    if n <= limit:
        return t, y
    idx = np.linspace(0, n - 1, limit).astype(int)
    return t[idx], y[idx]


def imu_plot(sensors, shots, title="Hand sensor"):
    hand = sensors.get("hand")
    if hand is None or len(hand) < 2:
        return "<p class='quiet'>No hand sensor data to plot.</p>"
    t = hand["t_ms"].to_numpy(float)
    gyro = np.sqrt((hand[["gx", "gy", "gz"]].to_numpy(float) ** 2).sum(1))
    accel = np.linalg.norm(hand[["ax", "ay", "az"]].to_numpy(float), axis=1)
    t0, t1 = float(t[0]), float(t[-1])
    W, H, left, right, top, bottom = 900, 280, 48, 12, 16, 28
    gmax = max(float(np.nanmax(gyro)), 1.0)
    amax = max(float(np.nanmax(accel)), 1.0)

    def X(ms):
        return left + (ms - t0) / max(t1 - t0, 1) * (W - left - right)

    def Yg(v):
        return top + (1 - v / gmax) * (H * 0.55 - top)

    def Ya(v):
        base = H * 0.58
        return base + (1 - v / amax) * (H - bottom - base)

    tg, gg = _downsample(t, gyro)
    ta, aa = _downsample(t, accel)
    gyro_pts = " ".join(f"{X(x):.1f},{Yg(y):.1f}" for x, y in zip(tg, gg))
    acc_pts = " ".join(f"{X(x):.1f},{Ya(y):.1f}" for x, y in zip(ta, aa))
    parts = [
        f'<svg viewBox="0 0 {W} {H}" role="img" aria-label="{html.escape(title)} with shot markers">',
        f'<text x="{left}" y="12">turning speed of the hand, °/s (peak {gmax:.0f})</text>',
        f'<polyline points="{gyro_pts}" fill="none" stroke="var(--made)" stroke-width="1.4"/>',
        f'<text x="{left}" y="{H * 0.58 - 4:.0f}">acceleration, m/s² (peak {amax:.1f})</text>',
        f'<polyline points="{acc_pts}" fill="none" stroke="var(--missed)" stroke-width="1.4"/>',
        f'<text x="{left}" y="{H - 8}">{(t0) / 1000:.1f} s</text>',
        f'<text x="{W - right}" y="{H - 8}" text-anchor="end">{(t1) / 1000:.1f} s</text>',
    ]
    when = "release_t_ms" if shots is not None and "release_t_ms" in shots.columns else "snap_t_ms"
    if shots is not None and len(shots) and when in shots.columns:
        for r in shots.itertuples():
            x = X(float(getattr(r, when)))
            made = getattr(r, "made", np.nan)
            colour = "var(--made)" if made == 1 else ("var(--missed)" if made == 0 else "var(--ink-2)")
            parts.append(
                f'<line class="mark" x1="{x:.1f}" x2="{x:.1f}" y1="{top}" y2="{H - bottom}" stroke="{colour}"/>'
                f'<text x="{x:.1f}" y="{H - bottom - 2}" text-anchor="middle">{int(r.shot)}</text>'
            )
    parts.append("</svg>")
    extra = []
    for point in ("forearm", "upper"):
        df = sensors.get(point)
        if df is None or len(df) < 2:
            continue
        extra.append(f"<p class='quiet'>{point}: {len(df)} samples</p>")
    return "".join(parts) + "".join(extra)


def sync_plot(hand):
    if hand is None or "board_us" not in hand.columns or len(hand) < 3:
        return ""
    board_ms = hand["board_us"].to_numpy(float) / 1000.0
    phone = hand["t_ms"].to_numpy(float)
    ok = np.isfinite(board_ms) & np.isfinite(phone)
    if ok.sum() < 3:
        return ""
    b, p = board_ms[ok], phone[ok]
    rate, offset = np.polyfit(b, p, 1)
    residual = p - (offset + rate * b)
    t = p
    t, residual = _downsample(t, residual)
    W, H, left, right, top, bottom = 900, 160, 48, 12, 16, 28
    rmax = max(float(np.max(np.abs(residual))), 0.05)
    t0, t1 = float(t[0]), float(t[-1])

    def X(ms):
        return left + (ms - t0) / max(t1 - t0, 1) * (W - left - right)

    def Y(v):
        return top + (rmax - v) / (2 * rmax) * (H - top - bottom)

    pts = " ".join(f"{X(x):.1f},{Y(y):.1f}" for x, y in zip(t, residual))
    zero = Y(0)
    return (
        f'<svg viewBox="0 0 {W} {H}" role="img" aria-label="Clock fit residual">'
        f'<text x="{left}" y="12">phone time minus the fitted board clock, ms</text>'
        f'<line x1="{left}" x2="{W - right}" y1="{zero:.1f}" y2="{zero:.1f}" stroke="var(--line)"/>'
        f'<polyline points="{pts}" fill="none" stroke="var(--made)" stroke-width="1.3"/>'
        f'<text x="{left - 6}" y="{Y(rmax) + 4:.1f}" text-anchor="end">{rmax:.2f}</text>'
        f'<text x="{left - 6}" y="{Y(-rmax) + 4:.1f}" text-anchor="end">{-rmax:.2f}</text>'
        f'<text x="{left}" y="{H - 8}">{t0 / 1000:.1f} s</text>'
        f'<text x="{W - right}" y="{H - 8}" text-anchor="end">{t1 / 1000:.1f} s</text>'
        "</svg>"
    )


def _num(v, digits=1, unit=""):
    if v is None or (isinstance(v, float) and (math.isnan(v) or math.isinf(v))):
        return "—"
    if isinstance(v, (int, np.integer)):
        return f"{int(v)}{unit}"
    try:
        return f"{float(v):.{digits}f}{unit}"
    except (TypeError, ValueError):
        return html.escape(str(v))


def sync_table(sync):
    rows = [
        ("Hand samples", _num(sync.get("hand_samples"), 0)),
        ("Hand sample rate", _num(sync.get("sample_hz"), 1, " Hz")),
        ("Gaps longer than 100 ms", _num(sync.get("holes_over_100_ms"), 0)),
        ("Middle acceleration", _num(sync.get("median_accel"), 2, " m/s²")),
        ("Board clock fit, RMS", _num(sync.get("board_fit_rms_ms"), 3, " ms")),
        ("Board clock fit, worst", _num(sync.get("board_fit_max_ms"), 3, " ms")),
        ("Board clock rate", _num(sync.get("board_rate"), 6)),
        ("Clock pings", _num(sync.get("clock_pings"), 0)),
        ("Clock offset", _num(sync.get("clock_offset_ms"), 3, " ms")),
        ("Worst ping round trip", _num(sync.get("clock_worst_round_trip_ms"), 2, " ms")),
        ("Packets lost", _num(sync.get("packets_lost"), 0)),
        ("Frames", _num(sync.get("frames"), 0)),
        ("Frames with a camera time", _num(
            None if sync.get("frames_matched_share") is None else 100 * sync["frames_matched_share"], 1, " %"
        )),
    ]
    body = "".join(f"<tr><td>{html.escape(k)}</td><td class='text'>{html.escape(v)}</td></tr>" for k, v in rows)
    notes = "".join(f"<p class='warn'>{html.escape(n)}</p>" for n in sync.get("notes") or [])
    return notes + f"<div class='wide'><table><tbody>{body}</tbody></table></div>"


def demo_shot_table(shots):
    if shots is None or not len(shots):
        return "<p>No shots were found.</p>"
    cols = [c for c in (
        "release_t_ms", "snap_t_ms", "made", "gyro_peak_dps", "release_angle_deg", "release_height_m",
        "release_speed_ms", "entry_angle_deg", "past_rim_centre_m",
    ) if c in shots.columns]
    head = "".join(f"<th>{html.escape(c)}</th>" for c in cols)
    rows = []
    for _, r in shots.iterrows():
        cells = []
        for c in cols:
            v = r.get(c)
            if c == "made":
                if pd.isna(v):
                    text = "unmarked"
                else:
                    text = "made" if int(v) == 1 else "missed"
                cells.append(f"<td>{text}</td>")
            elif pd.isna(v):
                cells.append("<td></td>")
            elif isinstance(v, (float, np.floating)):
                cells.append(f"<td>{v:.2f}</td>")
            else:
                cells.append(f"<td>{html.escape(str(v))}</td>")
        rows.append(f"<tr><td>{int(r['shot'])}</td>{''.join(cells)}</tr>")
    return (
        f"<div class='wide'><table><thead><tr><th>Shot</th>{head}</tr></thead>"
        f"<tbody>{''.join(rows)}</tbody></table></div>"
    )


def page(session, analysis, sync, title):
    shots = analysis["shots"]
    result = analysis["summary"]
    parts = []
    if session.sample_data:
        parts.append(
            "<p class='banner'>SAMPLE DATA — made up numbers for a laptop demo. "
            "This is not a recording of a player and not a measured result.</p>"
        )
    parts.append(f"<h1>{html.escape(title)}</h1>")
    parts.append(f"<p class='quiet'>Session folder {html.escape(str(session.folder))}</p>")
    for w in analysis["warnings"]:
        parts.append(f"<p class='warn'>{html.escape(w)}</p>")

    found = int(result.get("shots_found") or len(shots) or 0)
    made = int(result.get("made_known") or 0)
    missed = int(result.get("missed_known") or 0)
    unmarked = int(result.get("unmarked") or 0)
    parts.append("<div class='stats'>")
    parts.append(f"<div><b>{found}</b>shots found</div>")
    parts.append(f"<div><b>{made}</b>made</div>")
    parts.append(f"<div><b>{missed}</b>missed</div>")
    if unmarked:
        parts.append(f"<div><b>{unmarked}</b>unmarked</div>")
    hz = sync.get("sample_hz")
    parts.append(f"<div><b>{_num(hz, 0)}</b>hand Hz</div>")
    parts.append("</div>")

    if found and made + missed:
        parts.append(f"<p class='big'>{made} of {made + missed}</p><p class='quiet'>marked shots made</p>")

    if len(shots) and "release_angle_deg" in shots.columns:
        for c in checks(shots):
            parts.append(f"<p class='note'>{html.escape(c)}</p>")
        drawing = arcs(shots)
        if drawing:
            parts.append(
                "<h2>Path of the ball</h2><p class='quiet'>From the side. 0 m is right under the rim.</p>"
                f"<div class='wide'><div style='min-width:560px'>{drawing}</div></div>"
            )
        if made + missed:
            parts.append(f"<h2>What was different in the misses</h2>{misses_text(result)}")
        cells = []
        known = shots[shots["made"].isin([0, 1])] if "made" in shots.columns else shots
        for m in result.get("measures") or []:
            if m["key"] not in known.columns:
                continue
            band = (
                f", usual range {m['usual_low']:.{m['digits']}f} to {m['usual_high']:.{m['digits']}f}"
                if "usual_low" in m else ""
            )
            cells.append(
                f"<div><h3>{html.escape(m['name'])}, {m['unit']}</h3>"
                f"<p class='quiet'>Spread {m['spread']:.{m['digits'] + 1}f}{band}</p>"
                f"{strip(known, m)}</div>"
            )
        if cells:
            parts.append(
                "<h2>How repeatable the shots are</h2>"
                f"<p>The grey band holds the middle 80 % of the made shots, from {MIN_GROUP} made shots.</p>"
                f"<div class='small'>{''.join(cells)}</div>"
            )

    parts.append("<h2>IMU signals and shot markers</h2>")
    line = "the release" if "release_t_ms" in shots.columns else "the fastest turn of the hand, not the release"
    parts.append(f"<p class='quiet'>A dashed line is {line}. Blue is made, orange is missed, grey is unmarked.</p>")
    parts.append(imu_plot(session.sensors, shots))

    parts.append("<h2>Clock sync quality</h2>")
    parts.append(sync_table(sync))
    plot = sync_plot(session.sensors.get("hand"))
    if plot:
        parts.append(plot)

    parts.append("<h2>Every shot</h2>")
    if len(shots) and "release_angle_deg" in shots.columns and result.get("measures"):
        try:
            known = shots.copy()
            if "made" in known.columns:
                known["made"] = known["made"].fillna(0).astype(int)
            parts.append(shot_table(known, result))
        except Exception:
            parts.append(demo_shot_table(shots))
    else:
        parts.append(demo_shot_table(shots))

    details = {
        "Session": session.base,
        "Sample data": "yes" if session.sample_data else "no",
        **analysis["notes"],
    }
    if session.meta.get("player"):
        details["Player"] = session.meta["player"]
    if session.meta.get("phone_model"):
        details["Phone"] = session.meta["phone_model"]
    rows = "".join(
        f"<tr><td>{html.escape(str(k))}</td><td class='text'>{html.escape(str(v))}</td></tr>"
        for k, v in details.items()
    )
    parts.append(f"<h2>How the numbers were made</h2><div class='wide'><table><tbody>{rows}</tbody></table></div>")
    parts.append(
        "<p class='quiet'>The player is compared only with himself. A difference shows what goes together "
        "with a miss. It does not show the cause. Numbers from sample data are not measurements.</p>"
    )
    return (
        "<!DOCTYPE html><html lang='en'><head><meta charset='utf-8'>"
        "<meta name='viewport' content='width=device-width, initial-scale=1'>"
        f"<title>{html.escape(title)}</title><style>{CSS}{EXTRA_CSS}</style></head>"
        f"<body class='viz-root'><main>{''.join(parts)}</main></body></html>"
    )
