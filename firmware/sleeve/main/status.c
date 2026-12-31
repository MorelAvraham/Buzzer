#include "status.h"

#define STATUS_OPCODE 0x21
#define STATUS_FORMAT 1

void status_report_encode(uint8_t out[STATUS_REPORT_BYTES], const status_report_t *r)
{
    uint8_t *p = out;
    *p++ = STATUS_OPCODE;
    *p++ = STATUS_FORMAT;
    *p++ = r->major;
    *p++ = r->minor;
    *p++ = r->patch;
    *p++ = r->points;
    *p++ = r->sensors;
    *p++ = (uint8_t)r->rate_hz;
    *p++ = (uint8_t)(r->rate_hz >> 8);
    for (int i = 0; i < STATUS_REPORT_POINTS; i++) {
        uint16_t n = r->dropped[i] > 0xFFFF ? 0xFFFF : (uint16_t)r->dropped[i];
        *p++ = (uint8_t)n;
        *p++ = (uint8_t)(n >> 8);
    }
    for (int i = 0; i < STATUS_REPORT_POINTS; i++) *p++ = r->overruns[i] > 0xFF ? 0xFF : (uint8_t)r->overruns[i];
}

void status_version(const char *text, uint8_t *major, uint8_t *minor, uint8_t *patch)
{
    uint8_t *parts[3] = { major, minor, patch };
    for (int i = 0; i < 3; i++) {
        unsigned n = 0;
        while (*text >= '0' && *text <= '9') {
            if (n <= 255) n = n * 10 + (unsigned)(*text - '0');
            text++;
        }
        *parts[i] = n > 255 ? 255 : (uint8_t)n;
        // Only a point leads to the next part. "1.2-beta" is 1.2.0.
        if (*text == '.') text++;
        else text = "";
    }
}
