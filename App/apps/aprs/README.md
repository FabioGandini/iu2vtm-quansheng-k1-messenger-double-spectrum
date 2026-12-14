# APRS — unified application

`APRS.app` brings together in a single application the features previously
split between APRS RX, APRS TX and APRS Edit, and adds APRS messaging with
acknowledgement tracking.

It can:

- receive and browse the frames recorded by the resident decoder;
- transmit a position beacon;
- compose an APRS message and wait for its `ackNN`;
- edit the station callsign, SSID, fallback position, path, symbol and comment;
- silently provide the periodic beacons and automatic ACKs requested by the
  firmware in the background.

The application uses a **paged big slot**. The former `APRS RX.app`,
`APRS TX.app` and `APRS Edit.app` applications are no longer required.
`APRSDIGI.app` remains an independent, optional application. GeoNav is also
optional; APRS RX uses it only to open a received position on a map.

## Resident settings

Three firmware settings complement the application:

| Setting | Function |
|---|---|
| `AprsRx` | Listen for and log APRS frames in the background, even while the application is closed |
| `AprsAck` | Automatically acknowledge numbered messages addressed to the station |
| `AprsBcn` | Continue in the background using the beacon interval saved by APRS TX |

Opening APRS RX starts the decoder even when `AprsRx` is disabled. After the
application closes, however, listening continues only when `AprsRx` is
enabled.

## General navigation

The three operational screens form a cycle. APRS Edit remains a modal editor
opened from the current screen.

| Key | Function |
|---|---|
| `A/B` | APRS RX → APRS TX → APRS MSG → APRS RX |
| `BAND` | Open APRS Edit from RX, TX or MSG |
| `EXIT` from the APRS Edit index | Return to the screen that opened the editor |
| `EXIT` from RX, TX or MSG | Close APRS completely |
| `PTT` | No APRS action; PTT never starts a transmission |

`A/B` and `BAND` are disabled inside APRS Edit. While editing a field, first
confirm or cancel it to return to the index.

## APRS RX

APRS RX displays frames from the resident log, with the newest frame numbered
`1`. A new frame is shown immediately from its first row. The body can use the
normal or compact character view.

The screen decodes Mic-E positions and uncompressed APRS positions. It shows,
when available, the source, destination and path, position, speed and course,
the 20×20 symbol, frequency and frame RSSI. An overlay without a dedicated
bitmap uses its alternate-table base glyph with a framed 3×5 qualifier in the
top-left corner; dedicated combinations such as `E0` and `YY` stay unchanged.

| Key | Function |
|---|---|
| Hold `UP` / `DOWN` | Scroll vertically through the frame body |
| `UP` at the first row | Show the newer frame |
| `DOWN` at the last row | Show the older frame |
| `*` | Toggle the normal/compact view |
| `1` | Enable or disable the speaker, automatically gated by the squelch |
| `2` | Immediately erase the complete resident APRS log |
| `M (MENU)` | Open the displayed frame's decoded position in GeoNav, when usable |
| `A/B` | Switch to APRS TX |
| `BAND` | Edit the profile in APRS Edit |
| `EXIT` | Close APRS |

The normal/compact choice and speaker state survive screen changes within
APRS, but are not retained after the application closes completely.

## APRS TX

APRS TX builds an AX.25 beacon from the current profile. A recent GPS position
temporarily replaces the fallback position but never modifies the profile.
Without a usable GPS position, the latitude and longitude configured in APRS
Edit are used.

`M (MENU)` is the only manual transmit key. `F` reverses the action of the next
`1`, `2` or `3` key. Pressing `F` a second time cancels that state.

| Key | Function |
|---|---|
| `M (MENU)` | Immediately transmit the displayed beacon |
| Hold `UP` / `DOWN` | Scroll through the frame preview |
| `1` | Increase the modulation level by 4, from 10 to 127 |
| `F`, then `1` | Decrease the modulation level by 4 |
| `2` | Increase the twist, up to `+8` |
| `F`, then `2` | Decrease the twist, down to `-4` |
| `3` | Cycle through `OFF`, 1, 5, 15, 30 and 60 minutes, then back to `OFF` |
| `F`, then `3` | Disable the periodic beacon immediately |
| `*` | Toggle the normal/compact preview |
| `A/B` | Switch to APRS MSG |
| `BAND` | Edit the profile in APRS Edit |
| `EXIT` | Close APRS |

The upper capsule shows the selected interval (`1m`, `5m`, etc.) and displays
`TRANSMIT` during transmission. The bottom row shows the level, twist and
number of frames sent since launch.

The interval runs while the TX screen remains open. After the application
closes, the firmware continues it silently only when `AprsBcn` is enabled. The
level, twist, display mode and interval are persistent and shared by visible
and silent transmissions.

## APRS MSG

APRS MSG composes a message addressed to an APRS callsign. The destination
accepts up to nine characters in `CALL` or `CALL-SSID` form. The message body
accepts 67 characters. Input always occurs at the end of the field; `F` erases
the last character.

