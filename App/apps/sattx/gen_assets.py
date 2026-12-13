#!/usr/bin/env python3
# Sat TX assets:
#   0   configuration proxy -> the APRS TX profile (read only, for APRS frames)
#   28  the 16-byte settings block Sat Set edits (sat_profile.h), defaults here
#   then the UI texts, the colour SSTV TX mode records (gen_modes.py),
#   the orbit constants and the per (orbit, max El) pass constants (satgeo.py).
import os, struct, sys
sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, HERE)
from app_assets import Assets, cdefine
from aprs_symbols_20 import CODES
import satgeo

PROXY_MAGIC = cdefine("app_config_proxy.h", "APP_CONFIG_PROXY_MAGIC")
PROFILE_MAGIC = cdefine("aprs_profile.h", "APRS_PROFILE_MAGIC")
PROFILE_LEN = cdefine("aprs_profile.h", "APRS_PROFILE_LEN")
SAT_MAGIC = cdefine("sat_profile.h", "SAT_PROFILE_MAGIC")
assert cdefine("sat_profile.h", "SAT_PROFILE_OFFSET") == 28
assert cdefine("sat_profile.h", "SAT_ALTS_N") == len(satgeo.ALTS)
assert cdefine("sat_profile.h", "SAT_ELS") == len(satgeo.ELS)

# SSTV modes offered (names as in the SSTV app); Sat Set lists the same
import gen_modes
from gen_modes import SAT_MODES
assert cdefine("sat_profile.h", "SAT_MODES_N") == len(SAT_MODES)

# defaults: 145.800 MHz, SSTV and APRS in turn, Robot 36, El 60, ISS 420 km,
# real time, 30 s pause, power LOW1, level 66
DEFAULT = struct.pack("<II8B", SAT_MAGIC, 14580000, 2, 0, satgeo.ELS.index(60),
                      satgeo.ALTS.index(420), 0, 3, 1, 66)
assert len(DEFAULT) == 16

def addr(call):
    call, _, ssid = call.partition("-")
    return bytes(ord(c) << 1 for c in call.ljust(6)) + bytes([0x60 | int(ssid or 0) << 1])

TITLE = "SAT TX"
UI = [("T_TITLE", TITLE),
      ("T_CT0", "APRS"), ("T_CT1", "SSTV "), ("T_CT2", "S+A "),     # 8 bytes each
      ("T_EL", "El "), ("T_T", "  T+"), ("T_DOP", "Dop "), ("T_LOS", " L")]
STATES = ["READY", "PASS", "TX", "LOS", "STOPPED", "TX DENIED", "VFO BAND?",
          "NO SETTINGS", "NO APRS TX", "NO PICTURE"]

a = Assets("SATTX")
a.prefix("CFG_PROXY", struct.pack("<I16sHBBI", PROXY_MAGIC, b"APRS TX".ljust(16, b"\0"),
                                  0, PROFILE_LEN, 0, PROFILE_MAGIC))
a.prefix("SAT_PROF", DEFAULT)
ui = 28 + 16
for name, s in UI:
    pad = -(len(s) + 1) % 4
    a.text(name, s + "\0" * pad)
    ui += len(s) + 1 + pad
a.const("UI_SIZE", ui)
a.const("T_TITLE_CHARS", len(TITLE))
a.table("T_ST", STATES, stride=12)
a.table("T_MODE", SAT_MODES, stride=11)

a.raw("MODES", b"".join(gen_modes.record(m) for m in gen_modes.MODES))
a.const("MODE_SIZE", 84)

alts = b""
passes = b""
for h in satgeo.ALTS:
    c = satgeo.alt_consts(h)
    alts += struct.pack("<4I", c["r8"], c["w30ms"], c["K"], h)
    for e in satgeo.ELS:
        passes += struct.pack("<2i", *satgeo.pass_consts(h, e))
a.raw("ALTS", alts)
a.raw("PASSES", passes)
a.u16("SIN", satgeo.SIN)
a.raw("F_DEST", addr("APZK5"))
a.raw("F_PATH", addr("WIDE1-1") + addr("WIDE2-1") + addr("ARISS"))
a.raw("SYM_CODES", "".join(CODES).encode("ascii"))
a.const("SYM_COUNT", len(CODES))
a.main()
