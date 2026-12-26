#include "imu.h"

#include "driver/i2c_master.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#include "fifo_slots.h"
#include "lsm6dsv16x_reg.h"
#include "timestamp.h"

#define I2C_HZ 400000
#define I2C_TIMEOUT_MS 50

#define FIFO_WORD 7        // a tag and 6 bytes
#define WORDS_PER_READ 32
#define WORDS_PER_SAMPLE 3 // accelerometer, gyroscope, timestamp
#define CLOCK_EVERY_US 100000
#define SETTLE_US 100000   // the first samples after a change of rate are not used

static const char *TAG = "imu";

typedef struct {
    int bus;
    uint8_t address;   // 0x6B is how the SparkFun boards come, 0x6A is with the address jumper changed
    uint8_t other;     // also looked for, 0 for none
    const char *name;
    const char *wires;
    i2c_master_dev_handle_t dev;
    stmdev_ctx_t ctx;
    timestamp_t clock_line;
    fifo_slots_t slots;
    int64_t last_clock_us;
    int64_t use_from_us;
    int64_t shortest_read_us;
} imu_t;

// The hand has a bus of its own. The forearm and the upper arm share the other one, so they need two addresses,
// and each is looked for only at its own. If not, a broken cable on one would make the other look like it.
static imu_t imus[POINTS] = {
    [POINT_HAND] = { .bus = 0, .address = 0x6B, .other = 0x6A, .name = "hand", .wires = "blue to D4 and yellow to D5" },
#if POINTS == 3
    [POINT_FOREARM] = { .bus = 1, .address = 0x6A, .name = "forearm",
                        .wires = "blue to D9 and yellow to D10, and the address jumper" },
    [POINT_UPPER_ARM] = { .bus = 1, .address = 0x6B, .name = "upper arm", .wires = "blue to D9 and yellow to D10" },
#endif
};

static const struct { int sda, scl; } bus_pins[2] = { { BUS0_SDA, BUS0_SCL }, { BUS1_SDA, BUS1_SCL } };
static i2c_master_bus_handle_t buses[2];

static int32_t bus_write(void *handle, uint8_t reg, const uint8_t *data, uint16_t len)
{
    imu_t *m = handle;
    uint8_t head[1] = { reg };
    i2c_master_transmit_multi_buffer_info_t parts[2] = {
        { .write_buffer = head, .buffer_size = 1 },
        { .write_buffer = (uint8_t *)data, .buffer_size = len },
    };
    return i2c_master_multi_buffer_transmit(m->dev, parts, 2, I2C_TIMEOUT_MS) == ESP_OK ? 0 : -1;
}

static int32_t bus_read(void *handle, uint8_t reg, uint8_t *data, uint16_t len)
{
    imu_t *m = handle;
    return i2c_master_transmit_receive(m->dev, &reg, 1, data, len, I2C_TIMEOUT_MS) == ESP_OK ? 0 : -1;
}

static void wait_ms(uint32_t ms) { vTaskDelay(pdMS_TO_TICKS(ms) + 1); }

float imu_accel_g(int16_t raw) { return lsm6dsv16x_from_fs16_to_mg(raw) / 1000.0f; }
float imu_gyro_dps(int16_t raw) { return lsm6dsv16x_from_fs4000_to_mdps(raw) / 1000.0f; }

static bool find_sensor(imu_t *m)
{
    uint8_t addresses[2] = { m->address, m->other };
    for (int i = 0; i < 2; i++) {
        if (addresses[i] == 0 || i2c_master_probe(buses[m->bus], addresses[i], I2C_TIMEOUT_MS) != ESP_OK) continue;
        i2c_device_config_t conf = {
            .dev_addr_length = I2C_ADDR_BIT_LEN_7,
            .device_address = addresses[i],
            .scl_speed_hz = I2C_HZ,
        };
        if (i2c_master_bus_add_device(buses[m->bus], &conf, &m->dev) != ESP_OK) continue;
        uint8_t id = 0;
        if (lsm6dsv16x_get_device_id(&m->ctx, &id) == 0) {
            ESP_LOGI(TAG, "%s: WHO_AM_I at address 0x%02X is 0x%02X, an LSM6DSV16X says 0x%02X", m->name, addresses[i],
                     id, LSM6DSV16X_ID);
            if (id == LSM6DSV16X_ID) return true;
        }
        i2c_master_bus_rm_device(m->dev);
        m->dev = NULL;
    }
    return false;
}