| Key | Function |
|---|---|
| `V/M` | Toggle between destination and message body |
| `UP` | Select the destination directly |
| `DOWN` | Select the message body directly |
| `0`…`9` | Multi-tap or numeric input, depending on the current mode |
| `*` on the destination | Toggle between `ABC` and `123` |
| `*` on the message body | Cycle through `ABC`, `abc` and `123` |
| `F` | Erase the last character in the current field |
| `M (MENU)` | Send the message |
| `A/B` | Return to APRS RX to browse complete frames |
| `BAND` | Edit the profile in APRS Edit |
| `EXIT` | Close APRS |

The multi-tap keypad uses these groups:

| Key | Characters |
|---|---|
| `0` | space |
| `1` | `.` `,` `?` `!` `-` |
| `2`…`6` | `ABC`, `DEF`, `GHI`, `JKL`, `MNO` |
| `7`…`9` | `PQRS`, `TUV`, `WXYZ` |

The destination must contain uppercase letters, digits and at most one dash,
which cannot be the first or last character. Use `123` mode to enter a literal
digit.

Each message receives a two-digit identifier from `01` to `99`. It is sent up
to three times with the same identifier, 30 seconds apart, stopping as soon as
a matching `ackNN` arrives. After the third transmission, another 30 seconds
without an acknowledgement changes `WAIT ACK` to `NO ACK`. Editing the draft
or leaving Messages cancels the pending retries and advances the identifier.
An `ackNN` frame addressed to our callsign and matching the latest identifier
changes the capsule to `ACK`. Other possible states are `BAD DEST`, `EMPTY`,
`NO CALL` when neither the profile nor the boot message supplies a valid source
callsign, and `NOT SENT` for an emission failure. The draft contents survive
screen changes but are not retained after the application closes.

## APRS Edit

APRS Edit has a seven-entry index: `Call`, `SSID`, `Lat`, `Lon`, `Path`,
`Symbol` and `Comm.`. It modifies the profile owned by `APRS.app`; no separate
APRS Edit application is required.

### Index

| Key | Function |
|---|---|
| `UP` / `DOWN` | Select a field; hold to repeat |
| `M (MENU)` | Open the selected field |
| `EXIT` | Return to RX, TX or MSG, depending on the originating screen |

### Editing a field

| Key | Function |
|---|---|
| `M (MENU)` | Confirm and save the field, then return to the index |
| `EXIT` | Discard all changes to the current field, then return to the index |
| `UP` / `DOWN` | Move the cursor or cycle through values, depending on the field |
| `F` | Erase the character before the cursor in `Call` or `Comm.` |
| `*` | Change the input mode or hemisphere, depending on the field |
| `0`…`9` | Enter a character or value, or jump through the symbol list |

Each field behaves as follows:

| Field | Controls and use |
|---|---|
| `Call` | Optional six-character callsign. Empty means `AUTO` and uses the boot-message callsign. Uppercase multi-tap input; `*` toggles `ABC`/`123`; holding a number key inserts its digit directly |
| `SSID` | `0`…`9` sets the value directly; `UP`/`DOWN` covers the full 0…15 range |
| `Lat` / `Lon` | Number keys replace the current digit and advance; `UP`/`DOWN` moves the cursor; `*` toggles N/S or E/W. An invalid coordinate cannot be confirmed |
| `Path` | `UP`/`DOWN` cycles through `DIRECT`, `WIDE1-1`, `WIDE1-1,WIDE2-1`, `ARISS`, `WIDE2-2` and `WIDE1-1,WIDE2-2` |
| `Symbol` | `UP`/`DOWN` cycles through the 49 symbols; `0`…`9` jumps to positions 1, 6, 11…46 |
| `Comm.` | 64 editable comment characters; `*` cycles through `ABC`, `abc`, `123`; holding a number key inserts its digit directly |

Each confirmed field is saved independently. `EXIT` inside a field restores
the snapshot taken when it was opened without cancelling fields confirmed
earlier. The preset comments formerly opened with PTT in the standalone APRS
Edit application are not part of the unified application; PTT remains
inactive.

## Silent operation

The resident firmware contains neither a complete APRS frame builder nor an
AFSK transmit modem. It retains:

- the RX demodulator and frame log;
- direct-message detection;
- beacon and ACK deadlines;
- channel access, radio guards and power-save handling.

When a beacon or ACK becomes due, the firmware launches `APRS.app` as a silent
service. The application takes exactly one job, loads its transport bank,
builds the frame, checks transmit permission one last time, modulates the frame
and returns the result to the firmware. No screen, backlight or visible
application change is produced.

## Technical organisation

The paged root owns the single event loop. Five leaves are loaded in turn:

1. RX display and controls;
2. message composition;
3. TX display and controls;
4. the AX.25 codec and AFSK modem shared by beacons, messages and ACKs;
5. the profile editor.

One workspace is shared by all screens. The large RX, TX and Edit objects form
a union on the stack, while leaf-local states share one 48-byte root slot. The
resident APRS parser exposes the ID of the newest direct ACK, so the Messages
leaf does not duplicate its AX.25 address and frame parsing. The
49 20×20 symbols are stored as exactly 400 bits each and expanded directly
into the framebuffer. Small icons and fixed AX.25 addresses remain in the
assets so they do not consume paged code space. The generic overlay frame is
an APRS asset; its character uses the firmware's existing asset-backed 3×5
print service.

The persistent profile occupies 117 bytes and the TX settings another five
bytes. GeoNav and APRS Digi can read the profile through the normal
configuration proxy without owning a second copy of the station settings.
