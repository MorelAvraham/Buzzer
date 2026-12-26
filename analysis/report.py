"""One page with the results of a session, to open in a browser. Everything is in the one HTML file.

Run:
    python report.py --shots out/P01_S01_shots.csv --out out/P01_S01_report.html
Usually run_session.py does this.
"""

import argparse
import html
import json
import math
from pathlib import Path

import numpy as np
import pandas as pd

from consistency import MIN_GROUP, compare_shot, summary
from court import BALL_RADIUS_M, RIM_HEIGHT_M, RIM_RADIUS_M

CSS = """
.viz-root{color-scheme:light;--surface:#fff;--ink:#191919;--ink-2:#666;--line:#e4e4e4;--band:#eef1f4;--made:#257de0;--missed:#f47230}
@media (prefers-color-scheme:dark){.viz-root{color-scheme:dark;--surface:#191919;--ink:#efefef;--ink-2:#9c9c9c;--line:#333;--band:#262a2e;--made:#338ced;--missed:#e76624}}
*{box-sizing:border-box}
body{margin:0;background:var(--surface);color:var(--ink);font:16px/1.5 system-ui,sans-serif}
main{max-width:960px;margin:0 auto;padding:32px 20px 64px}
h1{font-size:28px;margin:0 0 4px;font-weight:650}h2{font-size:20px;margin:40px 0 6px;font-weight:650}
p{margin:0 0 12px;max-width:70ch}.quiet{color:var(--ink-2)}
.note{background:var(--band);padding:10px 14px;border-radius:6px;margin:16px 0}
.big{font-size:52px;font-weight:650;line-height:1.1;margin:24px 0 0}
svg{display:block;width:100%;height:auto}svg text{font:12px system-ui,sans-serif;fill:var(--ink-2)}
.key{display:flex;gap:20px;font-size:14px;margin:6px 0}.key i{display:inline-block;width:12px;height:12px;margin-right:6px;vertical-align:-1px}
.key .m{background:var(--made);border-radius:50%}.key .x{border:2.5px solid var(--missed);border-radius:50%}
.small{display:grid;grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:22px 28px;margin-top:12px}
.small h3{font-size:15px;margin:0;font-weight:600}.small p{font-size:14px;margin:0}
.wide{overflow-x:auto}table{border-collapse:collapse;font-size:14px;font-variant-numeric:tabular-nums;width:100%}
th,td{text-align:right;padding:6px 10px;border-bottom:1px solid var(--line);white-space:nowrap}
th:first-child,td:first-child{text-align:left}th{font-weight:600}td.text{text-align:left;white-space:normal;min-width:220px}
.dot:hover,.dot:focus{stroke:var(--ink);stroke-width:2;outline:none}.arc:hover{stroke-width:3.5;opacity:1}
"""


def number(v, digits):
    return "" if v is None or pd.isna(v) else f"{v:.{digits}f}"


def with_unit(v, m):
    return f"{v:.{m['digits']}f}{'' if m['unit'].startswith('°') else ' '}{m['unit']}"


