// Runs main/imu.c and the real ST driver against a made up LSM6DSV16X.
//
// The made up sensor is written from the register list of the datasheet, as we read it. It shows that our own
// logic holds together. It does not show how the real sensor behaves.
#include <math.h>
#include <stdio.h>
#include <string.h>

#include "esp_stubs.h"
#include "imu.h"
#include "lsm6dsv16x_reg.h"

static int checks, failures;
#define CHECK(x) \
    do { \
        checks++; \
        if (!(x)) { failures++; printf("%s:%d failed: %s\n", __FILE__, __LINE__, #x); } \
    } while (0)

// The sensor clock is 2 % slow, and the true rate follows it.
#define US_PER_TICK (21.7 * 1.02)
#define FIFO_WORDS 219

// One made up sensor for each point of the sleeve.
typedef struct {
    int bus, address;
    bool answers;
    uint8_t reg[256];
    uint8_t fifo[FIFO_WORDS][7];
    int fifo_n;
    bool fifo_overrun;
    double next_sample_us, tick_zero_us;
    double true_us[200000]; // when sample number i was really taken
    uint32_t taken;
} fake_t;

static fake_t fakes[POINTS];
static fake_t *f = fakes; // the one that is being talked to
static double now_us;
static int bus_handles[2];

static double period_us(void)
{
    static const int hz[] = { [6] = 120, [7] = 240, [8] = 480, [9] = 960 };
    int code = f->reg[LSM6DSV16X_CTRL1] & 0x0F;
    return code >= 6 && code <= 9 ? 1e6 / hz[code] * 1.02 : 0;
}

static void push(int tag, uint32_t number, const void *data)
{
    if (f->fifo_n == FIFO_WORDS) {
        memmove(f->fifo[0], f->fifo[1], sizeof f->fifo - 7);
        f->fifo_n--;
        f->fifo_overrun = true;
    }
    f->fifo[f->fifo_n][0] = (uint8_t)(tag << 3 | (number & 3) << 1);
    memcpy(&f->fifo[f->fifo_n][1], data, 6);
    f->fifo_n++;
}

static void pass(double us)
{
    now_us += us;
    fake_t *was = f;
    for (f = fakes; f < fakes + POINTS; f++) {
        double period = period_us();
        if (period == 0) continue;
        while (f->next_sample_us <= now_us) {
            if ((f->reg[LSM6DSV16X_FIFO_CTRL4] & 7) == 6) {
                uint32_t n = f->taken++;
                f->true_us[n] = f->next_sample_us;
                // The number of the sample and the point are in the data, so the test knows which one it was.
                int16_t gyro[3] = { (int16_t)n, (int16_t)(n >> 16), (int16_t)(f - fakes) };
                int16_t accel[3] = { 1, 2, (int16_t)~n };
                uint32_t time[2] = { (uint32_t)((f->next_sample_us - f->tick_zero_us) / US_PER_TICK), 0 };
                push(1, n, gyro);
                push(2, n, accel);
                push(4, n, time);
            }
            f->next_sample_us += period;
        }
    }
    f = was;
}

static fake_t *find_fake(int bus, int address)
{
    for (int i = 0; i < POINTS; i++) {
        if (fakes[i].bus == bus && fakes[i].address == address) return &fakes[i];
    }
    return NULL;
}

int64_t esp_timer_get_time(void) { return (int64_t)now_us; }
void vTaskDelay(uint32_t ticks) { pass(ticks * 1000.0); }
esp_err_t i2c_new_master_bus(const i2c_master_bus_config_t *c, i2c_master_bus_handle_t *b)
{
    CHECK(c->i2c_port == 0 ? c->sda_io_num == 5 && c->scl_io_num == 6 : c->sda_io_num == 8 && c->scl_io_num == 9);
    bus_handles[c->i2c_port] = c->i2c_port;
    *b = &bus_handles[c->i2c_port];
    return 0;
}
esp_err_t i2c_master_probe(i2c_master_bus_handle_t b, uint16_t a, int t)
{
    (void)t;
    fake_t *m = find_fake(*b, a);
    return m && m->answers ? 0 : -1;
}
esp_err_t i2c_master_bus_add_device(i2c_master_bus_handle_t b, const i2c_device_config_t *c, i2c_master_dev_handle_t *d)
{
    fake_t *m = find_fake(*b, c->device_address);
    CHECK(m != NULL);
    *d = (i2c_master_dev_handle_t)m;
    return 0;
}
esp_err_t i2c_master_bus_rm_device(i2c_master_dev_handle_t d) { (void)d; return 0; }
esp_err_t i2c_master_bus_reset(i2c_master_bus_handle_t b) { (void)b; return 0; }

static void sensor_reset(void)
{
    memset(f->reg, 0, sizeof f->reg);
    f->reg[LSM6DSV16X_WHO_AM_I] = 0x70;
    f->reg[LSM6DSV16X_CTRL3] = 0x44;
    f->fifo_n = 0;
    f->fifo_overrun = false;
    f->tick_zero_us = now_us;
}

esp_err_t i2c_master_multi_buffer_transmit(i2c_master_dev_handle_t d, i2c_master_transmit_multi_buffer_info_t *p,
                                           size_t n, int timeout)
{
    (void)timeout;
    f = (fake_t *)d;
    if (!f->answers) return -1;
    CHECK(n == 2 && p[0].buffer_size == 1);
    pass(25.0 * (2 + p[1].buffer_size));
    for (size_t i = 0; i < p[1].buffer_size; i++) {
        uint8_t r = (uint8_t)(p[0].write_buffer[0] + i);
        f->reg[r] = p[1].write_buffer[i];
        if (r == LSM6DSV16X_FUNC_CFG_ACCESS && (f->reg[r] & 0x04)) sensor_reset();
        if (r == LSM6DSV16X_CTRL1) f->next_sample_us = now_us + 500;
        if (r == LSM6DSV16X_FIFO_CTRL4 && (f->reg[r] & 7) == 0) { f->fifo_n = 0; f->fifo_overrun = false; }
    }
    return 0;
}

esp_err_t i2c_master_transmit_receive(i2c_master_dev_handle_t d, const uint8_t *out, size_t out_size, uint8_t *in,
                                      size_t in_size, int timeout)
{
    (void)timeout;
    f = (fake_t *)d;
    if (!f->answers) return -1;
    CHECK(out_size == 1);
    pass(25.0 * 3);
    if (out[0] == LSM6DSV16X_FIFO_DATA_OUT_TAG) {
        CHECK(in_size % 7 == 0 && (int)in_size / 7 <= f->fifo_n);
        int words = (int)in_size / 7;
        memcpy(in, f->fifo, in_size);
        memmove(f->fifo[0], f->fifo[words], (size_t)(f->fifo_n - words) * 7);
        f->fifo_n -= words;
    } else {
        uint32_t ticks = f->reg[LSM6DSV16X_FUNCTIONS_ENABLE] & 0x40 ? (uint32_t)((now_us - f->tick_zero_us) / US_PER_TICK) : 0;
        memcpy(&f->reg[LSM6DSV16X_TIMESTAMP0], &ticks, 4);
        f->reg[LSM6DSV16X_FIFO_STATUS1] = (uint8_t)f->fifo_n;
        f->reg[LSM6DSV16X_FIFO_STATUS2] = (uint8_t)(f->fifo_n >> 8 | (f->fifo_overrun ? 0x40 : 0));
        if (out[0] == LSM6DSV16X_FIFO_STATUS1) f->fifo_overrun = false;
        memcpy(in, &f->reg[out[0]], in_size);
    }
    pass(25.0 * in_size);
    return 0;
}

// All sensors of the sleeve for one minute, read in turn like in main.c.
static void a_minute_at(int hz)
{
    static imu_sample_t s[64];
    long total[POINTS] = { 0 }, last[POINTS];
    double worst = 0;
    for (int p = 0; p < POINTS; p++) {
        CHECK(imu_set_rate(p, hz));
        CHECK((fakes[p].reg[LSM6DSV16X_CTRL1] & 0x0F) == (fakes[p].reg[LSM6DSV16X_CTRL2] & 0x0F)); // both at one rate
        last[p] = -1;
    }
    double start = now_us;
    while (now_us - start < 60e6) {
        for (int p = 0; p < POINTS; p++) {
            bool lost;
            int n = imu_read(p, s, 64, &lost);
            CHECK(n >= 0 && n < 64 && !lost);
            for (int i = 0; i < n; i++, total[p]++) {
                long number = (uint16_t)s[i].s.gx | (long)(uint16_t)s[i].s.gy << 16;
                CHECK(last[p] < 0 || number == last[p] + 1);
                CHECK(s[i].s.az == (int16_t)~number && s[i].s.gz == p && s[i].s.ax == 1);
                last[p] = number;
                double error = fabs(s[i].board_us - fakes[p].true_us[number]);
                if (error > worst) worst = error;
            }
        }
        vTaskDelay(10);
    }
    printf("%d sensors at %d Hz: %ld samples each in a minute, worst time error %.0f us\n", POINTS, hz, total[0], worst);
    for (int p = 0; p < POINTS; p++) CHECK(fabs(total[p] - 60 * hz / 1.02) < hz * 0.5);
    CHECK(worst < 150);
}

int main(void)
{
    static const int where[3][2] = { { 0, 0x6B }, { 1, 0x6A }, { 1, 0x6B } };
    for (int p = 0; p < POINTS; p++) {
        fakes[p].bus = where[p][0];
        fakes[p].address = 0x33;
        fakes[p].answers = true;
        f = &fakes[p];
        sensor_reset();
    }
    CHECK(!imu_start(0));
    for (int p = 0; p < POINTS; p++) fakes[p].address = where[p][1];
#if POINTS == 3
    // The upper arm is missing. The forearm on the same bus must not be taken for it.
    fakes[POINT_UPPER_ARM].answers = false;
    CHECK(!imu_start(POINT_UPPER_ARM));
    CHECK(imu_start(POINT_FOREARM));
    fakes[POINT_UPPER_ARM].answers = true;
#else
    // Alone on the bus, the other address is fine too.
    fakes[0].address = 0x6A;
#endif
    for (int p = 0; p < POINTS; p++) {
        CHECK(imu_start(p));
        CHECK((fakes[p].reg[LSM6DSV16X_CTRL8] & 3) == 3);
        CHECK((fakes[p].reg[LSM6DSV16X_CTRL6] & 0x0F) == 0x0C); // 4000 dps
        CHECK(!imu_set_rate(p, 100));
    }
    a_minute_at(120);
    a_minute_at(240);
    a_minute_at(480);
    if (POINTS == 1) a_minute_at(960);
    else CHECK(!imu_rate_ok(960) && !imu_set_rate(0, 960));

    // Read too late: the samples that are left are still right, and the caller hears about it.
    static imu_sample_t s[64];
    bool lost;
    vTaskDelay(1000);
    imu_read(0, s, 64, &lost);
    CHECK(lost);

    // A loose wire on one point, and then that sensor starts again with a clock from zero.
    fakes[0].answers = false;
    vTaskDelay(150);
    CHECK(imu_read(0, s, 64, &lost) == -1);
    CHECK(!imu_start(0));
    for (int p = 1; p < POINTS; p++) CHECK(imu_read(p, s, 64, &lost) >= 0);
    fakes[0].answers = true;
    CHECK(imu_start(0));
    // The others waited while that one started, so they can have lost samples. They say so, and go on.
    for (int p = 1; p < POINTS; p++) CHECK(imu_read(p, s, 64, &lost) >= 0);
    a_minute_at(240);

    CHECK(fabsf(imu_accel_g(2049) - 1) < 0.001f);
    printf("%d checks, %d failed\n", checks, failures);
    return failures != 0;
}
