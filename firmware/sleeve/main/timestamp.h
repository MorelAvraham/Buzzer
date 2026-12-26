// Puts the clock of the sensor on the clock of the board. No hardware here.
//
// The LSM6DSV16X stamps every sample with its own clock, in ticks of about 21.7 us. That clock is not
// exact: it can be a few percent fast or slow and changes with temperature. So the board reads the tick
// counter and its own clock at the same moment about ten times a second, and fits a line through the
// last few seconds.
#pragma once

#include <stdbool.h>
#include <stdint.h>

#define TIMESTAMP_PAIRS 32

typedef struct {
    uint32_t ticks[TIMESTAMP_PAIRS];
    int64_t board_us[TIMESTAMP_PAIRS];
    int count;          // pairs stored, up to TIMESTAMP_PAIRS
    int next;           // where the next pair goes
    uint32_t ref_ticks; // the line goes through (ref_ticks, ref_us)
    double ref_us;
    double us_per_tick;
} timestamp_t;

void timestamp_reset(timestamp_t *t);

// Adds one reading of both clocks and fits the line again.
void timestamp_add(timestamp_t *t, uint32_t ticks, int64_t board_us);

// True when there are enough pairs for a line.
bool timestamp_ready(const timestamp_t *t);

// Board time in microseconds of a tick count of the sensor.
int64_t timestamp_to_board_us(const timestamp_t *t, uint32_t ticks);
