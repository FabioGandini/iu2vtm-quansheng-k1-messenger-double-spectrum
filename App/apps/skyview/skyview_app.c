/* Copyright 2026 — Apache-2.0
 * Sky View: the satellites the UV-K10 Pro GNSS receiver sees, on a sky dial
 * (azimuth around, elevation inward, north up) and as signal bars, one page
 * per system, from the NMEA GSV, GSA, GGA and RMC sentences the resident
 * driver passes through radio_ctl(APP_RADIO_GNSS_LINE).
 */
#include <stddef.h>
#include <stdint.h>
#include <stdbool.h>
#include "../app_api.h"
#include "skyview_assets.h"

#define SAT_MAX       24u      /* satellites in view kept, every system     */
#define USED_MAX      24u      /* satellites of the fix (GSA)               */
#define LOOP_MS       20u
#define DRAW_MS     1100u      /* redraw at least this often without RMC    */
#define SILENT_MS   3000u      /* no valid sentence for this long: NO DATA  */
#define BATTERY_MS  5000u
#define NONE      (-32768L)    /* empty or missing NMEA field               */
#define SYS_ANY     0xFFu      /* GN GSA without a system ID: any system    */
#define EL_NONE     0xFFu      /* satellite heard, no position yet          */
#define CX          ((int16_t)DIAL_R)
#define CY          ((int16_t)DIAL_CY)
#define T3(a, b, c) ((uint32_t)(a) << 16 | (uint32_t)(b) << 8 | (uint32_t)(c))
#define UI(off) (g->ui + (off) - T_TITLE)

/* Right column, GeoNav's layout (signed: they meet int16_t pixel loops):
 * big digits with a normal-font unit on pages 0-1, an inverse tag with a
 * bold value on page 2, a dotted rule, then tiny label / value rows. */
#define BIG_X         66       /* big digits                                */
#define TAG_X         68       /* tags, rule and row labels                 */
#define HDOP_X        88       /* bold value after HDOP / WAIT              */
#define AZ_X          80       /* bold value after AZ                       */
#define NAME_X        76       /* system row: marker, then its name         */
#define RULE_Y        26
#define ROW_Y         30       /* first row, then every 8 pixels            */
#define ROW_LAST      46
#define STATUS_MID    76u      /* status text right edge, clear of the battery text */
/* System pages: 0..50 dB-Hz over 36 rows, the base line just below. */
#define BAR_TOP        9
#define BAR_BASE      45
#define BAR_SPAN      36

/* Systems in the order of the NMEA 4.1 GSA system IDs 1..5 (gen_assets.py). */
enum { SYS_GPS, SYS_GLO, SYS_GAL, SYS_BDS, SYS_QZS };

/* Word-aligned: a satellite is copied as two words, without memcpy. */
typedef struct __attribute__((aligned(4))) {
    uint8_t  sys, prn, el, snr;   /* el EL_NONE: no position; snr 0: not tracked */
    uint16_t az;
} sat_t;

typedef struct {
    sat_t    sat[SAT_MAX];        /* GSV, grouped by system                  */
    uint8_t  used_sys[USED_MAX];  /* GSA: the satellites of the fix          */
    uint8_t  used_prn[USED_MAX];
    uint8_t  nsat, nused;
    uint8_t  fix;                 /* 0 none, 2/3 GSA dimension, 4 generic    */
    uint8_t  page;                /* 0 sky dial, else system + 1 bars        */
    uint8_t  sel_sys, sel_prn;    /* selected satellite, sel_prn 0 = none    */
    uint8_t  row_y;               /* next row of the right column            */
    bool     avail;               /* the resident serves the GNSS            */
    bool     prev_gsa;            /* the previous sentence was a GSA         */
    bool     dirty;               /* redraw at the next loop                 */
    char     utc[9];              /* "hh:mm:ss" from RMC, "" unknown          */
    char     hdop[5];             /* GGA's HDOP as sent ("0.9"), "" unknown  */
    uint32_t search_ms, drawn_ms;
    uint32_t heard_ms;            /* last valid sentence, 0 = none yet       */
    uint32_t fix_ms;              /* last GGA / GSA / RMC fix confirmation   */
    char     line[APP_GNSS_LINE_MAX];
    char     ui[UI_SIZE];
    uint8_t  tab[TAB_LEN];        /* sine, elevation radii, marker shapes    */
} state_t;

