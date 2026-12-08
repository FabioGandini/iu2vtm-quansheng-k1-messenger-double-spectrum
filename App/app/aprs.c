/* Resident APRS RX (UV-K10 Pro port) - see aprs.h.
 *
 * Demodulator ported verbatim from the overlay app App/apps/aprsrx/aprsrx_app.c
 * (Armel F4HWN, Apache-2.0): DC removal, 1625 Hz band-pass, 1200/2200 Hz sliding
 * correlators over one bit, per-tone AGC, 3 slicers each with its DPLL, NRZI,
 * HDLC and FCS. The front-end init state and the two cosine tables, read from
 * the overlay assets there, are baked here as constants (gen_assets.py:
 * 127*cos(2 pi f n / 9600)). The PA4 audio capture (overlay API level 3,
 * app_overlay.c) is replicated here so this module stays self-contained.
 */
#include "app/aprs.h"

#ifdef ENABLE_FEAT_F4HWN_APRS

#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include "py32f0xx.h"
#include "driver/bk4819.h"
#include "driver/keyboard.h"
#include "driver/st7565.h"
#include "ui/helper.h"
#include "audio.h"
#include "scheduler.h"
#include "functions.h"

/* ---- sampling ---- */
#define FS              9600u
#define CYC_PER_SAMPLE  (48000000u / FS)   /* 5000 cycles at 48 MHz */
#define HOUSE_EVERY     480u               /* samples between key/screen slots (50 ms) */
#define BUSY_MAX        60u                /* serve them anyway after 60 busy slots (3 s) */
#define REFRESH_SLOTS   100u               /* 5 s periodic redraw */
#define DUP_MS          1000u              /* the same frame from another slicer */

/* ---- demodulator (aprsrx test/model_rx.py, class Demod) ---- */
#define BP_B0       5356
#define BP_A1     (-10714)
#define BP_A2       5673
#define AGC_ATT     5
#define AGC_DEC     10
#define PK_MIN      16
#define PLL_STEP    8192
#define PLL_CTR     36864
#define PLL_SHIFT   2
#define NSL         3
#define PRE_BITS    24u

/* ---- AX.25 ---- */
#define FRAME_MAX   330u
#define FRAME_MIN   18u
#define FCS_GOOD    0xF0B8u
#define HISTORY     3u     /* kept small for resident RAM (overlay used 5 on its stack) */

/* ---- baked front-end init (overlay DEMOD_INIT / COS1200 / COS2200) ---- */
static const int8_t COS1200[8]  = { 127, 90, 0, -90, -127, -90, 0, 90 };
static const int8_t COS2200[48] = {
     127,  17,-123, -49, 110,  77, -90,-101,  64, 117, -33,-126,
       0, 126,  33,-117, -63, 101,  90, -77,-110,  49, 123, -17,
    -127, -17, 123,  49,-110, -77,  90, 101, -64,-117,  33, 126,
       0,-126, -33, 117,  63,-101, -90,  77, 110, -49,-123,  17,
};

typedef struct {
    uint16_t len;
    int16_t  rssi;
    uint8_t  buf[FRAME_MAX];
} frame_t;

/* the front end shared by the slicers */
typedef struct {
    int32_t  dc;
    int32_t  x1, x2, y1, y2;
    int32_t  im, qm, is, qs;
    int32_t  pm, ps;
    uint32_t r, ks;
    int16_t  ring[8][4];
    int8_t   cm[8], cs[48];
} dem_t;

/* one slicer: decision weights, DPLL, NRZI, HDLC */
typedef struct {
    int32_t  dprev, phase;
    uint16_t n, crc;
    uint8_t  wa, wb, last;
    uint8_t  sr, ones, byte, nb;
    uint8_t  inframe, hdr;
    uint8_t  bits;
    bool     pre;
    uint8_t  buf[FRAME_MAX];
} sl_t;

/* ---- module state (big buffers in .bss, not on the resident stack) ---- */
static frame_t  s_frames[HISTORY];
static frame_t *s_history[HISTORY];   /* newest first */
static sl_t     s_sl[NSL];
static char     s_line[22];           /* one display row builder (18 chars + NUL) */

static struct {
    bool     running;
    uint8_t  prevKey;
    uint8_t  count, cur;              /* history count, frame shown (0 = newest) */
    uint8_t  redraw, refresh;
    uint16_t nOk;                     /* frames received */
    uint32_t tFrame;                  /* ms of the last frame */
} g;

