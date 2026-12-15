/* Copyright 2026 Johan Denoyer (F4WAT) - https://github.com/jdenoy
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *     Unless required by applicable law or agreed to in writing, software
 *     distributed under the License is distributed on an "AS IS" BASIS,
 *     WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *     See the License for the specific language governing permissions and
 *     limitations under the License.
 */

#include "external/printf/printf.h"
#include <string.h>

#include "py32f071_ll_bus.h"
#include "py32f071_ll_dma.h"
#include "py32f071_ll_gpio.h"
#include "py32f071_ll_system.h"
#include "py32f071_ll_rcc.h"
#include "py32f071_ll_usart.h"

#include "app/generic.h"
#include "app/gps.h"
#include "driver/bk4819.h"
#include "driver/keyboard.h"
#include "driver/st7565.h"
#include "ui/helper.h"
#include "ui/ui.h"
#include "misc.h"
#include "scheduler.h"
#include "driver/py25q16.h"
#include "settings.h"

#define GPS_USART        USART1
/* GNSS supply GPS_EN: BK4829 pin 2, REG_33 bit 0. The stock firmware drives
 * it from FUN_08018de0 (on) / FUN_08019018 (off) as FUN_08017e48(6, x),
 * whose mask is 0x40 >> 6 = 0x01. */
#define GPS_POWER_PIN    BK4819_K10_GPS_EN
#define GPS_DMA_CHANNEL  LL_DMA_CHANNEL_2   // free on the K10: ENABLE_UART is off
#define GPS_BAUD_SWITCH  4u                 // 2 s without a valid sentence: try the next rate
#define GPS_FIX_MAX_AGE_10MS 300u            // RMC is normally emitted once per second
#define GPS_FIX_WAIT_10MS    120u            // one RMC period, plus the sentence time

/* Auto-baud like the stock firmware (FUN_0801a7c0, table at 0x0801DF54 =
 * 115200, 9600, 38400), the ATGM336H factory rate (9600) first. */
static const uint32_t gpsBauds[] = { 9600u, 115200u, 38400u };
#define GPS_ABSENT_500MS (GPS_BAUD_SWITCH * (uint8_t)ARRAY_SIZE(gpsBauds))  // every rate tried: "NO GPS"
static uint8_t gpsBaudIdx;
static bool    gpsConfigured;               // sentence filter sent at the current rate
static uint32_t gpsFixUpdated10ms;           // last valid RMC position
static uint32_t gpsLastPoll10ms;              // detects an untrustworthy DMA backlog
static uint32_t gpsRmcSequence;               // every checksum-valid RMC, fix or no fix
enum { GPS_PRESENCE_UNKNOWN = 0, GPS_PRESENCE_PRESENT, GPS_PRESENCE_ABSENT };
static uint8_t gpsPresence;
static bool    gpsProbeOnly;                 // detection while the saved setting is OFF
static bool    gpsSky;                       // an overlay wants GSA + GSV too (Sky View)
static char   *gpsSink;                      // GPS_ReadLine: where the next sentence goes
static uint8_t gpsSinkLen;

/* Sentence filters ($PCAS03: GGA, GLL, GSA, GSV, RMC, VTG, ZDA, ANT). The
 * stock only turns GSV off ($PCAS03,1,1,1,0,1,1,1,1*03). Keep just GGA and
 * RMC: less traffic at 115200, fewer lost sentences. Sky View adds GSA (the
 * satellites of the fix) and GSV (every satellite in view), about 650 B/s
 * with GPS + BeiDou, within the 960 B/s of 9600 baud. */
static const char gpsFilter[]    = "$PCAS03,1,0,0,0,1,0,0,0*02\r\n";
static const char gpsFilterSky[] = "$PCAS03,1,0,1,1,1,0,0,0*02\r\n";

gps_t gGps;

static uint8_t  gpsDma[512];               // ~44 ms of 115200 baud between two polls
static uint16_t gpsReadPos;
static char     gpsLine[GPS_LINE_MAX];      // NMEA max 82 chars + margin
static uint8_t  gpsLineLen;
static uint8_t  gpsSilence500ms;

// Debug view: the raw byte stream and counters.
#define GPS_RAW_COLS  32                    // tiny font: ~4 px per char
#ifdef ENABLE_FEAT_K10_GPS_DEBUG
static uint16_t gpsRxOk, gpsRxBad;
static uint32_t gpsRxBytes;                 // every byte the DMA brought in
static uint16_t gpsTicks;                   // 500 ms ticks, proves the tick runs
static uint8_t  gpsLastBytes[6];            // last bytes, shown in hex
static uint32_t gpsRxMark;                  // gpsRxBytes one second ago
static uint16_t gpsRxRate;                  // bytes per second
#define GPS_STREAM_ROWS 5
#define GPS_STREAM_LEN (GPS_RAW_COLS * GPS_STREAM_ROWS)
static char     gpsStream[GPS_STREAM_LEN];  // last raw bytes as text, line endings or not
static char     gpsShown[GPS_STREAM_LEN];   // what the screen shows (frozen copy with '*')
static uint8_t  gpsShownHex[6];
static bool     gpsFrozen;
static bool     gpsRawView;
#define GPS_DBG(x) x
#else
#define GPS_DBG(x)
#endif

