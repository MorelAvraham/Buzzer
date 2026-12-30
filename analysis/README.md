# analysis

Turns one recorded session into numbers for every shot and one result page. Python, on a laptop, after the session.

Status: every script has tests and runs on made up data. **None of them has run on our own recordings yet.** The part that reads the video is in [vision/](../vision/README.md).

## Setup

Python 3.10 or newer.

```bash
cd analysis
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt -r ../vision/requirements.txt
```

On Windows, activate with `.venv\Scripts\activate`. For the body points also download the pose model, see [vision/README.md](../vision/README.md).

## One command: the laptop demo report

```bash
python -m buzzer.report SESSION --out out/SESSION_report --open
```

This reads the session folder from the app (`<base>_hand.csv`, `_meta.json`, marks, optional video, and in stage 2 `_forearm.csv` and `_upper.csv`). Short names such as `hand.csv` also work. A last CSV row that was cut off in a crash is dropped. Missing files give a clear error.

The command writes a folder with `report.html` (summary, per-shot table, IMU plot with shot markers, clock sync) and `summary.json`. Vision runs only when a video and a marked court are both there; otherwise it is skipped. `--no-video` skips vision even then.

Without a video the shots come from the hand sensor. Then the time of a shot is the fastest turn of the hand. The report does not show a release time, because how far the release is from this turn has not been measured yet.

`run_session.py` below makes the page for the results. Use `buzzer.report` when there is no video, when the recording stopped in a crash, or to see the raw signals and the clocks.

The folder `sample/demo_session` is **sample data**, made up so the command has something to run on. It is not a recording.

```bash
python -m buzzer.report sample/demo_session --out out/demo_report
```

## From a session to the result page

Copy the session folder from the phone. Check that it is complete, best while you are still on the court:

```bash
python check_session.py SESSION
```

Mark the court once per session:

```bash
python ../vision/mark_court.py SESSION/<base>_video.mp4 --out SESSION/<base>_court.json
```

Then:

```bash
python run_session.py SESSION
```

This finds the body and the ball in the video, joins it with the sensors, and writes everything next to the recording. Open `<base>_report.html`. Always look at `<base>_check.mp4` too, it shows what the program saw.

Shots that were marked in the app count more than the video. If a shot is still wrong, write `<base>_labels.csv` with the columns `shot` and `made` and run it again. The hand marks win. The video steps are not repeated, unless you add `--again`.

## Files

| File | What it does |
|---|---|
| `python -m buzzer.report` | One command from a session folder to the laptop demo report |
| `run_session.py` | The whole way from the session folder to the page |
| `shots_from_session.py` | One row per shot from the video and the hand sensor |
| `court.py` | Pixels to metres, from the rim alone or from four marked points |
| `ball_path.py` | Release angle, speed, highest point and place at the rim, from the path of the ball |
| `joint_angle.py` | Elbow and wrist angle from two sensors. Stage 2 |
| `release_from_sensor.py` | Finds shots and release times from the hand sensor alone and checks them against the video. For U2 |
| `check_session.py` | Is a recording complete, and do its files fit together |
| `marks.py` | Joins the marks from the app with the shots from the video |
| `answers.py` | The tables that answer U1, U3 to U6 and the tap test |
| `consistency.py` | How repeatable the player is, and what differs between made and missed |
| `report.py` | The result page |
| `make_sample.py`, `sample/` | Small made up files, so that the scripts have something to run on |
| `sample/demo_session/` | A made up session folder for `python -m buzzer.report`. Sample data, not a recording |
| `tests/` | `python -m pytest` |

Quick try with the sample:

```bash
python shots_from_session.py --sensor sample/synthetic_hand.csv --frames sample/synthetic_frames.csv --out out/synthetic_shots.csv
```

## Columns of the shots file

| Column | Meaning |
|---|---|
| `shot` | Shot number in the session |
| `release_frame`, `release_t_ms` | First frame in which the ball is out of the hand, and its time on the phone clock |
| `made` | 1 if the ball went in. With marks, `made_video` keeps what the video said |
| `scale` | `rim` or `plane`, how pixels were turned into metres |
| `release_height_m`, `release_speed_ms`, `release_angle_deg` | The ball at the release |
| `release_distance_m` | Distance along the floor to the point under the rim |
| `apex_height_m` | Highest point |
| `entry_angle_deg` | How steeply the ball comes down at the height of the rim |
| `past_rim_centre_m` | Where it comes down. Below zero is short, above zero is long |
| `path_error_m`, `path_frames` | How well the path fits, and through how many frames |
| `gravity_check` | 1 when the ball falls as fast as it should. Far from 1 means that the scale is wrong |
| `knee_release_deg`, `knee_dip_deg`, `back_release_deg` | From the body points |
| `sensor_samples`, `gyro_peak_dps`, `gyro_peak_t_ms`, `gyro_peak_minus_release_ms` | The peak turning speed of the hand around the release |
| `elbow_...`, `wrist_...` | Stage 2: angle at the release, smallest angle before it, highest speed and its time |

## What the numbers can and cannot say

- The player is compared only with himself. There is no ideal shot in the program.
- Made and missed are compared from 10 shots each. The page gives a range for every difference and says when there is none.
- A difference shows what goes together with a miss. It does not show the cause.
- With the rim alone as the scale, the height of the player is wrong if he is closer to the camera than the hoop. In a made up example with a turned camera the error was more than 10 cm. Mark four points.
- The elbow angle was within 2 degrees at the release on a simulated arm. The simulation has no skin that moves and no sleeve that slips. U3 has to show the real error.

## Good first tasks

- Run `run_session.py` on our first own recording, then `answers.py u1`, and paste the table in the issue of U1.
- Train a small model for the release time and compare it with `release_from_sensor.py` on the same split.
