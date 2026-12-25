<p align="right"><b>English</b> · <a href="README.it.md">Italiano</a></p>

<p align="center"><img src="images/hero.png" alt="IU2VTM firmware, Quansheng UV-K1 / UV-K5 V3" width="100%"></p>

# IU2VTM · Quansheng UV-K1 / UV-K5 V3

[F4HWN Fusion v8.0.0 by armel](https://github.com/armel/uv-k1-k5v3-firmware-custom) with **text messages over the air**, a **second spectrum that scans the memories** and a **display you can read at arm's length**.

It talks to its twin for the [UV-K5 V1](https://github.com/FabioGandini/uv-k5-iu2vtm): same screens, same keys, same messages.

**[⬇ Download](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-display.bin)** · [What is new](#what-it-adds-to-f4hwn) · [Screens](#screens) · [Messenger](#messenger) · [Spectrum](#spectrum) · [Install](#install)

> [!WARNING]
> Experimental firmware, use it at your own risk. Save the calibration and the configuration of the radio before you start. Most checks were made in a simulator, not on many different radios.

## What it adds to F4HWN

Compared with F4HWN **Fusion v8.0.0**, the version this firmware starts from.

|  | F4HWN Fusion | IU2VTM |
|:--|:--|:--|
| **Radio-to-radio messenger** | – (APRS messages, in the APRS app) | ✅ always listening, delivery receipt |
| **Ping**: who hears me, how strong | – | ✅ callsign, dBm, estimated distance |
| **Message encryption** | – | ✅ ChaCha20, 256 bit |
| **Second spectrum**, on `F`+`8` | – | ✅ scans the memories, by list |
| **Dual VFO display** | TINY, CLASSIC | ✅ **LARGE**, CLASSIC |
| **Receiving VFO** | blinking marker | ✅ white on black |
| **Level bar** | full boxes only | ✅ full and empty boxes, mark after S9 |
| **Menu** | categories | single list |
| **Multiboot, overlay apps, APRS, RF Log, VOX, 1750 Hz** | ✅ | ✅ |

<p align="center"><img src="images/before-after.png" width="100%" alt="F4HWN TINY, F4HWN CLASSIC, IU2VTM LARGE"></p>

**What you give up:** the TINY style (LARGE takes its place), the quick backlight change on `F`+`8`, the RX audio profile written on the main screen. The arrow keys move through the channels in the opposite direction.

## Screens

Captured from the firmware itself, with the proportions of the real LCD (its dots are taller than wide).

<table>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-idle.png" width="270" alt="Waiting"><br><b>Waiting</b><br>Channel, name, frequency of both VFOs</td>
<td align="center" valign="top" width="33%"><img src="images/screen-rxA.png" width="270" alt="Receiving on A"><br><b>Receiving on A</b><br>White on black, S-meter and dBm in the middle</td>
<td align="center" valign="top" width="33%"><img src="images/screen-rxB.png" width="270" alt="Receiving on B"><br><b>Receiving on B</b><br>The line under the 2: the PTT would answer there</td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-after.png" width="270" alt="B has just finished"><br><b>B has just finished</b><br>The <code>&gt;</code> marks the last VFO received</td>
<td align="center" valign="top" width="33%"><img src="images/screen-tx.png" width="270" alt="Transmitting"><br><b>Transmitting</b><br>TX frequency and microphone level</td>
<td align="center" valign="top" width="33%"><img src="images/screen-vfo.png" width="270" alt="VFO mode"><br><b>VFO mode</b><br>Big digits</td>
</tr>
</table>

### What is what on the display

<p align="center"><img src="images/display-map.png" width="720" alt="Map of the display"></p>

| No. | Meaning |
|:--|:--|
| 1 | Channel, in a **black box**: the main VFO. `F6` = VFO mode, band 6 |
| 2 | Modulation (`CT` / `DC` when there is a tone), power, offset direction. Power: `1`–`5` = LOW1–LOW5, `M`, `H`; a line above it = User power; a padlock = TX locked |
| 3 | Squelch and step of the main VFO. While receiving, here there is the S-meter |
| 4 | The other VFO |
| 5 | Channel name; on its right the scan list, if any |
| 6 | Frequency |
| 7 | Bandwidth |
| 8 | CTCSS or DCS of the main VFO |
| 9 | Battery and status; `CM`, `C1`–`C4` = configuration bank |

## Messenger

<p align="center"><img src="images/k1-k5-link.png" width="100%" alt="UV-K1 ⇄ UV-K5 V1"></p>

Short texts between radios on the same frequency, without a network: AFSK 1200 baud. Received by all the radios in range that have `MsgRX` on.

<table>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-write.png" width="270" alt="Write"><br><b>Write</b><br>Letters as on an old mobile phone</td>
<td align="center" valign="top" width="33%"><img src="images/screen-chat.png" width="270" alt="Read"><br><b>Read</b><br><code>&lt;</code> received · <code>&gt;</code> sent · <code>+</code> delivered</td>
<td align="center" valign="top" width="33%"><img src="images/screen-ping.png" width="270" alt="Ping"><br><b>Ping</b><br>Who answers, estimated distance, dBm</td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-call.png" width="270" alt="Your callsign"><br><b>Your callsign</b><br>Hold <code>DOWN</code>, write, <code>MENU</code></td>
<td align="center" valign="top" width="33%"><img src="images/screen-icon.png" width="270" alt="Message waiting"><br><b>Message waiting</b><br>The envelope at the top, until you open the messenger</td>
</tr>
</table>

| Key | In the messenger |
|:--|:--|
| `0`–`9` | write |
| `*` | capitals → small letters → numbers |
| `F` | delete a character; held: clear everything |
| `MENU` | send |
| `UP` / `DOWN` | scroll the messages; `UP` on an empty line brings back the last one you sent |
| `UP` held | ping |
| `DOWN` held | write your callsign, saved in the radio |
| `EXIT` | leave; while writing the callsign: cancel |

- **Open it:** hold `MENU`, with the menu item `M Long` set to `MESSENGER`.
- **Menu:** `MsgRX` receive, `MsgACK` send the delivery receipt, `MsgEnc` encrypt.
- **Length:** 29 characters, callsign included: it is put before each message on its own. The last 8 messages stay in memory.
- **Ping without collisions:** a number at the end of the callsign (`IU*ABC01`, `IU*ABC02`…) gives each radio its own turn to answer.
- **The distance is only an estimate** made from the signal level: antennas, buildings and hills change it a lot.

> [!IMPORTANT]
> Encryption is generally not allowed on the amateur bands: keep `MsgEnc` off there. Transmit only where your licence lets you.

## Spectrum

`F`+`8`. From VFO mode it shows a piece of band; from a channel it scans **your memories** and shows the name of the one that is active.

<table><tr>
<td align="center" width="50%"><img src="images/screen-spec.png" width="380" alt="Band"><br><b>Band</b></td>
<td align="center" width="50%"><img src="images/screen-specch.png" width="380" alt="Memories"><br><b>Memories</b></td>
</tr></table>

| Key | In the spectrum |
|:--|:--|
| `PTT` | leave and take the signal found to the VFO |
| `MENU` | stop on the peak, fine tuning |
| `UP` / `DOWN` | move along the band |
| `1` / `7` | step |
| `3` / `9` | scale of the levels |
| `*` / `F` | threshold |
| `4` | band: how many steps. Memories: scan list |
| `5` | band: type a frequency |
| `0` / `6` | modulation / bandwidth |
| Side key 1 | ignore that signal |
| `EXIT` | leave |

Up to 128 channels for each scan. The F4HWN bandscope is still on `F`+`5`, the app menu on `F`+`7`.

## Install

| File | Display |
|:--|:--|
| [`iu2vtm-k1-display.bin`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-display.bin) | **new, large characters** |
| [`iu2vtm-k1-classic-display.bin`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-classic-display.bin) | the previous one, with the same functions |

All the versions are in the [Releases](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases).

1. Save calibration and configuration with [UV Studio](https://armel.github.io/uvstudio/).
2. Switch the radio off, hold `PTT` and switch it on: it is in flash mode.
3. In UV Studio choose *Flash Firmware*, load the `.bin` file and start. It writes the firmware and its fonts.
4. To see the new display set `SetGUI` to `LARGE`; to open the messenger set `M Long` to `MESSENGER`.

> [!NOTE]
> For the **UV-K1** and the **UV-K5 V3** only. For the first UV-K5 there is [the other firmware](https://github.com/FabioGandini/uv-k5-iu2vtm).

## Source code

| Branch | Content |
|:--|:--|
| [`main`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/tree/main) | the firmware of this page |
| [`k1-slim`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/tree/k1-slim) | the same with the previous display |

To build it: `cmake --preset K1Custom && cmake --build --preset K1Custom`. All the F4HWN functions are described in the [original page](README.F4HWN.md).

## Credits

This work stands on that of others: [armel F4HWN](https://github.com/armel/uv-k1-k5v3-firmware-custom) and [muzkr](https://github.com/muzkr) (the base of this firmware), [DualTachyon](https://github.com/DualTachyon/uv-k5-firmware) (first open firmware), [OneOfEleven](https://github.com/OneOfEleven), [egzumer](https://github.com/egzumer/uv-k5-firmware-custom), [fagci](https://github.com/fagci) (spectrum), [joaquimorg](https://github.com/joaquimorg) and [kamilsss655](https://github.com/kamilsss655/uv-k5-firmware-custom) (messenger, encryption, memory spectrum).

Special thanks to **[Gogu-Qs / GOGUFW](https://github.com/Gogu-Qs/GOGUFW-UV-K1-Messenger)**: the way the messenger listens in the background and waits for a free channel was informed by his work on the UV-K1, and his Messenger and multi-radio *Range Check*, published earlier, were a reference for the ping.

Licence: [Apache 2.0](LICENSE). The code of this fork was written with the help of Claude (Anthropic).

73 de **IU2VTM**
