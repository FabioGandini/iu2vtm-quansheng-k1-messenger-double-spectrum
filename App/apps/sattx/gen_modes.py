"""Colour SSTV TX modes of Sat TX (timings as ../sstv/test/modes.py, after the
Dayton paper). One period = the segments between two syncs, as (kind, ms):
a kind below 16 is a picture scan, else a fixed tone in Hz.

Scan kinds (sattx_app.c KB / KR tables): what a pixel carries
  Y   luminance of the line (PD: the first line of the pair)
  Y1  PD's second line
  R G B  colour (Martin, Scottie: G B R order)
  CR CB  R-Y / B-Y (Cr / Cb, 1900 Hz = neutral)
  RB  Robot 36: R-Y on even lines, B-Y on odd ones
  ALT Robot 36's separator: 1500 Hz on even lines, 2300 Hz on odd ones
Every scan carries 320 pixels; the picture's 240 lines are spread over the
mode's lines (PD: two per period)."""
import struct

Y, Y1, R, G, B, CR, CB, RB, ALT = range(9)
SEG_MAX = 9

def _martin(s):
    return [(1200, 4.862), (1500, 0.572), (G, s), (1500, 0.572), (B, s), (1500, 0.572), (R, s), (1500, 0.572)]

def _scottie(s):
    return [(1500, 1.5), (G, s), (1500, 1.5), (B, s), (1200, 9), (1500, 1.5), (R, s)]

def _pd(px, w):
    s = px * w
    return [(1200, 20), (1500, 2.08), (Y, s), (CR, s), (CB, s), (Y1, s)]

# name, VIS, segments, periods, lines per period, pre (ms)
MODES = [
    ("Robot 36",   8,  [(1200, 9), (1500, 3), (Y, 88), (ALT, 4.5), (1900, 1.5), (RB, 44)], 240, 1, 0),
    ("Robot 72",   12, [(1200, 9), (1500, 3), (Y, 138), (1500, 4.5), (1900, 1.5), (CR, 69),
                        (2300, 4.5), (1900, 1.5), (CB, 69)], 240, 1, 0),
    ("Martin M1",  44, _martin(146.432), 256, 1, 0),
    ("Scottie S1", 60, _scottie(138.24), 256, 1, 9),
    ("PD90",       99, _pd(0.532, 320), 128, 2, 0),
    ("PD120",      95, _pd(0.19, 640),  248, 2, 0),
    ("PD180",      96, _pd(0.286, 640), 248, 2, 0),
]
SAT_MODES = [m[0] for m in MODES]

def reg71(f):
    return (f * 1353245 + (1 << 16)) >> 17

def cycles(ms):
    c = round(ms * 48000)
    assert abs(c - ms * 48000) < 1e-6, ms
    return c

def vis_byte(v):
    return v | (bin(v).count("1") & 1) << 7

def record(m):
    """sattx_app.c mode_t: vis, lpp, nseg, pad, periods, pad, pre, seg[9]
    (u32 cycles, u16 code: kind < 16 or a REG_71 value, u16 pad)."""
    name, vis, segs, periods, lpp, pre = m
    b = struct.pack("<4BHHI", vis_byte(vis), lpp, len(segs), 0, periods, 0, cycles(pre) if pre else 0)
    for k, ms in segs + [(0, 0)] * (SEG_MAX - len(segs)):
        b += struct.pack("<IHxx", cycles(ms), k if k < 16 else reg71(k))
    assert len(b) == 84
    return b
