# Broadcast Radio (broadcastradio)

Paged overlay bigapp for the UV-K10 Pro that joins broadcast **FM** and broadcast **AM** into one app, with a single memory space. FM runs on either the resident **BK1080** or the **Si4732**; AM runs on the **Si4732** only. Without a Si4732 the AM page shows `SI4732 ABSENT` and cannot be tuned.

The app is sovereign: it drives the BK1080 through the resident services and the Si4732 directly over the shared bit-bang I2C bus (PB8 = SCL, PB9 = SDA), with no BK4819 dual-watch while it runs.

## Pages

Two pages, switched with **F + BAND**:

- **FM** (`BROADCAST FM`): VFO + 48 memories, manual and auto scan, RDS (station name + RadioText) on the Si4732, BK1080 / Si4732 receiver choice. Frequencies in 0.1 MHz, four FM sub-bands.
- **AM** (`BROADCAST AM`): the same engine, in LW / MW / SW. Frequencies in kHz. Its own 48 memories, never overlaid on the FM ones. The tuning / scan step is cycled with `A/B` between 1, 5, 9 and 10 kHz (shown next to the band, for example `MW 9k`) and is remembered across restarts.

Returning to the app restores the exact page, frequency and mode it was left on.

## Keys

| Key | FM page | AM page |
|-----|---------|---------|
| `0`-`9` | VFO frequency (MHz) / channel number (MR) | VFO frequency (kHz) / channel number (MR) |
| `UP` / `DOWN` | tune / channel step, or scan direction while scanning | same |
| `STAR` | manual scan (toggle) | manual scan (toggle) |
| `F + STAR` (or long `STAR`) | auto scan, stores 48 | auto scan, stores 48 |
| `MENU` | save (VFO) / delete (MR) | save (VFO) / delete (MR) |
| `BAND` | cycle the FM sub-band | cycle LW / MW / SW |
| `F + BAND` | switch to the AM page | switch to the FM page |
| `VM` (or `F + 3`) | VFO <-> MR | VFO <-> MR |
| `A/B` (or `F + 2`) | BK1080 <-> Si4732 | cycle the step 1 / 5 / 9 / 10 kHz |
| `F + 1` | cycle the sub-band | cycle the band |
| `EXIT` / `F + 0` | cancel input, then quit | cancel input, then quit |

AM direct frequency entry: type the kHz digits; it tunes at the first value that falls inside the current band (for example `999` on MW). Typing past the band restarts the entry.

## Architecture

A full single-page FM app already fills ~98% of the 4 KiB overlay, so two full pages plus a unified memory store cannot both sit in RAM at once. The app is therefore **paged**: a resident root plus four leaves copied on demand into an overlay window.

```
root (resident)        Si4732 bit-bang driver, the rec_log memory store,
                       the display primitives and the key loop / dispatch
leaf ui    (leaf0)     RDS poll + the whole screen (FM, AM, SI4732 ABSENT)
leaf keys  (leaf1)     key handling, memory navigation, save / delete
leaf scan  (leaf2)     the non-blocking manual / auto scan
leaf life  (leaf3)     page enter / leave: audio routing, Si4732 power, A/B swap
```

One parameterised FM/AM engine (`broadcastradio_engine.h`) is shared by the leaves that need it; `--gc-sections` keeps only the functions each leaf actually calls, so the engine is written once and never duplicated between an FM and an AM leaf. STAR (scan), the scan direction and the A/B receiver swap are routed by the root to the scan and life leaves, which keeps the keys leaf inside the window.

Leaves are linked `NOCROSSREFS`: a leaf may call the root and the API, never another leaf. Leaf `.data` / `.bss` live in the root region, so leaf state persists across swaps.

### Memory store

Both 48-channel banks (FM and AM) and the resume state live in **one** `rec_log` record (`br_store_t`, 212 B) kept in the free sectors of the app's own big slot. Saving a channel or deleting one flushes the record to flash at once; the page, frequency, band and mode are flushed on exit. The FM and AM memories are unified (same place, no overlap) and are independent of the resident FM radio's own channel table.

## Files

| File | Role |
|------|------|
| `broadcastradio_app.h` | shared types, the store layout, the root/leaf contract |
| `broadcastradio_engine.h` | the parameterised FM/AM engine (shared static helpers) |
| `broadcastradio_app.c` | the root: Si4732 driver, store, display primitives, key loop |
| `leaf_ui.c` | leaf0: RDS poll and drawing |
| `leaf_keys.c` | leaf1: key handling |
| `leaf_scan.c` | leaf2: scan |
| `leaf_life.c` | leaf3: page enter / leave / receiver swap |
| `gen_assets.py` | read-only assets (texts, band names, Si4732 scripts, RDS table) |
| `app.ld` | paged overlay link script (root + 4-leaf OVERLAY) |
| `build.sh` | self-contained build (window size, leaf order, pack flags) |

## Build

From the repository root, inside the `uvk1-uvk5v3` toolchain image:

```sh
./compile-app.sh broadcastradio
```

The build reports the root and per-leaf sizes against the overlay budget. The output `broadcastradio.app` lands in `build/Apps/`.

Current footprint: 7948 B of code (of 12288 in the big slot), 372 B of assets, a 4 KiB `rec_log` area, overlay window `LEAF_WIN_SIZE = 0x680` (1664 B). The root (36 B free) and the keys leaf (20 B free) are close to their limits, so a new feature on those paths may need a further leaf split.

---

Copyright 2026 Johan Denoyer (F4WAT) - https://github.com/jdenoy
Derived in part from Armel F4HWN's UV-K10 Broadcast FM app and overlay framework, and F4WAT's si4732test. Licensed under the Apache License, Version 2.0.
