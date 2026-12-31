<img src="docs/assets/buzzer_logo.png" alt="Buzzer" width="300">

# Buzzer

[![app](https://github.com/MorelAvraham/Buzzer/actions/workflows/app.yml/badge.svg?branch=main)](https://github.com/MorelAvraham/Buzzer/actions/workflows/app.yml)
[![firmware](https://github.com/MorelAvraham/Buzzer/actions/workflows/firmware.yml/badge.svg?branch=main)](https://github.com/MorelAvraham/Buzzer/actions/workflows/firmware.yml)
[![python tests](https://github.com/MorelAvraham/Buzzer/actions/workflows/python.yml/badge.svg?branch=main)](https://github.com/MorelAvraham/Buzzer/actions/workflows/python.yml)

Buzzer helps basketball players who train alone. The player wears a sensor sleeve on the shooting arm and puts a phone on a tripod to the side. The sleeve measures the arm, the camera measures the ball and the body, and the program shows what was different from the player's own made shots.

Final engineering project, Hebrew University of Jerusalem, course 67547, group 106.

## Where we are

Updated on 31 December 2026. **The code is written and tested on a computer. No shot of ours has been measured yet.**

| Part | What works on a computer | What was not checked |
|---|---|---|
| [App](app/), version 0.5 | Records video and up to three sensors on one clock. Marks made and missed shots. Compares each shot with the made shots and can ask the sleeve to vibrate. Plays the video of each shot. Shows which sensors of the sleeve answer | An earlier version ran on one phone. This one has not. No recording with a sleeve |
| [Firmware](firmware/), version 0.3 | One sensor, or three sensors and three motors, over Bluetooth. Reports its version, its sensors and what it lost. Restarts by itself if it hangs. GitHub builds both versions and gives a file to flash | It has never run on a board |
| [Video analysis](vision/) | Finds the ball, the release, and made or missed. Found 29 of 29 shots in one public clip | Our own video. Shots that miss, because the clip has none |
| [Session analysis](analysis/) | One page with the results of a session. Tables that answer the open questions | A real recording |
| [Hardware](hardware/) | The parts are here, except the batteries, the sleeve, the tripod and the tape | Nothing is soldered or worn yet |

What has to be measured next is in the [plan](docs/plan-to-june.md).

### What is left

Almost all of it needs a board, a phone or a player, and cannot be done at a desk.

| Left to do | Why it waits |
|---|---|
| Run the firmware on a board and the app with a real sleeve | One sensor has to be soldered first, see [the wiring](firmware/README.md#wiring-for-stage-1) |
| Answer U1 to U6 with our own shots | The programs that count the results are ready. The recordings are not |
| Find the ball in the video on the phone | U1 has to show first that the laptop version is good enough on our own video |
| A trained model for the ball or the release | It needs our own labelled video. The rules are in [models/](models/) |
| Battery level of the sleeve | The board has no pin for it. It belongs to the motor and battery circuit, which is not drawn |
| Our own board | Ordered only when the full sleeve works on the bench |

## How it works

```mermaid
flowchart LR
    subgraph SLEEVE["Sensor sleeve"]
        UA["Upper arm<br/>IMU + motor"]
        FA["Forearm<br/>IMU + motor"]
        HA["Hand<br/>IMU + motor"]
        BOARD["Board<br/>ESP32-S3 + battery"]
        UA --- BOARD
        FA --- BOARD
        HA --- BOARD
    end
    subgraph PHONE["Phone on a tripod"]
        REC["Record<br/>video and sensor data on one clock"]
        CAM["Camera analysis<br/>hoop, ball, body pose<br/>stage 1: laptop, stage 2: phone"]
        SLV["Sleeve analysis<br/>shots, release, angles<br/>stage 1: laptop, stage 2: phone"]
        CMP["Compare<br/>with the player's made shots<br/>stage 1: laptop, stage 2: phone"]
        OUT["Output<br/>shot list, replay, vibration"]
        REC --> CAM
        REC --> SLV
        CAM --> CMP
        SLV --> CMP
        CMP --> OUT
    end
    BOARD -- "BLE" --> REC
    OUT -- "vibration command, stage 2 only" --> BOARD
```

**Stage 1, until January 2027.** One sensor on the hand and the camera. The analysis runs on a laptop after the session.

**Stage 2, until June 2027.** Three sensors and three motors. The sleeve vibrates right after a shot, at the point of the arm that moved differently.

| Measure | From | Note |
|---|---|---|
| Made or missed | Camera, or a button in the app | |
| Release height, angle and speed, highest point | Camera | In metres, with the rim as the scale |
| Knees and back | Camera | From a body pose model |
| Release time | Camera and sleeve | One video frame lasts 33 ms at 30 frames per second. The sleeve is expected to be more exact |
| Wrist snap | Sleeve | Stage 1 uses the turning speed of the hand |
| Elbow and wrist angle | Sleeve, stage 2 | The camera is only a check |

More in [architecture](docs/architecture.md) and [measures](docs/measures.md).

<img src="docs/assets/app_recording.png" alt="The recording screen of the app: a graph of the hand, buttons for made and missed, and a note that shot 9 was faster" width="240">

*The recording screen. It was drawn on a computer with made up sensor data and without a camera.*

## Try it

You need no hardware for any of these.

```bash
git clone https://github.com/MorelAvraham/Buzzer.git
cd Buzzer
```

**A small made up session, with Python 3.10 or newer:**

```bash
cd analysis
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
python shots_from_session.py --sensor sample/synthetic_hand.csv --frames sample/synthetic_frames.csv --out out/synthetic_shots.csv
```

**A video of your own.** Film a few free throws from the side with the phone on a tripod, then follow [analysis/README.md](analysis/README.md).

**The app with two phones.** Download the debug APK from GitHub Actions, install it on both phones, and follow [this list](app/README.md#install-the-apk-from-github-actions). One phone plays the sleeve.

**The sleeve board, without installing ESP-IDF.** Download the firmware file from GitHub Actions and flash it from the Chrome browser, as described in [firmware/README.md](firmware/README.md#flash-it-and-do-the-first-test). You need a Seeed XIAO ESP32S3 and a USB cable. Without a sensor the log says `no sensor`, which shows that the board works.

**All the tests:**

| Part | Command | Needs |
|---|---|---|
| Analysis and vision | `python -m pytest` in `analysis/` and in `vision/` | `pip install pytest` and the requirements of the folder |
| Firmware logic | `make` in `firmware/sleeve/test/` | A C compiler |
| Firmware for the board, both stages | `./build_all.sh` in `firmware/sleeve/` | ESP-IDF v5.5.4 |
| App | `./gradlew testDebugUnitTest lintDebug` in `app/` | JDK 21 and the Android SDK |

GitHub runs the tests of a part for every pull request that changes it, and for every change of `main`. The three marks at the top of this page show the last result.

## What is where

| Folder | What is in it |
|---|---|
| [app/](app/) | Android app in Kotlin |
| [firmware/](firmware/) | Firmware for the ESP32-S3 in C, the wiring, and the Bluetooth format that the app and the board share |
| [vision/](vision/) | From a video to the ball, the release and the body, in Python |
| [analysis/](analysis/) | From a recording to the numbers and the result page, in Python |
| [hardware/](hardware/) | Parts and prices |
| [data/](data/) | File names, columns and the data policy. The recordings themselves are never in Git |
| [models/](models/) | Rules for trained models. There is none yet |
| [docs/](docs/) | The documents below |

| To do this | Read this |
|---|---|
| Film a session | [Filming guide](docs/filming-guide.md) and [consent form](docs/consent-form.md) |
| Run an experiment | [Test protocols](docs/test-protocols.md) and [open questions U1 to U6](docs/experiments.md) |
| See the dates and the risks | [Plan until June](docs/plan-to-june.md) |
| See why something was decided | [Decision log](docs/decisions.md) |
| Change the code | [CONTRIBUTING.md](CONTRIBUTING.md) |

## Goals

These are targets, not results. Nothing has been measured on our own shots yet.

| Measure | Minimum | Target |
|---|---|---|
| Shots found by the sleeve | 90% | 97% |
| Release time, error against slow motion video | 50 ms | 20 ms |
| Release height, error | 10 cm | 5 cm |
| Made or missed, correct | 90% | 97% |
| Elbow angle, error | 10 degrees | 5 degrees |
| Stage 2, from the release to the vibration | 1 s | 0.5 s |

- [x] The project changes to basketball shooting (November 2026)
- [x] Milestone 1, preliminary report (17 November 2026)
- [ ] Milestone 2, progress presentation (29 December 2026)
- [ ] MVP demo, free throws with one sensor and the camera (January 2027)
- [ ] U1 and U2 answered with our own shots
- [ ] Full sleeve with vibration, tested by eight shooters (June 2027)
- [ ] Final exhibition (June 2027)

Later, if there is time: more kinds of shots, and finding the shot on the sleeve itself. Not planned: games, defended shots, and more than one player in the picture.

## Team

Morel Avraham, Barak Kappah, Eitan Simckes. Mentor: Daniella Har Shalom.

[Project page in Notion](https://app.notion.com/p/Buzzer-Group-106-67547-03f3bbd7caaa8320b7b60121d3fc1436).

The project started in August 2026 as CoachPocket, a barbell strength coach. That code is in the Git history.
