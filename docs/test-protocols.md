# Test protocols

How to run U1 to U6 so that the answer counts. The limits are the ones of the Milestone 1 report. Nothing here has been done yet. Write results in the issue of the question and in [experiments.md](experiments.md), with the number of shots and players.

Rules for all tests:

- Write down what you will count before you start.
- Report every shot. If you leave one out, say which one and why.
- The program is not changed between the recording and the result. If you change it, test it on new shots.
- The hand marks are made by someone who has not seen what the program said.

## U1, the camera

Question: are release time, release height and made or missed right in 90 % of the shots?

1. Record 100 free throws as in the [filming guide](filming-guide.md), by at least two players.
2. Heights: hold the ball still at 1.5 m, 2.0 m and 2.5 m on the shooting mark, 3 seconds each, measured with the tape. Do this at the start and at the end.
3. Release: for 20 shots, chosen before you look, go through the video frame by frame and write the first frame in which you see a gap between the hand and the ball.
4. Run `analysis/run_session.py`.
5. Write what you saw next to the recording, then print the table with `python answers.py u1 SESSION ...` in `analysis/`:
   - `<base>_marks.csv` comes from the buttons in the app. Compare it with the paper list first and correct it.
   - `<base>_releases.csv` has one column, `release_frame`, from step 3.
   - `<base>_heights.csv` has `ball_x_px`, `ball_y_px` and `height_m`, the centre of the held ball in the picture and its real height, from step 2.

| Count | Minimum | Target |
|---|---|---|
| Shots found, and no shot found twice | 90 % | 97 % |
| Made or missed right, against the paper list | 90 % | 97 % |
| Height of the held ball | within 10 cm | within 5 cm |
| Release frame | within 2 frames | within 1 frame |

Count made and missed shots apart. A program that always says made looks good when the player is good.

## U2, the hand sensor

Question: does the sensor find the shots and the release without the video?

1. Tap test first. Tap the sensor on the ball ten times in front of the camera. The spike in the sensor file and the video frame of the touch have to be within one frame. Write down the video frame of every touch and run `python answers.py tap SESSION --frames ...`.
2. Record 300 shots with the sensor and the camera, by three players or more, 100 each.
3. For 30 shots also film in slow motion, 240 frames per second, with a second phone close to the hand. The slow motion is the truth for the release. The normal video knows it only to one frame.
4. Run `analysis/release_from_sensor.py` with `--players`. It tests on a player that it has not learned from. This is the simple method.
5. Then train a model and compare it with the simple method on the same split. Keep the simple method if the model is not clearly better.

| Count | Minimum | Target |
|---|---|---|
| Shots found | 90 % | 97 % |
| Release time against slow motion, middle value | 50 ms | 20 ms |
| False shots in 10 minutes of dribbling and passing | 2 | 0 |

## U3, elbow and wrist angles

Question: is the elbow angle within 10 degrees?

1. On a table first: fix the two sensors to the arms of a goniometer or of a folding ruler. Hold 0, 45, 90 and 135 degrees for 5 seconds each, three times. This shows the error of the method without skin.
2. On the arm: calibration, then hold the elbow at 60, 90, 120 and 180 degrees, measured with the goniometer, three times each.
3. 50 slow shots from the side. Compare with the elbow angle of `vision/pose_to_csv.py`. The video is only a check, because the arm is not always side-on.
4. Do steps 1 and 2 again after 15 minutes of shooting, without a new calibration. The difference is the drift.

Write one row for each hold in a CSV file: `true_deg`, `from_ms`, `to_ms`, and `after_shooting` with 1 for step 4 and 0 before. Then `python answers.py u3 HOLDS.csv --elbow SESSION/<base>_elbow.csv`.

Minimum 10 degrees, target 5 degrees, as the middle value of the absolute error. Also write the largest error.

## U4, the full sleeve

500 shots with the full sleeve, by one player over two or three days. After every 100 shots write: lost packets from `_meta.json`, sensors that stopped, cables or solder joints that broke, and whether a sensor moved on the arm (mark the edge of each holder on the skin with a pen).

Pass: at most 1 % lost packets, no broken joint in the last 200 shots, and no holder that moved more than 5 mm.

`python answers.py u4 SESSION ...` counts the lost packets and the shots of all sessions.

Before the first shot with a battery, someone who knows lithium batteries checks the wiring.

## U5, delay to the vibration

Film the hand and the motor in slow motion, 240 frames per second. Use a small light next to the motor that is switched together with it, or the sound of the motor. Count the frames from the release to the vibration for 30 shots.

The vibration has to come on every shot for this test. The app only vibrates when a shot differs, so use the shots where it did, or change the limit in the app for the test. Write the two frame numbers of each shot, `release_frame` and `vibration_frame`, and run `python answers.py u5 DELAYS.csv --fps 240 --feedback SESSION/<base>_feedback.csv`.

Minimum 1 s, target 0.5 s, for 90 % of the shots.

## U6, does it help

Three shooters. Each one shoots 6 blocks of 20 shots. In half of the blocks the vibration is on. The order is drawn by lot for each player and written down before the start. A break of 3 minutes between blocks.

Choose the vibration on the **Record** screen under **More details**. Record each block as its own session. Write one row for each block with `player`, `vibration`, `shots` and `made`, and run `python answers.py u6 BLOCKS.csv`.

The app needs 5 marked made shots before it compares, and it starts from zero in every session. So shoot until 5 are made and marked, and count the 20 shots of the block after that. Do the same in the blocks without vibration.

Count the made shots and the spread of the elbow angle and the release angle in each block. With three players this can only show how the test works and what the size of the effect may be. It cannot prove that the vibration helps. Report the result as it is, also when there is no difference.

The final test with eight shooters uses the same plan. Before it, a blind test: each player feels 30 vibrations in a random order and says which point it was. Minimum 85 % right, target 95 %.
