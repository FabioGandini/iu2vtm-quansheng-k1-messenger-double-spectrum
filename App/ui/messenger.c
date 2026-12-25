/* Original work Copyright 2023 joaquimorg
 * https://github.com/joaquimorg
 *
 * Modified work Copyright 2024 kamilsss655
 * https://github.com/kamilsss655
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

#ifdef ENABLE_MESSENGER

#include <string.h>

#include <string.h>
#include "app/messenger.h"
#include "driver/bk4819.h"
#include "driver/st7565.h"
#include "functions.h"
#include "external/printf/printf.h"
#include "misc.h"
#include "settings.h"
#include "ui/messenger.h"
#include "ui/helper.h"
#include "ui/inputbox.h"
#include "ui/ui.h"

#define MSG_COLUMNS 18

// display lines taken by a message
static uint8_t MSG_Rows(const char *msg) {
	return (msg[0] == 0) ? 0 : (strlen(msg) > MSG_COLUMNS) ? 2 : 1;
}

void UI_DisplayMSG(void) {

	if (hasNewMessage) {    // read: the icon goes away
		hasNewMessage = 0;
		gUpdateStatus = true;
	}

	memset(gFrameBuffer, 0, sizeof(gFrameBuffer));

	// header (page 0)
	UI_PrintStringSmallNormal(gMsgEditCallsign ? "Set Callsign" : "Messenger", 1, 127, 0);
	UI_DrawLineDottedBuffer(gFrameBuffer, 2, 3, 26, 3, true);
	UI_DrawLineDottedBuffer(gFrameBuffer, 100, 3, 126, 3, true);

	// message history: MSG_VISIBLE_LINES lines in the bigger font, scrollable
	// with DOWN/UP (gMsgScroll = newest messages skipped). A message longer than
	// the display (18 characters) goes on in a second line, so all of it is readable.
	{
		int8_t row = MSG_VISIBLE_LINES - 1;
		int8_t idx, rows = 0;
		// the oldest message was already visible one step before: back to the newest
		for (idx = 0; idx < MSG_LINES && idx <= MSG_LINES - gMsgScroll; idx++)
			rows += MSG_Rows(rxMessage[idx]);
		if (rows <= MSG_VISIBLE_LINES)
			gMsgScroll = 0;
		// from the bottom up
		for (idx = MSG_LINES - 1 - gMsgScroll; idx >= 0 && row >= 0; idx--) {
			const uint8_t n = MSG_Rows(rxMessage[idx]);
			for (uint8_t part = n; part-- > 0 && row >= 0; row--) {
				char line[MSG_COLUMNS + 1];
				snprintf(line, sizeof(line), part ? "  %s" : "%s", rxMessage[idx] + part * MSG_COLUMNS);
				UI_PrintStringSmallNormal(line, 1, 0, 1 + row);  // left-aligned (End=0)
			}
		}
	}

	// "scrolled back" marker
	if (gMsgScroll > 0)
		GUI_DisplaySmallest("^", 123, 43, false, true);   // below the list: the lines may be full

	// divider above the compose line (page 5 / y40)
	UI_DrawLineDottedBuffer(gFrameBuffer, 0, 40, 127, 40, true);

	// keyboard-type indicator (B / b / 2)
	{
		const char *kb = (keyboardType == NUMERIC) ? "2" :
		                 (keyboardType == UPPERCASE) ? "B" : "b";
		GUI_DisplaySmallest(kb, 3, 50, false, true);
	}

	// compose line (page 6), showing the tail so the cursor stays in view
	{
		// 15 characters and the cursor: more would go past the end of the frame buffer
		char inp[17];
		size_t L = strlen(cMessage);
		const char *src = (L > 15) ? cMessage + (L - 15) : cMessage;
		snprintf(inp, sizeof(inp), "%s_", src);
		UI_PrintStringSmallNormal(inp, 12, 0, 6);  // left-aligned (End=0)
	}

	ST7565_BlitFullScreen();
}

#endif