/* Every UTC offset in use, in quarter hours (Nepal +5:45, Chatham +12:45,
 * Eucla +8:45, Marquesas -9:30, Newfoundland -3:30...). */
static const int8_t gpsTzQuarters[GPS_TZ_COUNT] = {
    -48, -44, -40, -38, -36, -32, -28, -24, -20, -16,
    -14, -12,  -8,  -4,   0,   4,   8,  12,  14,  16,
     18,  20,  22,  23,  24,  26,  28,  32,  35,  36,
     38,  40,  42,  44,  48,  51,  52,  56
};

// ---------------------------------------------------------------------------
// UART + DMA (same circular-DMA scheme as driver/uart.c, at 9600 baud)

static void GPS_HwStart(void)
{
    BK4819_K10SetSupply(GPS_POWER_PIN, true);   // power the module

    LL_IOP_GRP1_EnableClock(LL_IOP_GRP1_PERIPH_GPIOA);
    LL_AHB1_GRP1_EnableClock(LL_AHB1_GRP1_PERIPH_DMA1);
    LL_APB1_GRP2_EnableClock(LL_APB1_GRP2_PERIPH_SYSCFG);
    LL_APB1_GRP2_EnableClock(LL_APB1_GRP2_PERIPH_USART1);

    LL_GPIO_InitTypeDef gpio;
    LL_GPIO_StructInit(&gpio);
    gpio.Pin        = LL_GPIO_PIN_9 | LL_GPIO_PIN_10;   // PA9 TX, PA10 RX
    gpio.Mode       = LL_GPIO_MODE_ALTERNATE;
    gpio.Alternate  = LL_GPIO_AF1_USART1;
    gpio.Speed      = LL_GPIO_SPEED_FREQ_HIGH;
    gpio.OutputType = LL_GPIO_OUTPUT_PUSHPULL;
    gpio.Pull       = LL_GPIO_PULL_UP;                  // idle high when no module
    LL_GPIO_Init(GPIOA, &gpio);

    LL_DMA_DisableChannel(DMA1, GPS_DMA_CHANNEL);
    LL_DMA_InitTypeDef dma;
    LL_DMA_StructInit(&dma);
    dma.Direction              = LL_DMA_DIRECTION_PERIPH_TO_MEMORY;
    dma.Mode                   = LL_DMA_MODE_CIRCULAR;
    dma.PeriphOrM2MSrcAddress  = LL_USART_DMA_GetRegAddr(GPS_USART);
    dma.PeriphOrM2MSrcIncMode  = LL_DMA_PERIPH_NOINCREMENT;
    dma.PeriphOrM2MSrcDataSize = LL_DMA_PDATAALIGN_BYTE;
    dma.MemoryOrM2MDstAddress  = (uint32_t)gpsDma;
    dma.MemoryOrM2MDstDataSize = LL_DMA_MDATAALIGN_BYTE;
    dma.MemoryOrM2MDstIncMode  = LL_DMA_MEMORY_INCREMENT;
    dma.NbData                 = sizeof(gpsDma);
    dma.Priority               = LL_DMA_PRIORITY_MEDIUM;
    LL_DMA_Init(DMA1, GPS_DMA_CHANNEL, &dma);
    LL_SYSCFG_SetDMARemap(DMA1, GPS_DMA_CHANNEL, LL_SYSCFG_DMA_MAP_USART1_RD);

    LL_APB1_GRP2_ForceReset(LL_APB1_GRP2_PERIPH_USART1);
    LL_APB1_GRP2_ReleaseReset(LL_APB1_GRP2_PERIPH_USART1);

    LL_USART_InitTypeDef usart;
    LL_USART_StructInit(&usart);
    usart.BaudRate          = gpsBauds[gpsBaudIdx];
    usart.TransferDirection = LL_USART_DIRECTION_TX_RX;
    LL_USART_Init(GPS_USART, &usart);
    /* BRR is set by LL_USART_Init() from LL_RCC_GetSystemClocksFreq() (PCLK1),
     * which now reads the real 48 MHz since HSE_VALUE is defined to the true
     * 16 MHz crystal (HSE x 3 = 48; see the uv-k10-pro-clock-48-72 study and
     * the global define in the top CMakeLists). "9600" -> BRR 5000, correct.
     * The earlier manual BRR override, needed while HSE_VALUE was the wrong
     * 24 MHz (clock read as 72), is no longer required. Oversampling 16 (LL). */
    LL_USART_EnableDMAReq_RX(GPS_USART);

    gpsReadPos = 0;
    gpsLineLen = 0;
    gpsConfigured = false;
    LL_DMA_EnableChannel(DMA1, GPS_DMA_CHANNEL);
    LL_USART_Enable(GPS_USART);
}

