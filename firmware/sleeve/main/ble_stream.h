// The Bluetooth side of the sleeve, see firmware/README.md.
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

void ble_stream_start(void);

bool ble_stream_connected(void);

// The sample rate the phone asked for, or 0 when it does not want data.
int ble_stream_wanted_rate(void);

// The size of the packets that fit the connection.
int ble_stream_mtu(void);

// Sends one sensor packet. Returns false if it was dropped, for example because the link is too slow.
bool ble_stream_send(const uint8_t *packet, size_t size);

// Sends the status report of status.h. Returns false if the phone does not listen to Status.
bool ble_stream_send_status(const uint8_t *report, size_t size);
