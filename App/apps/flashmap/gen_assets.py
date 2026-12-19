#!/usr/bin/env python3
import os, sys
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from app_assets import Assets

IS_K10 = (os.environ.get("APP_TARGET") == "k10" or
          "-DAPP_K10" in os.environ.get("APP_EXTRA_CFLAGS", ""))

a = Assets("FLASHMAP")
a.text("T_TITLE", "FLASH MAP")
if IS_K10:
    a.table("T_ZONE", [
        "STOCK DATA", "CALIBRATION", "STOCK FW/UI", "SI4732 SSB",
        "CONFIG 1", "CONFIG 0", "SHARED", "K10 DATA", "CONFIG 2",
        "STATE A", "STATE B", "CONFIG 3", "CONFIG 4", "FREE", "DEVICE INFO",
        "FREE", "SAT TX PIC", "SAT PASSES", "FREE",
        "SECURITY 1", "SECURITY 2", "SECURITY 3",
    ])
    a.table("T_DESC", [
        "Stock settings + APRS",
        "Stock radio calibration",
        "Stock firmware data",
        "Si4732 SSB patch",
        "Main channels + settings",
        "Cal mirror / logo / log",
        "Multiboot slot, 128 KB",
        "Private channels + settings",
        "Overlay app slot",
        "TZ / Si4732 / APRS log",
        "Unallocated flash space",
        "Stock device info",
        "Blank, all bytes FF",
        "Satellite TX picture",
        "Satellite pass tables",
    ])
    a.table("T_TYPE", ["CONF", "CAL", "LOGO", "FREE", "LOG", "FW", "MB", "APP", "STK",
                       "DATA", "LIVE", "SEC", "LOCK"])
    a.text("T_FW_MAX", "/120 KB")
else:
    a.table("T_ZONE", [
        "CONFIG 0", "CALIBRATION", "CAL RESERVE", "BOOT LOGO", "FREE", "RX/TX LOG",
        "CONFIG 1", "CONFIG 2", "CONFIG 3", "CONFIG 4",
        "STATE A", "STATE B", "APP RESERVE",
        "FW0 ASSETS", "FW1 ASSETS", "FW2 ASSETS", "FW3 ASSETS", "FW4 ASSETS",
        "SONIC 4K", "SECURITY 1", "SECURITY 2", "SECURITY 3",
    ])
    a.table("T_DESC", [
        "Main channels + settings",
        "Shared radio calibration",
        "Unused calibration space",
        "128 x 64 startup bitmap",
        "Unallocated flash space",
        "RX/TX log, 1024 records",
        "Multiboot slot, 128 KB",
        "Private channels + settings",
        "Overlay app slot",
        "Reserve for 36 app slots",
        "Firmware fonts + UI data",
        "Sonic 4K interop area",
        "Blank, all bytes FF",
    ])
    a.table("T_TYPE", ["CONF", "CAL", "LOGO", "FREE", "LOG", "FW", "MB", "APP", "4K",
                       "ASSET", "LIVE", "SEC", "LOCK"])
    a.text("T_FW_MAX", "/118 KB")

a.table("T_HEADER_STATE", ["EMPTY", "BAD HEADER", "UNNAMED"])

# Multiboot state sector verdicts, indexed by MARK_* in flashmap_app.c.
a.table("T_STATE", ["Erased", "Corrupt record", "Legacy", "Gen "])
pair = "FW0, CONFIG 0"
a.text("T_LIVE_PAIR", pair)
a.const("LIVE_PAIR_FW", pair.index("FW") + 2)
a.const("LIVE_PAIR_CFG", pair.index("CONFIG ") + 7)

a.table("T_UNIT", [" code", " assets"])
a.text("T_SEC_USED", " bytes written")
# The break before them; the note is the longer: its length sizes the buffer.
a.text("T_BREAK_TITLE", "SECURITY REGISTERS")
a.text("T_BREAK_NOTE", "OWN 3 KB SPACE, NOT IN THE MAP")

a.table("T_DUMP_MODE", ["HEX", "TEXT"])
a.u8("BMP_F", [0x3e, 0x7f, 0x41, 0x75, 0x75, 0x75, 0x7d, 0x7f, 0x3e])
a.main()
