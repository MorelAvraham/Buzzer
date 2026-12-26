// Puts the words of the sensor FIFO together into samples. No hardware here.
//
// Each word has a tag that says what it is, and a 2 bit counter that goes up by one for every sample
// time. One sample is an accelerometer word, a gyroscope word and a timestamp word with the same counter.
#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "packet.h"

#define FIFO_TAG_GYRO 0x01
#define FIFO_TAG_ACCEL 0x02
#define FIFO_TAG_TIMESTAMP 0x04

typedef struct {
    int counter; // -1 before the first word
    unsigned have;
    sample_t sample;
    uint32_t ticks;
    uint32_t incomplete; // sample times with a word missing
} fifo_slots_t;

void fifo_slots_reset(fifo_slots_t *f);

// Takes one word. Returns true when it completes a sample, which is then in f->sample and f->ticks.
bool fifo_slots_add(fifo_slots_t *f, uint8_t tag, uint8_t counter, const uint8_t data[6]);
