#include "timestamp.h"

#include <math.h>
#include <string.h>

void timestamp_reset(timestamp_t *t) { memset(t, 0, sizeof *t); }

bool timestamp_ready(const timestamp_t *t) { return t->count >= 4 && t->us_per_tick > 0; }

void timestamp_add(timestamp_t *t, uint32_t ticks, int64_t board_us)
{
    t->ticks[t->next] = ticks;
    t->board_us[t->next] = board_us;
    t->next = (t->next + 1) % TIMESTAMP_PAIRS;
    if (t->count < TIMESTAMP_PAIRS) t->count++;

    // Differences from the newest pair stay small, so the counter may wrap.
    double mean_x = 0, mean_y = 0;
    for (int i = 0; i < t->count; i++) {
        mean_x += (int32_t)(t->ticks[i] - ticks);
        mean_y += (double)(t->board_us[i] - board_us);
    }
    mean_x /= t->count;
    mean_y /= t->count;
    double sxx = 0, sxy = 0;
    for (int i = 0; i < t->count; i++) {
        double x = (int32_t)(t->ticks[i] - ticks) - mean_x;
        double y = (double)(t->board_us[i] - board_us) - mean_y;
        sxx += x * x;
        sxy += x * y;
    }
    if (sxx > 0) t->us_per_tick = sxy / sxx;
    t->ref_ticks = ticks;
    t->ref_us = (double)board_us + mean_y - t->us_per_tick * mean_x;
}

int64_t timestamp_to_board_us(const timestamp_t *t, uint32_t ticks)
{
    return llround(t->ref_us + t->us_per_tick * (int32_t)(ticks - t->ref_ticks));
}
