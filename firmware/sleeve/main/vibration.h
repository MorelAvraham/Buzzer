// The three coin motors. Each one is switched by a transistor, never straight from a pin.
#pragma once

#include <stdint.h>

// A motor never runs longer than this, whatever the phone asks for.
#define VIBRATION_MAX_MS 1000

void vibration_start(void);

// strength 0 to 255. 0 or a duration of 0 stops the motor. A new command replaces the one that is running.
void vibration_run(uint8_t point, uint16_t duration_ms, uint8_t strength);

void vibration_stop_all(void);
