// Which sensors and motors are on the sleeve, and on which pins. Chosen in `idf.py menuconfig`, Buzzer sleeve.
#pragma once

#include "sdkconfig.h"

#define POINT_HAND 0
#define POINT_FOREARM 1
#define POINT_UPPER_ARM 2

#ifdef CONFIG_BUZZER_FULL_SLEEVE
#define POINTS 3
#else
#define POINTS 1
#endif

// XIAO ESP32S3. D4 and D5 are the bus of the hand, the same in both stages. D9 and D10 are the bus of the arm.
#define BUS0_SDA 5 // D4
#define BUS0_SCL 6 // D5
#define BUS1_SDA 8 // D9
#define BUS1_SCL 9 // D10

// Motors, each through a transistor. D2 is not used, because its level is read when the chip starts.
#define MOTOR_HAND 1      // D0
#define MOTOR_FOREARM 2   // D1
#define MOTOR_UPPER_ARM 4 // D3