// Blocking send of a short CASIC command (bounded wait, never hangs).
static void GPS_Send(const char *cmd)
{
    while (*cmd) {
        for (uint32_t t = 0; !LL_USART_IsActiveFlag_TXE(GPS_USART) && t < 20000u; t++) {}
        LL_USART_TransmitData8(GPS_USART, (uint8_t)*cmd++);
    }
}

static void GPS_HwStop(void)
{
    LL_USART_Disable(GPS_USART);
    LL_DMA_DisableChannel(DMA1, GPS_DMA_CHANNEL);
    BK4819_K10SetSupply(GPS_POWER_PIN, false);  // module off: no current draw
}

static void GPS_ResetData(void)
{
    const uint8_t en = gGps.enabled, tz = gGps.tz, dst = gGps.dst;
    memset(&gGps, 0, sizeof(gGps));
    gGps.enabled = en;
    gGps.tz      = tz;
    gGps.dst     = dst;
    gGps.state   = en ? GPS_STATE_WAIT : GPS_STATE_OFF;
    gpsFixUpdated10ms = 0;
    gpsSilence500ms = 0;
}

// ---------------------------------------------------------------------------
// Settings: 4 bytes at K10_GPS_ADDR = enabled, tz index, dst, format marker.

void GPS_SaveSettings(void)
{
    const uint8_t rec[4] = { gGps.enabled, gGps.tz, gGps.dst, K10_GPS_MAGIC };
    PY25Q16_WriteBuffer(K10_GPS_ADDR, rec, sizeof(rec), false);
}

void GPS_Init(void)
{
    uint8_t rec[4];
    PY25Q16_ReadBuffer(K10_GPS_ADDR, rec, sizeof(rec));
    if (rec[3] == K10_GPS_MAGIC) {
        gGps.enabled = rec[0] != 0;
        gGps.tz      = rec[1] < GPS_TZ_COUNT ? rec[1] : GPS_TZ_DEFAULT;
        gGps.dst     = rec[2] != 0;
    } else {
        gGps.enabled = 0;   // off until switched on in the menu (still experimental)
        gGps.tz      = GPS_TZ_DEFAULT;
        gGps.dst     = 0;
    }

    /* Escape hatch: EXIT held at power-on keeps the GNSS, including the
     * presence probe, off for this session (not saved). */
    const bool skipGps = KEYBOARD_Poll() == KEY_EXIT;
    if (skipGps)
        gGps.enabled = 0;

    gpsPresence = GPS_PRESENCE_UNKNOWN;
    gpsProbeOnly = false;
    GPS_ResetData();
    if (gGps.enabled)
        GPS_HwStart();
    else if (!skipGps) {
        /* K10 Basic has no GNSS module.  Probe it in the background even when
         * the user setting is OFF; the GPS menus will display N/A if no valid
         * NMEA is heard at any of the stock baud rates. */
        gpsProbeOnly = true;
        GPS_HwStart();
    }
}

void GPS_SetEnabled(bool on)
{
    if (on && gpsPresence == GPS_PRESENCE_ABSENT)
        return;
    if ((gGps.enabled != 0) == on)
        return;
    gpsProbeOnly = false;
    gGps.enabled = on;
    GPS_ResetData();
    if (on)
        GPS_HwStart();
    else
        GPS_HwStop();
    GPS_SaveSettings();
}

// ---------------------------------------------------------------------------
// NMEA

// Start of comma-separated field n (0 = sentence name), or NULL.
static const char *GPS_Field(uint8_t n)
{
    const char *p = gpsLine;
    while (n) {
        if (*p == '\0' || *p == '*')
            return NULL;
        if (*p++ == ',')
            n--;
    }
    return (*p == ',' || *p == '*' || *p == '\0') ? NULL : p;   // empty field
}

static uint8_t GPS_Num2(const char *p)
{
    return (uint8_t)((p[0] - '0') * 10 + (p[1] - '0'));
}

static bool GPS_IsDigits(const char *p, uint8_t n)
{
    while (n--)
        if (*p < '0' || *p++ > '9')
            return false;
    return true;
}

// "ddmm.mmmm" / "dddmm.mmmm" to micro-degrees.
static int32_t GPS_Coord(const char *p, char hemi)
{
    uint32_t ip = 0, frac = 0, scale = 10000;
    while (*p >= '0' && *p <= '9')
        ip = ip * 10 + (uint32_t)(*p++ - '0');
    if (*p == '.') {
        p++;
        while (*p >= '0' && *p <= '9' && scale > 1) {
            scale /= 10;
            frac += (uint32_t)(*p++ - '0') * scale;
        }
    }
    const uint32_t minE4 = (ip % 100) * 10000 + frac;            // minutes x 10^4
    const int32_t  v     = (int32_t)((ip / 100) * 1000000 + minE4 * 100 / 60);
    return (hemi == 'S' || hemi == 'W') ? -v : v;
}

