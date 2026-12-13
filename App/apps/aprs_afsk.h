/*
 * Shared APRS transmit code for the overlay apps that build their own frames
 * from the APRS TX profile (APRS Multi, Sat TX).  Header-only: each app
 * includes it once, after its own assets header, which must define:
 *   F_DEST     7-byte AX.25 destination address (APZK5)
 *   F_PATH     21 bytes: WIDE1-1, WIDE2-1, ARISS (AX.25-encoded)
 *   SYM_CODES  2 bytes per APRS symbol (table, code), aprs_symbols_20.CODES
 *   SYM_COUNT  number of symbols
 *
 * The profile is the 117-byte APRS TX asset block that APRS Edit edits
 * (aprs_profile.h).  These apps read it through the configuration proxy
 * (cfg_load), so APRS TX must be installed; they never cfg_save.
 *
 * AFSK as APRS TX: BK4829 tone 1, REG_71 rewritten at each NRZI transition,
 * bits timed from the resident 48 MHz cycle clock (cycles_48mhz, API 3).
 */
#ifndef APPS_APRS_AFSK_H
#define APPS_APRS_AFSK_H

#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include "app_api.h"
#include "aprs_profile.h"

static const app_api_t *gA;

/* ---- freestanding helpers: GCC may turn small loops into these calls ---- */
void *memset(void *d, int c, size_t n) {
    uint8_t *p = d; while (n--) *p++ = (uint8_t)c; return d;
}
void *memcpy(void *d, const void *s, size_t n) {
    uint8_t *p = d; const uint8_t *q = s; while (n--) *p++ = *q++; return d;
}
/* C division goes to the resident helpers (API level 2), as SSTV does */
uint64_t __aeabi_idivmod(int32_t n, int32_t d){ return gA->idivmod(n, d); }
uint64_t __aeabi_idiv(int32_t n, int32_t d) __attribute__((alias("__aeabi_idivmod")));
uint64_t __aeabi_uidivmod(uint32_t n, uint32_t d){ return gA->uidivmod(n, d); }
uint64_t __aeabi_uidiv(uint32_t n, uint32_t d) __attribute__((alias("__aeabi_uidivmod")));

/* ---- BK4829 ---- */
#define AF_REG_51   0x51   /* sub-audio off under the AFSK          */
#define AF_REG_70   0x70   /* tone 1: <15> enable, <14:8> gain      */
#define AF_REG_71   0x71   /* tone 1 frequency                      */
#define AF_MARK     12389u /* 1200 Hz */
#define AF_SPACE    22714u /* 2200 Hz */
#define AF_CYC_BIT  40000u /* 48 MHz / 1200 */
#define AF_LVL_DEF  66u
#define AF_LVL_MIN  10u
#define AF_LVL_MAX  127u
#define AF_TXDELAY  40u    /* flags before the frame (267 ms) */
#define AF_TAIL     3u

/* ---- profile (aprs_profile.h layout) ---- */
#define PR_PATH_ARISS 3u
static uint8_t prof[APRS_PROFILE_LEN];   /* raw block, as APRS Edit saved it */

static struct {
    uint8_t space, ones, lvl;
    int8_t  tw;
    uint32_t next;
} af;

static char *put(char *o, const char *s){ while(*s) *o++ = *s++; return o; }

/* Reads and checks the profile; false: APRS TX missing or profile invalid. */
static bool profLoad(void){
    gA->cfg_load(prof, APRS_PROFILE_LEN);
    uint32_t magic; memcpy(&magic, prof, 4);
    const uint8_t *d = prof + APRS_PROFILE_POS;
    if (magic != APRS_PROFILE_MAGIC || prof[APRS_PROFILE_COMMENT_LEN] > APRS_COMMENT_MAX ||
        (prof[APRS_PROFILE_ROUTE] >> 4) > PR_PATH_ARISS || prof[APRS_PROFILE_SYMBOL] >= SYM_COUNT ||
        prof[APRS_PROFILE_HEMI] > 3u || prof[APRS_PROFILE_CALL_LEN] > APRS_CALL_MAX) return false;
    for (uint8_t i = 0; i < APRS_POS_DIGITS; i++) if (d[i] > 9u) return false;
    return true;
}

