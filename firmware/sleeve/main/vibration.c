#include "vibration.h"

#include "driver/ledc.h"
#include "esp_log.h"
#include "esp_timer.h"

#include "points.h"

static const char *TAG = "vibration";

#if POINTS == 3
static const int pins[POINTS] = { MOTOR_HAND, MOTOR_FOREARM, MOTOR_UPPER_ARM };
static esp_timer_handle_t timers[POINTS];

static void set(int point, uint32_t duty)
{
    ledc_set_duty(LEDC_LOW_SPEED_MODE, (ledc_channel_t)point, duty);
    ledc_update_duty(LEDC_LOW_SPEED_MODE, (ledc_channel_t)point);
}

static void time_is_up(void *arg) { set((int)(intptr_t)arg, 0); }

void vibration_start(void)
{
    // 20 kHz, above what people hear.
    ledc_timer_config_t timer = {
        .speed_mode = LEDC_LOW_SPEED_MODE,
        .duty_resolution = LEDC_TIMER_8_BIT,
        .timer_num = LEDC_TIMER_0,
        .freq_hz = 20000,
        .clk_cfg = LEDC_AUTO_CLK,
    };
    ESP_ERROR_CHECK(ledc_timer_config(&timer));
    for (int i = 0; i < POINTS; i++) {
        ledc_channel_config_t channel = {
            .gpio_num = pins[i],
            .speed_mode = LEDC_LOW_SPEED_MODE,
            .channel = (ledc_channel_t)i,
            .timer_sel = LEDC_TIMER_0,
            .duty = 0,
        };
        ESP_ERROR_CHECK(ledc_channel_config(&channel));
        esp_timer_create_args_t args = { .callback = time_is_up, .arg = (void *)(intptr_t)i, .name = "motor" };
        ESP_ERROR_CHECK(esp_timer_create(&args, &timers[i]));
    }
}

void vibration_run(uint8_t point, uint16_t duration_ms, uint8_t strength)
{
    if (point >= POINTS) {
        ESP_LOGW(TAG, "there is no motor %u", point);
        return;
    }
    if (duration_ms > VIBRATION_MAX_MS) duration_ms = VIBRATION_MAX_MS;
    esp_timer_stop(timers[point]); // an error here only says that it was not running
    if (duration_ms == 0 || strength == 0) {
        set(point, 0);
        return;
    }
    // The timer first. If it does not start the motor stays off, so it can never run on.
    if (esp_timer_start_once(timers[point], duration_ms * 1000ULL) != ESP_OK) {
        set(point, 0);
        return;
    }
    set(point, strength);
}

void vibration_stop_all(void)
{
    for (int i = 0; i < POINTS; i++) vibration_run((uint8_t)i, 0, 0);
}
#else
void vibration_start(void) {}
void vibration_run(uint8_t point, uint16_t duration_ms, uint8_t strength)
{
    ESP_LOGW(TAG, "this is the stage 1 build, it has no motors");
}
void vibration_stop_all(void) {}
#endif
