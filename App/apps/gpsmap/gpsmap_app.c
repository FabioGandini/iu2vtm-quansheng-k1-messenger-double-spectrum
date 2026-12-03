/* Copyright 2026 Armel F4HWN — Apache-2.0
 * Copyright 2026 Johan Denoyer (F4WAT) - https://github.com/jdenoy */
#include <stdint.h>
#include <stdbool.h>
#include "../app_api.h"
#include "../gpsmap_format.h"
#include "gpsmap_assets.h"

#define HOME_LAT_CAS 16571185L /* 46.03107 degrees */
#define HOME_LON_CAS    71284L /*  0.19801 degrees */
#define INPUT_TICK_MS       20u
#define NAV_REPEAT_DELAY_MS 280u
#define NAV_REPEAT_MS        60u

static const app_api_t *A;
static uint8_t strip[128];
typedef struct {
    uint32_t data_offset;
    int32_t home_x, home_y;
    int32_t north, west, south, east;   /* bounds, 1/360000 degree */
    uint16_t columns, rows;
} level_t;
static level_t levels[GPS_MAP_LEVEL_COUNT];
static uint16_t columns, rows;
static int32_t view_x, view_y;
static uint8_t level;

/* Keep any division GCC may introduce on the resident API helpers. This is
 * the same ABI bridge used by the larger overlay apps and prevents libgcc's
 * Cortex-M0 division routines from entering the 4 KiB overlay. */
__attribute__((noinline))
uint64_t __aeabi_uidivmod(uint32_t n, uint32_t d) { return A->uidivmod(n, d); }
uint64_t __aeabi_uidiv(uint32_t n, uint32_t d)
    __attribute__((alias("__aeabi_uidivmod")));
__attribute__((noinline))
uint64_t __aeabi_idivmod(int32_t n, int32_t d) { return A->idivmod(n, d); }
uint64_t __aeabi_idiv(int32_t n, int32_t d)
    __attribute__((alias("__aeabi_idivmod")));

__attribute__((noinline))
static void asset(uint16_t offset, void *buffer, uint16_t size)
{
    A->asset_read(offset, buffer, size);
}

