// Buzzer sleeve: motion sensors, sent to the phone over Bluetooth, and motors that the phone switches on.
// Stage 1 is one sensor on the hand. Stage 2 is three sensors and three motors, see points.h.
//
// Without a phone the board prints the sensor values once a second, so the wiring can be checked over USB.

#include <stdbool.h>

#include "driver/gpio.h"
#include "esp_app_desc.h"
#include "esp_log.h"
#include "esp_task_wdt.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "nvs_flash.h"

#include "ble_stream.h"
#include "imu.h"
#include "packet.h"
#include "points.h"
#include "status.h"
#include "vibration.h"

#define PIN_LED 21 // the user light of the XIAO, on when the pin is low
#define IDLE_RATE_HZ 120
#define READ_EVERY_MS 10
#define MAX_READ 64
#define TRY_AGAIN_US 2000000
#define REPORT_EVERY_US 1000000

static const char *TAG = "sleeve";
static volatile bool sensor_ok[POINTS];
static const char *const names[] = { "hand", "forearm", "upper arm" };

typedef struct {
    int point;
    imu_sample_t samples[PACKET_MAX_SAMPLES];
    int n;
    uint16_t seq; // every point counts its own packets
    int rate_hz;  // of the stream, 0 when nothing is sent
    int sensor_hz;
    uint32_t sent, dropped, overruns, total;
    int64_t printed_us, try_us;
} stream_t;

static stream_t streams[POINTS];

// Light: fast blinks when a sensor is missing, a short blink every 2 s while waiting, on while a phone is connected.
static void light_task(void *arg)
{
    gpio_config_t conf = { .pin_bit_mask = 1ULL << PIN_LED, .mode = GPIO_MODE_OUTPUT };
    gpio_config(&conf);
    for (int tick = 0;; tick++) {
        bool all = true;
        for (int i = 0; i < POINTS; i++) all = all && sensor_ok[i];
        bool on = !all ? tick % 2 == 0 : ble_stream_connected() ? true : tick % 20 == 0;
        gpio_set_level(PIN_LED, on ? 0 : 1);
        vTaskDelay(pdMS_TO_TICKS(100));
    }
}

// Sends the samples that are waiting. A packet that cannot be sent still uses up a number, so the phone
// sees the gap and counts it as lost.
static void flush(stream_t *s)
{
    if (s->n == 0) return;
    int64_t first = s->samples[0].board_us;
    int64_t last = s->samples[s->n - 1].board_us;
    int64_t dt = s->n > 1 ? (last - first + (s->n - 1) / 2) / (s->n - 1) : 1000000 / s->rate_hz;
    sample_t raw[PACKET_MAX_SAMPLES];
    for (int i = 0; i < s->n; i++) raw[i] = s->samples[i].s;
    uint8_t packet[PACKET_MAX_BYTES];
    size_t size = packet_encode(packet, (uint8_t)s->point, s->seq++, (uint32_t)first, (uint16_t)dt, ACCEL_CODE_16G,
                                GYRO_CODE_4000DPS, raw, s->n);
    if (size > 0 && ble_stream_send(packet, size)) s->sent++;
    else s->dropped++;
    s->n = 0;
}

static void add(stream_t *s, const imu_sample_t *sample)
{
    if (s->n > 0) {
        // One packet holds samples that are evenly spaced. After a hole a new one starts.
        int64_t gap = sample->board_us - s->samples[s->n - 1].board_us;
        if (gap > 1500000 / s->rate_hz) {
            flush(s);
            s->seq++;
        }
    }
    s->samples[s->n++] = *sample;
    int batch = packet_batch(s->rate_hz, ble_stream_mtu());
    if (batch == 0) s->n = 0; // the MTU is still too small for one sample
    else if (s->n >= batch) flush(s);
}

