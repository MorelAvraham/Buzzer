# Plan until the final exhibition

A proposal for the team, 26 December 2026. The dates of January are the same as in the Milestone 2 presentation. They depend on the exact demo day, which we do not know yet. Dates after January follow the schedule of the Milestone 1 report.

## What is ready and what is not

| Part | State | What is missing |
|---|---|---|
| App | Records video and up to three sensor points on one clock, and the made and missed marks. Plays the video of a shot. Tests pass | A check with a real sleeve |
| Firmware | One sensor, and three sensors with three motors. Both compile on GitHub, which gives a file to flash. The logic is tested on a laptop. The board reports its version and which sensors answer | It has never run on a board. No battery level, that waits for the circuit |
| Holders | Drawn, print files exist | Nothing is printed. The battery has to be measured first |
| Video analysis | Finds the ball, the release and the result. Checked on one public clip with 29 made shots | Our own video, and shots that miss |
| Answers to U1 to U6 | Scripts that count the results and print the tables | The measurements |
| Sensor analysis | Shots, release, elbow and wrist angle. Checked on made up data | Real recordings |
| Result page | One page per session | |
| Analysis on the phone | The app finds shots in the sensor data and compares their speed with the made shots during a session. It can ask for a vibration | A real sleeve and a player. Finding the ball in the video on the phone is not written, U1 comes first |
| Our own board | Not drawn | A full sleeve that works with the development board |

## January, the MVP

| Until | What | Done when |
|---|---|---|
| 3 Jan | Run the app on two phones, one of them as a fake sleeve | A recording has video and sensor data |
| 5 Jan | Check the parts. Buy the tripod, the sleeve and the tape. Print the hand holder | Nothing is missing for one sensor, except the battery |
| 7 Jan | Solder one sensor, run the firmware, send the data over Bluetooth | The app shows the sensor |
| 10 Jan | Tap test. Film 100 free throws from the side and label them by hand (U1) | The tap is within one frame. The labels of U1 are ready |
| 17 Jan | Run the ball finder on our own videos and correct it | The result page of our own video |
| 19 to 20 Jan | Record 300 shots with the sensor and the camera (U2) | The table of U2 is filled in |
| Demo day | Put the demo together and practise it twice | It works twice in a row without a repair |

If time runs out, the demo is the video analysis with the result page and one live sensor on the screen. It does not depend on the battery or the printed pod, because the board can run from a USB power bank.

## February to June

| Until | What | Decision at the end |
|---|---|---|
| 28 Feb | U3: two sensors, elbow angle | Good enough, or a fixed pose before every set |
| 14 Mar | Circuit and layout of our own board | Order it only when the full sleeve works on the bench |
| 31 Mar | U4: full sleeve, 500 shots | Three points or two |
| 30 Apr | U5: analysis on the phone | Vibration after every shot, or after every set |
| 16 May | Vibration at the right joint, blind test | |
| 23 May | U6: three shooters | What the final test will count |
| 6 Jun | Final test with eight shooters | |
| June | Report, poster, video, exhibition | |

## What can stop us

| Risk | Sign | What we do |
|---|---|---|
| The battery does not come or does not fit | No battery by 10 January | USB power bank in the pocket |
| Bluetooth loses data with three sensors | More than 1 % lost packets | A lower rate, 240 per second is enough for the angles |
| The sleeve moves on the arm | The angle differs before and after a set | A new pose before every set, tighter holders |
| The camera is not right on height | More than 10 cm off in U1 | Four marked points in place of the rim alone |
| Too few volunteers | Fewer than three by 10 January | The three of us, and the report says so |
| Everything waits for one person | A task is late by three days | Two people know every part |
