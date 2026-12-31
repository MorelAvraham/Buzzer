"""Turn one recorded session folder into a laptop demo report.

    python -m buzzer.report SESSION
    python -m buzzer.report SESSION --out out/demo --open
    python -m buzzer.report SESSION --no-video

Writes report.html and summary.json into the output folder. The session folder is not changed.
"""

from __future__ import annotations

import argparse
import json
import sys
import webbrowser
from pathlib import Path

import numpy as np
import pandas as pd

# Allow `python -m buzzer.report` from analysis/ and from the repo root.
_ANALYSIS = Path(__file__).resolve().parents[1]
if str(_ANALYSIS) not in sys.path:
    sys.path.insert(0, str(_ANALYSIS))

from buzzer.html import page
from buzzer.pipeline import analyse
from buzzer.session import SessionError, clock_sync_quality, load_session


def _jsonable(v):
    if isinstance(v, dict):
        return {str(k): _jsonable(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [_jsonable(x) for x in v]
    if isinstance(v, (np.floating,)):
        v = float(v)
    if isinstance(v, (np.integer,)):
        return int(v)
    if isinstance(v, float) and (np.isnan(v) or np.isinf(v)):
        return None
    if pd.isna(v) if not isinstance(v, (list, dict, str, bytes)) else False:
        try:
            if pd.isna(v):
                return None
        except Exception:
            pass
    return v


def build_summary(session, analysis, sync, out_dir):
    shots = analysis["shots"]
    records = []
    if shots is not None and len(shots):
        records = json.loads(shots.to_json(orient="records"))
    summary = {
        "sample_data": session.sample_data,
        "sample_data_label": (
            "SAMPLE DATA: made up numbers for a laptop demo, not a recording and not a measured result."
            if session.sample_data else None
        ),
        "session": session.base,
        "folder": str(session.folder),
        "player": session.meta.get("player"),
        "files": {k: Path(p).name for k, p in session.files.items()},
        "warnings": analysis["warnings"],
        "vision": analysis["vision"],
        "shots_from": analysis["source"],
        "notes": analysis["notes"],
        "sync": sync,
        "shots_found": analysis["summary"].get("shots_found", 0),
        "made": analysis["summary"].get("made_known", 0),
        "missed": analysis["summary"].get("missed_known", 0),
        "unmarked": analysis["summary"].get("unmarked", 0),
        "consistency": analysis["summary"],
        "shots": records,
        "report_html": str(Path(out_dir) / "report.html"),
    }
    return _jsonable(summary)


def run(folder, out=None, no_video=False, title=None):
    session = load_session(folder)
    out_dir = Path(out) if out else Path.cwd() / f"{session.base}_report"
    out_dir.mkdir(parents=True, exist_ok=True)
    work = None
    if not no_video and session.path("video") and session.path("court") and session.frames is None:
        work = out_dir / "_work"
        work.mkdir(exist_ok=True)
    analysis = analyse(session, no_video=no_video, work=work)
    sync = clock_sync_quality(session)
    player = session.meta.get("player")
    heading = title or (
        f"{player}, {session.base}" if player else session.base
    )
    if session.sample_data:
        heading = f"{heading} (sample data)"
    html = page(session, analysis, sync, heading)
    report_path = out_dir / "report.html"
    report_path.write_text(html, encoding="utf-8")
    shots = analysis["shots"]
    if shots is not None:
        shots.to_csv(out_dir / "shots.csv", index=False)
    summary = build_summary(session, analysis, sync, out_dir)
    (out_dir / "summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    return {
        "session": session,
        "analysis": analysis,
        "sync": sync,
        "out": out_dir,
        "report": report_path,
        "summary": summary,
    }


def main(argv=None):
    p = argparse.ArgumentParser(
        description="Turn one recorded session folder into an HTML report and a JSON summary."
    )
    p.add_argument("session", help="folder of one session, as written by the app")
    p.add_argument("--out", help="output folder (default: ./<session>_report)")
    p.add_argument("--open", action="store_true", help="open the HTML report in a browser")
    p.add_argument("--no-video", action="store_true", help="do not run vision on the video")
    p.add_argument("--title", default="", help="title at the top of the page")
    args = p.parse_args(argv)
    try:
        result = run(args.session, out=args.out, no_video=args.no_video, title=args.title or None)
    except SessionError as e:
        print(f"error: {e}", file=sys.stderr)
        raise SystemExit(1) from e
    session = result["session"]
    analysis = result["analysis"]
    found = analysis["summary"].get("shots_found", 0)
    made = analysis["summary"].get("made_known", 0)
    print(f"{found} shots, {made} made.")
    if session.sample_data:
        print("This session is SAMPLE DATA, not a recording.")
    for w in analysis["warnings"]:
        print(f"warning: {w}")
    print(f"Open {result['report']}")
    print(f"Summary {result['out'] / 'summary.json'}")
    if args.open:
        webbrowser.open(result["report"].resolve().as_uri())
    return 0


if __name__ == "__main__":
    main()