static const app_api_t *A;
static state_t *g;               /* on app_main's stack: no overlay RAM     */

uint64_t __aeabi_uidivmod(uint32_t n, uint32_t d) { return A->uidivmod(n, d); }
uint64_t __aeabi_uidiv(uint32_t n, uint32_t d) __attribute__((alias("__aeabi_uidivmod")));
uint64_t __aeabi_idivmod(int32_t n, int32_t d) { return A->idivmod(n, d); }
uint64_t __aeabi_idiv(int32_t n, int32_t d) __attribute__((alias("__aeabi_idivmod")));

/* GCC may turn the state clear and the satellite copies into calls. */
void *memset(void *d, int c, size_t n)
{
    uint8_t *p = d;
    while (n--) *p++ = (uint8_t)c;
    return d;
}

void *memcpy(void *d, const void *s, size_t n)
{
    uint8_t *p = d;
    const uint8_t *q = s;
    while (n--) *p++ = *q++;
    return d;
}

static uint8_t slen(const char *s)
{
    uint8_t n = 0u;
    while (s[n]) n++;
    return n;
}

static char *put(char *o, const char *s)
{
    while (*s) *o++ = *s++;
    return o;
}

static bool digit(char c)
{
    return (uint8_t)(c - '0') <= 9u;
}

/* ---- NMEA ---- */

/* Start of field n of the sentence (0 = "GPGSV"); an empty field points at
 * its ',' or '*'; NULL past the last field. */
static const char *field(uint8_t n)
{
    const char *p = g->line;
    while (n) {
        const char c = *p++;
        if (c == '\0' || c == '*') return NULL;
        if (c == ',') n--;
    }
    return p;
}

/* Field n as a whole number (decimals dropped), or NONE. */
static int32_t value(uint8_t n)
{
    const char *p = field(n);
    if (p == NULL || !digit(*p)) return NONE;
    int32_t v = 0;
    while (digit(*p)) v = v * 10 + (*p++ - '0');
    return v;
}

/* ATGM336H-5N31 talkers: GP, GB / BD, GQ; GN gives SYS_ANY. */
static uint8_t talker(void)
{
    const char a = g->line[0], b = g->line[1];
    if (a == 'B' && b == 'D') return SYS_BDS;
    if (a != 'G') return SYS_ANY;
    if (b == 'P') return SYS_GPS;
    if (b == 'B') return SYS_BDS;
    if (b == 'Q') return SYS_QZS;
    return SYS_ANY;
}

static int8_t find(uint8_t sys, uint8_t prn)
{
    for (uint8_t i = 0u; i < g->nsat; i++)
        if (g->sat[i].sys == sys && g->sat[i].prn == prn) return (int8_t)i;
    return -1;
}

/* GGA and RMC confirm that a solution exists; GSA additionally says whether
 * it is 2D or 3D.  Keep the two facts separate so a valid RMC still produces
 * FIX when GSA is missing, and discard every satellite of a lost/stale fix. */
static void set_fix(uint8_t fix)
{
    const uint32_t now = A->ticks_ms();
    if (fix) {
        g->fix_ms = now;
        if (fix <= 3u || !g->fix)
            g->fix = fix;
    } else {
        if (g->fix) g->search_ms = now;
        g->fix = 0u;
        g->nused = 0u;
        g->hdop[0] = '\0';
    }
    /* No redraw here: GGA and GSA come mid-second, and a screen drawn
     * between the GPS and the BeiDou GSA would show BeiDou out of the fix. */
}

/* GSV: up to four satellites (PRN, elevation, azimuth, SNR) per sentence.
 * The first sentence of a system's group starts its list again, so a
 * satellite that set disappears within a second. */
