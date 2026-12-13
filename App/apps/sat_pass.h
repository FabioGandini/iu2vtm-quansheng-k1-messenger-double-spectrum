#ifndef APPS_SAT_PASS_H
#define APPS_SAT_PASS_H

/* Satellite pass tables for Sat Pass, written by the phone app (K10 BLE Plus,
 * satellite page) with the K10 flash write 0x02C5 (firmware 1.2.1 allows
 * 0x300000-0x3FFFFF). The phone computes the pass (SGP4) and the Doppler of
 * the downlink and the uplink for every second; the radio only plays it back
 * against its own clock, so no phone is needed during the pass.
 *
 * 8 slots of 8 KiB from 0x320000 (UV-K10 Pro, 4 MiB part, free area after the
 * Sat TX picture, 0x300000-0x31C20F). A slot = a 48-byte header, then one 6-byte entry
 * per second from AOS. The phone erases the slot, writes the entries, and the
 * header last, so a slot with a valid magic is complete.
 *
 * Header (little-endian):
 *   0  u32 magic "SPAS"
 *   4  u32 AOS, UTC Unix seconds (entry 0)
 *   8  u16 n, entries (seconds), at most SAT_PASS_MAX_N
 *  10  u8  downlink modulation: 0 FM, 1 AM
 *  11  u8  flags: bit 0 = uplink present
 *  12  u32 downlink frequency without Doppler, 10 Hz units
 *  16  u32 uplink frequency without Doppler, 10 Hz units
 *  20  u16 uplink CTCSS, 0.1 Hz (0 = none)
 *  22  i8  max elevation, degrees
 *  23  u8  reserved
 *  24  char name[12], NUL-padded
 *  36  u32 CRC-32 (IEEE) of the n entries
 *  40  8 bytes reserved (0)
 * Entry: i16 downlink Doppler and i16 uplink Doppler (10 Hz units, added to the
 * frequencies above), i8 elevation (degrees), u8 azimuth / 2. */
#define SAT_PASS_BASE    0x00320000u
#define SAT_PASS_SLOTS   8u
#define SAT_PASS_STRIDE  0x00002000u
#define SAT_PASS_MAGIC   0x53415053u   /* "SPAS" */
#define SAT_PASS_HDR     48u
#define SAT_PASS_ENTRY   6u
#define SAT_PASS_MAX_N   ((SAT_PASS_STRIDE - SAT_PASS_HDR) / SAT_PASS_ENTRY)   /* 1357 s */
#define SAT_PASS_UPLINK  0x01u

#endif
