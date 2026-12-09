/* Resident APRS RX (UV-K10 Pro port).
 *
 * Software Bell 202 AFSK 1200 bauds / AX.25 UI-frame receiver, ported from the
 * overlay app App/apps/aprsrx/aprsrx_app.c (Armel F4HWN) into resident firmware
 * and driven in the BACKGROUND: a TIM14 interrupt samples the BK4829 RX audio
 * (PA4) at 9.6 kHz into a ring buffer, and APRS_BgPoll() runs the integer
 * demodulator from the main loop. Decode keeps running on the current VFO /
 * channel while the radio is used normally. Set the channel to the APRS
 * frequency in FM (e.g. 144.800 MHz) first.
 */
#ifndef APP_APRS_H
#define APP_APRS_H

#include <stdbool.h>

#ifdef ENABLE_FEAT_F4HWN_APRS

extern bool gAprsRxActive;     /* true while background RX is armed */
extern bool gAprsAutoListen;   /* saved setting (menu AprsRx): listen from power-on */

void APRS_Init(void);              /* load the saved setting, once at boot */
void APRS_SetAutoListen(bool on);  /* menu: save the setting and apply it now */
void APRS_RxStart(void);     /* arm background Bell 202 RX on the current VFO */
void APRS_RxStop(void);      /* disarm, give PA4/ADC/DAC back to the firmware */
void APRS_Suspend(void);     /* an overlay app runs: stop sampling, keep the history */
void APRS_Resume(void);      /* the app returned: the main loop re-arms RX */
void APRS_BgPoll(void);      /* drain the sample ring + demod; call from main loop */
bool APRS_AdcYield(void);    /* mask the sampler + free ADC ch8 for a battery read */
void APRS_AdcResume(void);   /* re-arm ch4 sampling after a battery read */
void APRS_Run(void);         /* open the read-only viewer (starts RX if off) */
void ACTION_Aprs(void);      /* side-key action wrapper, defined in action.c */

#else

static inline void APRS_BgPoll(void) {}   /* no-op when the feature is disabled */

#endif

#endif