static uint32_t aprs_ms(void) { return SCHEDULER_GetTick10ms() * 10u; }

/* ---- PA4 audio capture, replicated from app_overlay.c (API level 3) ---- */
#define AFC_ADC_CH_PA4  4u
#define AFC_SMP4_POS    12u
#define AFC_SMP8_POS    24u
#define AFC_DAC_BIAS    ((1u << 0) | (1u << 1) | (1u << 2) | (7u << 3))
#define AFC_BIAS_CODE   2048u

static struct {
    uint32_t moder, rcc, dac, dhr, sqr3, smpr3;
    bool     open;
} afc;

static void afc_select_pa4(void)
{
    ADC1->SMPR3 = (afc.smpr3 & ~(7u << AFC_SMP4_POS)) |
                  (((afc.smpr3 >> AFC_SMP8_POS) & 7u) << AFC_SMP4_POS);
    ADC1->SQR3  = (afc.sqr3 & ~0x1Fu) | AFC_ADC_CH_PA4;
}

static void afc_select_battery(void)
{
    ADC1->SQR3  = afc.sqr3;
    ADC1->SMPR3 = afc.smpr3;
}

static void afc_open(void)
{
    if (afc.open)
        return;
    afc.moder = GPIOA->MODER;
    afc.rcc   = RCC->APBENR1;
    afc.dac   = DAC1->CR;
    afc.dhr   = DAC1->DHR12R1;
    afc.sqr3  = ADC1->SQR3;
    afc.smpr3 = ADC1->SMPR3;
    afc.open  = true;
    GPIOA->MODER  = afc.moder | (3u << 8);          /* PA4 analog */
    RCC->APBENR1  = afc.rcc | RCC_APBENR1_DACEN;
    DAC1->CR      = AFC_DAC_BIAS;
    DAC1->DHR12R1 = AFC_BIAS_CODE;
    DAC1->SWTRIGR = 1u;
    afc_select_pa4();
}

/* ---- background sampler state (TIM14 ISR at FS Hz -> ring -> APRS_BgPoll) ---- */
#define RING_SZ   256u                 /* power of two, ~26 ms of 9.6 kHz samples */
bool gAprsRxActive   = false;          /* drives power-save suppression + main-loop BgPoll */
bool gAprsAutoListen = true;           /* auto-arm RX from the main loop (no key press); 0 turns it off */

static dem_t            s_dem;         /* persistent demod front-end (was a Run() local) */
static volatile uint16_t s_ring[RING_SZ];
static volatile uint16_t s_head;       /* ISR writes */
static uint16_t          s_tail;       /* BgPoll reads */
static volatile bool     s_rebias;     /* PA4 DAC bias must be re-asserted after TX/voice */

/* TX or a voice prompt owns PA4 / the DAC: do not sample or decode then. */
static bool aprs_busy_elsewhere(void)
{
    if (gCurrentFunction == FUNCTION_TRANSMIT)
        return true;
#ifdef ENABLE_VOICE
    if (gVoiceWriteIndex)
        return true;
#endif
    return false;
}

/* front-end + slicer init (the former APRS_Run() setup block) */
static void aprs_demod_init(void)
{
    for (uint8_t k = 0; k < NSL; k++) {
        sl_t *m = &s_sl[k];
        for (unsigned b = 0; b < sizeof *m; b++) ((uint8_t *)m)[b] = 0;
    }
    s_sl[0].wa = 2; s_sl[0].wb = 3;
    s_sl[1].wa = 1; s_sl[1].wb = 1;
    s_sl[2].wa = 3; s_sl[2].wb = 2;
    for (unsigned b = 0; b < sizeof s_dem; b++) ((uint8_t *)&s_dem)[b] = 0;
    s_dem.dc = 2048 << 4;
    s_dem.pm = 64; s_dem.ps = 64;
    for (uint8_t k = 0; k < 8u; k++)  s_dem.cm[k] = COS1200[k];
    for (uint8_t k = 0; k < 48u; k++) s_dem.cs[k] = COS2200[k];
}

/* 9.6 kHz tick: read the previous conversion into the ring, re-select PA4
 * (the firmware steals the ADC for the battery on channel 8 every 500 ms) and
 * start the next one. Pipelined: no EOC busy-wait inside the ISR. */
