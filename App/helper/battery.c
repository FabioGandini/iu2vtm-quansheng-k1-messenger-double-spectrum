/* Copyright 2023 Dual Tachyon
 * https://github.com/DualTachyon
 * Copyright 2026 Johan Denoyer (F4WAT) - https://github.com/jdenoy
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

#include <assert.h>

#include "battery.h"
#include "board.h"
#include "driver/backlight.h"
#include "driver/st7565.h"
#include "functions.h"
#include "misc.h"
#include "settings.h"
#include "ui/battery.h"
#include "ui/menu.h"
#include "ui/ui.h"
#include "driver/system.h"
#include "py32f0xx.h"
#include "py32f071_ll_gpio.h"
#include "py32f071_ll_exti.h"
#include "py32f071_ll_pwr.h"
#include "py32f071_ll_cortex.h"
#ifdef ENABLE_OVERLAY
    #include "sram-overlay.h"
#endif

#ifdef K10_KNOB_POWER_SWITCH
// UV-K10 Pro: the volume-knob switch only cuts the switched rail (LCD, BK4829,
// audio). The MCU stays powered from the pack (plus a backup capacitor), and
// the PB0 divider measures the switched rail, so it reads about 0 V with the
// knob off. Shut everything down, then sleep in STOP mode like the stock
// firmware (FUN_08018864): PB7 is the stock knob sense (high = knob on), its
// rising edge wakes the MCU, which resets so the bootloader runs again. PTT
// while off enters the stock bootloader, matching the UV-K1 power-on gesture.

static void K10_PttEscape(void)
{
#ifdef ENABLE_OVERLAY
    overlay_FLASH_RebootToBootloader();
#else
    NVIC_SystemReset();
#endif
}

// Fallback when PB7 does not confirm the knob is off: poll the rail as before.
static void K10_WaitRailPolling(void)
{
    uint8_t railOnSamples = 0;

    for (;;)
    {
        SYSTEM_DelayMs(100);

        if (!LL_GPIO_IsInputPinSet(GPIOC, LL_GPIO_PIN_13))   // PTT pressed while off
            K10_PttEscape();

        uint16_t voltage, current;
        BOARD_ADC_GetBatteryInfo(&voltage, &current);
        if ((uint32_t)voltage * 760u / gBatteryCalibration[3] >= K10_MAIN_POWER_ON_VOLTAGE)
        {
            /* Do not reboot on the first rising-edge sample: while the knob
             * rail is ramping it briefly reports a nearly empty battery. */
            if (++railOnSamples >= 3u)
                NVIC_SystemReset();
        }
        else
            railOnSamples = 0;
    }
}

// STOP mode until the knob is turned back on (PB7 rising) or PTT is pressed
// (PC13 falling). Wake-up uses EXTI events (WFE), not interrupts, so no
// handler is needed and IRQs stay masked. Never returns.
static void K10_StopUntilKnobOn(void)
{
    __disable_irq();
    SysTick->CTRL &= ~SysTick_CTRL_ENABLE_Msk;

    // Event lines 7 (port B, knob on) and 13 (port C, PTT), no interrupt.
    LL_EXTI_SetEXTISource(LL_EXTI_CONFIG_PORTB, LL_EXTI_CONFIG_LINE7);
    LL_EXTI_SetEXTISource(LL_EXTI_CONFIG_PORTC, LL_EXTI_CONFIG_LINE13);
    LL_EXTI_DisableIT(LL_EXTI_LINE_7 | LL_EXTI_LINE_13);
    LL_EXTI_DisableFallingTrig(LL_EXTI_LINE_7);
    LL_EXTI_EnableRisingTrig(LL_EXTI_LINE_7);
    LL_EXTI_DisableRisingTrig(LL_EXTI_LINE_13);
    LL_EXTI_EnableFallingTrig(LL_EXTI_LINE_13);
    LL_EXTI_EnableEvent(LL_EXTI_LINE_7 | LL_EXTI_LINE_13);

    // Same regulator setup as the stock firmware: VOS scale 4 (0.8 V) and the
    // low-power regulator while in STOP.
    LL_PWR_SetRegulVoltageScaling(LL_PWR_REGU_VOLTAGE_SCALE4);
    LL_PWR_EnableLowPowerRunMode();
    LL_LPM_EnableDeepSleep();

    // Clear the core event latch, then look at the pins: an edge that came
    // after this point stays latched and ends the next WFE at once.
    __SEV();
    __WFE();

    for (;;)
    {
        if (!LL_GPIO_IsInputPinSet(GPIOC, LL_GPIO_PIN_13))   // PTT pressed
            K10_PttEscape();
        if (LL_GPIO_IsInputPinSet(GPIOB, LL_GPIO_PIN_7))     // knob back on
            NVIC_SystemReset();
        __WFE();
    }
}

