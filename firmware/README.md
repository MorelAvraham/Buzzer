# firmware

Firmware for the sleeve board: Seeed XIAO ESP32S3, programmed in C with ESP-IDF. The board reads the IMUs (ST LSM6DSV16X), sends the data to the phone over BLE and drives the vibration motors.

Status: version 0.3, in [sleeve/](sleeve/). One program for both stages, chosen when it is built. Stage 1 reads one IMU on the hand. Stage 2 reads three IMUs and drives three motors. Both compile and their logic is tested on a laptop. **Neither has run on a real board yet.** See [What was checked](#what-was-checked).

Stage 1 needs one IMU only, on the hand, and no motors.

## Modules

| File in `sleeve/main/` | What it does | Stage |
|---|---|---|
| `points.h` | Which sensors and motors there are, and on which pins | 1, 2 |
| `imu.c` | Finds each LSM6DSV16X, sets it up and reads its FIFO | 1 (one IMU), 2 (three IMUs) |
| `fifo_slots.c` | Puts the words of the FIFO together into samples | 1 |
| `timestamp.c` | Gives every sample a time on the board clock in microseconds | 1 |
| `packet.c`, `commands.c` | The packets and commands in the tables below | 1 |
| `status.c` | The report of the board about itself: version, sensors that answer, what was lost | 1 |
| `ble_stream.c` | Bluetooth: advertises the service, sends packets, answers pings | 1 |
| `main.c` | The sensor task, the light, the log and the watchdog | 1 |
| `vibration.c` | Runs the three coin motors, one per sensor point. Never longer than 1 s, and off when the phone disconnects | 2 |

`sleeve/components/lsm6dsv16x/` is the driver from ST, unchanged.

## Wiring for stage 1

One SparkFun LSM6DSV16X board and the XIAO ESP32S3, powered over USB. No battery is needed.

| Qwiic wire | Sensor | XIAO pin |
|---|---|---|
| Black | GND | GND |
| Red | 3V3 | 3V3 |
| Blue | SDA | D4 |
| Yellow | SCL | D5 |

Check the colours against the names printed on the boards before you connect USB. 5V is next to GND on the XIAO and stays empty.

Our Qwiic cables end in male pins, which do not plug into a pin header. Flash the bare board first and see `no sensor` in the log, so you know that the board works. Then cut the pins off, strip and tin the four wires, and solder them straight into the holes of the XIAO. Nothing is soldered to the small sensor board, its Qwiic socket is the only I2C connection it has. With no power, check with a multimeter that no two of the four wires touch. Only then connect USB.

Attach the antenna before you test Bluetooth.

Do not connect a battery until someone has measured its polarity with a multimeter. The plug of a small lithium battery is not the same for every seller, and reversed polarity can destroy the board and is a fire risk.

## Wiring for stage 2

First get stage 1 to work. Then add one part at a time and look at the log after each one.

| Part | Wire | XIAO pin |
|---|---|---|
| Hand sensor, address 0x6B | SDA, SCL | D4, D5, as in stage 1 |
| Forearm sensor, address **0x6A** | SDA, SCL | D9, D10, the same two as the upper arm |
| Upper arm sensor, address 0x6B | SDA, SCL | D9, D10 |
| All sensors | 3V3, GND | 3V3, GND |
| Motor on the hand | input of its transistor | D0 |
| Motor on the forearm | input of its transistor | D1 |
| Motor on the upper arm | input of its transistor | D3 |

- **The address of the forearm sensor has to be changed** with the address jumper on its board. See the hookup guide of that SparkFun board. Two sensors on one bus with the same address do not work. If one of the two is missing, the firmware does not take the other one for it.
- **A motor never goes straight on a pin.** It needs more current than a pin can give. Each motor gets a transistor, a diode across the motor against the voltage spike, and a resistor from the input of the transistor to GND, so that the motor stays off while the board starts. The values come from the datasheets of the motor and the transistor that we have. This circuit is not drawn or tested yet.
- D2 is left free. The chip reads the level of that pin when it starts.
- The forearm and the upper arm share a bus, so 960 samples per second is refused with the full sleeve.

Build it with:

```bash
idf.py -B build2 -DSDKCONFIG=build2/sdkconfig -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.stage2" build
```

Flash it with the same options and `-p /dev/ttyACM0 flash monitor` in place of `build`.

## Flash it and do the first test

With ESP-IDF installed (see [Setup](#setup)). The XIAO shows up as `/dev/ttyACM0` on Linux, `/dev/cu.usbmodem...` on a Mac and `COM...` on Windows.

```bash
cd firmware/sleeve && idf.py set-target esp32s3
```

```bash
idf.py -p /dev/ttyACM0 flash monitor
```

**Without ESP-IDF.** GitHub builds both stages for every change of the firmware. Open the [firmware workflow](https://github.com/MorelAvraham/Buzzer/actions/workflows/firmware.yml), choose the newest run with a green mark on `main`, and download the artifact `buzzer-sleeve-firmware`. It needs a GitHub login. The zip holds `buzzer-sleeve-stage1.bin` and `buzzer-sleeve-stage2.bin`. With ESP-IDF, this makes the same two files in `sleeve/out/`:

```bash
./build_all.sh
```

Open https://espressif.github.io/esptool-js/ in Chrome, press **Connect**, choose the board, set the flash address to `0x0`, pick the file and press **Program**. Then press the R button on the board. If the board does not show up, hold B while you plug it in.

What you should see in the log:

0. `Buzzer sleeve firmware 0.3.0`, the first line of our code.
1. `WHO_AM_I at address 0x6B is 0x70`. If it says `no sensor`, check the four wires. The board tries again every 2 s.
2. A line every second with about 120 samples per second. With the sensor lying still, the length of the three accelerometer values together is about 1 g and the gyroscope is close to 0.
3. Turn the sensor over. The axis that points up changes, and the gyroscope moves while you turn.

Then in the app open **Sleeve**, press **Find the sleeve**, connect to "Buzzer sleeve" and look at the live data. **Connection details** shows the firmware version and how many sensors answer. After a disconnect the board starts advertising again. On connect it asks for a 15 to 30 ms connection interval (an estimate for 240 samples per second).

| Light on the board | Meaning |
|---|---|
| Fast blinking | No sensor found |
| A short blink every 2 s | Waiting for a phone |
| On | A phone is connected |

**If the board hangs.** A watchdog restarts the board when the sensor task does not come round for 5 s. The motors are off after a restart, the board advertises again and the app connects again by itself. The log shows `task_wdt` and where the task was. This has never happened, because the firmware has never run. It is there because nobody can press the reset button on a sleeve that a player wears.

## Choices to check with real recordings

- **Ranges.** ±16 g and ±4000 dps, the widest ones, so that a hard snap does not clip. This is a guess. Smaller ranges give finer steps. Change them in `imu_start()` and in the two codes that `main.c` puts in the packet.
- **Rates.** The firmware accepts 120, 240, 480 and 960 samples per second. The app offers the first three. Whether Bluetooth keeps up with 480 is not known yet.
- **Time of a sample.** The sensor stamps every sample with its own clock. The board reads that clock and its own about ten times a second and fits a line. The delay of the filter inside the sensor is not corrected. The tap test shows how large it is.

## Points to check before the sleeve is built

- **I2C addresses.** The LSM6DSV16X has only two I2C addresses. The forearm and the upper arm share one bus, the hand has the other. This is the plan of the team hardware document. Only a real sleeve can show whether the cables allow 400 kHz.
- **Cable length.** I2C over a cable along the arm may lose data at high speed. U4 tests this.
- **Motors.** A coin motor draws more current than an ESP32 pin can give. Each motor needs a small transistor and a diode. See [hardware/README.md](../hardware/README.md).
- **Sample rate.** Not decided. The LSM6DSV16X can run at 120, 240, 480 or 960 samples per second, among others. A faster rate gives a more exact release time but more data over BLE.

## BLE packet format

The app and the firmware both follow this format. If you change it, change both and the tests on both sides, and raise `version`.

All numbers are little-endian.

### GATT

| | UUID | Properties |
|---|---|---|
| Buzzer service | `a0e80001-f9e8-48f1-abb4-2eccab5b865a` | advertised |
| Sensor data | `a0e80002-f9e8-48f1-abb4-2eccab5b865a` | notify |
| Control | `a0e80003-f9e8-48f1-abb4-2eccab5b865a` | write |
| Status | `a0e80004-f9e8-48f1-abb4-2eccab5b865a` | read, notify |

### Sensor data packet

One notification holds several samples from one sensor point.

| Offset | Type | Field |
|---|---|---|
| 0 | u8 | `version`, 1 |
| 1 | u8 | `point`: 0 hand, 1 forearm, 2 upper arm |
| 2 | u16 | `seq`: packet counter, +1 per packet, wraps at 65536. A gap means lost packets. Every point counts its own packets |
| 4 | u32 | `t0_us`: board time of the first sample in microseconds. Wraps after about 71 minutes |
| 8 | u16 | `dt_us`: time between samples in microseconds |
| 10 | u8 | `n`: number of samples in this packet |
| 11 | u8 | `flags`: accelerometer range in bits 0 to 1, gyroscope range in bits 2 to 4 |
| 12 | 12 bytes per sample | `ax, ay, az, gx, gy, gz` as i16 raw values |

With an MTU of 247 bytes, a packet can hold up to 19 samples (12 + 19 x 12 = 240 bytes).

Range codes in `flags`:

| Code | Accelerometer (bits 0 to 1) | Gyroscope (bits 2 to 4) |
|---|---|---|
| 0 | ±2 g | ±125 dps |
| 1 | ±4 g | ±250 dps |
| 2 | ±8 g | ±500 dps |
| 3 | ±16 g | ±1000 dps |
| 4 | | ±2000 dps |
| 5 | | ±4000 dps |

The app decoder is `app/mobile/src/main/java/il/ac/huji/buzzer/ble/SensorPacketDecoder.kt`, with tests that show example packets byte by byte. The app also has an encoder, `ble/SensorPacketEncoder.kt`, and a fake sleeve that streams packets and answers pings over real Bluetooth (`fake/`). The firmware test and the app test use the same packet, written byte by byte.

### Control commands

| First byte | Command | Then |
|---|---|---|
| 0x01 | Start streaming | u16 sample rate in Hz |
| 0x02 | Stop streaming | nothing |
| 0x10 | Vibrate | u8 point, u16 duration in ms, u8 strength 0 to 255 |
| 0x20 | Time ping | u32 phone time in ms. The board answers on Status with the phone time and its own `t_us` |

The reply to a time ping, on Status, is 9 bytes: `0x20`, u32 the phone time from the request, u32 the board time in microseconds when the board read the request.

### Status report

Once a second, while a phone listens to Status, the board says what the sensor packets cannot show. It is 18 bytes, so it fits before the MTU is agreed.

| Offset | Type | Field |
|---|---|---|
| 0 | u8 | `0x21` |
| 1 | u8 | format of this report, 1 |
| 2 | 3 x u8 | firmware version: major, minor, patch |
| 5 | u8 | sensor points of this build: 1 or 3 |
| 6 | u8 | sensors that answer now: bit 0 hand, bit 1 forearm, bit 2 upper arm |
| 7 | u16 | sample rate of the stream in Hz, 0 when the board sends no data |
| 9 | 3 x u16 | per point: packets that the board could not send since the stream started. Stops at 65535 |
| 15 | 3 x u8 | per point: how often the sensor threw samples away because the board read it too late. Stops at 255 |

A reader tells the two messages on Status apart by the first byte, and skips a first byte or a format that it does not know. The app before version 0.5 skips the report. Firmware before 0.3 does not send it, and the app then shows no version. The app writes the version to `firmware_version` in `meta.json`. The fake sleeve of the app reports version 0.0.0, so a recording shows that it came from a phone.

Code: `sleeve/main/status.c` and `app/mobile/src/main/java/il/ac/huji/buzzer/ble/SleeveStatus.kt`. Both tests use the same report, written byte by byte.

Start takes 120, 240, 480 or 960. The board refuses any other rate, and 960 with the full sleeve. Vibrate does nothing in stage 1. In stage 2 a duration above 1000 ms is cut to 1000, a new command replaces the one that is running, and a strength or duration of 0 stops the motor.

The time ping lets the app map board time to phone time. The app sends a ping about once a second during a recording. At the end it keeps the ping with the shortest round trip in each 5 s window and fits a straight line through them, which also corrects a small difference in clock speed. This assumes the delay is about the same in both directions. Code: `app/mobile/src/main/java/il/ac/huji/buzzer/sync/ClockSync.kt`.

## Setup

Use ESP-IDF **v5.5.4**, the version this was compiled with, so all three of us use the same one.

Install ESP-IDF on Linux or macOS:

```bash
mkdir -p ~/esp
```

```bash
cd ~/esp && git clone -b v5.5.4 --recursive https://github.com/espressif/esp-idf.git
```

```bash
cd ~/esp/esp-idf && ./install.sh esp32s3
```

Then, in every new terminal:

```bash
. ~/esp/esp-idf/export.sh
```

On Windows, use the ESP-IDF installer from https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/get-started/ instead.

Then build and flash as described [above](#flash-it-and-do-the-first-test).

## Tests

These run on a laptop with `make` and a C compiler. They need no board and no ESP-IDF:

```bash
cd firmware/sleeve/test && make
```

## What was checked

- `./build_all.sh` with ESP-IDF v5.5.4 passes for both stages without warnings from our code. GitHub repeats this for every change (`.github/workflows/firmware.yml`).
- `test_logic.c`: the packet bytes and the status report are the same as in the app tests, and the commands, the ping reply, the clock line (3 % fast and slow, and a counter that wraps), the FIFO words and the version text are right.
- `test_imu.c` runs `imu.c` and the ST driver against made up sensors, once with one and once with three: one minute at each rate without a lost sample, samples read too late, a loose wire, and an upper arm sensor that is missing. The made up sensor follows the register list as we read it.
- `test_vibration.c`: the right motor for the right time, the limit of 1 s, and all motors off when the phone goes away.

Not checked: anything on a real board. That includes the wiring, the light, Bluetooth, the speed of the link, the real time error, the status report on the air and the watchdog.

Not written: a battery level. The XIAO has no pin that reads its battery, so this needs two resistors and a free pin, and belongs to the circuit that is not drawn yet. Finding the shot on the sleeve itself is also not written. That is planned for later, if there is time.

## Code from the earlier project

The earlier project, CoachPocket, had a draft BLE protocol for a wrist pod. It is still in the Git history at commit `3f8c6a3`:

```bash
git show 3f8c6a3:docs/pod-ble-protocol.md
```

It may help as a reference. The format above is new and does not depend on it.

## Good first tasks

- Flash the bare XIAO, solder the cable, connect the small sensor and write in an issue what the log shows.
- Connect the app to the board, record 10 minutes at 120, 240 and 480 samples per second and note the lost packets.
- Do the tap test: tap the sensor in front of the camera and compare the time in the sensor file with the video frame.