/* Live K5Viewer fix (API level 4) over the stored position, as APRS TX.
 * An app defines APRS_NO_LIVEPOS to leave it out (flash). */
#ifndef APRS_NO_LIVEPOS
static void coordDigits(uint8_t *d, uint32_t cas, bool lon){
    uint32_t units = (cas + 30u) / 60u;          /* 0.01 arc-minute */
    uint32_t deg = units / 6000u, min = units % 6000u;
    if (lon){ *d++ = (uint8_t)(deg / 100u); deg %= 100u; }
    *d++ = (uint8_t)(deg / 10u); *d++ = (uint8_t)(deg % 10u);
    *d++ = (uint8_t)(min / 1000u); *d++ = (uint8_t)((min / 100u) % 10u);
    *d++ = (uint8_t)((min / 10u) % 10u); *d = (uint8_t)(min % 10u);
}
static void profLivePos(void){
    app_gps_position_t p;
    if (gA->api_level < 4u || !gA->gps_position || !gA->gps_position(&p)) return;
    coordDigits(prof + APRS_PROFILE_POS, (uint32_t)(p.lat_cas < 0 ? -p.lat_cas : p.lat_cas), false);
    coordDigits(prof + APRS_PROFILE_POS + 6, (uint32_t)(p.lon_cas < 0 ? -p.lon_cas : p.lon_cas), true);
    prof[APRS_PROFILE_HEMI] = (uint8_t)((p.lat_cas < 0 ? 1u : 0u) | (p.lon_cas < 0 ? 2u : 0u));
}
#endif

/* The source callsign: profile, else boot message. Returns its length, 0 = none. */
static uint8_t profCall(char *call){
    uint8_t n = prof[APRS_PROFILE_CALL_LEN];
    if (n) memcpy(call, prof + APRS_PROFILE_CALL, n);
    else { char b[12]; gA->boot_callsign(b, sizeof b); while (b[n] && n < 11u) { call[n] = b[n]; n++; } }
    if (n > APRS_CALL_MAX) return 0;
    for (uint8_t i = 0; i < n; i++)
        if (!((call[i] >= 'A' && call[i] <= 'Z') || (call[i] >= '0' && call[i] <= '9'))) return 0;
    return n;
}

/* "4850.90N" / "00216.25E" from the profile digits */
static uint8_t *putCoord(uint8_t *o, bool lon){
    const uint8_t *d = prof + APRS_PROFILE_POS + (lon ? 6u : 0u);
    uint8_t n = lon ? 7u : 6u;
    for (uint8_t i = 0; i < n; i++){ if (i == n - 2u) *o++ = '.'; *o++ = (uint8_t)('0' + d[i]); }
    *o++ = (uint8_t)(lon ? ((prof[APRS_PROFILE_HEMI] & 2u) ? 'W' : 'E')
                         : ((prof[APRS_PROFILE_HEMI] & 1u) ? 'S' : 'N'));
    return o;
}
/* "!4850.90N/00216.25E[" : uncompressed position, type character first */
static uint8_t *putPos(uint8_t *o, char type){
    uint8_t sym[2];
    gA->asset_read((uint16_t)(SYM_CODES + prof[APRS_PROFILE_SYMBOL] * 2u), sym, 2);
    *o++ = (uint8_t)type;
    o = putCoord(o, false); *o++ = sym[0];
    o = putCoord(o, true);  *o++ = sym[1];
    return o;
}
static uint8_t *putComment(uint8_t *o, uint8_t max){
    uint8_t n = prof[APRS_PROFILE_COMMENT_LEN];
    if (n > max) n = max;
    memcpy(o, prof + APRS_PROFILE_COMMENT, n);
    return o + n;
}