static bool start_bus(int i)
{
    if (buses[i] != NULL) return true;
    i2c_master_bus_config_t conf = {
        .i2c_port = i,
        .sda_io_num = bus_pins[i].sda,
        .scl_io_num = bus_pins[i].scl,
        .clk_source = I2C_CLK_SRC_DEFAULT,
        .glitch_ignore_cnt = 7,
        .flags.enable_internal_pullup = true, // the SparkFun boards have their own, this only helps
    };
    if (i2c_new_master_bus(&conf, &buses[i]) == ESP_OK) return true;
    buses[i] = NULL;
    ESP_LOGE(TAG, "I2C bus %d did not start", i);
    return false;
}

bool imu_start(int point)
{
    imu_t *m = &imus[point];
    if (!start_bus(m->bus)) return false;
    m->ctx = (stmdev_ctx_t){ .write_reg = bus_write, .read_reg = bus_read, .mdelay = wait_ms, .handle = m };
    if (m->dev != NULL) {
        i2c_master_bus_rm_device(m->dev);
        m->dev = NULL;
        i2c_master_bus_reset(buses[m->bus]);
    }
    if (!find_sensor(m)) {
        ESP_LOGE(TAG, "%s: no sensor. Check red to 3V3, black to GND, %s", m->name, m->wires);
        return false;
    }

    // The sensor clock starts from zero again.
    timestamp_reset(&m->clock_line);
    m->shortest_read_us = 0;
    int32_t err = lsm6dsv16x_sw_por(&m->ctx);
    wait_ms(10);
    // A register keeps both of its bytes from the same moment.
    err |= lsm6dsv16x_set_block_data_update(&m->ctx, 1);
    // The widest ranges, so a hard snap or the tap on the ball does not clip. To be made smaller after
    // the first real recordings.
    err |= lsm6dsv16x_set_xl_full_scale(&m->ctx, LSM6DSV16X_16g);
    err |= lsm6dsv16x_set_gy_full_scale(&m->ctx, LSM6DSV16X_4000dps);
    err |= lsm6dsv16x_set_xl_mode(&m->ctx, LSM6DSV16X_XL_HIGH_PERFORMANCE_MD);
    err |= lsm6dsv16x_set_gy_mode(&m->ctx, LSM6DSV16X_GY_HIGH_PERFORMANCE_MD);
    err |= lsm6dsv16x_set_timestamp(&m->ctx, 1);
    err |= lsm6dsv16x_set_fifo_timestamp_batch(&m->ctx, LSM6DSV16X_TMSTMP_DEC_1);
    if (err != 0) ESP_LOGE(TAG, "%s: the sensor was found but could not be set up", m->name);
    return err == 0;
}

// Reads the sensor clock and the board clock together. Skips the pair if something interrupted the read.
static bool read_clocks(imu_t *m)
{
    uint32_t ticks;
    int64_t before = esp_timer_get_time();
    if (lsm6dsv16x_get_timestamp_raw(&m->ctx, &ticks) != 0) return false;
    int64_t after = esp_timer_get_time();
    int64_t took = after - before;
    if (m->shortest_read_us == 0 || took < m->shortest_read_us) m->shortest_read_us = took;
    if (took <= m->shortest_read_us * 3 / 2) timestamp_add(&m->clock_line, ticks, before + took / 2);
    m->last_clock_us = after;
    return true;
}

typedef struct {
    int hz;
    lsm6dsv16x_data_rate_t rate;
    lsm6dsv16x_fifo_xl_batch_t accel;
    lsm6dsv16x_fifo_gy_batch_t gyro;
} rate_row_t;

