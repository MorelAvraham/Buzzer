#include "packet.h"

static uint8_t *put16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
    return p + 2;
}

static uint8_t *put32(uint8_t *p, uint32_t v)
{
    return put16(put16(p, (uint16_t)v), (uint16_t)(v >> 16));
}

size_t packet_encode(uint8_t out[PACKET_MAX_BYTES], uint8_t point, uint16_t seq, uint32_t t0_us, uint16_t dt_us,
                     uint8_t accel_code, uint8_t gyro_code, const sample_t *samples, int n)
{
    if (n < 1 || n > PACKET_MAX_SAMPLES || dt_us == 0) return 0;
    uint8_t *p = out;
    *p++ = PACKET_VERSION;
    *p++ = point;
    p = put16(p, seq);
    p = put32(p, t0_us);
    p = put16(p, dt_us);
    *p++ = (uint8_t)n;
    *p++ = (uint8_t)((accel_code & 0x3) | ((gyro_code & 0x7) << 2));
    for (int i = 0; i < n; i++) {
        const sample_t *s = &samples[i];
        p = put16(p, (uint16_t)s->ax);
        p = put16(p, (uint16_t)s->ay);
        p = put16(p, (uint16_t)s->az);
        p = put16(p, (uint16_t)s->gx);
        p = put16(p, (uint16_t)s->gy);
        p = put16(p, (uint16_t)s->gz);
    }
    return (size_t)(p - out);
}

int packet_batch(int rate_hz, int mtu)
{
    int fits = (mtu - 3 - PACKET_HEADER) / PACKET_SAMPLE;
    int batch = rate_hz / 20;
    if (batch > fits) batch = fits;
    if (batch > PACKET_MAX_SAMPLES) batch = PACKET_MAX_SAMPLES;
    return batch < 0 ? 0 : (batch == 0 && fits > 0 ? 1 : batch);
}