/* AX.25 header: dest (7 bytes, NULL = APZK5), source call + SSID, the profile
 * path, UI control + PID. Returns the end, NULL when there is no callsign. */
static uint8_t *putHeader(uint8_t *f, const uint8_t *dest){
    char call[12];
    uint8_t n = profCall(call);
    if (!n) return NULL;
    if (dest) memcpy(f, dest, 7); else gA->asset_read(F_DEST, f, 7);
    for (uint8_t i = 0; i < 6u; i++) f[7 + i] = (uint8_t)((i < n ? call[i] : ' ') << 1);
    uint8_t route = prof[APRS_PROFILE_ROUTE], path = (uint8_t)(route >> 4), at = 0;
    f[13] = (uint8_t)(0x60u | ((route & 15u) << 1) | (path ? 0u : 1u));
    if (path == PR_PATH_ARISS){ path = 1u; at = 14u; }
    uint8_t *o = f + 14;
    if (path){ gA->asset_read((uint16_t)(F_PATH + at), o, (uint16_t)(path * 7u)); o += path * 7u; o[-1] |= 1u; }
    *o++ = 0x03; *o++ = 0xF0;
    return o;
}
/* FCS (CRC-16/X.25) appended; returns the new length */
static uint8_t addFcs(uint8_t *f, uint8_t k){
    uint16_t c = 0xFFFFu;
    for (uint8_t i = 0; i < k; i++){
        c ^= f[i];
        for (uint8_t b = 0; b < 8u; b++) c = (c & 1u) ? (uint16_t)((c >> 1) ^ 0x8408u) : (uint16_t)(c >> 1);
    }
    c ^= 0xFFFFu;
    f[k++] = (uint8_t)c; f[k++] = (uint8_t)(c >> 8);
    return k;
}

/* ---- AFSK ---- */
static void afTone(void){
    uint32_t v = af.lvl;
    if (af.space){ v = (v * (uint32_t)(8 + af.tw)) >> 3; if (v > AF_LVL_MAX) v = AF_LVL_MAX; }
    gA->bk_write(AF_REG_71, (uint16_t)(af.space ? AF_SPACE : AF_MARK));
    gA->bk_write(AF_REG_70, (uint16_t)(0x8000u | (v << 8)));
}
static void afBit(uint8_t b){
    while ((int32_t)(gA->cycles_48mhz() - af.next) < 0) {}
    if (!b){ af.space ^= 1u; afTone(); }
    af.next += AF_CYC_BIT;
}
static void afByte(uint8_t v, bool stuff){
    for (uint8_t i = 0; i < 8u; i++){
        uint8_t b = (uint8_t)(v & 1u); v >>= 1;
        afBit(b);
        if (stuff){ if (!b) af.ones = 0; else if (++af.ones == 5u){ afBit(0); af.ones = 0; } }
    }
}
/* Key up on the TX VFO, call hook (e.g. retune), send the frame, key down.
 * The caller checks tx_state() first. */
static void afSend(const uint8_t *f, uint8_t len, void (*hook)(void)){
    gA->tx_set_params();
    gA->bk_write(AF_REG_51, 0);
    gA->tx_tone(1200);
    if (hook) hook();
    af.space = 0; afTone();
    af.next = gA->cycles_48mhz() + AF_CYC_BIT;
    for (uint8_t i = 0; i < AF_TXDELAY; i++) afByte(0x7E, false);
    af.ones = 0;
    for (uint8_t i = 0; i < len; i++) afByte(f[i], true);
    for (uint8_t i = 0; i < AF_TAIL; i++) afByte(0x7E, false);
    while ((int32_t)(gA->cycles_48mhz() - af.next) < 0) {}
    gA->tx_mute(true);
    gA->tx_end();
}

#endif