def arcs(shots):
    """All paths from the side, in metres, drawn from the fitted path of each shot."""
    need = ["release_height_m", "release_speed_ms", "release_angle_deg", "release_distance_m"]
    if any(c not in shots for c in need):
        return ""
    rows = shots.dropna(subset=need)
    if rows.empty:
        return ""
    far = max(rows["release_distance_m"].max() + 0.6, 4.8)
    high = max(rows["apex_height_m"].max() + 0.4, 4.2)
    W, left, bottom = 900, 44, 30
    # From just below the lowest release, so that the paths fill the picture.
    floor = max(0, math.floor(rows["release_height_m"].min() * 2 - 1) / 2)
    k = (W - left - 16) / (far + 0.6)
    H = (high - floor) * k + bottom + 10

    def X(x):
        return left + (x + 0.6) * k

    def Y(h):
        return H - bottom - (h - floor) * k

    out = [f'<svg viewBox="0 0 {W} {H:.0f}" role="img" aria-label="Path of the ball of every shot, from the side">']
    for h in range(math.ceil(floor), int(high) + 1):
        out.append(f'<line x1="{left}" x2="{W - 10}" y1="{Y(h):.1f}" y2="{Y(h):.1f}" stroke="var(--line)"/>'
                   f'<text x="{left - 8}" y="{Y(h) + 4:.1f}" text-anchor="end">{h} m</text>')
    for x in range(0, int(far) + 1):
        out.append(f'<text x="{X(x):.1f}" y="{H - 10:.0f}" text-anchor="middle">{x} m</text>')
    out.append(f'<line x1="{X(-0.375):.1f}" x2="{X(-0.375):.1f}" y1="{Y(2.9):.1f}" y2="{Y(3.95):.1f}" stroke="var(--ink-2)" stroke-width="3"/>'
               f'<line x1="{X(-RIM_RADIUS_M):.1f}" x2="{X(RIM_RADIUS_M):.1f}" y1="{Y(RIM_HEIGHT_M):.1f}" y2="{Y(RIM_HEIGHT_M):.1f}" stroke="var(--ink)" stroke-width="3"/>')
    for r in rows.itertuples():
        a = math.radians(r.release_angle_deg)
        vx, vh = r.release_speed_ms * math.cos(a), r.release_speed_ms * math.sin(a)
        end = getattr(r, "past_rim_centre_m", np.nan)
        # The ball does not go on after the rim or the board.
        stop = -end if not pd.isna(end) else 0.0
        t = np.linspace(0, max((r.release_distance_m - max(stop, -0.375 + BALL_RADIUS_M)) / vx, 0.1), 40)
        x, h = r.release_distance_m - vx * t, r.release_height_m + vh * t - 4.905 * t * t
        pts = " ".join(f"{X(p):.1f},{Y(q):.1f}" for p, q in zip(x, h) if q > floor)
        made = r.made == 1
        out.append(f'<polyline class="arc" points="{pts}" fill="none" stroke="var(--{"made" if made else "missed"})" '
                   f'stroke-width="2" opacity="0.65"{"" if made else " stroke-dasharray=\'7 4\'"}><title>Shot {r.shot}, '
                   f'{"made" if made else "missed"}, {r.release_angle_deg:.1f}° at the release</title></polyline>')
    return "".join(out) + "</svg>"


def strip(shots, m):
    """One measure over the shots of the session, with the usual range of the made shots."""
    d = shots.dropna(subset=[m["key"]])
    W, H, left, right, top, bottom = 420, 150, 46, 8, 8, 22
    v = d[m["key"]].astype(float)
    low, high = min(v.min(), m.get("usual_low", v.min())), max(v.max(), m.get("usual_high", v.max()))
    room = max((high - low) * 0.12, 10 ** -m["digits"])
    low, high = low - room, high + room
    n = max(shots["shot"].max(), 2)

    def X(s):
        return left + 8 + (s - 1) / (n - 1) * (W - left - right - 16)

    def Y(q):
        return top + (high - q) / (high - low) * (H - top - bottom)

    out = [f'<svg viewBox="0 0 {W} {H}" role="img" aria-label="{html.escape(m["name"])} of every shot">']
    if "usual_low" in m:
        out.append(f'<rect x="{left}" width="{W - left - right}" y="{Y(m["usual_high"]):.1f}" '
                   f'height="{max(Y(m["usual_low"]) - Y(m["usual_high"]), 1):.1f}" fill="var(--band)"/>')
    for q in (low + room, high - room):
        out.append(f'<text x="{left - 6}" y="{Y(q) + 4:.1f}" text-anchor="end">{q:.{m["digits"]}f}</text>')
    out.append(f'<line x1="{left}" x2="{W - right}" y1="{H - bottom}" y2="{H - bottom}" stroke="var(--line)"/>'
               f'<text x="{X(1):.0f}" y="{H - 6}" text-anchor="middle">1</text>'
               f'<text x="{X(n):.0f}" y="{H - 6}" text-anchor="end">shot {n}</text>')
    for r in d.itertuples():
        q, made = float(getattr(r, m["key"])), r.made == 1
        look = 'fill="var(--made)" stroke="var(--surface)" stroke-width="1"' if made else \
            'fill="var(--surface)" stroke="var(--missed)" stroke-width="2.5"'
        out.append(f'<circle class="dot" tabindex="0" cx="{X(r.shot):.1f}" cy="{Y(q):.1f}" r="{4.5 if made else 4}" {look}>'
                   f'<title>Shot {r.shot}, {"made" if made else "missed"}: {q:.{m["digits"]}f} {m["unit"]}</title></circle>')
    return "".join(out) + "</svg>"


