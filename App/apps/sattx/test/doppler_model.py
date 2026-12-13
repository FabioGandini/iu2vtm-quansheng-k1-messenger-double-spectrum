#!/usr/bin/env python3
"""Integer pass model (satgeo.Pass, = sattx_app.c) against the float geometry."""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from satgeo import *
worst = (0, 0, 0)
for f10 in (14580000, 43580000):
    for h in ALTS:
        a = alt_consts(h)
        for e in range(5, 91, 5):
            p = Pass(a, e)
            _, _, Tf = float_geo(h, e, 0, f10 * 10)
            assert abs(p.T - Tf) < 0.01 * Tf + 1000, (h, e, p.T, Tf)
            for t in range(0, p.T + 1, 5000):
                d, el, _ = p.geo(t, f10)
                df, ef, _ = float_geo(h, e, t, f10 * 10)
                err = abs(d * 10 - df)
                worst = max(worst, (err, abs(el - ef), (h, e, t)))
                assert err < 0.005 * abs(df) + 60, (h, e, t, d * 10, df)
                assert -(1.1 if ef < 80 else 2.5) <= el - ef <= (0.1 if ef < 80 else 0.5) or (el == -1 and ef < 0.5), (h, e, t, el, ef)
            if h == 420 and e in (10, 45, 90) and f10 == 14580000:
                print(f"ISS 145.8 MHz El {e:2d}: pass {p.T/1000:5.0f} s, "
                      f"AOS {p.geo(0, f10)[0]*10:+6d} Hz, TCA {p.geo(p.T//2, f10)[0]*10:+5d} Hz, "
                      f"LOS {p.geo(p.T, f10)[0]*10:+6d} Hz, el max {p.geo(p.T//2, f10)[1]}")
print("worst |dF| Hz, |dEl| deg:", worst)
