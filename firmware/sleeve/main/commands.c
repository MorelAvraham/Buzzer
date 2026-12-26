#include "commands.h"

static uint16_t get16(const uint8_t *p) { return (uint16_t)(p[0] | (p[1] << 8)); }
static uint32_t get32(const uint8_t *p) { return get16(p) | ((uint32_t)get16(p + 2) << 16); }

command_t command_parse(const uint8_t *data, size_t size)
{
    command_t c = { .type = CMD_UNKNOWN };
    if (size == 0) return c;
    if (data[0] == 0x01 && size == 3) {
        c.type = CMD_START;
        c.rate_hz = get16(data + 1);
    } else if (data[0] == 0x02 && size == 1) {
        c.type = CMD_STOP;
    } else if (data[0] == 0x10 && size == 5) {
        c.type = CMD_VIBRATE;
        c.point = data[1];
        c.duration_ms = get16(data + 2);
        c.strength = data[4];
    } else if (data[0] == 0x20 && size == 5) {
        c.type = CMD_PING;
        c.phone_ms = get32(data + 1);
    }
    return c;
}

void command_ping_reply(uint8_t out[PING_REPLY_BYTES], uint32_t phone_ms, uint32_t board_us)
{
    out[0] = 0x20;
    for (int i = 0; i < 4; i++) {
        out[1 + i] = (uint8_t)(phone_ms >> (8 * i));
        out[5 + i] = (uint8_t)(board_us >> (8 * i));
    }
}