void TIM14_IRQHandler(void)
{
    TIM14->SR = 0;                                   /* clear update flag */
    if (!gAprsRxActive)
        return;
    if (aprs_busy_elsewhere()) {                     /* PA4/DAC not ours right now */
        s_rebias = true;
        return;
    }
    if (s_rebias) {                                  /* restore our mid-scale DC bias */
        DAC1->DHR12R1 = AFC_BIAS_CODE;
        DAC1->SWTRIGR = 1u;
        s_rebias = false;
    }
    if (ADC1->SR & ADC_SR_EOC) {
        uint16_t h = s_head;
        s_ring[h & (RING_SZ - 1u)] = (uint16_t)(ADC1->DR & 0x0FFFu);
        s_head = (uint16_t)(h + 1u);
    }
    ADC1->SQR3 = (afc.sqr3 & ~0x1Fu) | AFC_ADC_CH_PA4;
    ADC1->CR2 |= ADC_CR2_SWSTART | ADC_CR2_EXTTRIG;
}

static void afc_close(void)
{
    if (!afc.open)
        return;
    afc.open = false;
    afc_select_battery();
    DAC1->CR      = afc.dac;
    DAC1->DHR12R1 = afc.dhr;
    RCC->APBENR1  = afc.rcc;
    GPIOA->MODER  = afc.moder;
}

