#include "fifo_slots.h"

#include <string.h>

#define HAVE_ACCEL 1u
#define HAVE_GYRO 2u
#define HAVE_TIME 4u
#define HAVE_ALL (HAVE_ACCEL | HAVE_GYRO | HAVE_TIME)

void fifo_slots_reset(fifo_slots_t *f)
{
    memset(f, 0, sizeof *f);
    f->counter = -1;
}

static int16_t s16(const uint8_t *p) { return (int16_t)(p[0] | (p[1] << 8)); }

bool fifo_slots_add(fifo_slots_t *f, uint8_t tag, uint8_t counter, const uint8_t data[6])
{
    if (counter != f->counter) {
        // The words before the first full sample time do not count as missing.
        if (f->counter >= 0 && f->have != HAVE_ALL) f->incomplete++;
        f->counter = counter;
        f->have = 0;
    }
    unsigned before = f->have;
    switch (tag) {
    case FIFO_TAG_ACCEL:
        f->sample.ax = s16(data);
        f->sample.ay = s16(data + 2);
        f->sample.az = s16(data + 4);
        f->have |= HAVE_ACCEL;
        break;
    case FIFO_TAG_GYRO:
        f->sample.gx = s16(data);
        f->sample.gy = s16(data + 2);
        f->sample.gz = s16(data + 4);
        f->have |= HAVE_GYRO;
        break;
    case FIFO_TAG_TIMESTAMP:
        f->ticks = (uint32_t)data[0] | (uint32_t)data[1] << 8 | (uint32_t)data[2] << 16 | (uint32_t)data[3] << 24;
        f->have |= HAVE_TIME;
        break;
    default:
        return false;
    }
    return f->have == HAVE_ALL && before != HAVE_ALL;
}