void K10_MainPowerOff(void)
{
    // Commit a VFO change still waiting for its 20 ms save countdown.
    if (gVfoStateChanged)
    {
        gScheduleVfoSave = true;
        SETTINGS_SaveVfoIndicesFlush();
    }

    BACKLIGHT_TurnOff();
    BACKLIGHT_K10_HardOff();
    LL_GPIO_ResetOutputPin(GPIOA, LL_GPIO_PIN_6);   // audio PA off
    FUNCTION_Select(FUNCTION_POWER_SAVE);
#ifdef ENABLE_FEAT_F4HWN_SLEEP
    ST7565_ShutDown();
#endif

    // PB7: stock knob sense, input with pull-down (stock FUN_080196b8).
    LL_GPIO_SetPinMode(GPIOB, LL_GPIO_PIN_7, LL_GPIO_MODE_INPUT);
    LL_GPIO_SetPinPull(GPIOB, LL_GPIO_PIN_7, LL_GPIO_PULL_DOWN);
    SYSTEM_DelayMs(2);

    // Sleep only when PB7 agrees that the knob is off. Otherwise (rail still
    // ramping at boot, or a PB7 reading we do not expect) keep the proven
    // polling loop: entering STOP with PB7 already high would never wake up.
    if (LL_GPIO_IsInputPinSet(GPIOB, LL_GPIO_PIN_7))
        K10_WaitRailPolling();

    // Stock also releases every GPIOB pin before STOP: no pin drives the
    // unpowered LCD, I2C or keypad lines. PB7 keeps its pull-down.
    for (uint32_t pin = LL_GPIO_PIN_0; pin <= LL_GPIO_PIN_15; pin <<= 1)
    {
        if (pin == LL_GPIO_PIN_7)
            continue;
        LL_GPIO_SetPinMode(GPIOB, pin, LL_GPIO_MODE_INPUT);
        LL_GPIO_SetPinPull(GPIOB, pin, LL_GPIO_PULL_NO);
    }

    K10_StopUntilKnobOn();
}
#endif
//#include "debugging.h"

uint16_t          gBatteryCalibration[6];
uint16_t          gBatteryCurrentVoltage;
uint16_t          gBatteryCurrent;
uint16_t          gBatteryVoltages[4];
uint16_t          gBatteryVoltageAverage;
uint8_t           gBatteryDisplayLevel;
bool              gChargingWithTypeC;
bool              gLowBatteryBlink;
bool              gLowBattery;
bool              gLowBatteryConfirmed;
uint16_t          gBatteryCheckCounter;

typedef enum {
    BATTERY_LOW_INACTIVE,
    BATTERY_LOW_ACTIVE,
    BATTERY_LOW_CONFIRMED
} BatteryLow_t;

uint16_t          lowBatteryCountdown;
const uint16_t    lowBatteryPeriod = 30;

volatile uint16_t gPowerSave_10ms;

const uint16_t Voltage2PercentageTable[][7][2] = {
    [BATTERY_TYPE_1600_MAH] = {
        {828, 100},
        {814, 97 },
        {760, 25 },
        {729, 6  },
        {630, 0  },
        {0,   0  },
        {0,   0  },
    },

    [BATTERY_TYPE_2200_MAH] = {
        {832, 100},
        {813, 95 },
        {740, 60 },
        {707, 21 },
        {682, 5  },
        {630, 0  },
        {0,   0  },
    },

    [BATTERY_TYPE_3500_MAH] = {
        {837, 100},
        {826, 95 },
        {750, 50 },
        {700, 25 },
        {620, 5  },
        {600, 0  },
        {0,   0  },
    },

    // Estimated discharge curve for 1400 mAh K1 battery (improve this)
    [BATTERY_TYPE_1400_MAH] = {
        {828, 100},  // Fully charged (measured ~8.28V)
        {813, 97 },  // Top end
        {758, 25 },  // Mid level
        {726, 6  },  // Almost empty
        {630, 0  },  // Fully discharged (conservative)
        {0,   0  },
        {0,   0  },
    },

    // Estimated discharge curve for 2500 mAh K1 battery (improve this)
    [BATTERY_TYPE_2500_MAH] = {
        {839, 100},  // Fully charged (measured ~8.39V)
        {818, 95 },  // Top end (slightly raised vs 816)
        {745, 55 },  // Mid range
        {703, 25 },  // Low level
        {668, 5  },  // Almost empty
        {623, 0  },  // Fully discharged (between 630 and 600)
        {0,   0  },
    },

    // UV-K10 Pro BP1826SA (2S Li-ion, 7.4 V, 2600 mAh, 8.4 V charged). The
    // middle points are the stock bar thresholds read at 0x20118 (cal[1..4]
    // = 6.90 / 7.31 / 7.60 / 8.01 V), placed on the F4HWN bar boundaries
    // (5 / 17 / 41 / 65 %), so F4HWN shows the same bars as the stock
    // firmware. Refine with a measured discharge curve.
    [BATTERY_TYPE_BP1826SA_2600_K10] = {
        {840, 100},  // Charge limit 8.40 V
        {801, 65 },  // Stock: 5 bars above 8.01 V
        {760, 41 },  // Stock: 4 bars above 7.60 V
        {731, 17 },  // Stock: 3 bars above 7.31 V
        {690, 5  },  // Stock: low battery below 6.90 V
        {640, 0  },  // 3.20 V per cell, critical
        {0,   0  },
    },
};