/* ---- demodulator (verbatim from aprsrx_app.c) ---- */
static bool callChar(uint8_t c) { return (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == ' '; }

static bool isUI(const uint8_t *f, uint16_t n)
{
    uint16_t end = (uint16_t)(n - 2u), e = 13;
    while (!(f[e] & 1u) && e + 7u < end) e += 7;
    return (f[e] & 1u) && e + 2u < end && f[e + 1] == 0x03u && f[e + 2] == 0xF0u;
}

static void accept(const sl_t *m)
{
    uint16_t n = m->n;
    uint32_t t = aprs_ms();
    frame_t *f = s_history[0];
    if (!(g.count && n == f->len && f->buf[n - 1] == m->buf[n - 1] && f->buf[n - 2] == m->buf[n - 2]
          && t - g.tFrame < DUP_MS)) {
        f = s_history[HISTORY - 1u];
        for (unsigned k = HISTORY - 1u; k; k--) s_history[k] = s_history[k - 1u];
        s_history[0] = f;
        for (uint16_t k = 0; k < n; k++) f->buf[k] = m->buf[k];
        f->len  = n;
        f->rssi = BK4819_GetRSSI_dBm();
        if (g.count < HISTORY) g.count++;
        g.nOk++;
        g.cur = 0;
        g.redraw = 1;
    }
    g.tFrame = t;
}

__attribute__((noinline))
static void hdlcBit(sl_t *m, uint8_t b)
{
    if (m->bits < 255u) m->bits++;
    m->sr = (uint8_t)((m->sr >> 1) | (b << 7));
    if (m->sr == 0x7Eu) {
        bool ok = m->inframe && m->n >= FRAME_MIN && m->crc == FCS_GOOD && isUI(m->buf, m->n);
        m->pre  = m->bits == 8u;
        m->bits = 0;
        if (ok) accept(m);
        m->inframe = 1; m->hdr = 1; m->n = 0; m->crc = 0xFFFFu;
        m->ones = m->byte = m->nb = 0;
        return;
    }
    if (b) {
        if (++m->ones > 6u) { m->ones = 7; m->inframe = 0; return; }
    } else {
        if (m->ones == 5u) { m->ones = 0; return; }
        m->ones = 0;
    }
    if (!m->inframe) return;
    m->byte |= (uint8_t)(b << m->nb);
    if (++m->nb == 8u) {
        if (m->n < FRAME_MAX) {
            uint16_t c = m->crc ^ m->byte;
            for (uint8_t i = 0; i < 8u; i++) c = (c & 1u) ? (uint16_t)((c >> 1) ^ 0x8408u) : (uint16_t)(c >> 1);
            m->crc = c;
            if (m->n < 6u && ((m->byte & 1u) || !callChar((uint8_t)(m->byte >> 1)))) m->hdr = 0;
            m->buf[m->n++] = m->byte;
        } else m->inframe = 0;
        m->byte = m->nb = 0;
    }
}

static int32_t mag(int32_t i, int32_t q)
{
    if (i < 0) i = -i;
    if (q < 0) q = -q;
    if (i < q) { int32_t t = i; i = q; q = t; }
    return i + (q >> 2) + (q >> 3);
}

__attribute__((noinline))
static int32_t tone(int32_t i, int32_t q, int32_t *pk)
{
    int32_t mt = mag(i, q), p = *pk;
    p += mt > p ? (mt - p) >> AGC_ATT : -(p >> AGC_DEC);
    if (p < PK_MIN) p = PK_MIN;
    *pk = p;
    return mt;
}

static void front(dem_t *m, int32_t adc, int32_t *a, int32_t *b)
{
    m->dc += ((adc << 4) - m->dc) >> 6;
    int32_t x = adc - (m->dc >> 4);
    int32_t y = (BP_B0 * (x - m->x2) - BP_A1 * m->y1 - BP_A2 * m->y2) >> 14;
    m->x2 = m->x1; m->x1 = x; m->y2 = m->y1; m->y1 = y;

    int16_t *o = m->ring[m->r];
    uint32_t k = m->ks + 12u; if (k >= 48u) k -= 48u;
    int32_t p;
    p = (y * m->cm[m->r]) >> 8;             m->im += p - o[0]; o[0] = (int16_t)p;
    p = (y * m->cm[(m->r + 6u) & 7u]) >> 8; m->qm += p - o[1]; o[1] = (int16_t)p;
    p = (y * m->cs[m->ks]) >> 8;            m->is += p - o[2]; o[2] = (int16_t)p;
    p = (y * m->cs[k]) >> 8;                m->qs += p - o[3]; o[3] = (int16_t)p;
    m->r = (m->r + 1u) & 7u;
    if (++m->ks >= 48u) m->ks = 0;

    int32_t mm = tone(m->im, m->qm, &m->pm), ms = tone(m->is, m->qs, &m->ps);
    *a = mm * m->ps;
    *b = ms * m->pm;
}

static void slice(sl_t *m, int32_t a, int32_t b)
{
    int32_t d = a * m->wa - b * m->wb;
    m->phase += PLL_STEP;
    if ((d > 0) != (m->dprev > 0)) m->phase += (PLL_CTR - m->phase) >> PLL_SHIFT;
    m->dprev = d;
    if (m->phase >= 65536) {
        m->phase -= 65536;
        uint8_t lv = d > 0;
        hdlcBit(m, lv == m->last);
        m->last = lv;
    }
}

/* ---- display ---- */
static char safeCh(uint8_t c) { return (c < 0x20u || c > 0x7Eu) ? '.' : (char)c; }

/* "F4HWN-7" from an AX.25 address field (6 chars <<1, then SSID) */
static char *putCall(char *o, const uint8_t *a)
{
    for (uint8_t i = 0; i < 6u; i++) { char c = (char)(a[i] >> 1); if (c != ' ') *o++ = c; }
    uint8_t ssid = (uint8_t)((a[6] >> 1) & 15u);
    if (ssid) {
        *o++ = '-';
        if (ssid >= 10u) { *o++ = '1'; ssid = (uint8_t)(ssid - 10u); }
        *o++ = (char)('0' + ssid);
    }
    return o;
}

/* print s on one small-font row (line 0..6), truncated to 18 characters */
static void row(const char *s, uint8_t line)
{
    uint8_t i = 0;
    while (s[i] && i < 18u) { s_line[i] = s[i]; i++; }
    s_line[i] = '\0';
    UI_PrintStringSmallNormal(s_line, 0, 0, line);
}

static void draw(void)
{
    UI_DisplayClear();

    if (!g.count) {
        UI_PrintStringSmallBold("APRS RX", 0, 0, 0);
        row(gAprsRxActive ? "Listening (bg)..." : "Stopped", 2);
        row("Bell202 on VFO", 3);
        row("EXIT:bg *:clr 0:off", 6);
        ST7565_BlitFullScreen();
        return;
    }

    const frame_t *fr = s_history[g.cur];
    const uint8_t *f = fr->buf;
    unsigned end = fr->len - 2u;            /* FCS not shown */

    /* source call, bold, line 0 */
    char *o = putCall(s_line, f + 7);
    *o = '\0';
    UI_PrintStringSmallBold(s_line, 0, 0, 0);

    /* ">DEST,path" line 1 (as far as the address field end) */
    char tmp[40];
    o = tmp; *o++ = '>'; o = putCall(o, f);
    unsigned e = 13;
    while (!(f[e] & 1u) && e + 7u < end) {
        e += 7;
        if ((unsigned)(o - tmp) < 28u) { *o++ = ','; o = putCall(o, f + e - 6); if (f[e] & 0x80u) *o++ = '*'; }
    }
    *o = '\0';
    row(tmp, 1);

    /* info field (after control 0x03 + PID 0xF0), word-wrapped over lines 2..5:
     * fill up to 18 chars, but break at the last space so words aren't split
     * (a single word longer than a line still falls back to a hard break). */
    unsigned i = e + 3u;
    uint8_t line = 2;
    while (i < end && line <= 5u) {
        unsigned j = i, lastSpace = 0; bool haveSpace = false, hitWidth = false;
        unsigned col = 0;
        while (j < end) {
            if (col == 18u) { hitWidth = true; break; }
            if (f[j] == ' ') { lastSpace = j; haveSpace = true; }
            j++; col++;
        }
        unsigned lineEnd = (hitWidth && haveSpace) ? lastSpace : j;  /* break at space if mid-word */
        uint8_t c = 0;
        for (unsigned k = i; k < lineEnd && c < 18u; k++) s_line[c++] = safeCh(f[k]);
        s_line[c] = '\0';
        UI_PrintStringSmallNormal(s_line, 0, 0, line++);
        i = lineEnd;
        while (i < end && f[i] == ' ') i++;   /* swallow the break space(s) */
    }

    /* bottom line 6: "n/N  f=NN  -XXdBm" */
    o = s_line;
    *o++ = (char)('1' + g.cur); *o++ = '/'; *o++ = (char)('0' + g.count);
    *o++ = ' '; *o++ = 'f'; *o++ = '=';
    { unsigned v = g.nOk, d = 10000u; bool lead = false;
      while (d) { unsigned q = v / d; v %= d; if (q || lead || d == 1u) { *o++ = (char)('0' + q); lead = true; } d /= 10u; } }
    *o++ = ' ';
    { int16_t r = fr->rssi; if (r < 0) { *o++ = '-'; r = (int16_t)-r; }
      unsigned v = (unsigned)r, d = 100u; bool lead = false;
      while (d) { unsigned q = v / d; v %= d; if (q || lead || d == 1u) { *o++ = (char)('0' + q); lead = true; } d /= 10u; }
      *o++ = 'd'; *o++ = 'B'; *o++ = 'm'; }
    *o = '\0';
    UI_PrintStringSmallNormal(s_line, 0, 0, 6);

    ST7565_BlitFullScreen();
}

/* ---- keys, between frames ---- */
static void house(void)
{
    uint8_t key = (uint8_t)KEYBOARD_GetKey();
    if (++g.refresh >= REFRESH_SLOTS) { g.redraw = 1; g.refresh = 0; }

    if (key != KEY_INVALID && key != g.prevKey) {
        g.redraw = 1;
        switch (key) {
            case KEY_EXIT:                     g.running = false; break;  /* leave viewer, RX keeps running */
            case KEY_0:    gAprsAutoListen = false; APRS_RxStop(); g.running = false; break;  /* stop background RX for this session */
            case KEY_UP:   if (g.cur + 1u < g.count) g.cur++;     break;  /* older */
            case KEY_DOWN: if (g.cur)                g.cur--;     break;  /* newer */
            case KEY_STAR:
            case KEY_2:    g.count = g.cur = 0; g.nOk = 0;        break;  /* clear */
            default: break;
        }
    }
    g.prevKey = key;

    if (g.redraw) { g.redraw = 0; g.refresh = 0; draw(); }
}

/* ---- background RX: start / stop / poll ---- */

/* Arm continuous Bell 202 RX on the current VFO/channel. PA4 audio is captured
 * by the TIM14 ISR at FS Hz into the ring; APRS_BgPoll() runs the demod from
 * the main loop. Decode runs in the background regardless of the active screen. */
void APRS_RxStart(void)
{
    if (gAprsRxActive)
        return;

    for (unsigned k = 0; k < HISTORY; k++) s_history[k] = &s_frames[k];
    g.count = g.cur = 0;
    g.nOk = 0;
    g.tFrame = 0;
    aprs_demod_init();

    s_head = s_tail = 0;
    s_rebias = false;

    afc_open();
    BK4819_SetAF(BK4819_AF_FM);

    /* prime the first conversion so the ISR has a result to read on tick 1 */
    ADC1->SQR3 = (afc.sqr3 & ~0x1Fu) | AFC_ADC_CH_PA4;
    ADC1->CR2 |= ADC_CR2_SWSTART | ADC_CR2_EXTTRIG;

    /* TIM14 update interrupt at FS Hz (timer kernel clock = SystemCoreClock) */
    RCC->APBENR2 |= RCC_APBENR2_TIM14EN;
    TIM14->CR1  = 0;
    TIM14->PSC  = 0;
    TIM14->ARR  = (uint16_t)((SystemCoreClock / FS) - 1u);   /* 4999 @ 48 MHz */
    TIM14->CNT  = 0;
    TIM14->SR   = 0;
    TIM14->DIER = TIM_DIER_UIE;
    NVIC_SetPriority(TIM14_IRQn, 2);
    NVIC_EnableIRQ(TIM14_IRQn);
    TIM14->CR1  = TIM_CR1_CEN;

    gAprsRxActive = true;
}

/* Stop background RX and give PA4 / the ADC / DAC back to the firmware. */
void APRS_RxStop(void)
{
    if (!gAprsRxActive)
        return;
    gAprsRxActive = false;

    TIM14->CR1  = 0;
    TIM14->DIER = 0;
    NVIC_DisableIRQ(TIM14_IRQn);
    RCC->APBENR2 &= ~RCC_APBENR2_TIM14EN;

    afc_close();
    BK4819_SetAF(BK4819_AF_MUTE);
    /* leave the normal RX audio path alone: the firmware owns it again */
}

/* ADC arbitration with the firmware's battery read (ADC1 channel 8, ~every
 * 500 ms). BOARD_ADC_GetBatteryInfo() converts whatever channel is selected and
 * busy-waits for EOS; our 9.6 kHz ISR would otherwise preempt it, force channel
 * 4 (PA4) and make the battery read return the audio mid-scale as a near-empty
 * voltage. So mask the TIM14 interrupt and hand channel 8 back for the duration,
 * then re-arm channel 4. Mirrors the overlay's APP_AfCaptureYieldAdc/Resume. */
bool APRS_AdcYield(void)
{
    if (!gAprsRxActive)
        return false;
    NVIC_DisableIRQ(TIM14_IRQn);
    afc_select_battery();
    return true;
}

void APRS_AdcResume(void)
{
    afc_select_pa4();
    ADC1->CR2 |= ADC_CR2_SWSTART | ADC_CR2_EXTTRIG;   /* prime a PA4 conversion */
    NVIC_EnableIRQ(TIM14_IRQn);
}

/* Drain the sample ring and run the demodulator. Call once per main loop. */
void APRS_BgPoll(void)
{
    if (aprs_busy_elsewhere())              /* never grab PA4/DAC during TX or a voice prompt */
        return;

    if (!gAprsRxActive) {
        if (!gAprsAutoListen)               /* turned off with 0, stay off until re-armed */
            return;
        APRS_RxStart();                     /* resident: listen on the current VFO without a key press */
    }

    uint16_t head = s_head;                 /* volatile snapshot */
    unsigned budget = RING_SZ + 8u;         /* bound work, still fully drains */
    while (s_tail != head && budget--) {
        int32_t adc = (int32_t)s_ring[s_tail & (RING_SZ - 1u)];
        s_tail = (uint16_t)(s_tail + 1u);
        int32_t a, b;
        front(&s_dem, adc, &a, &b);
        for (uint8_t k = 0; k < NSL; k++) slice(&s_sl[k], a, b);
    }
}

/* ---- read-only viewer (side-key action). Starts RX if off, keeps decoding
 * while open, and leaves it running in the background on EXIT. ---- */
void APRS_Run(void)
{
    gAprsAutoListen = true;            /* opening the viewer re-arms resident listening */
    if (!gAprsRxActive)
        APRS_RxStart();

    g.running = true;
    g.prevKey = KEY_INVALID;
    g.redraw  = 1;
    g.refresh = 0;
    draw();

    while (g.running) {
        APRS_BgPoll();      /* keep decoding while the viewer is open */
        house();            /* keys + periodic redraw; EXIT/0 clear g.running */
    }
}

#endif /* ENABLE_FEAT_F4HWN_APRS */
