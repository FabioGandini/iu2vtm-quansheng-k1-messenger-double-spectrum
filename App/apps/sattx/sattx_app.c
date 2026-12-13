/*
 * Sat TX - satellite pass simulator: the radio plays a LEO satellite's
 * downlink. MENU starts a pass; for its whole length the TX frequency follows
 * the Doppler curve of a circular orbit (altitude, max elevation from Sat
 * Set), while it sends SSTV pictures (the colour picture uploaded by
 * tools/satpic/satpic.py, in the chosen mode), APRS
 * frames (the APRS TX profile, as APRS Edit sets it), or both in turn, with a
 * pause after each transmission. The frequency is retuned when a transmission
 * starts and, during a picture, at every SSTV sync.
 *
 * Pass geometry (satgeo.py is the same integer model, test/doppler_model.py
 * checks it against floating point): orbit plane through the satellite,
 * observer at angle lambda0 off it, phi = omega t - phi_max (0 at TCA):
 *   cos gamma = cos lambda0 cos phi
 *   rho^2     = (r - R)^2 + 2 r R (1 - cos gamma)
 *   rho'/c    = r R omega cos lambda0 sin phi / (rho c)
 *   sin el    = (r cos gamma - R) / rho
 *   TX freq   = f0 (1 - rho'/c)
 * cos lambda0 and phi_max are precomputed per (orbit, max El) in the assets;
 * cos and sin of phi by their series (|phi| < 0.5 rad). Earth rotation ignored.
 *
 * Keys: MENU / PTT start / stop a pass · 0 Sat Set (settings; its EXIT comes
 * back here) · EXIT stops the pass, the picture being sent, or quits.
 */
#include "sattx_assets.h"
#define APRS_NO_LIVEPOS
#include "../aprs_afsk.h"
#include "../sat_profile.h"
#include "../sat_pic.h"

#define REG_30      0x30
#define REG_38      0x38
#define REG_39      0x39
#define F1100       11357u
#define F1200       12389u
#define F1300       13422u
#define F1500       15487u
#define F1900       19616u
#define F2300       23746u
#define MS(x)       ((x) * 48000u)
#define ONE         (1 << 30)
#define R8          50968        /* Earth radius, 1/8 km */
#define FRAME_MAX   140u
#define LOOP_MS     40u

typedef struct { uint32_t dur; uint16_t code, pad; } seg_t;
typedef struct {
    uint8_t  vis, lpp, nseg, pad0;
    uint16_t periods, pad;
    uint32_t pre;
    seg_t    seg[9];
} mode_t;
_Static_assert(sizeof(mode_t) == MODE_SIZE, "mode record: keep gen_assets.py in step");
typedef struct { uint32_t r8, w30ms, K, km; } alt_t;

enum { ST_READY = 0, ST_PASS, ST_TX, ST_LOS, ST_STOP, ST_DENIED, ST_BAND, ST_NOPROF, ST_NOAPRS, ST_NOPIC };

static struct {
    uint8_t  prevKey, status, spd, n, blit;
    int8_t   el;
    bool     running, redraw, pass, abort;
    int32_t  dop;                  /* 10 Hz units */
    uint32_t f0, t0, T, nextTx, tDraw;
    int32_t  cl30, pm30;
    alt_t    a;
    uint8_t  sp[SAT_PROFILE_LEN];
} g;
static char str[36];
static const uint8_t IV[] = SAT_IVALS;   /* pause after a transmission, s */

/* ---- integer helpers ---- */
__attribute__((noinline)) static int32_t m30(int32_t a, int32_t b){ return (int32_t)(((int64_t)a * b) >> 30); }
static uint32_t isqrt(uint32_t n){
    uint32_t r = 0, b = 1u << 30;
    while (b > n) b >>= 2;
    while (b){ if (n >= r + b){ n -= r + b; r = (r >> 1) + b; } else r >>= 1; b >>= 2; }
    return r;
}

