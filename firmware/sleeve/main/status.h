// The report that the board sends on Status once a second, see firmware/README.md. No hardware here.
#pragma once

#include <stdint.h>

#define STATUS_REPORT_BYTES 18 // fits in one notification even before the MTU is agreed
#define STATUS_REPORT_POINTS 3 // the report has room for three points in both stages

typedef struct {
    uint8_t major, minor, patch; // the version of the firmware
    uint8_t points;              // how many sensor points this build has, 1 or 3
    uint8_t sensors;             // bit i is set while the sensor of point i answers
    uint16_t rate_hz;            // of the stream, 0 when nothing is sent
    // Both since the stream started. The report stops counting at 65535 and at 255.
    uint32_t dropped[STATUS_REPORT_POINTS];  // packets that could not be sent
    uint32_t overruns[STATUS_REPORT_POINTS]; // times the sensor threw samples away, because they were read too late
} status_report_t;

void status_report_encode(uint8_t out[STATUS_REPORT_BYTES], const status_report_t *r);

// Reads "1.2.3". A part that is missing or is not a number is 0, and a number above 255 is 255.
void status_version(const char *text, uint8_t *major, uint8_t *minor, uint8_t *patch);
