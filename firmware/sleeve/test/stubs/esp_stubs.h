// The few ESP-IDF names that main/imu.c uses, so it can run on a laptop against a made up sensor.
#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef int esp_err_t;
#define ESP_OK 0
#define ESP_LOGI(tag, ...) ((void)(tag))
#define ESP_LOGE(tag, ...) ((void)(tag))
#define ESP_LOGW(tag, ...) ((void)(tag))

typedef int i2c_master_bus_handle_t_; typedef i2c_master_bus_handle_t_ *i2c_master_bus_handle_t;
typedef int *i2c_master_dev_handle_t;
#define I2C_NUM_0 0
#define I2C_CLK_SRC_DEFAULT 0
#define I2C_ADDR_BIT_LEN_7 0
typedef struct {
    int i2c_port, sda_io_num, scl_io_num, clk_source, glitch_ignore_cnt;
    struct { bool enable_internal_pullup; } flags;
} i2c_master_bus_config_t;
typedef struct { int dev_addr_length, device_address, scl_speed_hz; } i2c_device_config_t;
typedef struct { uint8_t *write_buffer; size_t buffer_size; } i2c_master_transmit_multi_buffer_info_t;

esp_err_t i2c_new_master_bus(const i2c_master_bus_config_t *c, i2c_master_bus_handle_t *bus);
esp_err_t i2c_master_probe(i2c_master_bus_handle_t bus, uint16_t address, int timeout);
esp_err_t i2c_master_bus_add_device(i2c_master_bus_handle_t b, const i2c_device_config_t *c, i2c_master_dev_handle_t *d);
esp_err_t i2c_master_bus_rm_device(i2c_master_dev_handle_t d);
esp_err_t i2c_master_bus_reset(i2c_master_bus_handle_t b);
esp_err_t i2c_master_multi_buffer_transmit(i2c_master_dev_handle_t d, i2c_master_transmit_multi_buffer_info_t *p,
                                           size_t n, int timeout);
esp_err_t i2c_master_transmit_receive(i2c_master_dev_handle_t d, const uint8_t *out, size_t out_size, uint8_t *in,
                                      size_t in_size, int timeout);

int64_t esp_timer_get_time(void);
typedef struct { void (*callback)(void *); void *arg; const char *name; } esp_timer_create_args_t;
typedef int *esp_timer_handle_t;
esp_err_t esp_timer_create(const esp_timer_create_args_t *args, esp_timer_handle_t *timer);
esp_err_t esp_timer_start_once(esp_timer_handle_t timer, uint64_t us);
esp_err_t esp_timer_stop(esp_timer_handle_t timer);

#define ESP_ERROR_CHECK(x) ((void)(x))
typedef int ledc_channel_t;
enum { LEDC_LOW_SPEED_MODE, LEDC_TIMER_0 = 0, LEDC_AUTO_CLK = 0, LEDC_TIMER_8_BIT = 8 };
typedef struct { int speed_mode, duty_resolution, timer_num, freq_hz, clk_cfg; } ledc_timer_config_t;
typedef struct { int gpio_num, speed_mode, channel, timer_sel, duty; } ledc_channel_config_t;
esp_err_t ledc_timer_config(const ledc_timer_config_t *c);
esp_err_t ledc_channel_config(const ledc_channel_config_t *c);
esp_err_t ledc_set_duty(int mode, ledc_channel_t channel, uint32_t duty);
esp_err_t ledc_update_duty(int mode, ledc_channel_t channel);
#define pdMS_TO_TICKS(ms) (ms)
void vTaskDelay(uint32_t ticks);
