// Tests of the parts that need no hardware. They run on a laptop:
//   cd firmware/sleeve/test && make
#include <math.h>
#include <stdio.h>
#include <string.h>

#include "commands.h"
#include "fifo_slots.h"
#include "packet.h"
#include "points.h"
#include "status.h"
#include "timestamp.h"

static int checks, failures;
#define CHECK(x) \
    do { \
        checks++; \
        if (!(x)) { failures++; printf("%s:%d failed: %s\n", __FILE__, __LINE__, #x); } \
    } while (0)

// The same packet as handMadePacket in the app test SensorPacketDecoderTest.
static void packet_is_the_one_the_app_reads(void)
{
    static const uint8_t expected[] = {
        0x01, 0x00, 0x34, 0x12, 0xEF, 0xCD, 0xAB, 0x89, 0x47, 0x10, 0x02, 0x12,
        0xE8, 0x03, 0x18, 0xFC, 0x00, 0x10, 0xFF, 0xFF, 0xFF, 0x7F, 0x00, 0x80,
        0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    };
    sample_t s[2] = { { 1000, -1000, 4096, -1, 32767, -32768 }, { 1, 0, 0, 0, 0, 0 } };
    uint8_t out[PACKET_MAX_BYTES];
    CHECK(packet_encode(out, 0, 0x1234, 0x89ABCDEF, 0x1047, 2, 4, s, 2) == sizeof expected);
    CHECK(memcmp(out, expected, sizeof expected) == 0);
}

static void packet_limits(void)
{
    sample_t s[PACKET_MAX_SAMPLES] = { 0 };
    uint8_t out[PACKET_MAX_BYTES];
    CHECK(packet_encode(out, 0, 0, 0, 4167, 3, 5, s, 19) == 240);
    CHECK(out[11] == (3 | 5 << 2));
    CHECK(packet_encode(out, 0, 0, 0, 4167, 3, 5, s, 20) == 0);
    CHECK(packet_encode(out, 0, 0, 0, 4167, 3, 5, s, 0) == 0);
    CHECK(packet_encode(out, 0, 0, 0, 0, 3, 5, s, 1) == 0);
    CHECK(packet_batch(120, 247) == 6);
    CHECK(packet_batch(240, 247) == 12);
    CHECK(packet_batch(480, 247) == 19);
    CHECK(packet_batch(960, 247) == 19);
    CHECK(packet_batch(240, 100) == 7);
    CHECK(packet_batch(240, 23) == 0); // before the MTU is agreed nothing fits
}

static void commands(void)
{
    command_t c = command_parse((uint8_t[]){ 0x01, 0xE0, 0x01 }, 3);
    CHECK(c.type == CMD_START && c.rate_hz == 480);
    CHECK(command_parse((uint8_t[]){ 0x02 }, 1).type == CMD_STOP);
    c = command_parse((uint8_t[]){ 0x10, 2, 0x2C, 0x01, 200 }, 5);
    CHECK(c.type == CMD_VIBRATE && c.point == 2 && c.duration_ms == 300 && c.strength == 200);
    c = command_parse((uint8_t[]){ 0x20, 0xEF, 0xCD, 0xAB, 0x89 }, 5);
    CHECK(c.type == CMD_PING && c.phone_ms == 0x89ABCDEF);
    CHECK(command_parse((uint8_t[]){ 0x01, 0xE0 }, 2).type == CMD_UNKNOWN);
    CHECK(command_parse((uint8_t[]){ 0x02, 0x00 }, 2).type == CMD_UNKNOWN);
    CHECK(command_parse((uint8_t[]){ 0x77 }, 1).type == CMD_UNKNOWN);
    CHECK(command_parse(NULL, 0).type == CMD_UNKNOWN);
    uint8_t reply[PING_REPLY_BYTES];
    command_ping_reply(reply, 0x89ABCDEF, 0x01020304);
    CHECK(memcmp(reply, (uint8_t[]){ 0x20, 0xEF, 0xCD, 0xAB, 0x89, 4, 3, 2, 1 }, 9) == 0);
}

// A sensor clock that is off by some percent and wraps, read with a few us of noise.
static double worst_clock_error(double us_per_tick, uint32_t first_tick)
{
    timestamp_t t;
    timestamp_reset(&t);
    unsigned noise = 1;
    double worst = 0;
    for (int i = 0; i < 300; i++) {
        double us = i * 100000.0;
        noise = noise * 1103515245u + 12345u;
        timestamp_add(&t, first_tick + (uint32_t)llround(us / us_per_tick), (int64_t)us + (noise >> 16) % 41 - 20);
        if (i < 10) continue;
        CHECK(timestamp_ready(&t));
        // A sample from the last 100 ms, which is what the FIFO holds.
        double sample_us = us - 50000;
        uint32_t ticks = first_tick + (uint32_t)llround(sample_us / us_per_tick);
        double error = fabs(timestamp_to_board_us(&t, ticks) - sample_us);
        if (error > worst) worst = error;
    }
    return worst;
}

static void clock_line(void)
{
    timestamp_t t;
    timestamp_reset(&t);
    CHECK(!timestamp_ready(&t));
    CHECK(worst_clock_error(21.7, 1000) < 60);
    CHECK(worst_clock_error(21.7 * 1.03, 1000) < 60);
    CHECK(worst_clock_error(21.7 * 0.97, 0xFFFFF000u) < 60); // the counter wraps
}

static bool word(fifo_slots_t *f, uint8_t tag, int counter, int16_t v)
{
    uint8_t d[6] = { (uint8_t)v, (uint8_t)(v >> 8) };
    return fifo_slots_add(f, tag, counter & 3, d);
}

static void fifo_words(void)
{
    fifo_slots_t f;
    fifo_slots_reset(&f);
    int samples = 0;
    for (int i = 0; i < 10; i++) {
        CHECK(!word(&f, FIFO_TAG_GYRO, i, (int16_t)-i));
        CHECK(!word(&f, FIFO_TAG_ACCEL, i, (int16_t)(100 + i)));
        if (word(&f, FIFO_TAG_TIMESTAMP, i, (int16_t)(1000 + i))) samples++;
        CHECK(f.sample.gx == -i && f.sample.ax == 100 + i && f.ticks == 1000u + i);
    }
    CHECK(samples == 10 && f.incomplete == 0);
    // The order of the words does not matter, an unknown word is skipped, a lost word loses one sample.
    CHECK(!word(&f, FIFO_TAG_TIMESTAMP, 10, 1));
    CHECK(!word(&f, 0x1F, 10, 1));
    CHECK(!word(&f, FIFO_TAG_ACCEL, 10, 1));
    CHECK(word(&f, FIFO_TAG_GYRO, 10, 1));
    CHECK(!word(&f, FIFO_TAG_GYRO, 11, 1));
    CHECK(!word(&f, FIFO_TAG_TIMESTAMP, 11, 1));
    CHECK(!word(&f, FIFO_TAG_GYRO, 12, 1));
    CHECK(f.incomplete == 1);
}

// The same report as handMadeReport in the app test SleeveStatusTest.
static void status_report_is_the_one_the_app_reads(void)
{
    static const uint8_t expected[STATUS_REPORT_BYTES] = {
        0x21, 0x01, 0, 3, 0, 3, 0x05, 0xF0, 0x00, 0x02, 0x00, 0x00, 0x00, 0xFF, 0xFF, 1, 0, 0xFF,
    };
    status_report_t r = {
        .major = 0, .minor = 3, .patch = 0, .points = 3, .sensors = 0x05, .rate_hz = 240,
        .dropped = { 2, 0, 70000 }, .overruns = { 1, 0, 300 },
    };
    uint8_t out[STATUS_REPORT_BYTES];
    status_report_encode(out, &r);
    CHECK(memcmp(out, expected, sizeof expected) == 0);
}

static void version_text(void)
{
    uint8_t a, b, c;
    status_version("0.3.0", &a, &b, &c);
    CHECK(a == 0 && b == 3 && c == 0);
    status_version("12.34.56", &a, &b, &c);
    CHECK(a == 12 && b == 34 && c == 56);
    status_version("1.2-beta", &a, &b, &c);
    CHECK(a == 1 && b == 2 && c == 0);
    status_version("2", &a, &b, &c);
    CHECK(a == 2 && b == 0 && c == 0);
    status_version("999999.1.1", &a, &b, &c);
    CHECK(a == 255 && b == 1 && c == 1);
    status_version("v1.2.3", &a, &b, &c); // what `git describe` would give is not a number
    CHECK(a == 0 && b == 0 && c == 0);
    status_version("", &a, &b, &c);
    CHECK(a == 0 && b == 0 && c == 0);
}

int main(void)
{
    packet_is_the_one_the_app_reads();
    packet_limits();
    commands();
    clock_line();
    fifo_words();
    status_report_is_the_one_the_app_reads();
    version_text();
    printf("%d checks, %d failed\n", checks, failures);
    return failures != 0;
}
