// The commands that the phone writes to Control, see firmware/README.md. No hardware here.
#pragma once

#include <stddef.h>
#include <stdint.h>

typedef enum { CMD_UNKNOWN, CMD_START, CMD_STOP, CMD_VIBRATE, CMD_PING } command_type_t;

typedef struct {
    command_type_t type;
    uint16_t rate_hz;                                         // CMD_START
    uint8_t point; uint16_t duration_ms; uint8_t strength;    // CMD_VIBRATE
    uint32_t phone_ms;                                        // CMD_PING
} command_t;

#define PING_REPLY_BYTES 9

command_t command_parse(const uint8_t *data, size_t size);

// The reply to a ping: 0x20, the phone time from the request, the board time when it was read.
void command_ping_reply(uint8_t out[PING_REPLY_BYTES], uint32_t phone_ms, uint32_t board_us);
