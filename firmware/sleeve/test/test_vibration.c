// Runs main/vibration.c with made up timers and pins.
#include <stdbool.h>
#include <stdio.h>

#include "esp_stubs.h"
#include "points.h"
#include "vibration.h"

static int checks, failures;
#define CHECK(x) \
    do { \
        checks++; \
        if (!(x)) { failures++; printf("%s:%d failed: %s\n", __FILE__, __LINE__, #x); } \
    } while (0)

static double now_ms;
static struct { void (*callback)(void *); void *arg; double end_ms; } timers[8];
static int made, pin[8], ids[8];
static uint32_t asked[8], duty[8];
static bool timer_works = true;

esp_err_t esp_timer_create(const esp_timer_create_args_t *a, esp_timer_handle_t *t)
{
    timers[made].callback = a->callback;
    timers[made].arg = a->arg;
    timers[made].end_ms = -1;
    ids[made] = made;
    *t = &ids[made++];
    return 0;
}
esp_err_t esp_timer_start_once(esp_timer_handle_t t, uint64_t us)
{
    if (!timer_works) return -1;
    timers[*t].end_ms = now_ms + us / 1000.0;
    return 0;
}
esp_err_t esp_timer_stop(esp_timer_handle_t t) { timers[*t].end_ms = -1; return 0; }
esp_err_t ledc_timer_config(const ledc_timer_config_t *c) { (void)c; return 0; }
esp_err_t ledc_channel_config(const ledc_channel_config_t *c) { pin[c->channel] = c->gpio_num; duty[c->channel] = c->duty; return 0; }
esp_err_t ledc_set_duty(int m, ledc_channel_t c, uint32_t d) { (void)m; asked[c] = d; return 0; }
esp_err_t ledc_update_duty(int m, ledc_channel_t c) { (void)m; duty[c] = asked[c]; return 0; }

static void pass(int ms)
{
    for (int i = 0; i < ms; i++) {
        now_ms++;
        for (int k = 0; k < made; k++) {
            if (timers[k].end_ms >= 0 && timers[k].end_ms <= now_ms) {
                timers[k].end_ms = -1;
                timers[k].callback(timers[k].arg);
            }
        }
    }
}

int main(void)
{
    vibration_start();
    CHECK(pin[POINT_HAND] == 1 && pin[POINT_FOREARM] == 2 && pin[POINT_UPPER_ARM] == 4);
    CHECK(duty[0] == 0 && duty[1] == 0 && duty[2] == 0);

    vibration_run(POINT_FOREARM, 200, 180);
    CHECK(duty[1] == 180 && duty[0] == 0 && duty[2] == 0);
    pass(199);
    CHECK(duty[1] == 180);
    pass(1);
    CHECK(duty[1] == 0);

    // A second command starts the time again.
    vibration_run(POINT_HAND, 100, 255);
    pass(80);
    vibration_run(POINT_HAND, 100, 90);
    pass(80);
    CHECK(duty[0] == 90);
    pass(20);
    CHECK(duty[0] == 0);

    // Never longer than the limit.
    vibration_run(POINT_UPPER_ARM, 65535, 255);
    pass(VIBRATION_MAX_MS);
    CHECK(duty[2] == 0);

    vibration_run(POINT_HAND, 500, 255);
    vibration_run(POINT_HAND, 500, 0);
    CHECK(duty[0] == 0);

    // The phone went away.
    vibration_run(POINT_HAND, 500, 255);
    vibration_run(POINT_UPPER_ARM, 500, 255);
    vibration_stop_all();
    CHECK(duty[0] == 0 && duty[2] == 0);

    vibration_run(7, 100, 255); // no such point
    CHECK(duty[0] == 0 && duty[1] == 0 && duty[2] == 0);

    // Without a timer the motor would never stop, so it must not start.
    timer_works = false;
    vibration_run(POINT_HAND, 100, 255);
    CHECK(duty[0] == 0);

    printf("vibration: %d checks, %d failed\n", checks, failures);
    return failures != 0;
}
