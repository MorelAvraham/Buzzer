# app

The Android phone app, in Kotlin. It connects to the sleeve over BLE, records the video and the sleeve data on one clock, lets a person mark the made and missed shots, and compares every shot with the player's own made shots.

Status: version 0.5. The logic is tested on a computer. **An earlier version ran on one phone on 26 December 2026. This version has not run on a phone, and no version has recorded a real sleeve.** Issues #17 to #23 say what is left to check on a device.

## Stage 1 needs only three things

1. **Connect** to the sleeve over BLE (one sensor on the hand).
2. **Record** the video and the sensor data on one clock.
3. **Export** the files for the laptop analysis, named as in [data/README.md](../data/README.md).

The app also has the first part of stage 2: it finds shots in the sensor data while recording and compares them, see [Comparison during a session](#comparison-during-a-session). Finding the ball in the video on the phone is not written, because U1 has to show first that the laptop version works on our own video. The app can show the results that the laptop analysis wrote, and plays the video of each shot.

## Screens

The bar at the bottom has five places. During a recording it is hidden, so a wrong tap cannot end the session.

| Place | Screen | What it does | Issue |
|---|---|---|---|
| Home | Home | What is ready (sleeve, camera, space), a button to record, the last session | |
| Sleeve | Sleeve | One clear state at a time: needs permission, permission blocked (opens the app settings), Bluetooth is off, location is off (Android 10 and 11), looking, no sleeve found, connecting, connecting again, connected, live. Live graph of the hand, lost packets, samples that arrive, ping round trip | #18, #19 |
| Record | Record | Set up with a framing guide, record with a clock, a live graph and counters, buttons for made and missed, then what was saved. Works upright and on its side. Starts with the player code and the choices of the last session | #22 |
| Sessions | Sessions | Every recording, what is missing, its size | #22 |
| Sessions | Session | The hand sensor over the whole session with the wrist snaps marked, the files, share and delete. With results from the laptop also the shots | #22 |
| Sessions | Shot | The path of the ball, the video of the shot at full speed and at a quarter of it, the wrist at the release, and the difference from the player's other made shots | |
| Tools | Tools | The colours of the app (Auto, Dark, Light) and the three checks below | |
| Tools | Video test | Video only, at 30, 60 or 120 fps, how many frames got a time, and the real frame rate of the file | #20 |
| Tools | Camera info | Timestamp source and frame rates of each camera, copied as a table | #17 |
| Tools | Fake sleeve | Makes a second phone act as the sleeve over Bluetooth, with made-up hand data, so the app can be tested before the sleeve exists | #18, #22, #23 |

**The sample session is made up.** Home and Sessions open a sample with three shots, copied from `analysis/sample` with the output of `analysis/shots_from_session.py`. It shows what the analysis looks like. Every sample screen, and the fake sleeve, shows a **Sample data** badge. A real recording never shows that badge.

**Results from the laptop.** Share a session, run the laptop analysis, then press **Add results from the laptop** on the session screen and pick `shots.csv`, and after that `frames.csv`. The app checks the columns and saves the files next to the recording.

**The video of a shot.** With results from the laptop, the shot screen plays the recording from 1.5 s before the release until 2.5 s after it, once, and again on **Play again** or **Slow motion**. The place in the file is the release time minus the time of the first frame in `frametimes.csv`. The two lengths are guesses. This has not run on a phone, and the tests cannot play a video: they check the times and that the panel is there (`analysis/ShotClipTest.kt`).

**What the sleeve says about itself.** Once a second the board reports its firmware version, which sensors answer and what it lost before Bluetooth ([format](../firmware/README.md#status-report)). The Sleeve screen shows this under **Connection details**, and a red notice names a sensor that does not answer. The version goes to `firmware_version` in `meta.json`. With firmware older than 0.3 these rows are not there.

**Wrist snaps.** The app marks every turn of the hand faster than 300 °/s, at least one second apart (`analysis/SnapDetector.kt`). The numbers are guesses. They have only been tried on made-up data, and the app does not know if a snap was a shot.

**The comparison** uses only the player's own made shots in the same session, without the shot itself. With fewer than 5 other made shots the screen says that this is not enough. The 5 is also a guess.

## Comparison during a session

1. After every shot, a person beside the phone presses **Made** or **Missed**. **Undo** takes back the last mark. The marks are saved in `marks.csv` and the laptop analysis uses them. This also works without a sleeve.
2. With a sleeve, the app finds every fast turn of the hand and takes the highest turning speed of each sensor point around it.
3. After 5 made shots, each new shot is compared with them. If a point is more than 2 standard deviations from its usual speed, the app names the point that is furthest away.
4. Under **Record**, **More details**, choose **Vibrate when a shot differs**. Then the sleeve also vibrates at that point. This is off when the screen opens, because nobody has tried it on a player yet. That is U6.

Every shot that was found is written to `feedback.csv`, also when the vibration is off, with the time of the peak and the time of the decision. In the tests the decision comes 120 to 180 ms after the peak. That is without the way over Bluetooth and without the motor, so it does not answer U5.

The limits in `analysis/LiveFeedback.kt` are guesses. The comparison uses speeds and not joint angles, because the angles need a calibration and are computed on the laptop.

## Design

| Part | Choice |
|---|---|
| Colours | A painted court: blue-green floor, white lines. Orange is only for the main button, the ball and the movement of the hand. Green, yellow and red always come with words |
| Dark and light | Follows the phone, or fixed to Dark or Light under **Tools**, **Colours**. The light one is for outdoor courts in the sun. `ui/CourtColorsTest.kt` checks that all text has a contrast of at least 4.5 to 1 on its background in both, and 7 to 1 for the main text |
| Type | Barlow, and Barlow Condensed for titles and numbers that are read from a few metres away |
| Movement | A short fade between screens and rings while looking for the sleeve. Off if animations are off on the phone |

Colours are in `ui/theme/Theme.kt`, type in `ui/theme/Type.kt`, the building blocks in `ui/Components.kt` and the graphs in `ui/Charts.kt`. New screens should use these and not define their own. The licenses of the fonts and icons are in [licenses/](licenses/).

## Code

| Package | What it does | Stage |
|---|---|---|
| `ble` | Packet decoder, lost packet count, BLE scan and connect, commands, time pings, the status report of the board | 1 (read), 2 (vibration) |
| `sync` | Board clock unwrap and the board time to phone time mapping | 1 |
| `camera` | CameraX video with a time for every frame, camera info | 1 |
| `analysis` | Reads `hand.csv`, `shots.csv` and `frames.csv`, finds wrist snaps, averages the made shots, turns pixels into the ball path in metres, finds a shot in the video file. `LiveFeedback.kt` compares the shots during a session | 1, 2 |
| `record` | Session names, `hand.csv`, with the full sleeve also `forearm.csv` and `upper.csv`, `meta.json`, and the session that ties video and sensor together | 1 |
| `ui` | The screens, the design and the graphs | 1 |
| `shots` | Finding the ball on the phone | 2, not started |

## One session on the phone

1. Connect the sleeve on the **Sleeve** screen.
2. Open **Record**, type the player code (P01, never a name), check the frame. If the sleeve is connected, wait for the clock check, then tap the hand sensor on the ball three times. **Start recording** stays off until that check passes. If it fails or takes longer than 12 seconds, **Start without the check** is there. `meta.json` then says `"clock_check": "skipped"`.
3. After the recording starts, tap the hand sensor against the ball in front of the camera once more (#23), then shoot.
4. Press **Stop and save**. The app writes one folder, named as in [data/README.md](../data/README.md):

```
20261201_P01_S01/
  20261201_P01_S01_video.mp4
  20261201_P01_S01_frametimes.csv
  20261201_P01_S01_hand.csv
  20261201_P01_S01_forearm.csv    only with the full sleeve
  20261201_P01_S01_upper.csv      only with the full sleeve
  20261201_P01_S01_marks.csv      only if shots were marked
  20261201_P01_S01_feedback.csv   only if the sleeve found shots
  20261201_P01_S01_meta.json
```

5. Press **Share** to send them, for example to the shared Drive folder. Or copy all sessions with a cable:

```bash
adb pull /sdcard/Android/data/il.ac.huji.buzzer/files/sessions/
```

Older sessions can be shared or deleted later on **Sessions**. The screen stays on during a recording, because Android stops the camera when it turns off. Before a recording the app warns if the phone has room for less than about 10 minutes of video (an estimate from typical Full HD bit rates).

If the sleeve is not connected, only the video is recorded and the summary says so. If no time ping reply arrived, `hand.csv` is not written, because the sensor times cannot be put on the phone clock.

## When something goes wrong

| What happens | What the app does |
|---|---|
| The phone is turned during a recording | The recording goes on. The camera is not set up again and its picture stays in the window, only the layout changes. The direction of the video is fixed when the recording starts (`camera/VideoRotation.kt`), also when auto-rotate is off |
| The app leaves the screen during a recording (Home button, a call, the screen is locked) | Android takes the camera away, so the app stops and saves what it has. The summary says why |
| **Record again** after a saved session | The camera is given back when the summary shows and started fresh for the next recording |
| The camera does not start | A notice with the reason and **Try again**. Start is off until the camera is ready |
| The sleeve disconnects | The app connects again by itself: 3 more tries, after 1, 2 and 4 seconds, each with a 12 second limit. GATT 133 waits a little longer. If live data was on, it starts again. Then it gives up and says so |
| The sleeve disconnects during a recording | The video goes on and the app keeps connecting again, without the usual limit of tries, so the session on the phone is kept. The summary and `meta.json` (`sleeve_disconnects`) say how often it happened, so the analysis knows about the hole in `hand.csv` |
| No data for 2 seconds while connected | The screen says that no data is arriving, also when the first packet never came |
| Bluetooth is turned off | The Sleeve screen says so and offers to turn it on. When it is back on, the app connects to the same sleeve again |
| A permission was refused twice | Android no longer asks, so the button opens the app settings. The app guesses this from an answer that comes in under 0.4 seconds, see `ui/Common.kt` |
| Android builds the screen again (the font size or the language of the phone changes) | The place in the app, the form and a saved summary stay |
| Android closes the app in the background while it is not recording | The place in the app and the form come back. A summary that was on the screen does not, the session itself is under **Sessions** |
| The app is killed in the middle of a recording | The sensor files are written while the session runs and flushed about every second, so `hand.csv` keeps the samples up to that moment. Phone times in that partial file use the clock fit so far. A normal stop puts in the times of the whole session. If that fails, the partial file stays and the summary says so. The MP4 file of that session can still be broken |

## Install the APK from GitHub Actions

The team can install the same debug build on two phones without Android Studio.

1. Open [Actions](https://github.com/MorelAvraham/Buzzer/actions/workflows/app.yml) and pick a successful **app** run on `main`, or on the pull request you want to try. To build a fresh APK, press **Run workflow**.
2. On the run page, under **Artifacts**, download **buzzer-debug-apk**. Unzip it. The file is `buzzer-debug.apk`.
3. Copy the APK to each phone, for example with a cable, Drive, or the Files app. On the phone, allow installs from that source if Android asks, then open the APK and install **Buzzer**.
4. If Android refuses the install because Buzzer is already on the phone from an earlier debug build, the old app has to go first. Each GitHub run signs the debug APK with its own key. **Uninstalling deletes all recordings on the phone.** Open **Sessions**, share every session you want to keep, and check that the files arrived. Then uninstall.
5. After the install, upload the same APK to the shared Drive folder **3 - App**, so the other phones can use that file.

With a cable and `adb`:

```bash
adb install buzzer-debug.apk
```

If that fails because an older debug build is already installed, first save the recordings as in step 4. `adb uninstall il.ac.huji.buzzer` deletes them. Then install again.

The phones need Android 10 or newer, a camera, and Bluetooth Low Energy. On first use the app asks for the camera, and for Bluetooth (Nearby devices on Android 12 and newer). On Android 10 and 11 it also asks for location, because a Bluetooth search needs it there.

## Test with two phones, before the sleeve exists

1. Install the same APK on two phones, as above. Turn Bluetooth on, on both.
2. Phone B: open **Tools**, **Fake sleeve**, allow Bluetooth, and press **Start the fake sleeve**.
3. Phone A: open **Sleeve**, allow Bluetooth, press **Find the sleeve**, connect to phone B and press **Show live data**. The graph should show a snap every 4 seconds, and the samples per second, the lost packets and the ping round trip should update.
4. Phone A: open **Record**, allow the camera, choose **Vibrate when a shot differs** under **More details**, and record two minutes. Press **Made** after every snap. Some snaps are faster, see below. Once there are enough marks the app should name a fast one, and phone B should show the vibrate command.
5. Open the session and check the files. Copy it to a laptop and run `python check_session.py` on the folder, see [analysis/README.md](../analysis/README.md).

The fake data is made up: a still hand with a wrist snap every 4 seconds, and every sixth one faster. The fake board clock wraps about 95 s after phone B starts and runs 50 ppm fast, so a recording longer than that also tests the clock handling. When the link cannot keep up, phone B drops packets and the `seq` counter jumps, as the real board would. The packet code of the fake sleeve (`ble/SensorPacketEncoder.kt`, `fake/FakeSleeve.kt`) can serve as a reference for the firmware.

## Real board: clock check and tap test

Use this when a flashed ESP32-S3 sleeve is on the table. The numbers below are targets or estimates, not measured results.

1. Flash the firmware, power the board, and wait for the slow blink.
2. On the phone, open **Sleeve**, allow Nearby devices, press **Find the sleeve**, and connect to **Buzzer sleeve**. The scan accepts the Buzzer service UUID or that name.
3. Open **Record**. The clock check needs about 5 seconds of pings. If it fails, read the reason (too few pings, long round trip, residual, drift), move the phone closer, and press **Check the clocks again**. The limits are estimates, so if it still fails, press **Start without the check** and do the tap in step 5 with care.
4. When the clock check passes, tap the hand sensor on the ball three times. The screen counts the taps from the accelerometer.
5. Press **Start recording**, tap once more in front of the camera, then stop and save.
6. Copy the session to a laptop and run `python answers.py tap SESSION --frames ...` as in the test protocols, to compare the tap in the video with the spike in `hand.csv`.

If the link drops during the recording, leave the board on: the app keeps connecting again and the video continues.

## Frame rate

The plan is to film at 120 fps: at 30 fps a frame is 33 ms, and the target for the release time is 20 ms. Up to 60 fps the app uses the normal video mode. At 120 fps it uses the CameraX high speed mode, which not every phone has, with slow motion turned off, so the file keeps real time. The app measures the real frame rate of each file from the frame times, because a phone can deliver fewer frames than asked, for example in low light. It is shown after each recording and saved in `meta.json` as `measured_fps`, with `frame_gaps` for dropped or late frames.

## One clock

Everything is written on the phone clock, `SystemClock.elapsedRealtimeNanos()`, in milliseconds in the CSV files.

- **Video frames.** A Camera2 capture callback reports the sensor time stamp of every frame. After the recording, the frame times in the MP4 file are matched to those reports, so `frametimes.csv` has one row per video frame even if the encoder drops frames. If the camera timestamp source is `REALTIME`, the time stamps are already on the phone clock. If it is `UNKNOWN`, the offset is estimated and can be late by a few ms. Code: `camera/FrameTimes.kt`.
- **Sensor samples.** The sleeve sends its board time with each packet. The phone sends a time ping every second. At the end of the session the app fits a straight line from board time to phone time through the best ping of each 5 s window. Code: `sync/ClockSync.kt`.
- **Check.** Before a recording with the sleeve, the app waits for at least 5 time pings (an estimate), fits board time to phone time, and refuses the start if the residual, the round trip or the clock drift is outside the limits in `sync/ClockFitCheck.kt` (also estimates). The person can start without the check when it fails or takes too long. Then it asks for three taps of the hand sensor on the ball and counts the spikes in the accelerometer. After the recording starts, tap again in front of the camera. The tap is visible in the video and in the sensor data, so it shows if the two clocks match (#23).

## Project settings

Proposed in #16. Change them in `mobile/build.gradle.kts` and here if the team decides otherwise.

| Setting | Value | Why |
|---|---|---|
| Package name | `il.ac.huji.buzzer` | University domain, reversed |
| Minimum Android version | Android 10 (API 29) | To be checked against the three team phones in #17 |
| Compile and target SDK | API 37 | Latest stable SDK in November 2026 |
| Gradle module | `:mobile` | One module for now. The planned modules are packages inside it |

Tool versions: Gradle 9.9.1 (wrapper), Android Gradle Plugin 9.5.1, Kotlin 2.4.21, Compose BOM 2026.09.00, JDK 21 or newer (the Robolectric tests need Java 21, Android Studio comes with it). All library versions are in `gradle/libs.versions.toml`.

## Files

```
app/
  settings.gradle.kts         project name and modules
  build.gradle.kts            plugin versions for all modules
  gradle/libs.versions.toml   all library and plugin versions
  gradlew, gradlew.bat        Gradle wrapper, use these instead of a local Gradle
  licenses/                   licenses of the fonts and icons
  mobile/
    build.gradle.kts          Android settings for the app
    src/main/                 app code, manifest, resources and the sample session
    src/test/                 tests that run on the laptop with Robolectric
```

## Setup

1. Install Android Studio, the latest stable version, from https://developer.android.com/studio. It comes with a JDK.
2. Open the `app/` folder (not the repository root) in Android Studio. It downloads the SDK and Gradle the first time.
3. On the phone, turn on Developer options and USB debugging.
4. Check that the phone is connected:

```bash
adb devices
```

Build, test and install from the `app/` folder:

```bash
./gradlew assembleDebug
```

```bash
./gradlew testDebugUnitTest
```

```bash
./gradlew lintDebug
```

```bash
./gradlew installDebug
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Continuous integration

`.github/workflows/app.yml` runs the unit tests, lint and the debug build on GitHub for every pull request that changes `app/`, on `main`, and when someone starts the workflow by hand. Each successful run uploads the installable debug APK as the artifact `buzzer-debug-apk`. How to download and install it is in [Install the APK from GitHub Actions](#install-the-apk-from-github-actions).

## What was checked

On a Linux machine without a phone or an emulator, with JDK 21 and Android SDK platform 37:

- `./gradlew testDebugUnitTest lintDebug assembleDebug` passes: 257 tests, 0 failures, lint with 0 errors.
- The tests cover the packet decoder (with a packet written byte by byte), lost packets, the clock mapping (with a simulated clock that runs 100 ppm fast), the CSV files, the matching of video frames to camera reports (with dropped frames, a changing exposure and 10 minutes at 120 frames per second), a phone in Hebrew, session names, `meta.json`, the live graph (with lost packets and a clock that starts again), wrist snaps, the average of the made shots, the ball path, importing results, marking shots and taking a mark back, the status report of the board (with the same bytes as the firmware test), where a shot is in the video, the comparison during a session with one and more sensors, that each screen opens, and that the sample is marked as made up.
- The recording screen is tested with a stand-in for the camera (`NoCamera.kt`): turning the phone during a recording, a new recording after a saved one, a camera that fails, leaving the app during a recording, and Android building the screen again.
- The sleeve link is tested with Robolectric's stand-in for Bluetooth (`ble/SleeveLinkTest.kt`): connecting again after a drop, giving up, a try that takes too long, Bluetooth turned off and on, a search that finds nothing.
- The screens were drawn on the computer, dark, light and on their side, with simulated Bluetooth packets and without a camera, and looked at.

First run on a phone, 26 December 2026, with the app of 25 December, on a Samsung Galaxy SM-F966U1 with Android 17 in Hebrew:

- **Camera check** showed a camera clock of type `REALTIME`. The back cameras 0 and 2 and the front cameras 1 and 3 offer 120 frames per second.
- **Video test** at 30 frames per second measured 30.0, with 676 frames and none dropped. Only 287 of the 676 frames got a time from the camera.
- The screens were mirrored, because the phone is in Hebrew.

Both problems are fixed since then. The frame times now start from the moment the recording stopped: the last frame of the file is the last one the camera took before that. When this does not settle it, `first_frame_sure` in `meta.json` is false and the app says so. The app now runs from left to right on every phone, like its English text. The tests repeat both problems (`camera/FrameTimesTest.kt`, `HebrewPhoneTest.kt`). **The fixes have not run on a phone yet.** Run the video test again and expect a time for every frame.

Not checked: recording a session on a phone, 60 and 120 frames per second, turning the phone, Bluetooth between two phones and a real sleeve. The stand-ins show that the app's own logic is right. They do not show how CameraX and Android Bluetooth behave on a device. Check on a phone first:

- Turn the phone during a recording, with auto-rotate on and off, and check that the picture stays and the video file has the right direction.
- Record, save, press **Record again** and check that the camera picture comes back.
- Press Home during a recording and check that the session is saved and the video plays.
- With the fake sleeve on a second phone: walk away until the link drops, come back, and check that the live data starts again. Turn Bluetooth off and on.
- Mark shots during a recording and check `marks.csv` against a paper list.
- Add results from the laptop, open a shot and check that the video shows that shot, at both speeds.
- With the fake sleeve on a second phone: check that **Connection details** shows firmware 0.0.0 and 1 of 1 sensors.
- Refuse the camera permission twice and check that the button opens the app settings.
- Read the light colours on a court in the sun.

## Code from the earlier project

The earlier project, CoachPocket, had an Android app with a BLE client, a recorder and a clock sync class. It was built for a different sensor pod and has been removed from this folder. It is still in the Git history at commit `3f8c6a3`, for example:

```bash
git show 3f8c6a3:app/core/src/main/kotlin/com/coachpocket/core/sync/ClockSync.kt
```

Other files there: `app/mobile/src/main/java/com/coachpocket/app/ble/PodBleClient.kt` and `app/mobile/src/main/java/com/coachpocket/app/record/SessionRecorder.kt`. They may help as a reference. They have not been checked for Buzzer.

## Good first tasks

- Install the app on your phone, open **Tools**, **Camera info** and paste the table in #17.
- Set up a fake sleeve in the nRF Connect app on a second phone and follow the steps in #18. Write what happened in the issue.
- Record 10 seconds on **Video test** at 30 and at 60 fps and check that `frametimes.csv` has one row per video frame (#20).
- Run the two phone test above with the fake sleeve and write in #18 what the Sleeve screen shows after 5 minutes.