static void parse_gsv(uint8_t sys)
{
    if (sys == SYS_ANY) return;
    if (value(2u) == 1) {
        uint8_t n = 0u;
        for (uint8_t i = 0u; i < g->nsat; i++)
            if (g->sat[i].sys != sys) g->sat[n++] = g->sat[i];
        g->nsat = n;
    }
    /* A group needs its SNR field (empty or not): NMEA 4.1 ends GSV with a
     * lone signal ID, which must not read as a satellite. */
    for (uint8_t f = 4u; f <= 16u && field((uint8_t)(f + 3u)); f += 4u) {
        const int32_t prn = value(f);
        if (prn <= 0 || prn > 255) continue;
        int8_t i = find(sys, (uint8_t)prn);
        if (i < 0) {
            if (g->nsat >= SAT_MAX) return;
            i = (int8_t)g->nsat++;
        }
        sat_t *s = &g->sat[i];
        const int32_t el = value((uint8_t)(f + 1u)), az = value((uint8_t)(f + 2u));
        const int32_t snr = value((uint8_t)(f + 3u));
        s->sys = sys;
        s->prn = (uint8_t)prn;
        s->el  = (el < 0 || el > 90 || az < 0 || az > 359) ? EL_NONE : (uint8_t)el;
        s->az  = (uint16_t)az;
        s->snr = snr <= 0 ? 0u : snr > 99 ? 99u : (uint8_t)snr;
    }
}

/* GSA: fix type and up to twelve PRNs of the fix, one sentence per system.
 * The first GSA after another sentence starts the list of this second. */
static void parse_gsa(uint8_t sys)
{
    if (!g->prev_gsa) g->nused = 0u;
    if (sys == SYS_ANY) {
        const int32_t id = value(18u);              /* NMEA 4.1 system ID */
        if (id >= 1 && id <= (int32_t)SYS_COUNT) sys = (uint8_t)(id - 1);
    }
    const int32_t fix = value(2u);
    if (fix == 1) set_fix(0u);
    else if (fix == 2 || fix == 3) set_fix((uint8_t)fix);
    for (uint8_t f = 3u; f <= 14u; f++) {
        const int32_t prn = value(f);
        if (prn > 0 && prn <= 255 && g->nused < USED_MAX) {
            g->used_sys[g->nused] = sys;
            g->used_prn[g->nused++] = (uint8_t)prn;
        }
    }
}

/* GGA: fix quality plus HDOP, kept as the module writes it ("0.9", "12.3"). */
static void parse_gga(void)
{
    const int32_t quality = value(6u);       /* 0 invalid, positive = solution */
    const char *p = field(8u);
    uint8_t i = 0u;
    while (p && i < 4u && (digit(*p) || *p == '.')) g->hdop[i++] = *p++;
    g->hdop[i] = '\0';
    if (quality == 0) set_fix(0u);
    else if (quality > 0) set_fix(4u);
}

/* RMC closes each second of the module's output: UTC time ("hhmmss.sss",
 * kept as "hh:mm:ss") and status. */
static void parse_rmc(void)
{
    const char *p = field(1u);
    char *o = g->utc;
    for (uint8_t i = 0u; p && i < 6u && digit(p[i]); i++) {
        if (i == 2u || i == 4u) *o++ = ':';
        *o++ = p[i];
    }
    *o = '\0';
    if (o != g->utc + 8) g->utc[0] = '\0';
    p = field(2u);
    if (p && *p == 'A') set_fix(4u);
    else if (p && *p == 'V') set_fix(0u);
    g->dirty = true;                     /* the second is complete: redraw */
}

static void parse(void)
{
    const uint8_t sys = talker();
    const uint32_t type = T3(g->line[2], g->line[3], g->line[4]);
    if (type == T3('G', 'S', 'V')) parse_gsv(sys);
    else if (type == T3('G', 'S', 'A')) parse_gsa(sys);
    else if (type == T3('G', 'G', 'A')) parse_gga();
    else if (type == T3('R', 'M', 'C')) parse_rmc();
    g->prev_gsa = type == T3('G', 'S', 'A');
}

