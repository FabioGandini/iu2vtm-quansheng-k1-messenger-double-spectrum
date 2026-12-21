package io.github.f0c.k10bleplus.protocol

import android.util.Base64

/**
 * Verbatim 240-byte BLE module RAM boost hook (stub.bin).
 * Loaded into the stock BLE module RAM at 0x29400 via radio UART ROM command (0x07E4),
 * requesting a 15 ms BLE connection interval for smooth ADPCM audio streaming.
 * Completely volatile — power-cycling the radio restores stock module behavior.
 */
object ModuleHook {
    const val ADDRESS: Long = 0x29400L
    const val CRC32: Long = 0x1FE6F42DL

    private const val IMAGE_BASE64 =
        "N6ECALcnABEDpQcAl3D+/+eAwGNjAAUAEwQFADeFAgATBYUvlwUAAJOFhQQTBkAHl5D+/+eAIHw3hQIAEwWFQJcFAACThQUKEwYA" +
        "AZeQ/v/ngGB6EwUgAreFAgCThYUvlxD+/+eA4HRnAAQAg8ch8gVHY5DnBkERBsaXEP7/54AA2IPHgYmZ54VHI4zxiCOuoYgVqP0X" +
        "heuDp8GJHY2xZ2Nj9QKJRyOM8YgD1YHsk4UBigPGge+X8P3/54DAIAHFhUcjjPGIskBBARdz/v9nAGNbI4wBiBdz/v9nAKNaAAAA" +
        "AAAAAAAAAAwADAAAAJAB"

    val image: ByteArray by lazy {
        Base64.decode(IMAGE_BASE64, Base64.DEFAULT)
    }
}