static void GPS_ParseLine(void)
{
    // Checksum: XOR of everything between '$' and '*'.
    char *star = strchr(gpsLine, '*');
    if (star == NULL || star[1] == '\0' || star[2] == '\0') {
        GPS_DBG(gpsRxBad++);
        return;
    }
    uint8_t sum = 0;
    for (const char *p = gpsLine; p < star; p++)
        sum ^= (uint8_t)*p;
    uint8_t rx = 0;
    for (uint8_t i = 1; i <= 2; i++) {
        const char c = star[i];
        rx = (uint8_t)(rx << 4) | (uint8_t)(c <= '9' ? c - '0' : (c & 0xDF) - 'A' + 10);
    }
    if (rx != sum || strlen(gpsLine) < 6) {
        GPS_DBG(gpsRxBad++);
        return;
    }
    GPS_DBG(gpsRxOk++);
    if (gpsSink) {
        // GPS_ReadLine: hand this checked sentence over; GPS_Poll stops after it.
        gpsSinkLen = (uint8_t)strlen(gpsLine);
        memcpy(gpsSink, gpsLine, gpsSinkLen + 1u);
    }

    gpsPresence = GPS_PRESENCE_PRESENT;
    if (gpsProbeOnly) {
        /* Presence is all the OFF-state probe needed.  Do not leave the
         * module powered or alter the live OFF state. */
        gpsProbeOnly = false;
        GPS_HwStop();
        gGps.state = GPS_STATE_OFF;
        return;
    }

    gpsSilence500ms = 0;
    if (!gpsConfigured) {
        GPS_Send(gpsSky ? gpsFilterSky : gpsFilter);
        gpsConfigured = true;
    }
    if (gGps.state == GPS_STATE_WAIT || gGps.state == GPS_STATE_ABSENT)
        gGps.state = GPS_STATE_SEARCH;

    const char *type = gpsLine + 2;   // talker GP/GN/BD/GL... ignored
    const char *f;

    if (strncmp(type, "RMC", 3) == 0) {
        const char *t = GPS_Field(1), *d = GPS_Field(9);
        if (t && d && GPS_IsDigits(t, 6) && GPS_IsDigits(d, 6)) {
            gGps.hour  = GPS_Num2(t);
            gGps.min   = GPS_Num2(t + 2);
            gGps.sec   = GPS_Num2(t + 4);
            gGps.day   = GPS_Num2(d);
            gGps.month = GPS_Num2(d + 2);
            gGps.year  = 2000 + GPS_Num2(d + 4);
            gGps.timeValid = gGps.month >= 1 && gGps.month <= 12 && gGps.day >= 1;
        }
        f = GPS_Field(2);
        const bool fix = f && *f == 'A';
        const char *la = GPS_Field(3), *ns = GPS_Field(4), *lo = GPS_Field(5), *ew = GPS_Field(6);
        if (fix && la && ns && lo && ew) {
            gGps.lat   = GPS_Coord(la, *ns);
            gGps.lon   = GPS_Coord(lo, *ew);
            gGps.state = GPS_STATE_FIX;
            gpsFixUpdated10ms = SCHEDULER_GetTick10ms();
        } else {
            gGps.state = GPS_STATE_SEARCH;
        }
        gpsRmcSequence++;
    } else if (strncmp(type, "GGA", 3) == 0) {
        uint8_t n = 0;
        f = GPS_Field(7);   // satellites in use
        while (f && *f >= '0' && *f <= '9')
            n = (uint8_t)(n * 10 + (*f++ - '0'));
        gGps.sats = n;

        f = GPS_Field(9);   // altitude above mean sea level, metres ("123.4")
        if (f) {
            const bool neg = *f == '-';
            int32_t a = 0;
            if (neg)
                f++;
            while (*f >= '0' && *f <= '9' && a < 30000)
                a = a * 10 + (*f++ - '0');
            gGps.alt = (int16_t)(neg ? -a : a);
        }
    }
}

static uint16_t GPS_DmaWritePos(void)
{
    /* NDTR counts down to 0 and reloads: a read of 0 maps to index 0. */
    return (uint16_t)((sizeof(gpsDma) -
                       LL_DMA_GetDataLength(DMA1, GPS_DMA_CHANNEL)) % sizeof(gpsDma));
}