static bool is_used(const sat_t *s)
{
    for (uint8_t i = 0u; i < g->nused; i++)
        if (g->used_prn[i] == s->prn &&
            (g->used_sys[i] == s->sys || g->used_sys[i] == SYS_ANY))
            return true;
    return false;
}

/* Satellites in view of a system (SYS_ANY: all), and how many are in the fix. */
static uint8_t count(uint8_t sys, uint8_t *used)
{
    uint8_t seen = 0u, fixed = 0u;
    for (uint8_t i = 0u; i < g->nsat; i++) {
        const sat_t *s = &g->sat[i];
        if (sys == SYS_ANY || s->sys == sys) {
            seen++;
            fixed += is_used(s);
        }
    }
    *used = fixed;
    return seen;
}

/* ---- drawing ---- */

static void plot(int16_t x, int16_t y, bool black)
{
    if ((uint16_t)x >= 128u || (uint16_t)y >= 56u)
        return;
    uint8_t *b = &A->fb[y >> 3][x];
    const uint8_t mask = (uint8_t)(1u << (y & 7));
    *b = black ? (uint8_t)(*b | mask) : (uint8_t)(*b & ~mask);
}

static void frame(int16_t x0, int16_t y0, int16_t x1, int16_t y1, bool black)
{
    for (int16_t x = x0; x <= x1; x++) { plot(x, y0, black); plot(x, y1, black); }
    for (int16_t y = y0; y <= y1; y++) { plot(x0, y, black); plot(x1, y, black); }
}

static void tiny(const char *s, int16_t x, uint8_t y)
{
    A->print_tiny(s, (uint8_t)x, y, false, true);
}

/* A small degree ring, as GeoNav's. */
static void degree(int16_t x, int16_t y)
{
    frame(x, y, (int16_t)(x + 2), (int16_t)(y + 2), true);
}

/* A dotted horizontal line from x0 to the right edge. */
static void dots(int16_t x0, uint8_t step, int16_t y)
{
    for (int16_t x = x0; x < 128; x += step) plot(x, y, true);
}

static char *fraction(char *o, uint32_t a, uint32_t b)
{
    o = A->append_u32(o, a);
    *o++ = '/';
    o = A->append_u32(o, b);
    *o = '\0';
    return o;
}

/* Two digits at least ("05"), for the PRNs. */
static void two_digits(char *o, uint8_t v)
{
    if (v < 10u) *o++ = '0';
    *A->append_u32(o, v) = '\0';
}

/* 5 x 5 marker of a system: filled when the satellite is in the fix, its
 * outline over a cleared inside when it is only in view. */
static void marker(int16_t x, int16_t y, uint8_t sys, bool used)
{
    const uint8_t *shape = g->tab + TAB_SHAPE + sys * SHAPE_STRIDE;
    for (uint8_t i = 0u; i < 5u; i++) {
        const uint8_t fill = shape[i], ink = used ? fill : shape[i + 5u];
        for (uint8_t j = 0u; j < 5u; j++)
            if (fill >> j & 1u)
                plot((int16_t)(x - 2 + i), (int16_t)(y - 2 + j), (ink >> j & 1u) != 0u);
    }
}

/* Dial point of a satellite: its elevation radius on its azimuth (0..359),
 * north up. Pixels are taller than wide: the vertical radii come from their
 * own table. Signed Q127 sine; the cosine is the sine 90 degrees on. */
static void sky_xy(const sat_t *s, int16_t *x, int16_t *y)
{
    const int32_t sn = (int8_t)g->tab[TAB_SIN + s->az];
    const int32_t cs = (int8_t)g->tab[TAB_SIN + 90u + s->az];
    *x = (int16_t)(CX + ((g->tab[TAB_RX + s->el] * sn + 64) >> 7));
    *y = (int16_t)(CY - ((g->tab[TAB_RY + s->el] * cs + 64) >> 7));
}

/* Status line: the title tag, then the fix (dial) or the system with its
 * satellites in the fix / in view (bars), then the battery. */