/* Useless (for compilator only)
static_assert(
    (ARRAY_SIZE(Voltage2PercentageTable[BATTERY_TYPE_1600_MAH]) ==
    ARRAY_SIZE(Voltage2PercentageTable[BATTERY_TYPE_2200_MAH])) &&
    (ARRAY_SIZE(Voltage2PercentageTable[BATTERY_TYPE_2200_MAH]) ==
    ARRAY_SIZE(Voltage2PercentageTable[BATTERY_TYPE_3500_MAH]))
    );
*/

unsigned int BATTERY_VoltsToPercent(const unsigned int voltage_10mV)
{
    const uint16_t (*crv)[2] = Voltage2PercentageTable[gEeprom.BATTERY_TYPE];
    const int mulipl = 1000;
    for (unsigned int i = 1; i < ARRAY_SIZE(Voltage2PercentageTable[BATTERY_TYPE_2200_MAH]); i++) {
        if (voltage_10mV > crv[i][0]) {
            const int a = (crv[i - 1][1] - crv[i][1]) * mulipl / (crv[i - 1][0] - crv[i][0]);
            const int b = crv[i][1] - a * crv[i][0] / mulipl;
            const int p = a * voltage_10mV / mulipl + b;
            return MIN(MAX(p, 0), 100);
        }
    }

    return 0;
}

#if defined(ENABLE_FEAT_F4HWN_OVERLAY_APPS) || defined(ENABLE_FEAT_F4HWN_FOXHUNT) || defined(ENABLE_FEAT_F4HWN_BEACON)
void BATTERY_Sample(const bool bDisplayBatteryLevel)
{
    BOARD_ADC_GetBatteryInfo(&gBatteryVoltages[gBatteryVoltageIndex++], &gBatteryCurrent);
    if (gBatteryVoltageIndex > 3u)
        gBatteryVoltageIndex = 0u;
    BATTERY_GetReadings(bDisplayBatteryLevel);
}
#endif

