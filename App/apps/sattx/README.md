# Sat TX / Sat Set: satellite downlink simulator

The radio plays a LEO satellite: **Sat TX** runs a pass during which the TX
frequency follows the Doppler curve of a circular orbit, while it sends colour SSTV
pictures (a 320 x 240 picture uploaded with `tools/satpic/satpic.py`), APRS frames (the APRS TX
profile, `!` position), or both in turn, with a pause after each transmission.
**Sat Set** edits the settings (in Sat TX's assets, through the configuration
proxy, like APRS Edit / APRS TX).

## Sat Set

| Row | Values |
|---|---|
| Freq | downlink centre: 8 digits (`14580000` = 145.80000 MHz), F = TX VFO |
| Content | APRS / SSTV / SSTV+APRS (in turn, SSTV first) |
| SSTV | Robot 36, Robot 72, Martin M1, Scottie S1, PD90, PD120, PD180 |
| Pause | 5 10 20 30 60 90 120 s after each transmission |
| Max El | 5..90° |
| Orbit | 400 420 500 550 600 700 800 850 km |
| Speed | x1 x2 x5 x10 (pass time and Doppler rate) |
| Power | USER LOW1..LOW5 MID HIGH (API level 4 `tx_power`) |
| Level | tone level 10..127 (default 66) |

UP/DOWN row, MENU next value, `*` previous, EXIT saves (back to Sat TX if it
was opened from there with key 0). Defaults: 145.800, SSTV+APRS, Robot 36,
El 60, 420 km, x1, 30 s, LOW1, 66.

## Sat TX

MENU/PTT start or stop a pass, EXIT stops the pass / the picture / quits, 0
opens Sat Set. The screen shows El now / max, T+ elapsed, Doppler, time to LOS
and the current TX frequency (centre + Doppler). The pass starts at AOS (El 0)
and the first transmission starts at once. The VFO must be in the same band
as the set frequency (both below or both above 280 MHz: the TX path filters
follow the VFO), else `VFO BAND?`.

Retuning: REG_38/39 then a toggle of REG_30 bit 15 (VCO calibration), as the
K1 APRS firmware's satellite retune (r57, verified in RX). In SSTV it happens in
every sync pulse (with the key scan and one LCD page); for APRS at key-up.

Geometry (`satgeo.py`, `test/doppler_model.py`, integer model = C code, checked
against floating point: worst 31 Hz Doppler error, El within 1°, 2.5° near the
zenith): cos γ = cos λ0 cos φ, ρ² = (r−R)² + 2rR(1−cos γ),
ρ'/c = rRω cos λ0 sin φ/(ρc), TX = f0(1−ρ'/c). cos λ0 and φmax per (orbit,
max El) are asset tables. Earth rotation ignored. ISS at 145.800 MHz: ±3.5 kHz,
pass 10.4 min at El 90.

## The colour picture

Firmware: Fusion built with `ENABLE_FEAT_F4HWN_EXT_FLASH_RW` (the raw
external-flash commands), e.g. `./compile-firmware.sh Fusion
-DENABLE_FEAT_F4HWN_EXT_FLASH_RW=ON`. Then, radio on its main screen, USB-C:

    python3 tools/satpic/satpic.py picture.jpg            # upload (~115 KB, verified)
    python3 tools/satpic/satpic.py picture.jpg --preview p.png   # what is sent

The picture is cropped to 4:3, scaled to 320 x 240 and stored once as YCbCr
4:2:0 at 0x1AC000 (`sat_pic.h`: the top of the region reserved for app slots
64-99). Sat TX converts it while sending, per scan: Y / R-Y / B-Y for Robot
and PD, G B R for Martin and Scottie, 320 pixels a scan, the 240 lines spread
over the mode's lines (Martin / Scottie 256, PD120 / 180 496). The line pair
of each period (960 B) is read in the period's first tone segment (sync or
separator). Without a picture, SSTV stops the pass with `NO PICTURE`.

`test/color_model.py` transliterates the sender, decodes the tones with an
ideal per-mode decoder and compares with the uploaded picture: all 7 modes
rebuild it within 1 RGB level, picture lengths = the standard + 0.91 s VIS.

Needs `cfgproxy` and `sysinfo` (flash reads), and APRS TX installed for APRS
content. Sat TX is 4088 / 4096 B: nothing more fits.