void GPS_Poll(void)
{
    if (!gGps.enabled && !gpsProbeOnly)
        return;

    gpsLastPoll10ms = SCHEDULER_GetTick10ms();
    const uint16_t writePos = GPS_DmaWritePos();
    while (gpsReadPos != writePos) {
        const char c = (char)gpsDma[gpsReadPos];
#ifdef ENABLE_FEAT_K10_GPS_DEBUG
        gpsLastBytes[gpsRxBytes % sizeof(gpsLastBytes)] = (uint8_t)c;
        gpsStream[gpsRxBytes % GPS_STREAM_LEN] =
            (c == '\r' || c == '\n') ? '|' : (c >= ' ' && c <= '~') ? c : '.';
        gpsRxBytes++;
#endif
        gpsReadPos = (uint16_t)((gpsReadPos + 1) % sizeof(gpsDma));

        if (c == '$') {
            gpsLineLen = 0;
            gpsLine[0] = '\0';
        } else if (c == '\r' || c == '\n') {
            if (gpsLineLen) {
                gpsLine[gpsLineLen] = '\0';
                GPS_ParseLine();
                gpsLineLen = 0;
                if (gpsSink && gpsSinkLen)
                    break;   // GPS_ReadLine got its sentence: leave the rest queued
            }
        } else if (gpsLineLen < sizeof(gpsLine) - 1) {
            gpsLine[gpsLineLen++] = c;
        } else {
            gpsLineLen = 0;   // overlong: drop the sentence
        }
    }
}

static bool GPS_FixIsRecent(void)
{
    return gGps.state == GPS_STATE_FIX &&
           SCHEDULER_GetTick10ms() - gpsFixUpdated10ms <= GPS_FIX_MAX_AGE_10MS;
}

bool GPS_GetPosition(int32_t *lat, int32_t *lon)
{
    /* No module (K10 Basic) or one gone silent: the receiver is stopped or
     * mute, so waiting for an RMC would only cost 1.2 s per request. */
    if (lat == NULL || lon == NULL || !gGps.enabled ||
        gpsPresence == GPS_PRESENCE_ABSENT || gGps.state == GPS_STATE_ABSENT)
        return false;

    /* An overlay that asks rarely (the APRS TX beacon timer) leaves the
     * 512-byte DMA ring unread for minutes. Its contents have no arrival
     * timestamp: if the receiver went silent, parsing its last old RMC now
     * would make that position look fresh. Drop an untrustworthy backlog and
     * accept only an RMC received after this request. */
    const uint32_t now = SCHEDULER_GetTick10ms();
    const bool staleBacklog = now - gpsLastPoll10ms > GPS_FIX_MAX_AGE_10MS;
    uint32_t rmcSequence = gpsRmcSequence;

    if (staleBacklog) {
        /* Wait below even while the module is undetected (an overlay took the
         * foreground before its first valid sentence, and the probe concludes
         * only in the main loop): a request that comes rarely would otherwise
         * drop the backlog every time and never recognise the module. */
        gpsReadPos = GPS_DmaWritePos();
        gpsLineLen = 0;
    } else {
        GPS_Poll();
        if (GPS_FixIsRecent()) {
            *lat = gGps.lat;
            *lon = gGps.lon;
            return true;
        }
        /* A current no-fix RMC is authoritative, and a module still undetected
         * (WAIT) is not worth waiting for. Waiting is useful only when the
         * previous fix merely aged while the stream stayed between RMCs. */
        if (gGps.state != GPS_STATE_FIX)
            return false;
        rmcSequence = gpsRmcSequence;
    }

    const uint32_t start = SCHEDULER_GetTick10ms();
    while (gpsRmcSequence == rmcSequence &&
           SCHEDULER_GetTick10ms() - start < GPS_FIX_WAIT_10MS)
        GPS_Poll();

    /* No new RMC for a whole period: the old fix is lost and the next call
     * must not spend another 1.2 s waiting for the same silent receiver. */
    if (gpsRmcSequence == rmcSequence) {
        if (gGps.state == GPS_STATE_FIX)
            gGps.state = GPS_STATE_SEARCH;
        return false;
    }
    if (!GPS_FixIsRecent())
        return false;

    *lat = gGps.lat;
    *lon = gGps.lon;
    return true;
}

void GPS_SetSky(bool sky)
{
    if (gpsSky == sky)
        return;
    gpsSky = sky;
    /* Not configured yet at this rate: GPS_ParseLine sends the right filter
     * with the first valid sentence. Off: nothing listens. */
    if (gGps.enabled && gpsConfigured)
        GPS_Send(sky ? gpsFilterSky : gpsFilter);
}

int16_t GPS_ReadLine(char *line, bool sky)
{
    if (line == NULL || !gGps.enabled || gpsPresence == GPS_PRESENCE_ABSENT ||
        gGps.state == GPS_STATE_ABSENT)
        return -1;
    GPS_SetSky(sky);
    gpsSink = line;
    gpsSinkLen = 0;
    GPS_Poll();
    gpsSink = NULL;
    const uint8_t len = gpsSinkLen;
    gpsSinkLen = 0;
    return len;
}

uint8_t GPS_StatusIcon(void)
{
    if (!gGps.enabled || gpsPresence != GPS_PRESENCE_PRESENT)
        return GPS_ICON_NONE;
    if (GPS_FixIsRecent())
        return GPS_ICON_FIX;
    return GPS_ICON_NO_FIX;
}