static void status(void)
{
    char s[12];
    const char *t = s;
    uint8_t used;
    if (g->page) {
        const uint8_t sys = (uint8_t)(g->page - 1u);
        const uint8_t seen = count(sys, &used);
        char *o = put(s, UI(T_SYS) + sys * T_SYS_STRIDE);
        *o++ = ' ';
        fraction(o, used, seen);
    } else {
        const uint32_t now = A->ticks_ms();
        t = UI(T_TAG);                               /* NO DATA */
        if (g->heard_ms && now - g->heard_ms < SILENT_MS) {
            if (!g->fix)
                t += T_TAG_STRIDE;                   /* NO FIX */
            else if (g->fix <= 3u)
                t += g->fix * T_TAG_STRIDE;          /* 2D / 3D FIX */
            else
                t = UI(T_FIX);                       /* valid, dimension unknown */
        }
    }
    A->status_clear();
    A->print_inverse(UI(T_TITLE), 2u, 0u, true, true,
                     (uint8_t)(2u + T_TITLE_CHARS * 4u));
    if (g->avail)
        A->print_tiny(t, (uint8_t)(STATUS_MID - slen(t) * 4u), 1u, true, true);
    A->draw_battery();
}

/* Big digits on pages 0-1 and their unit in the normal font beside them. */
static void headline(const char *big, const char *unit)
{
    A->display_freq(big, BIG_X, 0u, false);
    A->print_normal(unit, (uint8_t)(BIG_X + 2 + slen(big) * 13u), 0u, 1u);
}

/* GeoNav's AZ row: an inverse tag on page 2. */
static void tag(uint16_t text)
{
    A->print_inverse(UI(text), TAG_X, 2u, false, true,
                     (uint8_t)(TAG_X + slen(UI(text)) * 4u));
}

/* One tiny row below the rule: label at x, value ending at right - 2. */
static void row(const char *label, int16_t x, const char *value, uint8_t right)
{
    if (g->row_y > ROW_LAST) return;
    tiny(label, x, g->row_y);
    tiny(value, (int16_t)(right - slen(value) * 4u), g->row_y);
    g->row_y = (uint8_t)(g->row_y + 8u);
}

/* Right column without a selection: the satellites in the fix in big digits
 * over those in view, HDOP (or the time spent searching), then each system
 * and UTC. */
static void overview(void)
{
    char big[6], s[12];
    const char *v = s;
    uint8_t used;
    const uint8_t seen = count(SYS_ANY, &used);
    *A->append_u32(big, used) = '\0';
    s[0] = '/';
    *A->append_u32(s + 1, seen) = '\0';
    headline(big, s);

    if (g->fix) {
        tag(T_HDOP);
        v = g->hdop[0] ? g->hdop : UI(T_DASH);
    } else {
        tag(T_WAIT);
        const uint32_t sec = (A->ticks_ms() - g->search_ms) / 1000u;
        char *o = A->append_u32(s, sec / 60u);
        *o++ = ':';
        *o++ = (char)('0' + sec % 60u / 10u);
        *o++ = (char)('0' + sec % 10u);
        *o = '\0';
    }
    A->print_bold(v, HDOP_X, 0u, 2u);
    dots(TAG_X, 2u, RULE_Y);

    g->row_y = ROW_Y;
    for (uint8_t sys = 0u; sys < SYS_COUNT && g->row_y < ROW_LAST; sys++) {
        const uint8_t n = count(sys, &used);
        if (!n) continue;
        marker(TAG_X + 2, (int16_t)(g->row_y + 2u), sys, true);
        fraction(s, used, n);
        row(UI(T_SYS) + sys * T_SYS_STRIDE, NAME_X, s, 128u);
    }
    row(UI(T_UTC), TAG_X, g->utc[0] ? g->utc : UI(T_DASH), 128u);
}

/* Right column with a selected satellite, as GeoNav's: the PRN in big digits
 * and its system, the azimuth with its 16-point direction, then elevation,
 * SNR and whether it is in the fix. */
