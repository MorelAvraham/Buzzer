// Sensor data packets in the format of firmware/README.md. No hardware here, so it can be tested on a laptop.
#pragma once

#include <stddef.h>
#include <stdint.h>

#define PACKET_VERSION 1
#define PACKET_HEADER 12
#define PACKET_SAMPLE 12
#define PACKET_MAX_SAMPLES 19
#define PACKET_MAX_BYTES (PACKET_HEADER + PACKET_MAX_SAMPLES * PACKET_SAMPLE)

// Range codes of the packet, not of the sensor registers.
#define ACCEL_CODE_16G 3
#define GYRO_CODE_4000DPS 5

typedef struct {
    int16_t ax, ay, az, gx, gy, gz;
} sample_t;

// Writes one packet to out and returns its size in bytes, or 0 if n or dt_us does not fit the format.
size_t packet_encode(uint8_t out[PACKET_MAX_BYTES], uint8_t point, uint16_t seq, uint32_t t0_us, uint16_t dt_us,
                     uint8_t accel_code, uint8_t gyro_code, const sample_t *samples, int n);

// How many samples go in one packet: about 50 ms of data, at most what fits in one notification.
int packet_batch(int rate_hz, int mtu);