/* ---- pass ---- */
static uint32_t simT(void){
    uint32_t t = (gA->ticks_ms() - g.t0) * g.spd;
    return g.pass ? (t > g.T ? g.T : t) : 0u;
}
/* Doppler (g.dop) and elevation (g.el) at sim time t ms */
static void geo(uint32_t t){
    int32_t ph = (int32_t)(g.a.w30ms * t) - g.pm30;
    int32_t p2 = m30(ph, ph);
    int32_t cs = ONE - m30(p2, (ONE >> 1) - m30(p2, ONE / 24));
    int32_t sn = m30(ph, ONE - m30(p2, ONE / 6 - m30(p2, ONE / 120)));
    int32_t cg = m30(g.cl30, cs);
    int32_t h = (int32_t)g.a.r8 - R8;
    uint32_t rho = isqrt((uint32_t)(h * h) +
                         (uint32_t)(((int64_t)(2 * (int64_t)g.a.r8 * R8) * (ONE - cg)) >> 30));
    int32_t F = (int32_t)g.a.K * (m30(g.cl30, sn) >> 15) / (int32_t)rho;
    g.dop = -(((int32_t)(g.f0 >> 12) * F) >> 18);
    int32_t se = ((m30((int32_t)g.a.r8, cg) - R8) << 15) / (int32_t)rho;
    uint16_t s[91];
    gA->asset_read(SIN, s, sizeof s);
    int8_t el = -1;
    if (se >= 0){ el = 0; while (el < 90 && s[el + 1] <= se) el++; }
    g.el = el;
}
/* the PLL to f0 + Doppler; REG_30 bit 15 (VCO calibration) toggled so the
 * new frequency takes, as the K1 APRS firmware's satellite retune (r57) */
static void retune(void){
    uint32_t f = g.f0 + (uint32_t)g.dop;
    gA->bk_write(REG_38, (uint16_t)f);
    gA->bk_write(REG_39, (uint16_t)(f >> 16));
    uint16_t r = gA->bk_read(REG_30);
    gA->bk_write(REG_30, r & 0x7FFFu);
    gA->bk_write(REG_30, r | 0x8000u);
}
static void txSetup(void){              /* power, then deviation of tone 1 */
    if (gA->api_level >= 4u && gA->tx_power) gA->tx_power(g.sp[SP_POWER]);
}

/* ---- display ---- */
static char *putu(char *o, uint32_t v){ return gA->append_u32(o, v); }
static char *put2(char *o, uint32_t v){ *o++ = (char)('0' + v / 10u); *o++ = (char)('0' + v % 10u); return o; }
static char *putMs(char *o, uint32_t ms){ uint32_t s = ms / 1000u; o = putu(o, s / 60u); *o++ = ':'; return put2(o, s % 60u); }
static void line(char *o, uint8_t ln){ *o = 0; gA->print_normal(str, 0, 0, ln); }

static void draw(bool blit){
    char s[UI_SIZE] __attribute__((aligned(4)));
    const app_api_t *A = gA;
    char *o;
    A->asset_read(0, s, UI_SIZE);
    A->display_clear();
    A->status_clear();
    A->print_inverse(s + T_TITLE, 2, 0, true, true, (uint8_t)(2u + T_TITLE_CHARS * 4u));
    A->asset_read((uint16_t)(T_ST + g.status * T_ST_STRIDE), str, T_ST_STRIDE);
    o = str; while (*o) o++;
    A->print_inverse(str, 34, 0, true, true, (uint8_t)(34u + (uint8_t)(o - str) * 4u));
    A->draw_battery();

    /* line 0: content, line 1: El and time, line 2: Doppler and LOS */
    o = put(str, s + T_CT0 + g.sp[SP_CONTENT] * 8u);
    if (g.sp[SP_CONTENT]){
        A->asset_read((uint16_t)(T_MODE + g.sp[SP_MODE] * T_MODE_STRIDE), o, T_MODE_STRIDE);
        while (*o) o++;
    }
    *o = 0; A->print_bold(str, 0, 0, 0);
    uint32_t t = simT();
    o = put(str, s + T_EL);
    o = putu(o, g.el < 0 ? 0u : (uint32_t)g.el);
    *o++ = '/'; o = putu(o, 5u + 5u * g.sp[SP_EL]);
    o = put(o, s + T_T); o = putMs(o, t);
    line(o, 1);
    o = put(str, s + T_DOP);
    int32_t d = g.dop * 10;
    if (d >= 0) *o++ = '+';
    o = A->append_i32(o, d);
    o = put(o, s + T_LOS); o = putMs(o, g.T - t);
    line(o, 2);
    A->draw_frequency(g.f0 + (uint32_t)g.dop, 0, 4);
    if (blit){ A->blit_status(); A->blit_full(); }
}

/* ---- SSTV: the colour picture (sat_pic.h), retuned at each sync ----
 * Each period starts with a tone segment (sync or separator): the line pair
 * of the period (960 B) is read from flash there, ~0.4 ms. Every scan sends
 * 320 pixels, converted from YCbCr 4:2:0 by its kind (gen_modes.py):
 * v = (Y, or 128 for R-Y / B-Y) + (KB Cb' + KR Cr') / 256. */
