// The motion sensors, LSM6DSV16X on I2C. One on the hand, or three on the full sleeve. See points.h.
#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "packet.h"
#include "points.h"

typedef struct {
    sample_t s;
    int64_t board_us; // time of the sample on the board clock
} imu_sample_t;

// Looks for the sensor of one point and sets it up. Prints what it finds. Returns false if it is not there.
bool imu_start(int point);

// Sets the sample rate: 120, 240, 480 or 960 per second. Starts again with an empty FIFO.
bool imu_set_rate(int point, int rate_hz);

// True if the sleeve can run at this rate. Two sensors share a bus on the full sleeve, so 960 is too much there.
bool imu_rate_ok(int rate_hz);

// Reads all samples that are ready, at most max. Returns how many, or -1 if the sensor does not answer.
// *lost is set to true if the sensor threw samples away because they were read too late.
int imu_read(int point, imu_sample_t *out, int max, bool *lost);

// Raw values to units, for the log.
float imu_accel_g(int16_t raw);
float imu_gyro_dps(int16_t raw);
