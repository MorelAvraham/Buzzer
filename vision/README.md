# vision

Video analysis in Python. In stage 1 it runs on a laptop after the session. In stage 2 the same steps move to the phone.

There are two parts:

1. **Body pose.** `pose_to_csv.py` runs MediaPipe Pose on a video and writes knees, back, elbows and wrists per frame.
2. **Ball and hoop.** `mark_court.py` marks the hoop and the floor, once per session. `ball_to_csv.py` finds every shot, the release and the result, and writes the per-frame CSV that `analysis/` reads.

Usually you do not run them one by one. `analysis/run_session.py` does it all.

## Setup

Python 3.10 or newer.

```bash
cd vision
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

Download the MediaPipe pose model (about 6 MB) into this folder. Git ignores `.task` files.

```bash
curl -L -o pose_landmarker_lite.task https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/latest/pose_landmarker_lite.task
```

On a Linux machine without a desktop you may get `libEGL.so.1: cannot open shared object file`. Install the missing libraries with `sudo apt-get install libegl1 libgles2`.

We ran the script with mediapipe 1.2.3, opencv-python 5.0.0.93 and Python 3.13. Older mediapipe versions may work but we have not tried them.

## Run the pose script

```bash
python pose_to_csv.py my_video.mp4 --out out/my_video_pose.csv
```

Use `--frametimes` with the frame times file of the app, so the times match the sensor CSV. The output goes to `out/`, which Git ignores. Do not commit videos. See [data/README.md](../data/README.md).

Output columns:

| Column | Meaning |
|---|---|
| `frame` | Frame number, from 0 |
| `t_ms` | Time of the frame in ms, video time plus `--t0-ms` |
| `pose_found` | 1 if a body was found, else 0 |
| `left_knee_deg`, `right_knee_deg` | Angle at the knee between hip and ankle, 180 is a straight leg |
| `back_deg` | Angle of the hip-to-shoulder line from vertical, 0 is upright |
| `min_visibility` | Lowest MediaPipe visibility score of the points used |
| `left_elbow_deg`, `right_elbow_deg` | Angle at the elbow between shoulder and wrist. A check for the sleeve |
| `left_wrist_x_px` to `right_wrist_y_px` | Place of the wrists, used for the release |
| `torso_px` | Length from the hips to the shoulders, a scale for the body |

The angles are 2D angles in the image, computed in pixels. With the camera to the side of the shooter they are close to the side view of the body, but they are not 3D angles.

What we checked so far: the script runs on a short video made from one still photo of a person in a lunge, and on a video with no person. The angles on the photo look right by eye. We have not compared them with a measured angle and we have not run the script on basketball video yet.

## Find the ball

```bash
python mark_court.py my_video.mp4 --out out/court.json
python pose_to_csv.py my_video.mp4 --out out/pose.csv
python ball_to_csv.py my_video.mp4 --court out/court.json --pose out/pose.csv --out out/frames.csv --draw out/check.mp4
```

There is no trained model for the ball. The camera stands still, so the script looks for moving spots with the size and colour of a ball, and keeps those that follow a parabola with the right gravity. Hands and shoes do not do that. The method is explained at the top of `ball_finder.py`.

- **Release.** The first frame in which the ball is more than about 35 cm from both wrists. Without `--pose` it is taken from the speed of the ball, which is much less exact.
- **Made or missed.** The ball falls out of the bottom of the net after it came down to the rim. A ball that falls in front of the rim or behind it can look the same from the side. Check the marks by hand.
- **Hoop.** The script looks for the rim again three times a second. It says so if the tripod was moved.

What we checked:

| On what | Result |
|---|---|
| One public clip of 113 s, 960 x 540, 30 fps, one player, camera behind and to the side (from the GitHub project AI-Basketball-Shot-Detection-Tracker, not kept here) | 29 of 29 shots found, none twice. In 20 of the 21 shots where we marked the release by eye, the script was within one frame. The largest error was 2 frames |
| The same clip, made or missed | All 29 look made to us and to the script. There is no miss in the clip, so it says nothing about misses |
| A drawn video with five shots, made, short and long, at 30 and 60 fps | All found, all results right |

The limits in the script were chosen while looking at this same clip, so a new video can be worse. Heights in metres were not checked on real video.

If this is not good enough on our own video, the next step is a small trained detector that gives the candidates. The rest of the script stays the same.

## Tests

```bash
pip install pytest pandas
python -m pytest
```

The video in the tests is drawn by `tests/drawn_video.py`.

## Good first tasks

- Film 20 shots of a teammate (with consent), run the three commands and write in the issue of U1 which shots are wrong.
- Try it with an orange ball in front of a wooden wall, where the colours are close.