enum { K_Y = 0, K_Y1, K_R, K_G, K_B, K_CR, K_CB, K_RB, K_ALT };
static const int16_t KB[] = { 0, 0, 0, -88, 454, 0, 256 };
static const int16_t KR[] = { 0, 0, 359, -183, 0, 256, 0 };
static uint32_t nxt;
static uint16_t fcur;
static void tone(uint16_t f, uint32_t cyc){
    while ((int32_t)(gA->cycles_48mhz() - nxt) < 0) {}
    if (f != fcur){ gA->bk_write(AF_REG_71, f); fcur = f; }
    nxt += cyc;
}
static void sstv(void){
    const app_api_t *A = gA;
    mode_t md;
    uint8_t px[SAT_PIC_PAIR];
    uint32_t magic;
    A->sys_storage_read(SAT_PIC_BASE, &magic, 4);
    if (magic != SAT_PIC_MAGIC){ g.status = ST_NOPIC; return; }
    A->asset_read((uint16_t)(MODES + g.sp[SP_MODE] * MODE_SIZE), &md, MODE_SIZE);
    A->tx_set_params();
    A->bk_write(AF_REG_51, 0);
    A->tx_tone(1900);
    A->bk_write(AF_REG_70, (uint16_t)(0x8000u | (g.sp[SP_LEVEL] << 8)));
    retune();
    fcur = F1900;
    nxt = A->cycles_48mhz();
    tone(F1900, MS(1300u)); tone(F1200, MS(10)); tone(F1900, MS(300)); tone(F1200, MS(30));
    for (unsigned i = 0; i < 8u; i++) tone(((md.vis >> i) & 1u) ? F1100 : F1300, MS(30));
    tone(F1200, MS(30));
    if (md.pre) tone(F1200, md.pre);
    for (unsigned per = 0; per < md.periods; per++){
        unsigned y = per * SAT_PIC_H / md.periods;
        unsigned sel = md.lpp == 2u ? 0u : (y & 1u);
        for (unsigned s = 0; s < md.nseg; s++){
            const seg_t *sg = &md.seg[s];
            unsigned code = sg->code;
            if (code < K_ALT){                      /* a scan */
                if (code == K_RB) code = (per & 1u) ? K_CB : K_CR;
                const uint8_t *yl = px + (code == K_Y1 ? SAT_PIC_W : sel * SAT_PIC_W);
                int32_t kb = KB[code], kr = KR[code];
                uint32_t base = sg->dur / SAT_PIC_W, rem = sg->dur % SAT_PIC_W, err = 0;
                for (unsigned x = 0; x < SAT_PIC_W; x++){
                    int32_t cb = px[2u * SAT_PIC_W + (x >> 1)] - 128;
                    int32_t cr = px[2u * SAT_PIC_W + SAT_PIC_W / 2u + (x >> 1)] - 128;
                    int32_t v = (code < K_CR ? yl[x] : 128) + ((kb * cb + kr * cr) >> 8);
                    if (v < 0) v = 0; else if (v > 255) v = 255;
                    err += rem;
                    uint32_t d = base;
                    if (err >= SAT_PIC_W){ err -= SAT_PIC_W; d++; }
                    tone((uint16_t)(F1500 + ((v * 8291) >> 8)), d);
                }
                continue;
            }
            if (code == K_ALT) code = (per & 1u) ? F2300 : F1500;   /* Robot 36 separator */
            tone((uint16_t)code, sg->dur);
            if (!s) A->sys_storage_read(SAT_PIC_BASE + SAT_PIC_HDR + (y >> 1) * SAT_PIC_PAIR, px, SAT_PIC_PAIR);
            if (code == F1200){                 /* in the sync: Doppler, screen, keys */
                uint32_t t = simT();
                if (t >= g.T){ g.status = ST_LOS; goto out; }
                geo(t); retune();
                if (g.blit < 8u) A->blit_page(g.blit++);
                else if (A->ticks_ms() - g.tDraw >= 1000u){ g.tDraw = A->ticks_ms(); draw(false); g.blit = 0; }
                if (A->get_key() == APP_KEY_EXIT){ g.abort = true; g.prevKey = APP_KEY_EXIT; goto out; }
            }
        }
    }
out:
    while ((int32_t)(A->cycles_48mhz() - nxt) < 0) {}
    A->tx_mute(true);
    A->tx_end();
}

