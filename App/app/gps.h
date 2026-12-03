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

/*
 * UV-K10 Pro GNSS receiver (ATGM336H-5N on USART1, PA9/PA10, NMEA 9600 8N1).
 *
 * Some radios have no GNSS module: the driver never waits on it. When it is
 * enabled and no valid NMEA sentence arrives within GPS_ABSENT_500MS ticks,
 * the state becomes GPS_STATE_ABSENT and the rest of the firmware carries on.
 */

#ifndef APP_GPS_H
#define APP_GPS_H

#include <stdbool.h>
#include <stdint.h>

#include "driver/keyboard.h"

enum {
    GPS_STATE_OFF = 0,  // disabled in the menu
    GPS_STATE_WAIT,     // enabled, nothing heard yet
    GPS_STATE_SEARCH,   // NMEA received, no position fix
    GPS_STATE_FIX,      // position fix
    GPS_STATE_ABSENT    // enabled but no valid NMEA: no module, or module dead
};

#define GPS_TZ_COUNT 38   // every UTC offset in use, UTC-12:00 .. UTC+14:00
#define GPS_TZ_UTC   14   // index of UTC+00:00
#define GPS_TZ_DEFAULT 15 // UTC+01:00

typedef struct {
    // settings (saved at K10_GPS_ADDR)
    uint8_t  enabled;
    uint8_t  tz;        // index in the UTC offset table
    uint8_t  dst;       // manual summer time: +1 h when set
    // live data
    uint8_t  state;
    bool     timeValid; // UTC date and time received
    uint8_t  sats;
    uint8_t  hour, min, sec, day, month;
    uint16_t year;
    int32_t  lat, lon;  // micro-degrees, north and east positive
    int16_t  alt;       // metres above mean sea level (GGA), valid with a fix
} gps_t;

extern gps_t gGps;

void GPS_Init(void);              // load the settings, start the UART if enabled
void GPS_SetEnabled(bool on);     // menu / side key, saved
void GPS_SaveSettings(void);
void GPS_Poll(void);              // every 10 ms: drain the DMA ring, parse NMEA
void GPS_Tick500ms(void);         // silence watchdog

// Status bar bubble: none (GNSS off), fix, searching, or no GNSS data.
enum { GPS_ICON_NONE = 0, GPS_ICON_FIX, GPS_ICON_SEARCH, GPS_ICON_ABSENT };
uint8_t GPS_StatusIcon(void);

void GPS_FormatTz(char *s, uint8_t index);  // "UTC+05:45"
void GPS_FormatInfo(char *s);               // multi-line text for the info menu (<= 64 bytes)

// Full-screen GPS view, opened by the "GPS INFO" side-key action, no timeout.
void GPS_OpenScreen(void);
void GPS_Display(void);
void GPS_ProcessKeys(KEY_Code_t Key, bool bKeyPressed, bool bKeyHeld);

#endif
