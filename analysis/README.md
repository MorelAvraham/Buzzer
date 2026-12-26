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

## From a session to the result page

Copy the session folder from the phone. Mark the court once per session:

```bash
python ../vision/mark_court.py SESSION/<base>_video.mp4 --out SESSION/<base>_court.json
```

Then:

```bash
python run_session.py SESSION
```

This finds the body and the ball in the video, joins it with the sensors, and writes everything next to the recording. Open `<base>_report.html`. Always look at `<base>_check.mp4` too, it shows what the program saw.

If a shot is marked wrong, write `<base>_labels.csv` with the columns `shot` and `made` and run it again. The hand marks win. The video steps are not repeated, unless you add `--again`.

## Files

| File | What it does |
|---|---|
| `run_session.py` | The whole way from the session folder to the page |
| `shots_from_session.py` | One row per shot from the video and the hand sensor |
| `court.py` | Pixels to metres, from the rim alone or from four marked points |
| `ball_path.py` | Release angle, speed, highest point and place at the rim, from the path of the ball |
| `joint_angle.py` | Elbow and wrist angle from two sensors. Stage 2 |
| `release_from_sensor.py` | Finds shots and release times from the hand sensor alone and checks them against the video. For U2 |
| `consistency.py` | How repeatable the player is, and what differs between made and missed |
| `report.py` | The result page |
| `make_sample.py`, `sample/` | A small made up session, so that the scripts have something to run on |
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
| `made` | 1 if the ball went in. With hand marks, `made_video` keeps what the video said |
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

- Run `run_session.py` on our first own recording and write in the issue of U1 what is wrong.
- Train a small model for the release time and compare it with `release_from_sensor.py` on the same split.
