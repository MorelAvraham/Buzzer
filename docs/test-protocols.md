# Test protocols

How to run U1 to U6 so that the answer counts. There are no goals to reach. We fix what we count before the test and report what comes out. Nothing here has been done yet. Write results in the issue of the question and in [experiments.md](experiments.md), with the number of shots and players.

Rules for all tests:

- Write down what you will count before you start.
- Report the number, how many shots it is from, and the range that `answers.py` prints. Also when it is bad.
- Report every shot. If you leave one out, say which one and why.
- The program is not changed between the recording and the result. If you change it, test it on new shots.
- The hand marks are made by someone who has not seen what the program said.

## U1, the camera

Question: are release time, release height and made or missed right, and how often?

1. Record 100 free throws as in the [filming guide](filming-guide.md), by at least two players.
2. Heights: hold the ball still at 1.5 m, 2.0 m and 2.5 m on the shooting mark, 3 seconds each, measured with the tape. Do this at the start and at the end.
3. Release: for 20 shots, chosen before you look, go through the video frame by frame and write the first frame in which you see a gap between the hand and the ball.
4. Run `analysis/run_session.py`.
5. Write what you saw next to the recording, then print the table with `python answers.py u1 SESSION ...` in `analysis/`:
   - `<base>_marks.csv` comes from the buttons in the app. Compare it with the paper list first and correct it.
   - `<base>_releases.csv` has one column, `release_frame`, from step 3.
   - `<base>_heights.csv` has `ball_x_px`, `ball_y_px` and `height_m`, the centre of the held ball in the picture and its real height, from step 2.

| Count | Checked against | Report |
|---|---|---|
| Shots found, and shots found twice | The paper list | Share found, number found twice |
| Made or missed | The paper list | Share that is right |
| Height of the held ball | The tape measure | Middle and largest error in cm |
| Release frame | The frame that a person chose | Share within 1 and within 2 frames |

Count made and missed shots apart. A program that always says made looks good when the player is good.

## U2, the hand sensor

Question: does the sensor find the shots and the release without the video?

1. Tap test first. Tap the sensor on the ball ten times in front of the camera. The spike in the sensor file and the video frame of the touch have to be within one frame. This is a check of the tool and not a result. If it fails, fix the clocks before you record. Write down the video frame of every touch and run `python answers.py tap SESSION --frames ...`.
2. Record 300 shots with the sensor and the camera, by three players or more, 100 each.
3. For 30 shots also film in slow motion, 240 frames per second, with a second phone close to the hand. The slow motion is the truth for the release. The normal video knows it only to one frame.
4. Run `analysis/release_from_sensor.py` with `--players`. It tests on a player that it has not learned from. This is the simple method.
5. Then train a model and compare it with the simple method on the same split. Keep the simple method if the model is not clearly better.

| Count | Checked against | Report |
|---|---|---|
| Shots found | Shots counted in the video | Share found |
| Release time | Slow motion | Middle error in ms |
| False shots in 10 minutes of dribbling and passing | There are no shots in it | Number |

## U3, elbow and wrist angles

Question: how far is the elbow angle from the goniometer?

1. On a table first: fix the two sensors to the arms of a goniometer or of a folding ruler. Hold 0, 45, 90 and 135 degrees for 5 seconds each, three times. This shows the error of the method without skin.
2. On the arm: calibration, then hold the elbow at 60, 90, 120 and 180 degrees, measured with the goniometer, three times each.
3. 50 slow shots from the side. Compare with the elbow angle of `vision/pose_to_csv.py`. The video is only a check, because the arm is not always side-on.
4. Do steps 1 and 2 again after 15 minutes of shooting, without a new calibration. The difference is the drift.

Write one row for each hold in a CSV file: `true_deg`, `from_ms`, `to_ms`, and `after_shooting` with 1 for step 4 and 0 before. Then `python answers.py u3 HOLDS.csv --elbow SESSION/<base>_elbow.csv`.

Report the middle value of the absolute error and the largest error, in degrees.

## U4, the full sleeve

500 shots with the full sleeve, by one player over two or three days. After every 100 shots write: lost packets from `_meta.json`, sensors that stopped, cables or solder joints that broke, and whether a sensor moved on the arm (mark the edge of each holder on the skin with a pen).

Report the share of lost packets, the shot at which each joint broke, and how far each holder moved in mm.

`python answers.py u4 SESSION ...` counts the lost packets and the shots of all sessions.

Before the first shot with a battery, someone who knows lithium batteries checks the wiring.

## U5, delay to the vibration

Film the hand and the motor in slow motion, 240 frames per second. Use a small light next to the motor that is switched together with it, or the sound of the motor. Count the frames from the release to the vibration for 30 shots.

The vibration has to come on every shot for this test. The app only vibrates when a shot differs, so use the shots where it did, or change the limit in the app for the test. Write the two frame numbers of each shot, `release_frame` and `vibration_frame`, and run `python answers.py u5 DELAYS.csv --fps 240 --feedback SESSION/<base>_feedback.csv`.

Report the middle delay, and the delay that 9 of 10 shots stay under.

## U6, does it help

Three shooters. Each one shoots 6 blocks of 20 shots. In half of the blocks the vibration is on. The order is drawn by lot for each player and written down before the start. A break of 3 minutes between blocks.

Choose the vibration on the **Record** screen under **More details**. Record each block as its own session. Write one row for each block with `player`, `vibration`, `shots` and `made`, and run `python answers.py u6 BLOCKS.csv`.

The app needs 10 marked made shots before it compares, and it starts from zero in every session. So shoot until 10 are made and marked, and count the 20 shots of the block after that. Do the same in the blocks without vibration. This makes a block about twice as long, so plan the time.

Count the made shots and the spread of the elbow angle and the release angle in each block. With three players this can only show how the test works and what the size of the effect may be. It cannot prove that the vibration helps. Report the result as it is, also when there is no difference.

The final test with eight shooters uses the same plan. Before it, a blind test: each player feels 30 vibrations in a random order and says which point it was. Report the share that is right. A guess is right in 1 of 3.