bool GPS_IsPresent(void)
{
    return gpsPresence == GPS_PRESENCE_PRESENT;
}

bool GPS_IsAbsent(void)
{
    return gpsPresence == GPS_PRESENCE_ABSENT;
}

void GPS_Tick500ms(void)
{
    // Redraw the status bar only when the marker changes.
    static uint8_t shownIcon = 0xFF;
    const uint8_t icon = GPS_StatusIcon();
    if (icon != shownIcon) {
        shownIcon = icon;
        gUpdateStatus = true;
    }

#ifdef ENABLE_FEAT_K10_GPS_DEBUG
    gpsTicks++;
    if ((gpsTicks & 1) == 0) {
        gpsRxRate = (uint16_t)(gpsRxBytes - gpsRxMark);
        gpsRxMark = gpsRxBytes;
    }
#endif
    if (gScreenToDisplay == DISPLAY_GPS)
        gUpdateDisplay = true;               // refresh even when the GPS is off
    if (!gGps.enabled && !gpsProbeOnly)
        return;
    if (gpsSilence500ms < 255)
        gpsSilence500ms++;

    if (gpsSilence500ms == GPS_ABSENT_500MS) {
        if (gpsPresence == GPS_PRESENCE_UNKNOWN) {
            /* A complete auto-baud pass found no valid sentence: this is a
             * K10 Basic (or a missing/dead module).  Stop probing; the GPS
             * menu values and side-key actions will now report N/A. */
            gpsPresence = GPS_PRESENCE_ABSENT;
            gpsProbeOnly = false;
            GPS_HwStop();
            gGps.state = gGps.enabled ? GPS_STATE_ABSENT : GPS_STATE_OFF;
            gUpdateStatus = true;
            gUpdateDisplay = true;
            return;
        }
        // Nothing understood at any rate: no module, unpowered or dead.
        GPS_ResetData();
        gpsSilence500ms = GPS_ABSENT_500MS;
        gGps.state = GPS_STATE_ABSENT;
    }
    if (gpsSilence500ms >= GPS_BAUD_SWITCH && (gpsSilence500ms % GPS_BAUD_SWITCH) == 0) {
        // Keep cycling the rates, like the stock, so a late module is found.
        gpsBaudIdx = (uint8_t)((gpsBaudIdx + 1) % ARRAY_SIZE(gpsBauds));
        GPS_HwStart();
    }
    if (gpsSilence500ms > 2 * GPS_ABSENT_500MS)
        gpsSilence500ms = GPS_ABSENT_500MS;   // stay "absent", keep cycling
}

// ---------------------------------------------------------------------------
// Display helpers

void GPS_FormatTz(char *s, uint8_t index)
{
    const int8_t q = gpsTzQuarters[index < GPS_TZ_COUNT ? index : GPS_TZ_UTC];
    const uint8_t a = (uint8_t)(q < 0 ? -q : q);
    sprintf(s, "UTC%c%02u:%02u", q < 0 ? '-' : '+', a / 4, (a % 4) * 15);
}

static uint8_t GPS_MonthDays(uint8_t m, uint16_t y)
{
    if (m == 2)
        return (uint8_t)(28 + (((y % 4) == 0 && (y % 100) != 0) || (y % 400) == 0));
    return (uint8_t)(30 + ((m + (m > 7)) & 1));
}

// Local date and time: UTC + offset (+1 h with manual summer time). The offset
// stays within -12 h .. +15 h, so the date moves by one day at most.
static void GPS_LocalTime(uint8_t *hh, uint8_t *mm, uint8_t *dd, uint8_t *mo, uint16_t *yy)
{
    int16_t  minutes = (int16_t)(gGps.hour * 60 + gGps.min
                     + gpsTzQuarters[gGps.tz] * 15 + (gGps.dst ? 60 : 0));
    uint8_t  d = gGps.day, m = gGps.month;
    uint16_t y = gGps.year;
    if (minutes < 0) {
        minutes += 1440;
        if (--d == 0) {
            if (--m == 0) { m = 12; y--; }
            d = GPS_MonthDays(m, y);
        }
    } else if (minutes >= 1440) {
        minutes -= 1440;
        if (++d > GPS_MonthDays(m, y)) {
            d = 1;
            if (++m > 12) { m = 1; y++; }
        }
    }
    *hh = (uint8_t)(minutes / 60);
    *mm = (uint8_t)(minutes % 60);
    *dd = d;
    *mo = m;
    *yy = y;
}

static const char *const gpsStateName[] = { "OFF", "WAIT", "SEARCH", "FIX", "NO GPS" };

static void GPS_FormatCoord(char *s, int32_t v, uint8_t degDigits, char pos, char neg)
{
    const uint32_t a = (uint32_t)(v < 0 ? -v : v);
    sprintf(s, degDigits == 2 ? "%02u.%05u%c" : "%03u.%05u%c",
            (unsigned)(a / 1000000), (unsigned)((a % 1000000) / 10), v < 0 ? neg : pos);
}