/* ---- APRS: the profile's position frame ---- */
static void aprs(void){
    uint8_t f[FRAME_MAX], *o;
    if (!profLoad()){ g.status = ST_NOAPRS; return; }
    o = putHeader(f, NULL);
    if (!o){ g.status = ST_NOAPRS; return; }
    o = putPos(o, '!'); o = putComment(o, APRS_COMMENT_MAX);
    af.lvl = g.sp[SP_LEVEL];
    afSend(f, addFcs(f, (uint8_t)(o - f)), retune);
}

static void transmit(void){
    const app_api_t *A = gA;
    if (A->tx_state()){ g.status = ST_DENIED; return; }
    geo(simT());
    g.status = ST_TX;
    draw(true);
    g.blit = 8u; g.tDraw = A->ticks_ms();
    txSetup();
    uint8_t c = g.sp[SP_CONTENT];
    if (c == 2u) c = (uint8_t)(1u + (g.n & 1u));     /* SSTV, APRS, SSTV, ... */
    g.n++;
    if (c == 1u) sstv(); else aprs();
    if (g.status == ST_TX) g.status = ST_PASS;
    g.nextTx = A->ticks_ms() + IV[g.sp[SP_IVAL]] * 1000u;
    g.redraw = true;
}

/* ---- settings ---- */
static bool loadSat(void){
    gA->asset_read(SAT_PROF, g.sp, SAT_PROFILE_LEN);
    uint32_t magic; memcpy(&magic, g.sp, 4); memcpy(&g.f0, g.sp + SP_FREQ, 4);
    const uint8_t *p = g.sp;
    /* Sat Set only stores values in range: the marker is enough */
    if (magic != SAT_PROFILE_MAGIC || g.f0 < 1800000u) return false;
    static const uint8_t SPD[] = SAT_SPEEDS;
    g.spd = SPD[p[SP_SPEED]];
    gA->asset_read((uint16_t)(ALTS + p[SP_ALT] * sizeof(alt_t)), &g.a, sizeof(alt_t));
    int32_t pc[2];
    gA->asset_read((uint16_t)(PASSES + (p[SP_ALT] * SAT_ELS + p[SP_EL]) * 8u), pc, 8);
    g.cl30 = pc[0]; g.pm30 = pc[1];
    g.T = (uint32_t)(2 * g.pm30) / g.a.w30ms;
    geo(0);
    return true;
}

static void startPass(void){
    if ((g.f0 < 28000000u) != (gA->tx_freq() < 28000000u)){ g.status = ST_BAND; return; }
    g.pass = true; g.t0 = gA->ticks_ms(); g.n = 0;
    g.nextTx = g.t0;
    g.status = ST_PASS;
}
static void stopPass(uint8_t st){ g.pass = false; g.status = st; g.redraw = true; }

static void keys(void){
    uint8_t key = gA->get_key();
    if (key == APP_KEY_INVALID || key == g.prevKey){ g.prevKey = key; return; }
    g.prevKey = key;
    g.redraw = true;
    gA->backlight_on();
    if (key == APP_KEY_EXIT){ if (g.pass) stopPass(ST_STOP); else g.running = false; }
    else if (key == APP_KEY_MENU || key == APP_KEY_PTT){
        if (g.pass) stopPass(ST_STOP);
        else if (g.status != ST_NOPROF) startPass();
    }
    else if (key == APP_KEY_0 && !g.pass){
        const uint8_t r = SAT_HANDOFF_RETURN;
        if (gA->handoff(SAT_SET_APP_NAME, &r, 1)) g.running = false;
    }
}

__attribute__((section(".text.entry"), used))
void app_main(const app_api_t *api){
    gA = api;
    g.prevKey = APP_KEY_INVALID;
    if (!loadSat()) g.status = ST_NOPROF;
    api->backlight_on();
    g.running = true; g.redraw = true;
    uint8_t tick = 0;
    while (g.running){
        keys();
        if (!g.running) break;
        if (g.pass){
            if (simT() >= g.T) stopPass(ST_LOS);
            else if ((int32_t)(api->ticks_ms() - g.nextTx) >= 0){
                transmit();
                if (g.abort){ g.abort = false; stopPass(ST_STOP); }
                else if (g.status == ST_LOS) stopPass(ST_LOS);
                else if (g.status >= ST_DENIED) g.pass = false;
            }
            if (++tick >= 12u){ tick = 0; geo(simT()); g.redraw = true; }
        } else if (++tick >= 125u){ tick = 0; g.redraw = true; }
        if (g.redraw){ g.redraw = false; draw(true); }
        api->battery_sample();
        api->delay_ms(LOOP_MS);
        api->backlight_update();
    }
}