static void details(const sat_t *s)
{
    char t[8];
    two_digits(t, s->prn);
    headline(t, UI(T_SYS) + s->sys * T_SYS_STRIDE);
    tag(T_AZ);
    const bool known = s->el != EL_NONE;
    if (known) {
        *A->append_u32(t, s->az) = '\0';
        A->print_bold(t, AZ_X, 0u, 2u);
        const uint8_t x = (uint8_t)(AZ_X + slen(t) * 7u);
        degree(x, 16);
        A->print_normal(UI(T_DIR) + (((uint32_t)s->az * 2u + 22u) / 45u & 15u) * T_DIR_STRIDE,
                        (uint8_t)(x + 5u), 0u, 2u);
    } else {
        A->print_bold(UI(T_DASH), AZ_X, 0u, 2u);
    }
    dots(TAG_X, 2u, RULE_Y);

    g->row_y = ROW_Y;
    *A->append_u32(t, s->el) = '\0';
    if (known) degree(124, g->row_y);
    row(UI(T_EL), TAG_X, known ? t : UI(T_DASH), known ? 123u : 128u);
    if (s->snr)
        *put(A->append_u32(t, s->snr), UI(T_DB)) = '\0';
    row(UI(T_SNR), TAG_X, s->snr ? t : UI(T_DASH), 128u);
    row(UI(T_FIX), TAG_X, is_used(s) ? UI(T_USED) : UI(T_NO), 128u);
}

static void draw_sky(int8_t sel)
{
    int16_t x, y;
    for (uint8_t page = 0u; page < DIAL_PAGES; page++)
        A->asset_read((uint16_t)(DIAL + page * DIAL_W), A->fb[page], DIAL_W);
    for (uint8_t i = 0u; i < g->nsat; i++) {
        const sat_t *s = &g->sat[i];
        if (s->el == EL_NONE) continue;
        sky_xy(s, &x, &y);
        marker(x, y, s->sys, is_used(s));
    }
    if (sel < 0) {
        overview();
        return;
    }
    const sat_t *s = &g->sat[sel];
    if (s->el != EL_NONE) {
        sky_xy(s, &x, &y);
        frame(x - 3, y - 3, x + 3, y + 3, false);
        frame(x - 4, y - 4, x + 4, y + 4, true);
    }
    details(s);
}

/* A system page: one bar per satellite, filled when it is in the fix, its
 * SNR above it (up to 11 bars) and its PRN below (inverse when selected);
 * dotted lines every 10 dB-Hz over a solid base line. */
static void draw_bars(uint8_t sys, int8_t sel)
{
    for (int16_t y = BAR_BASE - 7; y >= BAR_TOP + 8; y -= 7)   /* 10..40 dB-Hz */
        dots(0, 4u, y);
    dots(0, 1u, BAR_BASE + 1);
    uint8_t used;
    const uint8_t n = count(sys, &used);
    if (!n) return;
    uint8_t pitch = (uint8_t)(126u / n);
    if (pitch > 12u) pitch = 12u;
    const int16_t w = (int16_t)(pitch > 8u ? pitch - 4u : pitch - 2u);
    int16_t x = (int16_t)((128u - pitch * n) / 2u + 2u);
    for (uint8_t i = 0u; i < g->nsat; i++) {
        const sat_t *s = &g->sat[i];
        if (s->sys != sys) continue;
        const bool fixed = is_used(s);
        const int16_t top = (int16_t)(BAR_BASE - (s->snr > 50u ? 50u : s->snr) * BAR_SPAN / 50);
        for (int16_t y = top; y <= BAR_BASE; y++)
            for (int16_t dx = 0; dx < w; dx++)
                plot((int16_t)(x + dx), y, fixed || dx == 0 || dx == w - 1 || y == top);
        char t[4];
        const int16_t lx = (int16_t)(x + ((w - 7) >> 1));
        if (s->snr && pitch > 9u) {             /* values only where they fit */
            two_digits(t, s->snr);
            tiny(t, lx, (uint8_t)(top - 7));
        }
        two_digits(t, s->prn);
        if (i == (uint8_t)sel)
            A->print_inverse(t, (uint8_t)lx, 6u, false, true, (uint8_t)(lx + 7));
        else
            tiny(t, lx, 49u);
        x = (int16_t)(x + pitch);
    }
}