// Menu coordinates use four decimals so longitude fits the 9-character value
// pane with the regular 8-pixel menu font.
static void GPS_FormatMenuCoord(char *s, int32_t v, uint8_t degDigits, char pos, char neg)
{
    const uint32_t a = (uint32_t)(v < 0 ? -v : v);
    sprintf(s, degDigits == 2 ? "%02u.%04u%c" : "%03u.%04u%c",
            (unsigned)(a / 1000000), (unsigned)((a % 1000000) / 100), v < 0 ? neg : pos);
}

void GPS_FormatInfo(char *s, uint8_t page)
{
    if (page == 0) {
        if (gGps.state != GPS_STATE_FIX) {
            strcpy(s, "NO FIX\n--\n--");
            return;
        }

        char *p = s;
        GPS_FormatMenuCoord(p, gGps.lat, 2, 'N', 'S');
        p += strlen(p);
        *p++ = '\n';
        GPS_FormatMenuCoord(p, gGps.lon, 3, 'E', 'W');
        p += strlen(p);
        *p++ = '\n';
        sprintf(p, "%d M", gGps.alt);
        return;
    }

    char *p = s;
    p += sprintf(p, "%s\n%u SAT\n", gpsStateName[gGps.state], gGps.sats);
    if (gGps.timeValid) {
        uint8_t hh, mm, dd, mo;
        uint16_t yy;
        GPS_LocalTime(&hh, &mm, &dd, &mo, &yy);
        sprintf(p, "%02u:%02u:%02u", hh, mm, gGps.sec);
    } else {
        strcpy(p, "--:--:--");
    }
}

// ---------------------------------------------------------------------------
// GPS screen (side-key action "GPS INFO"): no timeout, EXIT to leave.

void GPS_OpenScreen(void)
{
    gUpdateStatus = true;
    GUI_SelectNextDisplay(DISPLAY_GPS);
}

void GPS_ProcessKeys(KEY_Code_t Key, bool bKeyPressed, bool bKeyHeld)
{
    if (Key == KEY_PTT) {
        GENERIC_Key_PTT(bKeyPressed);
        return;
    }
    if (!bKeyPressed || bKeyHeld)
        return;
#ifdef ENABLE_FEAT_K10_GPS_DEBUG
    if (Key == KEY_MENU) {
        gpsRawView = !gpsRawView;   // summary <-> raw NMEA stream
        gUpdateDisplay = true;
        return;
    }
    if (gpsRawView && Key == KEY_STAR) {
        gpsFrozen = !gpsFrozen;     // freeze the screen to read it
        gUpdateDisplay = true;
        return;
    }
#endif
    if (Key == KEY_EXIT) {
        gRequestDisplayScreen = DISPLAY_MAIN;
        gUpdateStatus = true;
    }
}

#ifdef ENABLE_FEAT_K10_GPS_DEBUG
// Hex digits (the firmware printf has no %X).
static char *GPS_Hex(char *p, uint16_t v, uint8_t digits)
{
    static const char hex[] = "0123456789ABCDEF";
    while (digits--)
        *p++ = hex[(v >> (digits * 4)) & 0xF];
    *p = '\0';
    return p;
}

// Raw NMEA stream view (MENU on the GPS screen, debug builds only).
static void GPS_DisplayDebug(void)
{
    char s[48];
    // Debug view. gFrameBuffer is FRAME_LINES (7) pages = 56 pixel rows
    // and UI_DrawPixelBuffer does not clip, so every 6-row text line must
    // start at y <= 50 and stay within 32 chars (128 px): the first build
    // drew down to y 62 and wrote past the frame buffer, crashing the radio.
    sprintf(s, "%u %uB/S OK%u BAD%u", (unsigned)gpsBauds[gpsBaudIdx], gpsRxRate, gpsRxOk, gpsRxBad);
    s[GPS_RAW_COLS] = '\0';
    GUI_DisplaySmallest(s, 0, 0, false, true);
    // Then: ticks, bytes received, PCLK as LL sees it and the BRR divider,
    // the last bytes in hex, and the raw stream ('*' freezes it).
    if (!gpsFrozen) {
        // Oldest to newest, so the text reads left to right, top to bottom.
        for (uint16_t i = 0; i < GPS_STREAM_LEN; i++) {
            const char c = gpsStream[(gpsRxBytes + i) % GPS_STREAM_LEN];
            gpsShown[i] = c ? c : ' ';
        }
        for (uint8_t i = 0; i < sizeof(gpsShownHex); i++)
            gpsShownHex[i] = gpsLastBytes[(gpsRxBytes + i) % sizeof(gpsLastBytes)];
    }
    // Clock check: PCLK as the LL driver computes it (kHz) and the BRR
    // divider actually programmed; real rate = real PCLK / BRR.
    LL_RCC_ClocksTypeDef clk;
    LL_RCC_GetSystemClocksFreq(&clk);
    char *h;
    sprintf(s, "T%u RX%u P%u BRR%u", gpsTicks, (unsigned)gpsRxBytes,
            (unsigned)(clk.PCLK1_Frequency / 1000u), (unsigned)LL_USART_ReadReg(GPS_USART, BRR));
    s[GPS_RAW_COLS] = '\0';
    GUI_DisplaySmallest(s, 0, 7, false, true);
    h = s;
    for (uint8_t i = 0; i < sizeof(gpsShownHex); i++) {
        h = GPS_Hex(h, gpsShownHex[i], 2);
        *h++ = ' ';
    }
    strcpy(h, gpsFrozen ? "FROZEN" : "");
    GUI_DisplaySmallest(s, 0, 14, false, true);
    // Raw stream as text: '|' = CR/LF, '.' = not printable. Rows 21..54.
    for (uint8_t l = 0; l < GPS_STREAM_ROWS; l++) {
        memcpy(s, gpsShown + l * GPS_RAW_COLS, GPS_RAW_COLS);
        s[GPS_RAW_COLS] = '\0';
        GUI_DisplaySmallest(s, 0, (uint8_t)(21 + l * 7), false, true);
    }
    ST7565_BlitFullScreen();
}
#endif

