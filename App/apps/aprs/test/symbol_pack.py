#!/usr/bin/env python3
"""Host model for the root's fixed-size APRS symbol unpacker."""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, os.path.join(HERE, "..", ".."))

from gen_assets import PACKED_BITMAPS, PACKED_BYTES_PER_ICON, SYMBOL_HEIGHT
from aprs_symbols_20 import BITMAPS, BYTES_PER_ICON, CODES, WIDTH


def unpack(index, shift):
    source = PACKED_BITMAPS[index * PACKED_BYTES_PER_ICON:
                            (index + 1) * PACKED_BYTES_PER_ICON]
    pages = bytearray(BYTES_PER_ICON)
    at = valid = bits = 0
    for column in range(WIDTH):
        while valid < SYMBOL_HEIGHT:
            bits |= source[at] << valid
            at += 1
            valid += 8
        pixels = (bits & ((1 << SYMBOL_HEIGHT) - 1)) << shift
        bits >>= SYMBOL_HEIGHT
        valid -= SYMBOL_HEIGHT
        for page in range(3):
            pages[page * WIDTH + column] = pixels & 0xFF
            pixels >>= 8
    assert at == len(source) and not valid and not bits
    return bytes(pages)


assert PACKED_BYTES_PER_ICON == 50
assert len(PACKED_BITMAPS) == len(CODES) * PACKED_BYTES_PER_ICON
for symbol in range(len(CODES)):
    native = BITMAPS[symbol * BYTES_PER_ICON:(symbol + 1) * BYTES_PER_ICON]
    assert unpack(symbol, 1) == native

    # Edit formerly loaded the native pages and shifted the 24-bit columns by
    # three more pixels. Packing removes the original one-pixel shift, so its
    # direct expansion uses four.
    edit = unpack(symbol, 4)
    for column in range(WIDTH):
        before = sum(native[page * WIDTH + column] << (8 * page)
                     for page in range(3))
        after = sum(edit[page * WIDTH + column] << (8 * page)
                    for page in range(3))
        assert after == (before << 3) & 0xFFFFFF

print(f"APRS symbols: {len(BITMAPS)} -> {len(PACKED_BITMAPS)} bytes; "
      "RX/TX/Edit expansion exact")