static void no_gnss(void)
{
    A->print_bold(UI(T_NO_GNSS), 0u, 127u, 2u);
    A->print_normal(UI(T_SET_ON), 0u, 127u, 4u);
    tiny(UI(T_K10_ONLY), K10_ONLY_X, 50u);
}

static int8_t selected(void)
{
    return g->sel_prn ? find(g->sel_sys, g->sel_prn) : -1;
}

static void draw(void)
{
    status();
    A->display_clear();
    if (!g->avail)
        no_gnss();
    else if (g->page)
        draw_bars((uint8_t)(g->page - 1u), selected());
    else
        draw_sky(selected());
    A->blit_status();
    A->blit_full();
    g->drawn_ms = A->ticks_ms();
    g->dirty = false;
}

/* MENU / *: the dial, then the page of each system in view, then the dial. */
static void next_page(void)
{
    uint8_t used;
    for (uint8_t sys = g->page; sys < SYS_COUNT; sys++)
        if (count(sys, &used)) {
            g->page = (uint8_t)(sys + 1u);
            return;
        }
    g->page = 0u;
}

/* UP / DOWN: the next or previous satellite, wrapping; on a system page,
 * among that system's satellites only. */
static void move(int8_t d)
{
    const int8_t n = (int8_t)g->nsat;
    int8_t i = selected();
    if (i < 0) i = d > 0 ? (int8_t)-1 : n;
    for (int8_t k = 0; k < n; k++) {
        i = (int8_t)(i + d);
        if (i < 0) i = (int8_t)(n - 1);
        else if (i >= n) i = 0;
        if (!g->page || g->sat[i].sys == g->page - 1u) {
            g->sel_sys = g->sat[i].sys;
            g->sel_prn = g->sat[i].prn;
            return;
        }
    }
}

__attribute__((section(".text.entry"), used))
void app_main(const app_api_t *api)
{
    state_t state;
    A = api;
    g = &state;
    memset(g, 0, sizeof(*g));
    A->asset_read(T_TITLE, g->ui, UI_SIZE);
    A->asset_read(TAB, g->tab, TAB_LEN);
    A->backlight_on();
    A->battery_sample();
    g->search_ms = A->ticks_ms();
    g->dirty = true;                    /* first screen after the first drain */

    uint8_t previous = APP_KEY_INVALID;
    uint32_t battery_at = g->search_ms;
    for (;;) {
        const uint8_t key = A->get_key();
        if (key != previous) {
            if (key == APP_KEY_EXIT) {
                /* EXIT drops the selection, then leaves a system page,
                 * then the app. */
                if (selected() >= 0) g->sel_prn = 0u;
                else if (g->page) g->page = 0u;
                else break;
                g->dirty = true;
            } else if (key == APP_KEY_MENU || key == APP_KEY_STAR) {
                next_page();
                g->dirty = true;
            } else {
                const int8_t d = A->nav_dir(key);
                if (d) {
                    move(d);
                    g->dirty = true;
                }
            }
        }
        previous = key;

        /* Drain the receiver: the driver ring holds about half a second and
         * hands over checksum-valid sentences only. The first request also
         * switches the module to GSA + GSV; a negative answer means no GNSS
         * (GPS OFF, no module, or a firmware without the service). */
        int32_t n;
        while ((n = A->radio_ctl(APP_RADIO_GNSS_LINE, APP_RADIO_GNSS_SKY, g->line)) > 0) {
            parse();
            /* Never 0 once an app runs; no "| 1": ticks_ms() steps by 10 ms,
             * so that would date the sentence after the redraw that follows. */
            g->heard_ms = A->ticks_ms();
        }
        g->avail = n >= 0;

        const uint32_t now = A->ticks_ms();
        if (g->fix && now - g->fix_ms >= SILENT_MS) {
            set_fix(0u);
            g->dirty = true;
        }
        if (g->dirty || now - g->drawn_ms >= DRAW_MS)
            draw();
        if (now - battery_at >= BATTERY_MS) {
            battery_at = now;
            A->battery_sample();
        }
        A->backlight_update();
        A->delay_ms(LOOP_MS);
    }
    /* The loader puts the module back to GGA + RMC after every app. */
}