// One round for one point.
static void serve(stream_t *s)
{
    static imu_sample_t samples[MAX_READ];
    int64_t now = esp_timer_get_time();
    if (!sensor_ok[s->point]) {
        if (now < s->try_us) return;
        s->sensor_hz = 0;
        s->n = 0;
        // A missing sensor must not hold up the others for long, so it is tried only now and then.
        sensor_ok[s->point] = imu_start(s->point);
        s->try_us = esp_timer_get_time() + TRY_AGAIN_US;
        if (!sensor_ok[s->point]) return;
    }
    int wanted = ble_stream_wanted_rate();
    int target = wanted > 0 ? wanted : IDLE_RATE_HZ;
    bool streaming = wanted > 0;
    if (target != s->sensor_hz || (streaming && s->rate_hz == 0)) {
        sensor_ok[s->point] = imu_set_rate(s->point, target);
        s->sensor_hz = target;
        s->n = 0;
        s->rate_hz = streaming ? target : 0;
        s->sent = s->dropped = s->overruns = s->total = 0;
        s->printed_us = esp_timer_get_time();
        return;
    }
    if (!streaming && s->rate_hz != 0) {
        ESP_LOGI(TAG, "%s: sent %lu packets, dropped %lu", names[s->point], (unsigned long)s->sent,
                 (unsigned long)s->dropped);
        s->rate_hz = 0;
        s->n = 0;
    }

    bool lost;
    int n = imu_read(s->point, samples, MAX_READ, &lost);
    if (n < 0) {
        ESP_LOGE(TAG, "%s: the sensor stopped answering, starting it again", names[s->point]);
        sensor_ok[s->point] = false;
        s->try_us = 0;
        return;
    }
    if (lost) {
        s->overruns++;
        ESP_LOGW(TAG, "%s: samples were lost, they were read too late", names[s->point]);
    }
    s->total += n;
    if (streaming) {
        for (int i = 0; i < n; i++) add(s, &samples[i]);
    }

    now = esp_timer_get_time();
    if (now - s->printed_us >= 1000000 && n > 0) {
        const sample_t *v = &samples[n - 1].s;
        ESP_LOGI(TAG, "%s %s %3lu samples/s  accel %6.2f %6.2f %6.2f g  gyro %7.1f %7.1f %7.1f dps", names[s->point],
                 streaming ? "sending" : "waiting", (unsigned long)(s->total * 1000000LL / (now - s->printed_us)),
                 imu_accel_g(v->ax), imu_accel_g(v->ay), imu_accel_g(v->az), imu_gyro_dps(v->gx),
                 imu_gyro_dps(v->gy), imu_gyro_dps(v->gz));
        s->total = 0;
        s->printed_us = now;
    }
}

// Tells the phone what the board knows and the phone cannot see: the version, which sensors answer, and
// what was lost on the board before it reached Bluetooth.
static void report(void)
{
    status_report_t r = { .points = POINTS, .rate_hz = (uint16_t)ble_stream_wanted_rate() };
    status_version(esp_app_get_description()->version, &r.major, &r.minor, &r.patch);
    for (int i = 0; i < POINTS; i++) {
        if (sensor_ok[i]) r.sensors |= (uint8_t)(1u << i);
        r.dropped[i] = streams[i].dropped;
        r.overruns[i] = streams[i].overruns;
    }
    uint8_t bytes[STATUS_REPORT_BYTES];
    status_report_encode(bytes, &r);
    ble_stream_send_status(bytes, sizeof bytes);
}

static void sensor_task(void *arg)
{
    for (int i = 0; i < POINTS; i++) streams[i].point = i;
    // If this task ever hangs, the board starts again by itself. On an arm nobody can press the button.
    esp_task_wdt_add(NULL);
    int64_t reported_us = 0;
    for (;;) {
        for (int i = 0; i < POINTS; i++) serve(&streams[i]);
        int64_t now = esp_timer_get_time();
        if (now - reported_us >= REPORT_EVERY_US) {
            report();
            reported_us = now;
        }
        esp_task_wdt_reset();
        vTaskDelay(pdMS_TO_TICKS(READ_EVERY_MS));
    }
}

void app_main(void)
{
    ESP_LOGI(TAG, "Buzzer sleeve firmware %s", esp_app_get_description()->version);
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        err = nvs_flash_init();
    }
    ESP_ERROR_CHECK(err);
    vibration_start(); // first, so the motors are off
    ble_stream_start();
    xTaskCreate(light_task, "light", 2560, NULL, 1, NULL);
    // Bluetooth runs on core 0, so the sensor gets core 1 for itself.
    xTaskCreatePinnedToCore(sensor_task, "sensor", 6144, NULL, 10, NULL, 1);
}
