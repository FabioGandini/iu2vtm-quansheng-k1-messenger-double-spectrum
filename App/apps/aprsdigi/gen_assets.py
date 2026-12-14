#!/usr/bin/env python3
"""APRS DIGI read-only texts and APRS profile proxy."""
import os
import struct
import sys

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
from app_assets import Assets, cdefine

PROXY_MAGIC = cdefine("app_config_proxy.h", "APP_CONFIG_PROXY_MAGIC")
PROFILE_MAGIC = cdefine("aprs_profile.h", "APRS_PROFILE_MAGIC")
PROFILE_LEN = cdefine("aprs_profile.h", "APRS_PROFILE_LEN")
PROFILE_OFFSET = cdefine("aprs_profile.h", "APRS_STORE_ASSET_OFFSET")
TARGET = b"APRS"

# app_config_proxy_t: the digipeater reads the APRS profile only for the
# callsign APRS Edit set. The proxy takes over cfg_load/cfg_save, so the W1/W12
# mode is no longer saved, and the app never calls cfg_save.
proxy = struct.pack("<I16sHBBI", PROXY_MAGIC, TARGET.ljust(16, b"\0"),
                    PROFILE_OFFSET, PROFILE_LEN, 0, PROFILE_MAGIC)
if len(proxy) != 28:
    raise ValueError("configuration proxy descriptor layout changed")

a = Assets("APRSDIGI")
a.prefix("CFG_PROXY", proxy)
a.text("T_TITLE", "APRS DIGI")
a.text("T_WAIT", "WAIT")
a.text("T_HOLD", "HOLD")
a.text("T_TX", "TX")
a.text("T_DENIED", "DENIED")
a.text("T_NOCALL", "NO CALL")
a.text("T_RX", "RX  ")
a.text("T_DIGI", "DIGI ")
a.text("T_DUPE", "DUP ")
a.text("T_DROP", "DROP ")
a.text("T_DBM", "dBm")
a.const("T_TITLE_CHARS", len("APRS DIGI"))

if __name__ == "__main__":
    a.main()
