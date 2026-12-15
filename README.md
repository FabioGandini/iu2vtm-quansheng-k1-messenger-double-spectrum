# uv-k10-pro-firmware-custom

F4HWN custom firmware for the **Quansheng UV-K10 Pro**, ported from
[armel/uv-k1-k5v3-firmware-custom](https://github.com/armel/uv-k1-k5v3-firmware-custom)
(v7.0, by [@muzkr](https://github.com/muzkr) and [@armel](https://github.com/armel)).
The port follows the upstream design: the radio runs F4HWN, and the optional
features are overlay apps loaded from external flash.

用于**泉盛 UV-K10 Pro** 的 F4HWN 自定义固件，从 armel 的
uv-k1-k5v3-firmware-custom（v7.0）移植而来，保持上游的做法：电台本体是 F4HWN，
APRS 等可选功能是外置 flash 里的小程序。

> [!WARNING]
> **Version 1.2.3.** Tested on a UV-K10 Pro: receive, APRS decoding on
> the standby screen, and receive audio to an iPhone over the stock BLE module.
> Back up the external flash (calibration at 0x020000) before flashing, and
> keep the stock firmware at hand. Use it at your own risk.
>
> **1.2.3 版。** 已在 UV-K10 Pro 上实测接收、待机界面 APRS 解码，以及经原厂蓝牙模块把接收音频送到 iPhone。
> 刷机前请先备份外置 flash（校准在 0x020000），并保留原厂固件。风险自负。

## User Manual / 使用说明 (v1.2.3)

Interactive multilingual user manual (简体中文 / English / 繁體中文 / 日本語)
with UV-K10 Pro LCD screen illustrations, complete keybindings, flashing &
recovery guide, K10 overlay app guides, and a searchable 51-app catalog:

- **Online User Manual / 在线使用说明网页**: [https://f0c.github.io/uv-k10-pro-firmware-custom/docs/](https://f0c.github.io/uv-k10-pro-firmware-custom/docs/)

交互式多语言使用说明网页（支持简体中文、English、繁體中文、日本語切换，含 10 张电台点阵截屏配图、完整按键对照、刷机与恢复步骤、K10 核心小程序详解及全部 51 个小程序速查）：直接点击上方 GitHub Pages 链接在线打开网页。

## Companion iOS App / 配套 iOS 蓝牙应用 — BLE Asst Plus for UV-K10 Pro

<table>
  <tr>
    <td width="96" align="center">
      <img src="docs/images/app/icon.png" width="76" alt="BLE Asst Plus for UV-K10 Pro" />
    </td>
    <td>
      <strong>BLE Asst Plus for UV-K10 Pro</strong> (Home Screen: <em>K10 BLE Plus</em>)<br />
      iPhone · iOS 16.0+ · Free / 免费<br /><br />
      <a href="https://apps.apple.com/app/ble-asst-plus-for-uv-k10-pro/id6846593900"><strong>Download on the App Store / 前往 App Store 下载 &rarr;</strong></a><br />
      <a href="https://f0c.github.io/uvk10bleplus/">App Website / 官网</a> ·
      <a href="https://f0c.github.io/uvk10bleplus/guide.html">User Guide / 使用说明</a> ·
      <a href="https://github.com/f0c/uvk10bleplus">Support Repo / 支持仓库</a>
    </td>
    <td width="150" align="center">
      <a href="https://apps.apple.com/app/ble-asst-plus-for-uv-k10-pro/id6846593900">
        <img src="docs/images/app/appstore-qr.png" width="128" alt="App Store QR Code" />
      </a><br />
      <sub>Scan for App Store / 扫码下载</sub>
    </td>
  </tr>
</table>

<p align="center">
  <img src="docs/images/app/app-banner.jpg" alt="BLE Asst Plus for UV-K10 Pro Showcase" width="100%" />
</p>

Bluetooth companion app built for this custom firmware: stream receive audio to iPhone (including background playback), auto-record every reception, decode SSTV pictures live, view APRS-IS & RF stations on one map (with optional RX iGate), track amateur satellites with AR sky view & live Doppler tuning, and manage 1,024 channels, live radio settings, and calibration backups.

专为本定制固件打造的 iOS 蓝牙配套应用：支持蓝牙实时收听电台音频（支持后台播放）、自动保存每次接收录音、实时解码 SSTV 图片、APRS-IS 与电台接收台站同屏地图显示（可选 RX iGate）、业余卫星 AR 寻星与实时多普勒自动调频，以及 1,024 频道写频、免重启即时改设置与出厂校准备份。

<table>
  <tr>
    <td><img src="docs/images/app/promo1-sstv.jpg" alt="Live SSTV decoding" width="150" /></td>
    <td><img src="docs/images/app/promo2-library.jpg" alt="Recordings & SSTV library" width="150" /></td>
    <td><img src="docs/images/app/promo3-pass.jpg" alt="Satellite pass tracking" width="150" /></td>
    <td><img src="docs/images/app/promo4-radio.jpg" alt="Radio control & settings" width="150" /></td>
    <td><img src="docs/images/app/promo5-passes.jpg" alt="Satellite pass predictions" width="150" /></td>
  </tr>
</table>

<sub>Independent app, not affiliated with the radio's manufacturer. Map &amp; satellite predictions also work without a radio.</sub>

## Branches

`main` is the UV-K10 Pro port, on top of upstream v7.0 (armel's `main`).

## Transmit frequencies / 发射频率限制

> [!CAUTION]
> **You must comply with the radio regulations of your country, and you alone
> are responsible for how you use this firmware and for every transmission you
> make.** Transmit only on frequencies, with the power and the modes your
> licence allows. The authors accept no liability for any use of it.
>
> By default (F Lock `DEFAULT`) this firmware transmits only in
> **144-148 MHz and 430-440 MHz**, the 2 m and 70 cm amateur bands. These
> are not allowed everywhere either: check your own licence and band plan.
>
> The hidden **F Lock** menu (hold PTT and side key 1 while switching the
> radio on) can narrow it (`CE HAM` 144-146 / 430-440, `DISABLE ALL`) or widen
> it (`FCC HAM`, `GB HAM`, `137-174 / 400-430`, `137-174 / 400-438`, `PMR 446`,
> `UNLOCK ALL`). A wider setting can transmit where you may not (air band,
> marine, public-safety and other services) and on frequencies the K10's
> transmitter is not calibrated for, where it can radiate spurious signals or
> damage the power amplifier. Choosing it is your decision and your
> responsibility.
>
> **使用者必须遵守所在国家或地区的无线电管理法规，并对自己使用本固件的行为和每一次发射承担全部责任。**
> 只在执照允许的频率、功率和方式下发射，作者不对任何使用后果负责。
>
> 默认（F Lock 为 `DEFAULT`）只允许在 **144–148 MHz 和 430–440 MHz**（2 米和 70 厘米业余波段）
> 发射。这两个波段也不是所有地方都能用，请核对你的执照和当地频率规划。隐藏的 **F Lock** 菜单
> （按住 PTT 和侧键 1 开机）可以收窄（`CE HAM`、`DISABLE ALL`）或放宽（`FCC HAM`、`UNLOCK ALL`
> 等）。放宽后可能在航空、海事、公共安全等禁止发射的频率上发射，也可能在 K10 发射电路未校准的
> 频率上产生杂散或损坏功放，是否放宽由你决定，后果由你负责。

## Releases / 发布

Built firmware and apps are published for every version tag `v<version>`:
the [GitHub releases](https://github.com/f0c/uv-k10-pro-firmware-custom/releases)
and the [web flasher](https://f0c.github.io/uv-k10-pro-flasher/), which installs
them over USB. Local builds also copy themselves to `archive/k10pro.v<version>.bin`
(git-ignored).
每个版本标签 `v<版本>` 都会由 GitHub 编译并发布固件和小程序：见
[发布页](https://github.com/f0c/uv-k10-pro-firmware-custom/releases)，或用
[刷机网页](https://f0c.github.io/uv-k10-pro-flasher/)经 USB 直接安装。本地编译另存的
`archive/k10pro.v<版本>.bin` 不进仓库。

## UV-K10 Pro specifics

- **Board**: application at 0x08002000 (120 KiB; the K10 bootloader is 8 KiB),
  K10 pin map, 16 MHz crystal, 4x5 keypad plus 3 side keys, RGB LCD backlight,
  K10 TX path, stock calibration read from 0x020000, soft power switch.
- **APRS RX, resident**: on the standby screen the receive audio (PB1, ADC
  channel 9, 13.2 kHz) goes through an AFSK 1200 demodulator; the last
  stations show on the main screen and every frame is kept in a 240-entry log
  (stock record format). The **APRS Log** app (K10 only) shows that log on the
  APRS RX screen: it pops up by itself for each frame received on the main
  screen (closing after 8 s unless a key is pressed) and opens from the side
  key. Without it installed there is no popup. APRS RX's own frames go into the
  same log.
- **APRS TX** is the APRS TX app (also on side key 3): the position comes from
  the GNSS fix, a fixed position or the phone (menu `APRSPs`), and sent frames
  go into the same log. The other upstream apps (Beacon, Digi, KISS TNC) take
  their receive audio from PB1 as well; apps that read the PTT pin use PC13,
  EPIRB 406 and Scan 406 are not in this fork (their alarm drives a flashlight
  the K10 does not have), and the BEAM bridge (beam_get, vfo_stage) is built
  in for Sig Finder, Tone Call and Beam.
- **GNSS**: the built-in receiver, with a status page and a GPS on/off setting.
  Apps get its fix through the app API (`gps_position`); without a fix they get
  the position the phone sent over BLE.
- **Si4732**: the **SW Radio** app (FM / AM / LSB / USB on the SW antenna, SSB
  patch read from the stock data at external 0x0A0000). Broadcast FM on the
  BK1080 (main antenna) is the upstream FM app.
- **BLE**: the radio's own BLE module (transparent UART, service 0xFF12 /
  FFF2 / FFF3) carries the K10 protocol, including receive audio for the
  phone (8 kHz IMA ADPCM, 25 frames/s).
- **Multiboot** as upstream 7.0 (hold MENU at power-on), on a K10 external-flash
  map that leaves the stock data untouched.

### Keys (main screen)

A short press on a digit types a frequency or channel number, as in F4HWN.
The stock K10 digit functions are on `#` (the F key) followed by the digit, or
on a long press of the digit:

| Key | `#` then the key | Long press |
|---|---|---|
| 0 | FM radio (FM app) | same as `#` 0 |
| 1 | squelch 0-9 | frequency step |
| 2 | APRS log (APRS Log app) | dual watch on / off |
| 3 | RX modulation | VOX |
| 4 | frequency counter | talkaround |
| 5 | CTCSS / DCS scan | save channel |
| 6 | apps menu | apps menu |
| 7 | TX power | channel display mode |
| 8 | spectrum | same as `#` 8 |
| 9 | call channel | same as `#` 9 |
| # | F (press a digit next) | keypad lock |
| A/B, V/M, BAND | F4HWN F+2, F+3, F+1 | |

To open the apps menu: `#` then 6, or hold 6.

Side key 3: APRS TX (short) / APRS log (long) by default, both assignable in
the menu (`F3Shrt`, `F3Long`; settings kept from an older version are not
changed). The K10 settings (GNSS, BLE, APRS position source, clock, time zone)
are in the `GNSS/BLE` menu category.

### External flash map

| Address | Content |
|---|---|
| 0x000000-0x02FFFF | stock data (settings, calibration at 0x020000, APRS logs), untouched |
| 0x030000 | firmware slot 0 (backup, 128 KiB) |
| 0x050000-0x0AFFFF | stock data (Si4732 SSB patch at 0x0A0000), untouched |
| 0x0B0000 | config bank 1 |
| 0x0C0000 | config bank 0 (F4HWN logical 0x000000) |
| 0x0D0000 | calibration mirror, boot logo, RF log (logical 0x010000) |
| 0x0E0000 | K10 data (time zone, Si4732 reference clock) |
| 0x0E1000-0x0EFFFF | APRS log: 240 x 256 B ring, stock record format |
| 0x0F0000 | config bank 2 |
| 0x100000 | multiboot state A / B |
| 0x102000 | firmware slots 1-4 (128 KiB each) |
| 0x182000, 0x192000 | config banks 3, 4 |
| 0x1A2000-0x1FEFFF | not used (the app slots of 1.1.x and earlier) |
| 0x1FF000 | stock device info, untouched |
| 0x200000-0x27FFFF | 64 overlay app slots (8 KiB each), upper 2 MiB of the 4 MiB flash |
| 0x280000-0x2FFFFF | not used |
| 0x300000-0x31FFFF | SSTV colour picture (320 x 240, YCbCr 4:2:0, used by SSTV; upload via web flasher) |
| 0x320000-0x32FFFF | satellite pass tables (8 x 8 KiB) |
| 0x330000-0x3FFFFF | not used |

## Building

Docker, as upstream:

```bash
./compile-firmware.sh K10            # build/K10/f4hwn.k10.bin
APP_TARGET=k10 ./compile-app.sh All  # build/Apps-K10/*.app
```

Apps must be built with `APP_TARGET=k10`: the K10 app API adds the Si4732
and APRS calls, and the receive audio is on PB1.

`-DENABLE_K10_BLE_DEBUG=ON` (`./compile-firmware.sh K10 -DENABLE_K10_BLE_DEBUG=ON`)
adds BLE test tools for development: ASCII test lines (`R<n>` throughput
stream, `E` echo, `G<n>` / `Q<n>` frame timing) and 0x07E8 link diagnostics.
Release builds leave them out; the archived copy is named `...-debug.bin`.

## Flashing

The K10 bootloader is entered by holding PTT while switching the radio on. It
speaks the K5 bootloader protocol with command IDs offset by -0x258 and a
CRC-16 0x8408 checksum, so the UV-K1 / UV-K5 flashers (UV Studio, k5prog,
the web flashers) do not work with it. Use a K10-aware flasher such as the [web flasher](https://f0c.github.io/uv-k10-pro-flasher/).

The radio's power switch is a soft switch: the firmware itself resets into the
bootloader. If the radio no longer enters it, remove the battery and USB for
30 s, set the switch on, hold PTT, then insert the battery and plug in USB.

## Upstream documentation

Everything not listed above works as in F4HWN v7.0: see the
[upstream README](https://github.com/armel/uv-k1-k5v3-firmware-custom#readme)
for the menus, Fusion features, overlay apps, multiboot and the build options.

## Credits

Many thanks to various people:

* [Muzkr](https://github.com/muzkr)
* [Mrkusypl](https://github.com/mrkusypl)
* [Andrej](https://github.com/Tunas1337)
* [Egzumer](https://github.com/egzumer)
* [OneOfEleven](https://github.com/OneOfEleven)
* [DualTachyon](https://github.com/DualTachyon)
* [Mikhail](https://github.com/fagci)
* [Manuel](https://github.com/manujedi)
* @wagner
* @Lohtse Shar
* [@Matoz](https://github.com/spm81)
* @Davide
* @Ismo OH2FTG
* @d1ced95
* and others I forget

## License

Copyright 2023 Dual Tachyon
https://github.com/DualTachyon

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.

The M5Stack companion apps in `tools/m5stack/` (Tab5 and Cardputer K1Viewer)
are not covered by this license: they are distributed under the GNU General
Public License version 3 or later. See the `LICENSE` file in each of their
folders.