def misses_text(result):
    compared = [m for m in result["measures"] if "differs" in m]
    if not compared:
        return (f"<p>Made and missed shots are not compared yet. That needs at least {MIN_GROUP} of each, and this "
                f"session has {result['made']} made and {result['shots'] - result['made']} missed.</p>")
    found = [m for m in compared if m["differs"] and m["key"] != "past_rim_centre_m"]
    if not found:
        return ("<p>In this session no measure is clearly different between the made and the missed shots. That can "
                "mean that there is no difference, or that there are too few shots to see it.</p>")
    rows = []
    for m in found:
        diff = m["missed_middle"] - m["made_middle"]
        d = m["digits"]
        small, large = sorted((abs(m["difference_low"]), abs(m["difference_high"])))
        rows.append(f"<li>{html.escape(m['name'])} was {with_unit(abs(diff), m)} {'higher' if diff > 0 else 'lower'} in "
                    f"the missed shots ({m['missed_middle']:.{d}f} against {m['made_middle']:.{d}f}). "
                    f"The true difference is likely between {small:.{d}f} and {with_unit(large, m)}.</li>")
    many = f" {len(compared)} measures were compared, so one of them can look different by chance." if len(compared) > 5 else ""
    return f"<ul>{''.join(rows)}</ul><p class='quiet'>This shows what goes together with a miss. It does not show the cause.{many}</p>"


def shot_table(shots, result):
    keys = [m for m in result["measures"] if m["key"] in ("release_height_m", "release_speed_ms", "release_angle_deg",
            "entry_angle_deg", "past_rim_centre_m", "gyro_peak_dps", "elbow_release_deg", "wrist_release_deg", "knee_dip_deg")]
    head = "".join(f"<th>{html.escape(m['name'])} ({m['unit']})</th>" for m in keys)
    rows = []
    for _, r in shots.iterrows():
        odd = compare_shot(r, result)[:2]
        text = ", ".join(f"{html.escape(f['name'].lower())} {f['side']} the usual range" for f in odd)
        cells = "".join(f"<td>{number(r.get(m['key']), m['digits'])}</td>" for m in keys)
        rows.append(f"<tr><td>{int(r['shot'])}, {'made' if r['made'] == 1 else 'missed'}</td>{cells}<td class='text'>{text}</td></tr>")
    return (f"<div class='wide'><table><thead><tr><th>Shot</th>{head}<th style='text-align:left'>What was unusual</th></tr></thead>"
            f"<tbody>{''.join(rows)}</tbody></table></div>")