void BATTERY_GetReadings(const bool bDisplayBatteryLevel)
{
    const uint8_t  PreviousBatteryLevel = gBatteryDisplayLevel;
    const uint16_t Voltage              = (gBatteryVoltages[0] + gBatteryVoltages[1] + gBatteryVoltages[2] + gBatteryVoltages[3]) / 4;

    gBatteryVoltageAverage = (Voltage * 760) / gBatteryCalibration[3];

#ifdef K10_KNOB_POWER_SWITCH
    // Knob off: the switched rail reads about 0 V. That is not a flat battery,
    // so keep the last level (no low-battery popup); BATTERY_TimeSlice500ms
    // and the boot check power the radio off.
    if (gBatteryVoltageAverage < K10_MAIN_POWER_OFF_VOLTAGE)
        return;
#endif

    if(gBatteryVoltageAverage > 890)
        gBatteryDisplayLevel = 7; // battery overvoltage
    else if(gBatteryVoltageAverage < 630 && (gEeprom.BATTERY_TYPE == BATTERY_TYPE_1600_MAH || gEeprom.BATTERY_TYPE == BATTERY_TYPE_2200_MAH))
        gBatteryDisplayLevel = 0; // battery critical
    else if(gBatteryVoltageAverage < 600 && (gEeprom.BATTERY_TYPE == BATTERY_TYPE_3500_MAH))
        gBatteryDisplayLevel = 0; // battery critical
    else if(gBatteryVoltageAverage < 640 && (gEeprom.BATTERY_TYPE == BATTERY_TYPE_BP1826SA_2600_K10))
        gBatteryDisplayLevel = 0; // battery critical (3.20 V per cell)
    else {
        gBatteryDisplayLevel = 1;
        const uint8_t levels[] = {5,17,41,65,88};
        uint8_t perc = BATTERY_VoltsToPercent(gBatteryVoltageAverage);
        //char str[64];
        //LogUart("----------\n");
        //sprintf(str, "%d %d %d %d %d %d %d\n", gBatteryVoltages[0], gBatteryVoltages[1], gBatteryVoltages[2], gBatteryVoltages[3], Voltage, gBatteryVoltageAverage, perc);
        //LogUart(str);

        for(uint8_t i = 6; i >= 2; i--){
            //sprintf(str, "%d %d %d\n", perc, levels[i-2], i);
            //LogUart(str);
            if (perc > levels[i-2]) {
                gBatteryDisplayLevel = i;
                break;
            }
        }
    }


    if ((gScreenToDisplay == DISPLAY_MENU) && UI_MENU_GetCurrentMenuId() == MENU_VOL)
        gUpdateDisplay = true;

    if (gBatteryCurrent < 501)
    {
        if (gChargingWithTypeC)
        {
            gUpdateStatus  = true;
            gUpdateDisplay = true;
        }

        gChargingWithTypeC = false;
    }
    else
    {
        if (!gChargingWithTypeC)
        {
            gUpdateStatus  = true;
            gUpdateDisplay = true;
            BACKLIGHT_TurnOn();
        }

        gChargingWithTypeC = true;
    }

    if (PreviousBatteryLevel != gBatteryDisplayLevel)
    {
        if(gBatteryDisplayLevel > 2)
            gLowBatteryConfirmed = false;
        else if (gBatteryDisplayLevel < 2)
        {
            gLowBattery = true;
        }
        else
        {
            gLowBattery = false;

            if (bDisplayBatteryLevel)
                UI_DisplayBattery(gBatteryDisplayLevel, gLowBatteryBlink);
        }

        if(!gLowBatteryConfirmed)
            gUpdateDisplay = true;

        lowBatteryCountdown = 0;
    }
}

void BATTERY_TimeSlice500ms(void)
{
#ifdef K10_KNOB_POWER_SWITCH
    /* Detect the knob from a fresh PB0 sample.  The four-sample battery average
     * is deliberately slow and can mix old full-battery values with zeroes
     * from the off interval, missing the shutdown and briefly displaying 1%. */
    uint16_t voltage, current;
    BOARD_ADC_GetBatteryInfo(&voltage, &current);
    if ((uint32_t)voltage * 760u <
        (uint32_t)K10_MAIN_POWER_OFF_VOLTAGE * gBatteryCalibration[3])
        K10_MainPowerOff(); // knob switched off: does not return
#endif

    if (!gLowBattery) {
        return;
    }

    gLowBatteryBlink = ++lowBatteryCountdown & 1;

    UI_DisplayBattery(0, gLowBatteryBlink);

    if (gCurrentFunction == FUNCTION_TRANSMIT) {
        return;
    }

    // not transmitting

    if (lowBatteryCountdown < lowBatteryPeriod) {
        if (lowBatteryCountdown == lowBatteryPeriod-1 && !gChargingWithTypeC && !gLowBatteryConfirmed) {
            AUDIO_PlayBeep(BEEP_500HZ_60MS_DOUBLE_BEEP_OPTIONAL);
        }
        return;
    }

    lowBatteryCountdown = 0;

    if (gChargingWithTypeC) {
        return;
    }

    // not on charge
    if (!gLowBatteryConfirmed) {
        AUDIO_PlayBeep(BEEP_500HZ_60MS_DOUBLE_BEEP_OPTIONAL);
#ifdef ENABLE_VOICE
        AUDIO_SetVoiceID(0, VOICE_ID_LOW_VOLTAGE);
#endif
    }

    if (gBatteryDisplayLevel != 0) {
#ifdef ENABLE_VOICE
        AUDIO_PlaySingleVoice(false);
#endif
        return;
    }

#ifdef ENABLE_VOICE
    AUDIO_PlaySingleVoice(true);
#endif

    gReducedService = true;

    FUNCTION_Select(FUNCTION_POWER_SAVE);

    ST7565_HardwareReset();

    if (gEeprom.BACKLIGHT_TIME < 61) {
        BACKLIGHT_TurnOff();
    }
}