static const rate_row_t rates[] = {
    { 120, LSM6DSV16X_ODR_AT_120Hz, LSM6DSV16X_XL_BATCHED_AT_120Hz, LSM6DSV16X_GY_BATCHED_AT_120Hz },
    { 240, LSM6DSV16X_ODR_AT_240Hz, LSM6DSV16X_XL_BATCHED_AT_240Hz, LSM6DSV16X_GY_BATCHED_AT_240Hz },
    { 480, LSM6DSV16X_ODR_AT_480Hz, LSM6DSV16X_XL_BATCHED_AT_480Hz, LSM6DSV16X_GY_BATCHED_AT_480Hz },
    { 960, LSM6DSV16X_ODR_AT_960Hz, LSM6DSV16X_XL_BATCHED_AT_960Hz, LSM6DSV16X_GY_BATCHED_AT_960Hz },
};

static const rate_row_t *find_rate(int hz)
{
    for (int i = 0; i < sizeof rates / sizeof rates[0]; i++) {
        if (rates[i].hz == hz) return &rates[i];
    }
    return NULL;
}

bool imu_rate_ok(int rate_hz) { return find_rate(rate_hz) != NULL && (POINTS == 1 || rate_hz <= 480); }

bool imu_set_rate(int point, int rate_hz)
{
    imu_t *m = &imus[point];
    const rate_row_t *r = find_rate(rate_hz);
    if (r == NULL || !imu_rate_ok(rate_hz)) return false;
    // Bypass mode empties the FIFO.
    int32_t err = lsm6dsv16x_set_fifo_mode(&m->ctx, LSM6DSV16X_BYPASS_MODE);
    err |= lsm6dsv16x_set_xl_data_rate(&m->ctx, r->rate);
    err |= lsm6dsv16x_set_gy_data_rate(&m->ctx, r->rate);
    err |= lsm6dsv16x_set_fifo_xl_batch(&m->ctx, r->accel);
    err |= lsm6dsv16x_set_fifo_gy_batch(&m->ctx, r->gyro);

    // After a start the line between the clocks needs a few readings that are not too close together. Later it is
    // there already, and a wait here would let the FIFO of the other sensors run over.
    for (int i = 0; i < 2 && !timestamp_ready(&m->clock_line); i++) {
        for (int k = 0; k < 8; k++) {
            if (!read_clocks(m)) err = -1;
            wait_ms(20);
        }
    }
    fifo_slots_reset(&m->slots);
    err |= lsm6dsv16x_set_fifo_mode(&m->ctx, LSM6DSV16X_STREAM_MODE);
    m->use_from_us = esp_timer_get_time() + SETTLE_US;
    if (err != 0) ESP_LOGE(TAG, "%s: the rate could not be set to %d", m->name, rate_hz);
    return err == 0;
}

int imu_read(int point, imu_sample_t *out, int max, bool *lost)
{
    imu_t *m = &imus[point];
    static uint8_t words[WORDS_PER_READ * FIFO_WORD];
    *lost = false;
    if (esp_timer_get_time() - m->last_clock_us > CLOCK_EVERY_US && !read_clocks(m)) return -1;

    lsm6dsv16x_fifo_status_t status;
    if (lsm6dsv16x_get_fifo_status(&m->ctx, &status) != 0) return -1;
    if (status.fifo_ovr) *lost = true;

    int left = status.fifo_level;
    int got = 0;
    // A word can complete one sample at most, so stop before there could be more than fit.
    while (left > 0 && got + WORDS_PER_READ / WORDS_PER_SAMPLE + 1 < max) {
        int n = left < WORDS_PER_READ ? left : WORDS_PER_READ;
        // One long read: after the last byte of a word the sensor goes on with the next word.
        if (lsm6dsv16x_read_reg(&m->ctx, LSM6DSV16X_FIFO_DATA_OUT_TAG, words, n * FIFO_WORD) != 0) return -1;
        for (int i = 0; i < n; i++) {
            const uint8_t *w = &words[i * FIFO_WORD];
            if (!fifo_slots_add(&m->slots, w[0] >> 3, (w[0] >> 1) & 0x3, w + 1)) continue;
            int64_t us = timestamp_to_board_us(&m->clock_line, m->slots.ticks);
            if (us < m->use_from_us) continue;
            out[got++] = (imu_sample_t){ .s = m->slots.sample, .board_us = us };
        }
        left -= n;
    }
    return got;
}