def checks(shots):
    """Signs that the numbers of this session should not be trusted."""
    out = []
    if "gravity_check" in shots and shots["gravity_check"].notna().any():
        g = shots["gravity_check"].median()
        if abs(g - 1) > 0.06:
            out.append(f"The ball falls {abs(g - 1) * 100:.0f} % too {'fast' if g > 1 else 'slowly'} in metres. The scale "
                       "is off, usually because the player is not as far from the camera as the hoop. Mark four points in mark_court.py.")
    if "release_angle_deg" in shots:
        lost = int(shots["release_angle_deg"].isna().sum())
        if lost:
            out.append(f"In {lost} shots the ball was seen in too few frames for a path.")
    elif len(shots):
        out.append("No shot has a path of the ball.")
    if "sensor_samples" in shots and (shots["sensor_samples"] < 50).any():
        out.append(f"In {int((shots['sensor_samples'] < 50).sum())} shots part of the sensor data is missing.")
    return out


def page(shots, title, note="", details=None):
    result = summary(shots) if len(shots) else {"shots": 0, "made": 0, "measures": []}
    key = "<div class='key'><span><i class='m'></i>made</span><span><i class='x'></i>missed</span></div>"
    parts = [f"<h1>{html.escape(title)}</h1>"]
    if note:
        parts.append(f"<p class='note'>{html.escape(note)}</p>")
    if not len(shots):
        parts.append("<p>No shots were found. Look at the check video from ball_to_csv.py.</p>")
    else:
        parts.append(f"<p class='big'>{result['made']} of {result['shots']}</p><p class='quiet'>shots made</p>")
        parts += [f"<p class='note'>{html.escape(c)}</p>" for c in checks(shots)]
        drawing = arcs(shots)
        if drawing:
            parts.append(f"<h2>Path of the ball</h2><p class='quiet'>From the side. 0 m is right under the rim.</p>{key}<div class='wide'><div style='min-width:560px'>{drawing}</div></div>")
        parts.append(f"<h2>What was different in the misses</h2>{misses_text(result)}")
        cells = []
        for m in result["measures"]:
            band = f", usual range {m['usual_low']:.{m['digits']}f} to {m['usual_high']:.{m['digits']}f}" if "usual_low" in m else ""
            cells.append(f"<div><h3>{html.escape(m['name'])}, {m['unit']}</h3><p class='quiet'>Spread {m['spread']:.{m['digits'] + 1}f}{band}</p>"
                         f"{strip(shots, m)}</div>")
        if cells:
            parts.append("<h2>How repeatable the shots are</h2><p>A small spread means that the player does the same thing every "
                         "time. The grey band holds the middle 80 % of his own made shots. It is shown from "
                         f"{MIN_GROUP} made shots.</p>{key}<div class='small'>{''.join(cells)}</div>")
        parts.append(f"<h2>Every shot</h2>{shot_table(shots, result)}")
    if details:
        rows = "".join(f"<tr><td>{html.escape(str(k))}</td><td class='text'>{html.escape(str(v))}</td></tr>" for k, v in details.items())
        parts.append(f"<h2>How the numbers were made</h2><div class='wide'><table><tbody>{rows}</tbody></table></div>")
    return (f"<!DOCTYPE html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1'>"
            f"<title>{html.escape(title)}</title><style>{CSS}</style></head><body class='viz-root'><main>{''.join(parts)}</main></body></html>")


def main():
    p = argparse.ArgumentParser(description="One page with the results of a session.")
    p.add_argument("--shots", required=True, nargs="+", help="shots CSV of one player, one or more sessions")
    p.add_argument("--title", default="Shooting session")
    p.add_argument("--note", default="", help="a line at the top, for example that the data is made up")
    p.add_argument("--details", help="JSON with lines for the last table")
    p.add_argument("--out", required=True, help="output HTML")
    args = p.parse_args()
    shots = pd.concat([pd.read_csv(f) for f in args.shots], ignore_index=True)
    if len(args.shots) > 1:
        shots["shot"] = np.arange(len(shots)) + 1
    details = json.loads(Path(args.details).read_text()) if args.details else None
    Path(args.out).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out).write_text(page(shots, args.title, args.note, details), encoding="utf-8")
    print(f"wrote {args.out}")


if __name__ == "__main__":
    main()
