# GPS Map overlay

The v5 prototype reads five row-major grids of 128 x 64 ST7565 tiles installed
by UVStudio from external-Flash address `0x161000`. Its committed metadata
header is at `0x160000`; the complete reserved area ends at `0x1FFFFF` and is
640 KiB large.

Build `GPSMap.app` and install it from UVStudio's Apps panel. Press `F` then `7`
to open the App Index, then select GPS Map. `EXIT` closes it.

`1` zooms in and `3` zooms out through the five native levels (10 m, 20 m,
50 m, 100 m and 250 m per pixel); `*` cycles forwards and `F` then `*`
cycles backwards. `2` / `4` / `6` / `8` scroll continuously by two pixels,
including across tile boundaries. `5` centres on the live position (the
onboard UV-K10 Pro GNSS first, then K5Viewer), clamped
to the stored area. Without a recent live fix it centres on the home point
stored in the map package.
The map remains visible under the status HUD: `GPSMap` is shown at the left,
the active zoom in a capsule, and the standard battery indicator at the right.

The v5 format stores five row-major grids, each with its own resolution,
dimensions, geographic bounds and contiguous tile payload.