/* GPS screen. Small font = 7 px per character: keep every line at 18
 * characters or fewer (centring underflows beyond that) and on lines 0..6
 * (gFrameBuffer has 7 pages; the print helpers do not clip). */
static void GPS_PrintRight(const char *s, uint8_t line)
{
    UI_PrintStringSmallNormal(s, (uint8_t)(LCD_WIDTH - strlen(s) * 7u), 0, line);
}

// Small inverse label, matching the tags used throughout the firmware UI.
static void GPS_Tag(const char *s, uint8_t x, uint8_t line)
{
    GUI_DisplaySmallestInverse(s, x, line, false, true,
                               (uint8_t)(x + strlen(s) * 4u));
}

void GPS_Display(void)
{
    char s[20];

    UI_DisplayClear();
#ifdef ENABLE_FEAT_K10_GPS_DEBUG
    if (gpsRawView) {
        GPS_DisplayDebug();
        return;
    }
#endif

    // GPS INFO has no OFF or missing-module screen. The action normally
    // rejects both cases; this also closes the view if the state changes while
    // it is already open.
    if (!gGps.enabled || !GPS_IsPresent() || gGps.state == GPS_STATE_ABSENT) {
        gRequestDisplayScreen = DISPLAY_MAIN;
        gUpdateStatus = true;
        return;
    }

    // Local date and time.
    if (gGps.timeValid) {
        uint8_t hh, mm, dd, mo;
        uint16_t yy;
        GPS_LocalTime(&hh, &mm, &dd, &mo, &yy);
        // One line, 17 characters (limit 18): "03/12/26 14:32:05".
        sprintf(s, "%02u/%02u/%02u %02u:%02u:%02u", dd, mo, yy % 100u, hh, mm, gGps.sec);
        UI_PrintStringSmallNormal(s, 0, 127, 0);
    } else {
        UI_PrintStringSmallNormal("--/--/-- --:--:--", 0, 127, 0);
    }

    // State, local time zone and satellites form a compact bottom strip.
    // Dynamic offsets keep every UTC quarter-hour and optional DST suffix
    // fitting on the same line without changing the status bar above.
    const char *state = gpsStateName[gGps.state];
    GPS_Tag(state, 2, 6);
    GPS_FormatTz(s, gGps.tz);
    if (gGps.dst)
        strcat(s, " DST");
    GPS_Tag(s, (uint8_t)(8u + strlen(state) * 4u), 6);
    if (gGps.state == GPS_STATE_FIX || gGps.state == GPS_STATE_SEARCH) {
        sprintf(s, "%02u SAT", gGps.sats);
        GPS_Tag(s, (uint8_t)(126u - strlen(s) * 4u), 6);
    }

    // Position.
    if (gGps.state == GPS_STATE_FIX) {
        GPS_Tag("LAT", 2, 2);
        GPS_FormatCoord(s, gGps.lat, 2, 'N', 'S');
        GPS_PrintRight(s, 2);

        GPS_Tag("LON", 2, 3);
        GPS_FormatCoord(s, gGps.lon, 3, 'E', 'W');
        GPS_PrintRight(s, 3);

        GPS_Tag("ALT", 2, 4);
        sprintf(s, "%d M", gGps.alt);
        GPS_PrintRight(s, 4);
    } else {
        UI_PrintStringSmallNormal(gGps.state == GPS_STATE_WAIT ? "WAITING DATA" : "SEARCHING...", 0, 127, 2);
    }

    ST7565_BlitFullScreen();
}
