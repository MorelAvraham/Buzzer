idf_component_register(
    SRCS "main.c" "imu.c" "ble_stream.c" "packet.c" "commands.c" "timestamp.c" "fifo_slots.c" "vibration.c" "status.c"
    INCLUDE_DIRS "."
    REQUIRES bt nvs_flash esp_system esp_timer esp_driver_i2c esp_driver_gpio esp_driver_ledc esp_app_format lsm6dsv16x
)