static uint16_t get16(const uint8_t *p)
{
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static uint32_t get32(const uint8_t *p)
{
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
           ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static uint32_t crc32_update(uint32_t crc, const uint8_t *data, uint16_t size)
{
    while (size--) {
        crc ^= *data++;
        for (uint8_t bit = 0u; bit < 8u; bit++)
            crc = (crc >> 1) ^ (0xedb88320u & (uint32_t)-(int32_t)(crc & 1u));
    }
    return crc;
}

static uint16_t meters_per_pixel(uint8_t index)
{
    return index == 0u ? 10u : index == 1u ? 20u : index == 2u ? 50u :
           index == 3u ? 100u : 250u;
}

static int32_t map_position(int32_t value, int32_t minimum, int32_t maximum,
                            uint32_t pixels);

static bool load_map(void)
{
    uint8_t header[GPS_MAP_HEADER_SIZE];
    A->sys_storage_read(GPS_MAP_HEADER_ADDRESS, header, sizeof(header));
    const uint32_t header_crc = get32(header + 40u);
    header[40] = header[41] = header[42] = header[43] = 0u;
    const uint32_t payload_size = get32(header + 68u);
    if (get32(header) != GPS_MAP_MAGIC || get16(header + 4u) != GPS_MAP_FORMAT_VERSION ||
        get16(header + 6u) != GPS_MAP_HEADER_SIZE ||
        (get32(header + 8u) & GPS_MAP_COMMITTED) == 0u ||
        get16(header + 72u) != GPS_MAP_LEVEL_COUNT ||
        get16(header + 76u) != GPS_MAP_LEVELS_OFFSET ||
        get16(header + 78u) != GPS_MAP_LEVEL_SIZE ||
        payload_size > GPS_MAP_REGION_SIZE - GPS_MAP_SECTOR_SIZE ||
        (crc32_update(0xffffffffu, header, sizeof(header)) ^ 0xffffffffu) != header_crc)
        return false;

    uint32_t expected_offset = GPS_MAP_SECTOR_SIZE;
    for (uint8_t index = 0u; index < GPS_MAP_LEVEL_COUNT; index++) {
        const uint8_t *record = header + GPS_MAP_LEVELS_OFFSET + index * GPS_MAP_LEVEL_SIZE;
        level_t *const map = &levels[index];
        map->columns = get16(record + 2u);
        map->rows = get16(record + 4u);
        map->data_offset = get32(record + 8u);
        const uint32_t count = get32(record + 12u);
        const int32_t north = (int32_t)get32(record + 16u);
        const int32_t west = (int32_t)get32(record + 20u);
        const int32_t south = (int32_t)get32(record + 24u);
        const int32_t east = (int32_t)get32(record + 28u);
        if (get16(record) != meters_per_pixel(index) || !map->columns || !map->rows ||
            map->data_offset != expected_offset ||
            count != (uint32_t)map->columns * map->rows ||
            north <= south || east <= west)
            return false;
        map->north = north;
        map->west = west;
        map->south = south;
        map->east = east;
        map->home_x = map_position(HOME_LON_CAS, west, east,
                                   (uint32_t)map->columns * 128u);
        map->home_y = (int32_t)map->rows * 64 - 1 -
                      map_position(HOME_LAT_CAS, south, north,
                                   (uint32_t)map->rows * 64u);
        expected_offset += count * GPS_MAP_TILE_SIZE;
    }
    if (expected_offset != GPS_MAP_SECTOR_SIZE + payload_size)
        return false;
    level = 0u;
    columns = levels[0].columns;
    rows = levels[0].rows;
    view_x = (int32_t)columns * 64;
    view_y = (int32_t)rows * 32;
    return true;
}

static void clamp_view(void)
{
    const int32_t left = 64;
    const int32_t right = (int32_t)columns * 128 - 64;
    const int32_t top = 32;
    const int32_t bottom = (int32_t)rows * 64 - 32;
    if (view_x < left) view_x = left;
    if (view_x > right) view_x = right;
    if (view_y < top) view_y = top;
    if (view_y > bottom) view_y = bottom;
}

static void render_map(void)
{
    char text[TEXT_MAX];
    A->display_clear();
    A->status_clear();
    const int32_t left = view_x - 64;
    const int32_t right = view_x + 63;
    const int32_t top = view_y - 32;
    const int32_t bottom = view_y + 31;
    for (uint16_t tile_row = (uint16_t)(top >> 6);
         tile_row <= (uint16_t)(bottom >> 6); tile_row++) {
        const int32_t tile_top = (int32_t)tile_row << 6;
        const uint8_t first_page = (uint8_t)(((top > tile_top ? top : tile_top) - tile_top) >> 3);
        const uint8_t last_page = (uint8_t)(((bottom < tile_top + 63 ? bottom : tile_top + 63) - tile_top) >> 3);
        for (uint16_t tile_column = (uint16_t)(left >> 7);
             tile_column <= (uint16_t)(right >> 7); tile_column++) {
            const int32_t tile_left = (int32_t)tile_column << 7;
            const int32_t x0 = left > tile_left ? left : tile_left;
            const int32_t x1 = right < tile_left + 127 ? right : tile_left + 127;
            const uint16_t count = (uint16_t)(x1 - x0 + 1);
            const uint8_t source_x = (uint8_t)(x0 - tile_left);
            const uint32_t address = GPS_MAP_HEADER_ADDRESS + levels[level].data_offset +
                ((uint32_t)tile_row * columns + tile_column) * GPS_MAP_TILE_SIZE;
            for (uint8_t page = first_page; page <= last_page; page++) {
                A->sys_storage_read(address + (uint32_t)page * 128u + source_x,
                                    strip, count);
                for (uint8_t bit = 0u; bit < 8u; bit++) {
                    const int32_t sy = tile_top + (int32_t)page * 8 + bit;
                    if (sy < top || sy > bottom) continue;
                    const uint8_t y = (uint8_t)(sy - top);
                    uint8_t *dst = y < 8u ? A->status_line : A->fb[(y >> 3) - 1u];
                    const uint8_t dst_mask = (uint8_t)(1u << (y & 7u));
                    const uint8_t src_mask = (uint8_t)(1u << bit);
                    for (uint16_t x = 0u; x < count; x++)
                        if (strip[x] & src_mask) dst[x0 - left + x] |= dst_mask;
                }
            }
        }
    }

    /* Clear a small window, then draw the position marker over the map. */
    for (uint8_t x = 60u; x <= 68u; x++) {
        A->fb[2][x] &= 0x0fu;
        A->fb[3][x] &= 0xe0u;
    }
    for (uint8_t x = 61u; x <= 67u; x++) A->fb[3][x] |= 1u;
    A->fb[2][64] |= 0xe0u;
    A->fb[3][64] |= 0x0fu;
    /* print_inverse() XORs its capsule into the existing pixels. Clear only
     * the two capsule footprints first so the map cannot show through them. */
    for (uint8_t x = 0u; x <= 26u; x++) A->status_line[x] = 0u;
    const uint8_t zoom_end = (uint8_t)(34u + (level >= 3u ? 16u : 12u));
    for (uint8_t x = 32u; x <= zoom_end; x++) A->status_line[x] = 0u;
    asset(T_TITLE, text, T_TITLE_LEN);
    A->print_inverse(text, 2u, 0u, true, true, 26u);
    asset(T_ZOOM + level * T_ZOOM_STRIDE, text, T_ZOOM_STRIDE);
    A->print_inverse(text, 34u, 0u, true, true, zoom_end);
    /* The resident may add a four-character voltage/percentage before the
     * 17-pixel icon. Clear its maximum footprint so neither can mix with map. */
    for (uint8_t x = 83u; x < 128u; x++) A->status_line[x] = 0u;
    A->draw_battery();
    A->blit_status();
    A->blit_full();
}

/* Return a pixel position without pulling 64-bit division code into the app. */
static int32_t map_position(int32_t value, int32_t minimum, int32_t maximum,
                            uint32_t pixels)
{
    if (value <= minimum) return 0;
    if (value >= maximum) return (int32_t)pixels - 1;
    uint32_t offset = (uint32_t)(value - minimum);
    uint32_t span = (uint32_t)(maximum - minimum);
    while (offset > 50000u) {
        span >>= 1;
        offset >>= 1;
    }
    return (int32_t)(uint32_t)A->uidivmod(offset * (pixels - 1u), span);
}

static void center_home(void)
{
    const level_t *const map = &levels[level];
    view_x = map->home_x;
    view_y = map->home_y;
    clamp_view();
}

/* Key 5: centre on the live GPS position (onboard GNSS on the UV-K10 Pro, or a
 * K5Viewer host), else on the stored home point. A position outside the map
 * lands on its nearest edge. */
static void center_position(void)
{
    app_gps_position_t p;
    if (A->api_level < APP_API_GPS || A->gps_position == NULL || !A->gps_position(&p)) {
        center_home();
        return;
    }
    const level_t *const map = &levels[level];
    view_x = map_position(p.lon_cas, map->west, map->east, (uint32_t)map->columns * 128u);
    view_y = (int32_t)map->rows * 64 - 1 -
             map_position(p.lat_cas, map->south, map->north, (uint32_t)map->rows * 64u);
    clamp_view();
}

static void select_level(uint8_t next)
{
    const int32_t old_center_x = (int32_t)columns * 64;
    const int32_t old_center_y = (int32_t)rows * 32;
    const int32_t dx_m = (view_x - old_center_x) * meters_per_pixel(level);
    const int32_t dy_m = (view_y - old_center_y) * meters_per_pixel(level);
    level = next;
    columns = levels[level].columns;
    rows = levels[level].rows;
    view_x = (int32_t)columns * 64 + (int32_t)(uint32_t)A->idivmod(dx_m, meters_per_pixel(level));
    view_y = (int32_t)rows * 32 + (int32_t)(uint32_t)A->idivmod(dy_m, meters_per_pixel(level));
    clamp_view();
}

static bool navigate(uint8_t key, bool reverse)
{
    int8_t dx = 0, dy = 0;
    if (key == APP_KEY_1 && level > 0u) {
        select_level(level - 1u);
        return true;
    }
    if (key == APP_KEY_3 && level + 1u < GPS_MAP_LEVEL_COUNT) {
        select_level(level + 1u);
        return true;
    }
    if (key == APP_KEY_STAR) {
        if (reverse)
            select_level(level > 0u ? level - 1u : GPS_MAP_LEVEL_COUNT - 1u);
        else
            select_level(level + 1u < GPS_MAP_LEVEL_COUNT ? level + 1u : 0u);
        return true;
    }
    if (key == APP_KEY_5) {
        center_position();
        return true;
    }
    if (key == APP_KEY_2) dy = -1;
    else if (key == APP_KEY_4) dx = -1;
    else if (key == APP_KEY_6) dx = 1;
    else if (key == APP_KEY_8) dy = 1;
    else return false;

    view_x += dx * 2;
    view_y += dy * 2;
    clamp_view();
    return true;
}

static void show_error(void)
{
    char text[TEXT_MAX];
    A->display_clear();
    A->status_clear();
    asset(T_TITLE, text, T_TITLE_LEN);
    A->print_inverse(text, 2u, 0u, true, true, 26u);
    asset(T_NO_MAP, text, T_NO_MAP_LEN);
    A->print_bold(text, 0u, 127u, 2u);
    asset(T_INSTALL, text, T_INSTALL_LEN);
    A->print_normal(text, 0u, 127u, 4u);
    A->draw_battery();
}

__attribute__((section(".text.entry"), used))
void app_main(const app_api_t *api)
{
    A = api;
    A->backlight_on();
    A->battery_sample();
    const bool loaded = load_map();
    if (loaded) render_map();
    else {
        show_error();
        A->blit_status();
        A->blit_full();
    }

    uint8_t previous = APP_KEY_INVALID;
    uint8_t battery_ticks = 0u;
    uint16_t repeat_ms = 0u;
    bool f_armed = false;
    for (;;) {
        const uint8_t key = A->get_key();
        const bool scroll = key == APP_KEY_2 || key == APP_KEY_4 ||
                            key == APP_KEY_6 || key == APP_KEY_8;
        if (key == APP_KEY_INVALID) {
            repeat_ms = 0u;
        } else if (key != previous) {
            if (key == APP_KEY_EXIT || key == APP_KEY_K10_SIDE3) return;
            if (key == APP_KEY_F) {
                f_armed = !f_armed;
                repeat_ms = 0u;
            } else {
                const bool reverse = f_armed;
                f_armed = false;
                if (loaded && navigate(key, reverse)) render_map();
                repeat_ms = scroll ? NAV_REPEAT_DELAY_MS : 0u;
            }
        } else if (loaded && scroll) {
            if (repeat_ms > INPUT_TICK_MS)
                repeat_ms -= INPUT_TICK_MS;
            else {
                navigate(key, false);
                render_map();
                repeat_ms = NAV_REPEAT_MS;
            }
        }
        previous = key;
        if (++battery_ticks >= 250u) {
            battery_ticks = 0u;
            A->battery_sample();
            A->draw_battery();
            A->blit_status();
        }
        A->backlight_update();
        A->delay_ms(INPUT_TICK_MS);
    }
}
