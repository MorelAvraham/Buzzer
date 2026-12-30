"""The answers to U1 to U6, on numbers where the right answer is known."""

import json

import numpy as np
import pandas as pd

import answers
import run_session
from check_session import check
from marks import match_marks, use_marks
from test_session import write_session


def row(table, start):
    return next(r for r in table.rows if r[0].startswith(start))


def write_app_files(folder, base, seconds=30):
    """What the app adds to a session, with ten taps on whole seconds."""
    t = np.arange(0, seconds * 1000, 1000 / 30)
    pd.DataFrame({"frame": range(len(t)), "t_ms": t, "sensor_ts_ns": 0, "matched": 1}).to_csv(folder / f"{base}_frametimes.csv", index=False)
    s = np.arange(0, seconds * 1000, 1000 / 240)
    hand = pd.DataFrame({"t_ms": s, "ax": 0.0, "ay": 0.0, "az": 9.81, "gx": 0.0, "gy": 0.0, "gz": 0.0})
    for i in range(10):
        hand.loc[(hand["t_ms"] - (i + 1) * 1000 - 12.5).abs().idxmin(), "az"] = 60
    hand.to_csv(folder / f"{base}_hand.csv", index=False)
    (folder / f"{base}_video.mp4").write_bytes(b"")
    (folder / f"{base}_meta.json").write_text(json.dumps({"packets_received": 990, "packets_lost": 10, "sleeve_disconnects": 0,
                                                          "marked_made": 3, "marked_missed": 2}))
    return len(t)


def test_a_mark_belongs_to_the_shot_before_it():
    marks = pd.DataFrame({"t_ms": [500, 1900, 2500, 6000, 30000], "made": [1, 1, 0, 0, 1]})
    # Before any shot, right after the first, a second one for the same shot, after the second shot, much too late.
    assert match_marks([1000, 5000], marks) == [None, 0, None, 1, None]
    shots, given = use_marks(pd.DataFrame({"release_t_ms": [1000, 5000], "made": [0, 0]}), marks)
    assert given == 2 and shots["made"].tolist() == [1, 0] and shots["made_video"].tolist() == [0, 0]


def test_marks_of_the_app_win_over_the_video(tmp_path):
    base, times, made, _ = write_session(tmp_path, 6)
    said = [not made[0]] + made[1:]
    pd.DataFrame({"t_ms": [t * 1000 + 2000 for t in times], "made": [int(m) for m in said]}).to_csv(tmp_path / f"{base}_marks.csv", index=False)
    out, shots = run_session.run(tmp_path)
    assert shots["made"].tolist() == [int(m) for m in said]
    assert "6 of 6 marks belong to a shot" in out.read_text()
    table = answers.u1([tmp_path])
    assert row(table, "Shots found")[2:] == ["100.0 %", "61.0 to 100.0 %", "too few, 100 are planned"]
    assert row(table, "Missed shots that")[1:3] == ["4", "75.0 %"]
    assert row(table, "Release within 2")[2] == "not measured"


def test_the_release_and_the_height(tmp_path):
    base, _, _, _ = write_session(tmp_path, 4)
    _, shots = run_session.run(tmp_path)
    pd.DataFrame({"release_frame": shots["release_frame"] + [0, 1, -2, 3]}).to_csv(tmp_path / f"{base}_releases.csv", index=False)
    (tmp_path / f"{base}_court.json").write_text(json.dumps({"rim_x_px": 300, "rim_y_px": 200, "floor_y_px": 700}))
    # 500 pixels are 3.05 m. The ball is 10 pixels higher than the height that was measured.
    pd.DataFrame({"ball_x_px": [900, 900], "ball_y_px": [700 - 2 * 500 / 3.05 - 10] * 2, "height_m": [2.0, 2.0]}).to_csv(
        tmp_path / f"{base}_heights.csv", index=False)
    table = answers.u1([tmp_path])
    assert row(table, "Release within 2")[2] == "75.0 %"
    assert row(table, "Release within 1")[2] == "50.0 %"
    assert row(table, "Height of the held ball, middle")[2] == "6.1 cm"


def test_the_tap_test(tmp_path):
    base = "20270110_P01_S01"
    write_app_files(tmp_path, base)
    table = answers.tap(tmp_path, [30 * (i + 1) for i in range(10)])
    middle = row(table, "Middle difference, without")
    assert 8 < float(middle[2].split()[0]) < 17 and middle[-1] == ""
    assert "33.3 ms" in table.text()


def test_the_angle_the_sleeve_the_delay_and_the_vibration(tmp_path):
    elbow = pd.DataFrame({"t_ms": range(0, 3000, 10), "angle_deg": 93.0})
    holds = pd.DataFrame({"from_ms": [0, 1000], "to_ms": [900, 1900], "true_deg": [90, 97]})
    table = answers.u3(holds, elbow)
    assert row(table, "Middle error")[2] == "3.5 deg" and row(table, "Largest")[2] == "4.0 deg"

    write_app_files(tmp_path, "20270110_P01_S01")
    assert row(answers.u4([tmp_path]), "Lost packets")[2:] == ["1.00 %", "", ""]

    delays = pd.DataFrame({"release_frame": [0] * 30, "vibration_frame": [96] * 30})
    feedback = pd.DataFrame({"peak_t_ms": [0, 1000], "decided_t_ms": [170, 1190]})
    table = answers.u5(delays, 240, [feedback])
    assert row(table, "Delay of 9")[2:] == ["400 ms", "", ""]
    assert row(table, "Of this")[2] == "180 ms"

    blocks = pd.DataFrame({"player": ["P01"] * 4, "vibration": [0, 1, 0, 1], "shots": 20, "made": [10, 12, 10, 14]})
    assert row(answers.u6(blocks), "Change")[2] == "15.0"


def test_nothing_is_an_answer_without_data():
    assert all(r[2] == "not measured" for r in answers.u5(None).rows)


def test_a_complete_and_a_broken_session(tmp_path):
    base = "20270110_P01_S01"
    folder = tmp_path / base
    folder.mkdir()
    n = write_app_files(folder, base)
    assert all(ok is not False for ok, _ in check(folder, count=lambda _: n))
    bad = [text for ok, text in check(folder, count=lambda _: n - 3) if ok is False]
    assert bad == [f"{n - 3} frames in the video, {n} rows in frametimes.csv"]
    (folder / f"{base}_hand.csv").unlink()
    assert f"{base}_hand.csv is missing" in [text for ok, text in check(folder, count=lambda _: n) if ok is False]


def test_the_command_line(tmp_path, capsys):
    path = tmp_path / "blocks.csv"
    path.write_text("player,vibration,shots,made\nP01,0,20,10\nP01,1,20,10\n")
    answers.main(["u6", str(path)])
    assert "### U6" in capsys.readouterr().out


def test_the_range_of_a_share_and_of_a_middle_value():
    low, high = answers.share_range(90, 100)
    assert 82 < low < 83 and 94 < high < 95  # the known Wilson range for 90 of 100
    assert answers.share_range(0, 0) is None and answers.middle_range([1, 2]) is None
    low, high = answers.middle_range(range(101))
    assert 25 < low < 50 < high < 75
