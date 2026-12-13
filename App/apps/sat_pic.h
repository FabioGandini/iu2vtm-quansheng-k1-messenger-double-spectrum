#ifndef APPS_SAT_PIC_H
#define APPS_SAT_PIC_H

/* Colour picture sent by Sat TX, written by tools/satpic/satpic.py through the
 * raw external-flash commands (0x073A/0x073C, firmware with
 * ENABLE_FEAT_F4HWN_EXT_FLASH_RW).
 *
 * Place: the top of the region reserved for app slots 64..99 (0x182000-
 * 0x1C9FFF), which no firmware writes today. If a later firmware installs
 * more than 85 apps, they would overlap it: re-check against app_overlay.h.
 *
 * 320 x 240, YCbCr 4:2:0 (JPEG / BT.601 full range), one 960-byte block per
 * line pair: Y of line 2p (320), Y of line 2p+1 (320), Cb (160), Cr (160).
 * Header (16 bytes): magic "SPIC", u16 width, u16 height, u32 CRC-32 of the
 * blocks, u32 their length. The uploader writes the header last. */
#ifdef APP_K10
/* UV-K10 Pro (4 MiB part): free flash above the apps (0x200000-0x27FFFF) and
 * the BLE firmware line's slots (0x280000-0x2FFFFF); 115,216 B up to 0x31C210. */
#define SAT_PIC_BASE    0x00300000u
#else
#define SAT_PIC_BASE    0x001AC000u
#endif
#define SAT_PIC_MAGIC   0x43495053u  /* "SPIC" */
#define SAT_PIC_HDR     16u
#define SAT_PIC_W       320u
#define SAT_PIC_H       240u
#define SAT_PIC_PAIR    960u         /* bytes per line pair */
#define SAT_PIC_PAIRS   120u

#endif
