#!/usr/bin/env python3
"""Sat Set assets: configuration proxy -> Sat TX's settings block, row labels,
value names. The value tables follow sat_profile.h and Sat TX's gen_assets.py."""
import os, struct, sys
sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, os.path.join(HERE, "..", "sattx"))
from app_assets import Assets, cdefine
import satgeo

PROXY_MAGIC = cdefine("app_config_proxy.h", "APP_CONFIG_PROXY_MAGIC")
SAT_MAGIC = cdefine("sat_profile.h", "SAT_PROFILE_MAGIC")
OFF = cdefine("sat_profile.h", "SAT_PROFILE_OFFSET")
LEN = cdefine("sat_profile.h", "SAT_PROFILE_LEN")

from gen_modes import SAT_MODES
# by field byte from SP_CONTENT (8) to SP_POWER (14); SP_EL is numeric
VALUES = [
    ["APRS", "SSTV", "SSTV+APRS"],
    SAT_MODES,
    [],
    [f"{h} km" for h in satgeo.ALTS],
    ["x1", "x2", "x5", "x10"],
    [f"{s} s" for s in (5, 10, 20, 30, 60, 90, 120)],
    ["USER", "LOW1", "LOW2", "LOW3", "LOW4", "LOW5", "MID", "HIGH"],
]
ROWS = ["Freq", "Content", "SSTV", "Pause", "Max El", "Orbit", "Speed", "Power", "Level"]

a = Assets("SATSET")
a.prefix("CFG_PROXY", struct.pack("<I16sHBBI", PROXY_MAGIC, b"Sat TX".ljust(16, b"\0"),
                                  OFF, LEN, 0, SAT_MAGIC))
a.text("T_TITLE", "SAT SET")
a.const("T_TITLE_CHARS", 7)
a.text("T_NOTX", "Sat TX not found")
a.table("T_ROW", [r.ljust(7) for r in ROWS], stride=8)
STRIDE, PER = 11, 8
blob = b""
for vals in VALUES:
    assert len(vals) <= PER and all(len(v) < STRIDE for v in vals)
    blob += b"".join(v.encode().ljust(STRIDE, b"\0") for v in vals).ljust(STRIDE * PER, b"\0")
a.raw("V_TXT", blob)
a.const("V_STRIDE", STRIDE)
a.const("V_ROW", STRIDE * PER)
a.main()
