"""The laptop demo report. Every session in these tests is made up."""

import json
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

from buzzer.report import main, run
from buzzer.session import SessionError, load_session

ANALYSIS = Path(__file__).resolve().parents[1]
SAMPLE = ANALYSIS / "sample" / "demo_session"


def test_sample_folder_is_marked_as_sample_data():
    text = (SAMPLE / "SAMPLE.txt").read_text()
    assert "SAMPLE DATA" in text
    session = load_session(SAMPLE)
    assert session.sample_data
    assert "hand" in session.sensors
    assert session.frames is not None
    assert session.marks is not None


def test_full_run_writes_html_and_json(tmp_path):
    out = tmp_path / "report"
    result = run(SAMPLE, out=out)
    html = result["report"].read_text()
    summary = json.loads((out / "summary.json").read_text())
    assert "SAMPLE DATA" in html
    assert "IMU signals" in html
    assert "Clock sync quality" in html
    assert summary["sample_data"] is True
    assert summary["shots_found"] == 3
    assert summary["made"] == 2
    assert summary["missed"] == 1
    assert (out / "shots.csv").exists()
    assert "svg" in html


def test_cli_full_run(tmp_path):
    out = tmp_path / "cli"
    done = subprocess.run(
        [sys.executable, "-m", "buzzer.report", str(SAMPLE), "--out", str(out), "--no-video"],
        cwd=ANALYSIS,
        capture_output=True,
        text=True,
    )
    assert done.returncode == 0, done.stderr
    assert (out / "report.html").exists()
    assert "SAMPLE DATA" in done.stdout


def test_partial_crashed_session_drops_truncated_row(tmp_path):
    folder = tmp_path / "crashed"
    shutil.copytree(SAMPLE, folder)
    hand = next(folder.glob("*_hand.csv"))
    raw = hand.read_text()
    # Crash while writing the last sample: cut the last line in the middle and drop meta completeness.
    lines = raw.splitlines()
    hand.write_text("\n".join(lines[:-1]) + "\n" + lines[-1][:12])
    meta = next(folder.glob("*_meta.json"))
    meta.write_text(meta.read_text()[:40])  # truncated JSON
    result = run(folder, out=tmp_path / "partial")
    html = result["report"].read_text()
    summary = json.loads((tmp_path / "partial" / "summary.json").read_text())
    assert result["report"].exists()
    assert any("incomplete" in w or "JSON" in w for w in summary["warnings"])
    assert summary["shots_found"] >= 1
    assert "SAMPLE DATA" in html


def test_missing_files_are_a_clear_error(tmp_path):
    empty = tmp_path / "empty"
    empty.mkdir()
    with pytest.raises(SessionError, match="no session files"):
        load_session(empty)
    with pytest.raises(SystemExit) as stopped:
        main([str(empty)])
    assert stopped.value.code == 1

    only_meta = tmp_path / "only_meta"
    only_meta.mkdir()
    (only_meta / "meta.json").write_text("{}")
    with pytest.raises(SessionError, match="missing the files needed"):
        load_session(only_meta)

    missing = tmp_path / "does-not-exist"
    with pytest.raises(SessionError, match="does not exist"):
        load_session(missing)


def test_sensor_only_session_without_frames(tmp_path):
    folder = tmp_path / "sensor_only"
    shutil.copytree(SAMPLE, folder)
    for p in folder.glob("*_frames.csv"):
        p.unlink()
    for p in folder.glob("*_frametimes.csv"):
        p.unlink()
    result = run(folder, out=tmp_path / "sensor", no_video=True)
    summary = result["summary"]
    assert summary["shots_from"] == "hand sensor"
    # Without a video nobody knows the release, so no number may look like one.
    for shot in summary["shots"]:
        assert "snap_t_ms" in shot and not [k for k in shot if "release" in k]
    assert "fastest turn of the hand, not the release" in result["report"].read_text()
    assert summary["shots_found"] == 3
    assert summary["made"] == 2


def test_a_note_does_not_turn_a_recording_into_sample_data(tmp_path):
    folder = tmp_path / "real"
    shutil.copytree(SAMPLE, folder)
    (folder / "SAMPLE.txt").unlink()
    path = next(folder.glob("*_meta.json"))
    meta = json.loads(path.read_text())
    del meta["sample_data"]
    path.write_text(json.dumps({**meta, "notes": "the first sample of the new sleeve"}))
    assert not load_session(folder).sample_data
