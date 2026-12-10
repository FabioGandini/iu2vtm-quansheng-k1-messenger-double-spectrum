# Sky View

Sky View shows the satellites the UV-K10 Pro GNSS receiver (ATGM336H) sees:
where they are in the sky, how strong they are and which ones make the fix.
It helps to find a spot with enough open sky, to follow a cold start, and to
spot jamming (every signal falling at once).

The data are the NMEA sentences of the receiver. The firmware normally keeps
only GGA and RMC; while Sky View runs it adds GSA (the satellites of the fix)
and GSV (every satellite in view), and it restores the filter when the app
returns. The app reads the sentences through
`radio_ctl(APP_RADIO_GNSS_LINE)` (API level 5).

A positive GGA quality or an active RMC confirms a position; GSA refines that
state to `2D FIX` or `3D FIX` and supplies the satellites used. This keeps fix
detection working if GSA is temporarily missing. A fix expires after three
seconds without a new GGA, GSA or RMC confirmation, independently of GSV
traffic. Losing the fix also clears the old used-satellite markers immediately.

## Screens

The layout follows GeoNav: big digits with their unit, an inverse tag with a
bold value, a dotted rule, then label / value rows.

**Sky.** The dial is the sky seen from below, north up: the ring is the
horizon (ticks every 30 degrees, N/E/S/W inside), the dotted rings are 30
and 60 degrees of elevation and the centre dot is the zenith. Its vertical
radius is scaled as GeoNav's dial (22 for 27), which is round on the glass.
Each satellite is a 5 x 5 marker: a square for GPS or QZSS and a diamond for
BeiDou; filled when it is used in the fix, hollow when it is only in view. The
right column shows the
satellites in the fix in big digits over those in view (`12/17`), `HDOP`
with a fix or `WAIT` and the time spent searching without one, then each
system (fix / view) and UTC. The status line shows `3D FIX`, `2D FIX`, plain
`FIX` while the position is valid but its GSA dimension is unavailable,
`NO FIX`, or `NO DATA` when no valid sentence arrived for 3 s.

**Satellite.** `UP` / `DOWN` select a satellite: a frame marks it on the
dial and the column shows, as GeoNav, its PRN in big digits with its system,
`AZ` with the 16-point direction, then elevation, SNR (dB-Hz) and whether it
is in the fix.

**Systems.** `MENU` or `*` goes from the dial to one page per system in view
(GPS, then BeiDou), then back to the dial. One bar per satellite, filled
when it is in the fix, its SNR above it (up to 11 bars) and its PRN below,
with dotted lines every 10 dB-Hz. A bar on the base line is a satellite in
view but not tracked. The status line shows the system and its satellites
in the fix / in view. `UP` / `DOWN` select among that system's satellites,
whose PRN turns inverse.

`EXIT` drops the selection, then goes back from a system page to the dial,
then leaves the app.

## Use

1. On an UV-K10 Pro, set **GPS** to ON in the menu.
2. Open Sky View from the Apps menu.
3. `MENU` or `*` for the system pages, `EXIT` to go back and leave.

Without a GNSS (GPS OFF, UV-K10 Basic, UV-K1, or a firmware without the
service), the app shows `NO GNSS`.

## Notes

- GPS + BeiDou with GSA and GSV is about 650 B/s, within the 960 B/s of the
  module's 9600 baud.
- Up to 24 satellites are kept. The parser accepts the CASIC talkers (GP,
  BD) and the NMEA 4.1 ones (GB, GN GSA with a system ID).
- GLONASS and Galileo talkers are intentionally omitted: the UV-K10 Pro's
  ATGM336H-5N31 hardware receives GPS/QZSS + BeiDou only.
- The search timer starts again when a fix is lost instead of continuing from
  the time Sky View was opened.
- The dial bitmap, the sine and elevation-radius tables, the marker shapes
  and the texts are assets (`gen_assets.py`); `test/model.py` runs the
  parser and the drawing of `skyview_app.c` in Python on sample NMEA.
