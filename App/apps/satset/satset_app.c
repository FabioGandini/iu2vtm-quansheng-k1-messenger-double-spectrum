/*
 * Sat Set - settings of the Sat TX pass simulator, edited in place in Sat
 * TX's assets through the configuration proxy (as APRS Edit edits APRS TX).
 *
 *   Freq     downlink centre: type 8 digits (145.80000), F = the TX VFO's
 *   Content  APRS / SSTV / SSTV+APRS (in turn)
 *   SSTV     Robot 36, Robot 72, Martin M1, Scottie S1, PD90, PD120, PD180
 *   Pause    after each transmission: 5 10 20 30 60 90 120 s
 *   Max El   5..90 degrees
 *   Orbit    400 420 500 550 600 700 800 850 km
 *   Speed    time scale x1 x2 x5 x10 (Doppler rate scales too)
 *   Power    USER LOW1..LOW5 MID HIGH
 *   Level    tone level (deviation) 10..127
 *
 * UP / DOWN select a row · MENU next value · * previous value · digits enter
 * the frequency · F the TX VFO frequency · EXIT saves and quits (back to Sat
 * TX when it opened this app); EXIT during a frequency entry cancels it.
 */
#include "satset_assets.h"
#include "../app_api.h"
#include "../sat_profile.h"

#define ROWS     9u
#define LOOP_MS  40u

static const app_api_t *gA;
void *memcpy(void *d, const void *s, size_t n){
    uint8_t *p = d; const uint8_t *q = s; while (n--) *p++ = *q++; return d;
}
uint64_t __aeabi_uidivmod(uint32_t n, uint32_t d){ return gA->uidivmod(n, d); }
uint64_t __aeabi_uidiv(uint32_t n, uint32_t d) __attribute__((alias("__aeabi_uidivmod")));

static struct {
    uint8_t prevKey, row, top, nd, ok;
    bool    running, back, redraw;
    uint8_t sp[SAT_PROFILE_LEN];
    char    dig[8];
} g;
static char str[24];

/* field byte, value count (0 = special) per row 1..8 */
static const uint8_t FB[ROWS] = { SP_FREQ, SP_CONTENT, SP_MODE, SP_IVAL, SP_EL, SP_ALT, SP_SPEED, SP_POWER, SP_LEVEL };
static const uint8_t FN[ROWS] = { 0, SAT_CONTENTS, SAT_MODES_N, SAT_IVALS_N, SAT_ELS, SAT_ALTS_N, SAT_SPEEDS_N, 8, 0 };

static char *putu(char *o, uint32_t v){ return gA->append_u32(o, v); }
static uint32_t freq(void){ uint32_t f; memcpy(&f, g.sp + SP_FREQ, 4); return f; }
static void setFreq(uint32_t f){ if (f >= 1800000u && f <= 130000000u) memcpy(g.sp + SP_FREQ, &f, 4); }

/* the value text of row r at o */
static char *value(char *o, uint8_t r){
    uint8_t v = g.sp[FB[r]];
    if (r == 0u){
        if (g.nd){                              /* entry: "145.8____" */
            for (uint8_t i = 0; i < 8u; i++){ if (i == 3u) *o++ = '.'; *o++ = i < g.nd ? g.dig[i] : '_'; }
            return o;
        }
        uint32_t f = freq();
        o = putu(o, f / 100000u); *o++ = '.';
        uint32_t k = f % 100000u;
        for (uint32_t d = 10000u; d; d /= 10u){ *o++ = (char)('0' + k / d); k %= d; }
        return o;
    }
    if (r == 8u) return putu(o, v);
    if (r == 4u){ o = putu(o, 5u + 5u * v); return o; }
    gA->asset_read((uint16_t)(V_TXT + (FB[r] - SP_CONTENT) * V_ROW + v * V_STRIDE), o, V_STRIDE);
    while (*o) o++;
    return o;
}

static void draw(void){
    const app_api_t *A = gA;
    A->display_clear();
    A->status_clear();
    A->asset_read(T_TITLE, str, 8);
    A->print_inverse(str, 2, 0, true, true, (uint8_t)(2u + T_TITLE_CHARS * 4u));
    if (!g.ok){
        A->asset_read(T_NOTX, str, sizeof str);
        A->print_normal(str, 0, 0, 2);
    } else {
        for (uint8_t i = 0; i < 7u; i++){
            uint8_t r = (uint8_t)(g.top + i);
            if (r >= ROWS) break;
            A->asset_read((uint16_t)(T_ROW + r * T_ROW_STRIDE), str, T_ROW_STRIDE);
            char *o = str + 7;
            o = value(o, r); *o = 0;
            A->print_normal(str, 0, 0, i);
            if (r == g.row) for (uint8_t x = 0; x < 128u; x++) A->fb[i][x] ^= 0xFFu;
        }
    }
    A->draw_battery();
    A->blit_status();
    A->blit_full();
}

static void step(int8_t d){
    uint8_t r = g.row, *p = &g.sp[FB[r]];
    if (r == 8u){ int v = *p + d * 4; if (v >= 10 && v <= 127) *p = (uint8_t)v; return; }
    uint8_t n = FN[r];
    if (!n) return;
    *p = (uint8_t)(d > 0 ? (*p + 1u >= n ? 0u : *p + 1u) : (*p ? *p - 1u : n - 1u));
}

static void keys(void){
    uint8_t key = gA->get_key();
    if (key == APP_KEY_INVALID || key == g.prevKey){ g.prevKey = key; return; }
    g.prevKey = key;
    g.redraw = true;
    gA->backlight_on();
    if (key == APP_KEY_EXIT){ if (g.nd) g.nd = 0; else g.running = false; return; }
    if (!g.ok) return;
    if (key <= APP_KEY_9 && g.row == 0u){
        g.dig[g.nd++] = (char)('0' + key);
        if (g.nd == 8u){
            uint32_t f = 0;
            for (uint8_t i = 0; i < 8u; i++) f = f * 10u + (uint32_t)(g.dig[i] - '0');
            setFreq(f); g.nd = 0;
        }
        return;
    }
    g.nd = 0;
    if (key == APP_KEY_UP){ if (g.row) g.row--; }
    else if (key == APP_KEY_DOWN){ if (g.row < ROWS - 1u) g.row++; }
    else if (key == APP_KEY_MENU) step(1);
    else if (key == APP_KEY_STAR) step(-1);
    else if (key == APP_KEY_F && g.row == 0u) setFreq(gA->tx_freq());
    if (g.row < g.top) g.top = g.row;
    if (g.row >= g.top + 7u) g.top = (uint8_t)(g.row - 6u);
}

__attribute__((section(".text.entry"), used))
void app_main(const app_api_t *api){
    gA = api;
    g.prevKey = APP_KEY_INVALID;
    uint8_t req = 0;
    g.back = api->handoff_read(&req, 1, NULL) >= 1 && req == SAT_HANDOFF_RETURN;
    api->cfg_load(g.sp, SAT_PROFILE_LEN);
    uint32_t magic; memcpy(&magic, g.sp, 4);
    g.ok = magic == SAT_PROFILE_MAGIC;
    api->backlight_on();
    g.running = true; g.redraw = true;
    while (g.running){
        keys();
        if (g.ok) api->cfg_save(g.sp, SAT_PROFILE_LEN);   /* staged; written after exit */
        if (g.redraw){ g.redraw = false; draw(); }
        api->delay_ms(LOOP_MS);
        api->backlight_update();
    }
    if (g.back) api->handoff(SAT_TX_APP_NAME, NULL, 0);
}
